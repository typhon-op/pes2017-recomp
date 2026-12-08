package com.pes2017.recomp

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * The drivers the player has imported, for one GPU family.
 *
 * A driver package is a plain zip: a meta.json naming the library inside it,
 * and the library itself. It is unpacked into
 * filesDir/drivers/<adreno|mali>/<name>/, which is the layout the loader
 * expects (runtime/android/driver.cpp) and the one every other app that does
 * this uses, so a package downloaded for one works here.
 *
 * The two families live apart on purpose: an Adreno/Turnip package must never
 * be selectable on Mali, or the reverse. The split also gives the cache and the
 * Drivers page a way to tell which family a stored selection belongs to without
 * trusting a preference written by an older build.
 */
class DriverStore(private val context: Context, val vendor: DriverVendor = DriverVendor.ADRENO) {

    data class Driver(
        val directory: File,
        val name: String,
        val description: String,
        val author: String,
        val version: String,
        val library: String,
        val vendor: String,
        val minimumApi: Int,
        val gpuIds: List<Int> = emptyList(),
        val gpuFamilies: List<String> = emptyList(),
        val supportsLegacy: Boolean = false,
        val bundled: Boolean = false,
    ) {
        /** What the Drivers page shows for compatibility, from the package. */
        fun compatibilityText(): String = when {
            gpuFamilies.isNotEmpty() -> gpuFamilies.joinToString(", ") { it.uppercase() }
            gpuIds.isNotEmpty() -> gpuIds.joinToString(", ") { "0x%04X".format(it) }
            else -> ""
        }
    }

    private val prefs by lazy { Prefs(context) }
    private val driversRoot: File get() = File(context.filesDir, "drivers").apply { mkdirs() }
    val root: File get() = File(driversRoot, vendor.folder).apply { mkdirs() }

    init {
        if (vendor == DriverVendor.ADRENO) migrateLegacyAdreno()
    }

    /**
     * Before the families were split, every driver sat directly in
     * files/drivers/<name>/. Those are Adreno packages by construction (Turnip
     * was the only source), and a player who had chosen one must keep it chosen
     * across the update -- so they are moved, and the stored selection follows.
     * A failure here leaves the folder alone rather than losing it.
     */
    private fun migrateLegacyAdreno() {
        val folders = driversRoot.listFiles() ?: return
        val target = root
        val selected = prefs.driverDirectory
        for (folder in folders) {
            if (!folder.isDirectory) continue
            if (DriverVendor.values().any { it.folder == folder.name }) continue
            if (!File(folder, "meta.json").exists()) continue
            val destination = File(target, folder.name)
            try {
                if (destination.exists()) continue
                if (!folder.renameTo(destination)) folder.copyRecursively(destination, overwrite = false)
                if (selected.startsWith(folder.absolutePath + File.separator) ||
                    selected == folder.absolutePath
                ) {
                    prefs.driverDirectory = destination.absolutePath +
                        selected.removePrefix(folder.absolutePath)
                }
            } catch (_: Throwable) {
                // Left where it is; listing this family will not see it, but
                // nothing was deleted.
            }
        }
    }

    fun list(): List<Driver> {
        val folders = root.listFiles() ?: return emptyList()
        return folders.filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { read(it) }
            .sortedBy { it.name.lowercase() }
    }

    private fun read(directory: File): Driver? {
        val meta = File(directory, "meta.json")
        if (!meta.exists()) return null
        return try {
            val json = JSONObject(meta.readText())
            val library = json.optString("libraryName")
            if (library.isEmpty() || !File(directory, library).exists()) return null
            val compatibility = json.optJSONObject("compatibility")
            Driver(
                directory = directory,
                name = json.optString("name", directory.name),
                description = json.optString("description", ""),
                author = json.optString("author", ""),
                version = json.optString("driverVersion", json.optString("packageVersion", "")),
                library = library,
                vendor = json.optString("vendor", ""),
                minimumApi = json.optInt("minApi", 0),
                gpuIds = parseIds(nested(json, compatibility, "gpuIds")),
                gpuFamilies = parseFamilies(nested(json, compatibility, "gpuFamilies")),
                supportsLegacy = (compatibility ?: json).optBoolean("midgard", false),
                bundled = File(directory, BUNDLED_MARKER).exists(),
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun nested(root: JSONObject, compatibility: JSONObject?, key: String): String {
        val value = compatibility?.optString(key, "") ?: ""
        return if (value.isNotEmpty()) value else root.optString(key, "")
    }

    private fun parseIds(text: String): List<Int> {
        if (text.isBlank()) return emptyList()
        return text.split(',', ' ', ';').mapNotNull {
            it.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
        }
    }

    private fun parseFamilies(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return text.split(',', ';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }

    /** What went wrong, or the driver that is now in place. */
    sealed class Outcome {
        data class Imported(val driver: Driver) : Outcome()
        data class Failed(val reason: String) : Outcome()
    }

    fun import(uri: Uri, suggestedName: String): Outcome {
        val stream = try {
            context.contentResolver.openInputStream(uri)
        } catch (_: Throwable) {
            null
        } ?: return Outcome.Failed(context.getString(R.string.driver_bad_zip))
        return stream.use { importStream(it, suggestedName) }
    }

    /**
     * Unpacks a zip the player picked, or one bundled in the APK. Everything is
     * written into a folder of its own and only moved into place once meta.json
     * has been read and the package has passed [DriverPackage.vet], so a
     * half-unpacked or wrong-package archive never becomes a driver the runtime
     * then fails to load.
     */
    fun importStream(input: InputStream, suggestedName: String): Outcome {
        val staging = File(context.cacheDir, "driver-import-${System.nanoTime()}")
        staging.mkdirs()
        try {
            unzip(input, staging)
            return install(staging, suggestedName)
        } catch (error: Throwable) {
            return Outcome.Failed(error.message ?: context.getString(R.string.driver_bad_zip))
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * A bare `.so` the player picked (P4-T03): no zip and no `meta.json`, so the
     * metadata is the file's own name and this section's family. The library
     * still goes through the same [DriverPackage.vet] as a packaged one (ARM64,
     * Android, API level, vendor family); the checks that need a `gpuIds` list
     * are skipped because a bare library states none, and nothing claims it is
     * known-good for this phone.
     */
    fun importLibrary(input: InputStream, fileName: String): Outcome {
        val staging = File(context.cacheDir, "driver-import-${System.nanoTime()}")
        staging.mkdirs()
        try {
            val library = File(staging, bareLibraryName(fileName))
            input.use { source -> library.outputStream().use { source.copyTo(it) } }
            File(staging, "meta.json").writeText(DriverPackage.bareMeta(library.name, vendor))
            return install(staging, fileName)
        } catch (error: Throwable) {
            return Outcome.Failed(error.message ?: context.getString(R.string.driver_bad_zip))
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * Either form from one picker: a zip package or a plain library. The first
     * four bytes decide — an ELF magic means a library — so the player does not
     * have to know which kind the file they were given is.
     */
    fun importAny(uri: Uri, suggestedName: String): Outcome {
        val temporary = File(context.cacheDir, "driver-pick-${System.nanoTime()}")
        val stream = try {
            context.contentResolver.openInputStream(uri)
        } catch (_: Throwable) {
            null
        } ?: return Outcome.Failed(context.getString(R.string.driver_bad_zip))
        return try {
            stream.use { source -> temporary.outputStream().use { source.copyTo(it) } }
            val head = readPrefix(temporary, 4)
            val isElf = head.size == 4 && head[0] == 0x7F.toByte() &&
                head[1] == 'E'.code.toByte() && head[2] == 'L'.code.toByte() &&
                head[3] == 'F'.code.toByte()
            if (isElf) {
                temporary.inputStream().use { importLibrary(it, suggestedName) }
            } else {
                temporary.inputStream().use { importStream(it, suggestedName) }
            }
        } catch (error: Throwable) {
            Outcome.Failed(error.message ?: context.getString(R.string.driver_bad_zip))
        } finally {
            temporary.delete()
        }
    }

    /** The library's file name inside the staging folder, always `.so`. */
    private fun bareLibraryName(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringBeforeLast('.').ifEmpty { "driver" }
        return safeName(base) + ".so"
    }

    /** The shared tail of both imports: validate the content, then move it in. */
    private fun install(staging: File, suggestedName: String): Outcome {
        run {
            // Some archives hold one folder with everything inside it.
            var content = staging
            if (!File(content, "meta.json").exists()) {
                val only = content.listFiles()?.singleOrNull { it.isDirectory }
                if (only != null && File(only, "meta.json").exists()) content = only
            }
            val metaFile = File(content, "meta.json")
            if (!metaFile.exists()) return Outcome.Failed(context.getString(R.string.driver_bad_zip))

            val meta = DriverPackage.parse(metaFile.readText())
                ?: return Outcome.Failed(context.getString(R.string.driver_bad_zip))
            val libraryFile = File(content, meta.libraryName).canonicalFile
            if (!libraryFile.path.startsWith(content.canonicalFile.path + File.separator) ||
                !libraryFile.exists()
            ) {
                return Outcome.Failed(context.getString(R.string.driver_bad_zip))
            }

            val bytes = readPrefix(libraryFile, 256 * 1024)
            val problem = DriverPackage.vet(
                meta = meta,
                libraryHeader = bytes.copyOf(minOf(bytes.size, 64)),
                librarySnippet = bytes,
                apiLevel = android.os.Build.VERSION.SDK_INT,
                section = vendor,
                gpu = prefs.gpuInfo(),
            )
            if (problem != PackageProblem.NONE) return Outcome.Failed(problemText(problem, meta))

            val name = meta.name.ifEmpty { suggestedName }
            val driverFolderName = safeName(name)
            val target = File(root, driverFolderName).canonicalFile
            val rootCanonical = root.canonicalFile
            if (!target.path.startsWith(rootCanonical.path + File.separator)) {
                return Outcome.Failed(context.getString(R.string.driver_bad_zip))
            }

            val tempTarget = File(root, ".import-${System.nanoTime()}").canonicalFile
            tempTarget.deleteRecursively()
            if (!content.renameTo(tempTarget)) {
                content.copyRecursively(tempTarget, overwrite = true)
            }
            val driver = read(tempTarget)
            if (driver == null) {
                tempTarget.deleteRecursively()
                return Outcome.Failed(context.getString(R.string.driver_bad_zip))
            }
            target.deleteRecursively()
            if (!tempTarget.renameTo(target)) {
                tempTarget.copyRecursively(target, overwrite = true)
                tempTarget.deleteRecursively()
            }
            val finalDriver = read(target) ?: return Outcome.Failed(context.getString(R.string.driver_bad_zip))
            return Outcome.Imported(finalDriver)
        }
    }

    private fun problemText(problem: PackageProblem, meta: DriverMeta): String = when (problem) {
        PackageProblem.NONE -> ""
        PackageProblem.BAD_METADATA -> context.getString(R.string.driver_bad_zip)
        PackageProblem.NOT_ANDROID -> context.getString(R.string.driver_not_android)
        PackageProblem.NOT_ARM64 -> context.getString(R.string.driver_not_arm64)
        PackageProblem.GLIBC -> context.getString(R.string.driver_glibc)
        PackageProblem.NEEDS_API -> context.getString(
            R.string.driver_needs_api, meta.minApi, android.os.Build.VERSION.SDK_INT,
        )
        PackageProblem.WRONG_VENDOR -> context.getString(R.string.driver_wrong_vendor)
        PackageProblem.UNSUPPORTED_GPU -> context.getString(R.string.driver_unsupported_gpu)
        PackageProblem.LEGACY_GPU -> context.getString(R.string.driver_legacy_gpu)
    }

    /** Marks a driver that came out of the APK, so the page can say so. */
    fun markBundled(driver: Driver) {
        try {
            File(driver.directory, BUNDLED_MARKER).writeText(driver.version)
        } catch (_: Throwable) {
        }
    }

    fun remove(driver: Driver) {
        val canonicalDir = driver.directory.canonicalFile
        val rootCanonical = root.canonicalFile
        if (canonicalDir.path.startsWith(rootCanonical.path + File.separator)) {
            canonicalDir.deleteRecursively()
        }
    }

    private fun safeName(name: String): String {
        val cleaned = name
            .map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
            .joinToString("")
        val result = cleaned.trim('_', '.').ifEmpty { "driver" }.take(48)
        return if (result == "." || result == ".." || result.isEmpty()) "driver" else result
    }

    private fun readPrefix(file: File, limit: Int): ByteArray = try {
        file.inputStream().use { stream ->
            val buffer = ByteArray(minOf(limit, file.length().toInt().coerceAtLeast(0)))
            var read = 0
            while (read < buffer.size) {
                val n = stream.read(buffer, read, buffer.size - read)
                if (n <= 0) break
                read += n
            }
            if (read == buffer.size) buffer else buffer.copyOf(read)
        }
    } catch (_: Throwable) {
        ByteArray(0)
    }

    /**
     * Zip extraction with the traversal check every unzip needs: an entry
     * named ../../something would otherwise write wherever it liked.
     */
    private fun unzip(stream: InputStream, into: File) {
        ZipInputStream(stream.buffered()).use { zip ->
            var total = 0L
            while (true) {
                val entry = zip.nextEntry ?: break
                val destination = File(into, entry.name).canonicalFile
                if (!destination.path.startsWith(into.canonicalFile.path + File.separator)) {
                    zip.closeEntry()
                    continue
                }
                if (entry.isDirectory) {
                    destination.mkdirs()
                } else {
                    destination.parentFile?.mkdirs()
                    destination.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read <= 0) break
                            total += read
                            // A driver is a few tens of megabytes; anything
                            // beyond this is not one.
                            if (total > 512L * 1024 * 1024) throw IllegalStateException("too large")
                            out.write(buffer, 0, read)
                        }
                    }
                }
                zip.closeEntry()
            }
        }
    }

    companion object {
        const val BUNDLED_MARKER = ".bundled"
    }
}

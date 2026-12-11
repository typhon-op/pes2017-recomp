package com.pes2017.recomp

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * The drivers the player has imported, from any GPU family (UD1).
 *
 * New imports go to `files/drivers/imported/<name>/`: one store, no family
 * folder, because the family is a property of the package and the phone, not of
 * where the file sits. The two older family folders (`adreno/`, `mali/`) are
 * still read, so a package a player chose before this update keeps working and
 * keeps its selection.
 *
 * Limits are the design note's: one package opens to at most 200 MB, the store
 * holds at most 512 MB. A package is unpacked into a staging folder and only
 * moved into place after its binary has been read, so a rejected or
 * half-unpacked archive never becomes a driver. The binary's facts are written
 * beside it (`facts.json`), so listing the page does not re-read a 150 MB
 * library.
 *
 * A package can be turned off without being deleted (UD9): the flag lives in
 * `meta.json`, the row says so, and a disabled package cannot be selected.
 */
class DriverStore(private val context: Context, val hint: DriverVendor? = null) {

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
        /** The family the package claims, or null when it claims none. */
        val family: DriverVendor? = null,
        val enabled: Boolean = true,
        /** Kept for a package imported before this update: it lives in a family folder. */
        val legacy: Boolean = false,
        val facts: DriverFacts = DriverFacts.none(),
        val assessment: DriverAssessment = DriverAssessment(DriverVerdict.UNKNOWN, DriverReason.UNKNOWN_GPU),
    ) {
        /** What the Drivers page shows for compatibility, from the package. */
        fun compatibilityText(): String = when {
            gpuFamilies.isNotEmpty() -> gpuFamilies.joinToString(", ") { it.uppercase() }
            gpuIds.isNotEmpty() -> gpuIds.joinToString(", ") { "0x%04X".format(it) }
            else -> ""
        }

        /** The family's activation rule, as a reason the page can show. */
        val activationReason: ActivationReason get() = DriverActivation.reason(family)

        /** Whether this family may activate an imported driver at all (P4). */
        val activationPermitted: Boolean get() = DriverActivation.permits(family)

        /** Whether the row may become the active driver. */
        val selectable: Boolean get() =
            enabled && assessment.verdict.selectable && activationPermitted
    }

    private val prefs by lazy { Prefs(context) }
    private val driversRoot: File get() = File(context.filesDir, "drivers").apply { mkdirs() }
    private val importsRoot: File get() = File(driversRoot, IMPORTED).apply { mkdirs() }

    /** The folder a new import lands in. */
    val root: File get() = importsRoot

    /**
     * Before the families were split, every driver sat directly in
     * `files/drivers/<name>/`. Those are Adreno packages by construction
     * (Turnip was the only source). They are read where they are; nothing is
     * moved and the stored selection keeps pointing at the same path, so a
     * player's choice survives the update.
     */
    init {
        if (hint == DriverVendor.ADRENO) migrateLegacyAdreno()
    }

    private fun migrateLegacyAdreno() {
        val folders = driversRoot.listFiles() ?: return
        val target = importsRoot
        val selected = prefs.driverDirectory
        for (folder in folders) {
            if (!folder.isDirectory) continue
            if (folder.name == IMPORTED) continue
            if (DriverVendor.values().any { it.folder == folder.name }) continue
            if (!File(folder, META).exists()) continue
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
                // Left where it is; the list still reads it by its legacy path.
            }
        }
    }

    /** Every package: the universal store first, then the two legacy folders. */
    fun list(): List<Driver> {
        val folders = ArrayList<File>()
        importsRoot.listFiles()?.let { folders += it }
        for (vendor in listOf(DriverVendor.ADRENO, DriverVendor.MALI)) {
            File(driversRoot, vendor.folder).listFiles()?.let { folders += it }
        }
        val seen = HashSet<String>()
        return folders.filter { it.isDirectory && !it.name.startsWith(".") }
            .filter { seen.add(it.canonicalFile.absolutePath) }
            .mapNotNull { read(it) }
            .sortedBy { it.name.lowercase() }
    }

    private fun read(directory: File): Driver? {
        val metaFile = File(directory, META)
        if (!metaFile.exists()) return null
        return try {
            val json = JSONObject(metaFile.readText())
            val library = json.optString("libraryName")
            if (library.isEmpty() || !File(directory, library).exists()) return null
            val compatibility = json.optJSONObject("compatibility")
            val meta = DriverPackage.parse(metaFile.readText())
            val libraryFile = File(directory, library)
            val facts = readFacts(directory, libraryFile)
            val assessment = meta?.let {
                DriverCompatibility.verify(
                    it, facts, prefs.gpuInfo(), android.os.Build.VERSION.SDK_INT,
                )
            } ?: DriverAssessment(DriverVerdict.REJECTED_STRUCTURE, DriverReason.STRUCTURE)
            val family = meta?.let { DriverCompatibility.declaredFamily(it) }
                ?: DriverVendor.ofStorePath(directory.absolutePath + "/")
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
                family = family,
                enabled = json.optBoolean("enabled", true),
                legacy = directory.parentFile?.name != IMPORTED,
                facts = facts,
                assessment = assessment,
            )
        } catch (_: Throwable) {
            null
        }
    }

    /** The cached binary facts, or a fresh read for a package imported earlier. */
    private fun readFacts(directory: File, library: File): DriverFacts {
        val cached = File(directory, FACTS)
        if (cached.exists()) {
            try {
                val json = JSONObject(cached.readText())
                val needed = json.optJSONArray("needed")?.let { array ->
                    (0 until array.length()).mapNotNull { array.optString(it).ifEmpty { null } }
                } ?: emptyList()
                return DriverFacts(
                    sizeBytes = json.optLong("size", library.length()),
                    isElf = json.optBoolean("elf", false),
                    is64Bit = json.optBoolean("is64", false),
                    machine = json.optInt("machine", 0),
                    type = json.optInt("type", 0),
                    loadAlignment = json.optLong("align", 0),
                    needed = needed,
                    looksLikeGlibc = json.optBoolean("glibc", false),
                    vulkanEntry = json.optString("vulkan").ifEmpty { null },
                )
            } catch (_: Throwable) {
                // fall through to a fresh read
            }
        }
        return DriverFacts.of(library)
    }

    private fun writeFacts(directory: File, facts: DriverFacts) {
        try {
            val json = JSONObject()
                .put("size", facts.sizeBytes)
                .put("elf", facts.isElf)
                .put("is64", facts.is64Bit)
                .put("machine", facts.machine)
                .put("type", facts.type)
                .put("align", facts.loadAlignment)
                .put("glibc", facts.looksLikeGlibc)
                .put("vulkan", facts.vulkanEntry ?: "")
                .put("needed", JSONArray(facts.needed))
            File(directory, FACTS).writeText(json.toString())
        } catch (_: Throwable) {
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

    fun importStream(input: InputStream, suggestedName: String): Outcome {
        val staging = File(context.cacheDir, "driver-import-${System.nanoTime()}")
        staging.mkdirs()
        try {
            unzip(input, staging)
            return install(staging, suggestedName, hint)
        } catch (error: Throwable) {
            return Outcome.Failed(error.message ?: context.getString(R.string.driver_bad_zip))
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * A bare `.so` the player picked: no zip and no `meta.json`, so the
     * metadata is the file's own name and the family it was imported into. The
     * library still goes through the same inspection and verdict as a packaged
     * one; the checks that need a `gpuIds` list are skipped because a bare
     * library states none.
     */
    fun importLibrary(input: InputStream, fileName: String, hint: DriverVendor? = this.hint): Outcome {
        val staging = File(context.cacheDir, "driver-import-${System.nanoTime()}")
        staging.mkdirs()
        try {
            val library = File(staging, bareLibraryName(fileName))
            input.use { source -> library.outputStream().use { source.copyTo(it) } }
            if (hint != null) File(staging, META).writeText(DriverPackage.bareMeta(library.name, hint))
            return install(staging, fileName, hint)
        } catch (error: Throwable) {
            return Outcome.Failed(error.message ?: context.getString(R.string.driver_bad_zip))
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * Either form from one picker: a zip package or a plain library. The first
     * four bytes decide, so the player does not have to know which kind the file
     * they were given is.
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

    /** The shared tail of both imports: inspect, verify, then move it in. */
    private fun install(staging: File, suggestedName: String, hint: DriverVendor?): Outcome {
        run {
            // Some archives hold one folder with everything inside it.
            var content = staging
            if (!File(content, META).exists()) {
                val only = content.listFiles()?.singleOrNull { it.isDirectory }
                if (only != null && File(only, META).exists()) content = only
            }
            // A bare library with no metadata at all still gets one, from its own name.
            if (!File(content, META).exists()) {
                val only = content.listFiles()?.singleOrNull { it.isFile && it.name.endsWith(".so") }
                    ?: return Outcome.Failed(context.getString(R.string.driver_bad_zip))
                val vendor = hint ?: DriverCompatibility.declaredFamily(
                    DriverMeta(
                        name = only.nameWithoutExtension, description = "", author = "",
                        version = "", libraryName = only.name, vendor = "", minApi = 0,
                        packageType = "", platform = "", arch = "", gpuIds = emptyList(),
                        gpuFamilies = emptyList(), supportsLegacy = false,
                    ),
                )
                if (vendor == null) return Outcome.Failed(context.getString(R.string.driver_bad_zip))
                File(content, META).writeText(DriverPackage.bareMeta(only.name, vendor))
            }
            val metaFile = File(content, META)
            val meta = DriverPackage.parse(metaFile.readText())
                ?: return Outcome.Failed(context.getString(R.string.driver_bad_zip))
            val libraryFile = File(content, meta.libraryName).canonicalFile
            if (!libraryFile.path.startsWith(content.canonicalFile.path + File.separator) ||
                !libraryFile.exists()
            ) {
                return Outcome.Failed(context.getString(R.string.driver_bad_zip))
            }
            if (libraryFile.length() > MAX_PACKAGE_BYTES) {
                return Outcome.Failed(context.getString(R.string.driver_package_too_large, MAX_PACKAGE_MB))
            }

            val facts = DriverFacts.of(libraryFile)
            val assessment = DriverCompatibility.verify(
                meta, facts, prefs.gpuInfo(), android.os.Build.VERSION.SDK_INT,
            )
            if (!assessment.verdict.storable) {
                return Outcome.Failed(reasonText(assessment))
            }
            if (packageBytes(content) > MAX_PACKAGE_BYTES) {
                return Outcome.Failed(context.getString(R.string.driver_package_too_large, MAX_PACKAGE_MB))
            }

            val name = meta.name.ifEmpty { suggestedName }
            val driverFolderName = safeName(name)
            val target = File(importsRoot, driverFolderName).canonicalFile
            val rootCanonical = importsRoot.canonicalFile
            if (!target.path.startsWith(rootCanonical.path + File.separator)) {
                return Outcome.Failed(context.getString(R.string.driver_bad_zip))
            }
            // The store cap counts everything except the package being replaced.
            val replaced = target.lengthBytes()
            if (storeBytes() - replaced + packageBytes(content) > MAX_STORE_BYTES) {
                return Outcome.Failed(context.getString(R.string.driver_store_full, MAX_STORE_MB))
            }

            val tempTarget = File(importsRoot, ".import-${System.nanoTime()}").canonicalFile
            tempTarget.deleteRecursively()
            if (!content.renameTo(tempTarget)) {
                content.copyRecursively(tempTarget, overwrite = true)
            }
            writeFacts(tempTarget, facts)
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
        return Outcome.Failed(context.getString(R.string.driver_bad_zip))
    }

    private fun File.lengthBytes(): Long = try {
        if (!exists()) 0L else walkTopDown().filter { it.isFile }.sumOf { it.length() }
    } catch (_: Throwable) {
        0L
    }

    private fun storeBytes(): Long = importsRoot.lengthBytes()

    private fun packageBytes(directory: File): Long = directory.walkTopDown()
        .filter { it.isFile }.sumOf { it.length() }

    /** The reason a verdict gives, as a sentence the page can show. */
    fun reasonText(assessment: DriverAssessment): String = when (assessment.reason) {
        DriverReason.NONE -> ""
        DriverReason.ARCHIVE -> context.getString(R.string.driver_bad_zip)
        DriverReason.STRUCTURE -> context.getString(R.string.driver_bad_zip)
        DriverReason.NOT_ELF -> context.getString(R.string.driver_not_arm64)
        DriverReason.NOT_ARM64 -> context.getString(R.string.driver_not_arm64)
        DriverReason.NOT_SHARED_OBJECT -> context.getString(R.string.driver_not_shared)
        DriverReason.NOT_ANDROID -> context.getString(R.string.driver_not_android)
        DriverReason.NEEDS_API -> context.getString(
            R.string.driver_needs_api,
            assessment.detail.toIntOrNull() ?: 0,
            android.os.Build.VERSION.SDK_INT,
        )
        DriverReason.NO_VULKAN_ENTRY -> context.getString(R.string.driver_no_vulkan_entry)
        DriverReason.MISSING_DEPENDENCY ->
            context.getString(R.string.driver_missing_dependency, assessment.detail)
        DriverReason.PAGES_4K -> context.getString(R.string.driver_pages_4k)
        DriverReason.WRONG_VENDOR -> context.getString(R.string.driver_wrong_vendor)
        DriverReason.UNSUPPORTED_GPU -> context.getString(R.string.driver_unsupported_gpu)
        DriverReason.LEGACY_GPU -> context.getString(R.string.driver_legacy_gpu)
        DriverReason.NEEDS_VULKAN_API ->
            context.getString(R.string.driver_needs_vulkan_api, assessment.detail)
        DriverReason.MISSING_EXTENSION ->
            context.getString(R.string.driver_missing_extension, assessment.detail)
        DriverReason.UNKNOWN_GPU -> context.getString(R.string.driver_vendor_unknown)
        DriverReason.TURNED_OFF -> context.getString(R.string.driver_turned_off)
    }

    /** Keeps or turns off a package without deleting it (UD9). */
    fun setEnabled(driver: Driver, enabled: Boolean) {
        val metaFile = File(driver.directory, META)
        try {
            val json = JSONObject(metaFile.readText())
            if (enabled) json.remove("enabled") else json.put("enabled", false)
            metaFile.writeText(json.toString())
        } catch (_: Throwable) {
        }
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
        val rootCanonical = importsRoot.canonicalFile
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
     * named ../../something would otherwise write wherever it liked. The total
     * is capped at 200 MB, so a zip bomb stops early instead of filling the disk.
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
                            if (total > MAX_PACKAGE_BYTES) {
                                throw IllegalStateException(context.getString(R.string.driver_package_too_large, MAX_PACKAGE_MB))
                            }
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
        const val IMPORTED = "imported"
        const val META = "meta.json"
        const val FACTS = "facts.json"

        /** One package, opened. The design note's cap (UD1). */
        const val MAX_PACKAGE_MB = 200
        const val MAX_PACKAGE_BYTES = MAX_PACKAGE_MB * 1024L * 1024L

        /** The whole store. */
        const val MAX_STORE_MB = 512
        const val MAX_STORE_BYTES = MAX_STORE_MB * 1024L * 1024L
    }
}

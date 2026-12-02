package com.pes2017.recomp

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches the Turnip build that suits this phone's GPU, so nobody has to find
 * and import a zip by hand. Only Adreno has one: Mali and the rest run the
 * phone's own driver.
 *
 * The package comes from a public release feed, is checked and unpacked by
 * DriverStore like any imported zip, and is never selected here: the player
 * decides whether to run it.
 */
object DriverDownloader {

    /** Which feed and which asset suit an Adreno generation (6xx, 7xx, 8xx). */
    private data class Source(val api: String, val asset: Regex, val pinned: String)

    private val GEN6_7 = Source(
        "https://api.github.com/repos/K11MCH1/AdrenoToolsDrivers/releases?per_page=30",
        Regex("^Turnip_v[0-9.]+_R[0-9]+\\.zip$"),
        "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/download/v26.0.0-rc08/Turnip_v26.0.0_R8.zip",
    )
    private val GEN8 = Source(
        "https://api.github.com/repos/StevenMXZ/freedreno_turnip-CI/releases?per_page=30",
        Regex("^Turnip_Gen8_V[0-9]+\\.zip$"),
        "https://github.com/StevenMXZ/freedreno_turnip-CI/releases/download/v27.0.0-R1/Turnip_Gen8_V38.zip",
    )

    /** One unified build for 6xx, 7xx and 8xx, from the MrPurple feed. */
    private val PURPLE = Source(
        "https://api.github.com/repos/MrPurple666/purple-turnip/releases?per_page=30",
        Regex("^turnip_mrpurple_T[0-9]+.*\\.zip$"),
        "https://github.com/MrPurple666/purple-turnip/releases/download/vturnip_mrpurple_T30-toasted.adpkg/turnip_mrpurple_T30-toasted.adpkg.zip",
    )

    enum class Choice { RECOMMENDED, PURPLE }

    /** The Adreno generation in a GL renderer string ("Adreno (TM) 830" is 8), or 0. */
    fun adrenoGeneration(renderer: String): Int {
        val model = Regex("adreno[^0-9]*(\\d{3})").find(renderer.lowercase())
            ?.groupValues?.get(1)?.toInt() ?: return 0
        return model / 100
    }

    /** Whether a driver is on offer for this phone at all. */
    fun suitable(renderer: String): Boolean = adrenoGeneration(renderer) in 6..8

    sealed class Result {
        data class Done(val driver: DriverStore.Driver) : Result()
        data class Failed(val reason: String) : Result()
    }

    /** Blocking: call from a worker thread. */
    fun download(
        context: Context, renderer: String, store: DriverStore, choice: Choice = Choice.RECOMMENDED,
    ): Result {
        val generation = adrenoGeneration(renderer)
        if (generation !in 6..8) return Result.Failed(context.getString(R.string.driver_none_for_gpu))
        val source = when {
            choice == Choice.PURPLE -> PURPLE
            generation == 8 -> GEN8
            else -> GEN6_7
        }
        val temp = File(context.cacheDir, "driver-download.zip")
        try {
            // The feed is unauthenticated and rate limited per address, so a
            // pinned link stands in when it will not answer.
            val url = try { findAsset(source) } catch (_: Throwable) { null } ?: source.pinned
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
            }
            if (connection.responseCode != 200) {
                return Result.Failed(context.getString(R.string.driver_download_failed))
            }
            connection.inputStream.use { input -> temp.outputStream().use { input.copyTo(it) } }
            return when (val outcome = store.import(Uri.fromFile(temp), "turnip")) {
                is DriverStore.Outcome.Imported -> Result.Done(outcome.driver)
                is DriverStore.Outcome.Failed -> Result.Failed(outcome.reason)
            }
        } catch (error: Throwable) {
            return Result.Failed(error.message ?: context.getString(R.string.driver_download_failed))
        } finally {
            temp.delete()
        }
    }

    // ---- Mali ----------------------------------------------------------------

    /**
     * Where a Mali package manifest would live. Deliberately empty: this build
     * ships no verified feed for PanVK, and inventing a URL would give the
     * player a button that downloads the wrong driver -- or a 404 -- instead of
     * the honest answer. A manifest is a JSON document
     * (`{"packages":[...]}`) whose entries name an https URL and the SHA-256 of
     * the file, so a package is verified before it is unpacked.
     *
     * To enable Download Driver for Mali, set this to the manifest's URL. The
     * parsing, matching and checksum below are complete and tested; only the
     * source is missing.
     */
    private const val MALI_MANIFEST = ""

    data class MaliPackage(
        val url: String,
        val sha256: String,
        val version: String,
        val minApi: Int,
        val gpuIds: List<Int>,
        val gpuFamilies: List<String>,
    )

    fun maliConfigured(): Boolean = MALI_MANIFEST.isNotEmpty()

    /** The manifest's packages, or null when it is not a manifest at all. */
    fun parseMaliManifest(json: String): List<MaliPackage>? = try {
        val root = JSONObject(json)
        val array = root.optJSONArray("packages") ?: return null
        val packages = ArrayList<MaliPackage>()
        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val url = entry.optString("url")
            val sha = entry.optString("sha256").lowercase()
            // An entry without an https URL and a complete digest is not usable;
            // skipping it is better than downloading something unchecked.
            if (!url.startsWith("https://")) continue
            if (sha.length != 64 || sha.any { it !in "0123456789abcdef" }) continue
            packages.add(
                MaliPackage(
                    url = url,
                    sha256 = sha,
                    version = entry.optString("version"),
                    minApi = entry.optInt("minApi", 0),
                    gpuIds = numbers(entry.optString("gpuIds")),
                    gpuFamilies = entry.optString("gpuFamilies").split(',', ';')
                        .map { it.trim().lowercase() }.filter { it.isNotEmpty() },
                ),
            )
        }
        packages
    } catch (_: Throwable) {
        null
    }

    private fun numbers(text: String): List<Int> {
        if (text.isBlank()) return emptyList()
        return text.split(',', ' ', ';').mapNotNull {
            it.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
        }
    }

    /**
     * The package for this GPU: a declared device id has to match, a declared
     * family has to appear in the GPU's name, and a package that declares
     * neither claims every Mali part. Unknown GPU (probe failed) still gets a
     * package only if it declares nothing, so nothing is claimed on its behalf.
     */
    fun chooseMali(
        packages: List<MaliPackage>,
        gpu: GpuInfo?,
        apiLevel: Int = android.os.Build.VERSION.SDK_INT,
    ): MaliPackage? {
        for (entry in packages) {
            if (entry.minApi > 0 && apiLevel < entry.minApi) continue
            if (entry.gpuIds.isNotEmpty()) {
                if (gpu == null || gpu.deviceId !in entry.gpuIds) continue
            } else if (entry.gpuFamilies.isNotEmpty()) {
                if (gpu == null) continue
                val name = gpu.name.lowercase()
                if (entry.gpuFamilies.none { name.contains(it) }) continue
            }
            return entry
        }
        return null
    }

    /**
     * Downloads, verifies and stores a Mali package. It is stored only; choosing
     * it is the player's call, exactly as with an imported zip.
     */
    fun downloadMali(context: Context, gpu: GpuInfo?, store: DriverStore): Result {
        if (!maliConfigured()) return Result.Failed(context.getString(R.string.driver_mali_no_manifest))
        val temp = File(context.cacheDir, "mali-driver-download.zip")
        try {
            val connection = (URL(MALI_MANIFEST).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
            }
            if (connection.responseCode != 200)
                return Result.Failed(context.getString(R.string.driver_download_failed))
            val manifest = connection.inputStream.bufferedReader().use { it.readText() }
            val packages = parseMaliManifest(manifest)
                ?: return Result.Failed(context.getString(R.string.driver_download_failed))
            val chosen = chooseMali(packages, gpu)
                ?: return Result.Failed(context.getString(R.string.driver_none_for_gpu))

            val packageConnection = (URL(chosen.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 60000
                instanceFollowRedirects = true
            }
            if (packageConnection.responseCode != 200)
                return Result.Failed(context.getString(R.string.driver_download_failed))
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            packageConnection.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != chosen.sha256)
                return Result.Failed(context.getString(R.string.driver_download_failed))
            return when (val outcome = store.import(Uri.fromFile(temp), "panvk")) {
                is DriverStore.Outcome.Imported -> Result.Done(outcome.driver)
                is DriverStore.Outcome.Failed -> Result.Failed(outcome.reason)
            }
        } catch (error: Throwable) {
            return Result.Failed(error.message ?: context.getString(R.string.driver_download_failed))
        } finally {
            temp.delete()
        }
    }

    /** The newest release carrying a plain build for this generation. */
    private fun findAsset(source: Source): String? {
        val connection = (URL(source.api).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 15000
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        if (connection.responseCode != 200) return null
        val releases = JSONArray(connection.inputStream.bufferedReader().readText())
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            if (release.optBoolean("draft")) continue
            val assets = release.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                if (source.asset.matches(asset.optString("name"))) {
                    return asset.optString("browser_download_url")
                }
            }
        }
        return null
    }
}

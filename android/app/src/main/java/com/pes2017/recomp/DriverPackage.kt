package com.pes2017.recomp

import org.json.JSONObject

/**
 * Reading and checking a driver package before it becomes a driver.
 *
 * A package is a zip with a meta.json naming the library inside it. Turnip
 * packages already look like this; the Mali side adds fields a PanVK package
 * can carry -- the GPU ids and families it was built for, whether it supports
 * Midgard, and what platform it targets.
 *
 * Every rule here is a pure function of the metadata and a few header bytes, so
 * a bad package is refused by the same code in a test as on a phone. The point
 * of the extra checks is that a package can load and then enumerate the wrong
 * GPU (or none): metadata is checked against the GPU the probe actually found,
 * and the library is checked to be Android arm64 rather than a desktop/glibc
 * build that would only fail later with an unhelpful linker error.
 */
data class DriverMeta(
    val name: String,
    val description: String,
    val author: String,
    val version: String,
    val libraryName: String,
    val vendor: String,
    val minApi: Int,
    val packageType: String,
    val platform: String,
    val arch: String,
    val gpuIds: List<Int>,
    val gpuFamilies: List<String>,
    val supportsLegacy: Boolean,
    // UD2 additions. A package may now say which vendor id it is for, which
    // Vulkan level it needs, and which device extensions it calls.
    val vendorId: Int? = null,
    val requiredVulkanApi: String = "",
    val requiredExtensions: List<String> = emptyList(),
)

/** What is wrong with a package, or [NONE]. */
enum class PackageProblem {
    NONE,
    BAD_METADATA,
    NOT_ANDROID,
    NOT_ARM64,
    GLIBC,
    NEEDS_API,
    WRONG_VENDOR,
    UNSUPPORTED_GPU,
    LEGACY_GPU,
}

object DriverPackage {

    private val ARM64_MACHINE = 0xB7
    private val ANDROID_PACKAGE_TYPES = setOf("adb", "adpkg", "android", "apk", "driver", "vulkan")
    private val ELF_MAGIC = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())

    /** meta.json, or null when it is not usable at all. */
    fun parse(json: String): DriverMeta? = try {
        val root = JSONObject(json)
        val library = root.optString("libraryName")
        if (library.isEmpty()) null
        else {
            val compatibility = root.optJSONObject("compatibility")
            DriverMeta(
                name = root.optString("name"),
                description = root.optString("description"),
                author = root.optString("author"),
                version = root.optString("driverVersion", root.optString("packageVersion", "")),
                libraryName = library,
                vendor = root.optString("vendor"),
                minApi = root.optInt("minApi", 0),
                packageType = root.optString("packageType", root.optString("type", "")),
                platform = root.optString("platform", root.optString("libc", "")),
                arch = root.optString("arch", root.optString("abi", "")),
                gpuIds = ids(text(root, compatibility, "gpuIds")),
                gpuFamilies = families(text(root, compatibility, "gpuFamilies")),
                supportsLegacy = (compatibility ?: root).optBoolean("midgard", false),
                vendorId = vendorId(root, compatibility),
                requiredVulkanApi = text(root, compatibility, "requiredVulkanApi"),
                requiredExtensions = families(text(root, compatibility, "requiredExtensions")),
            )
        }
    } catch (_: Throwable) {
        null
    }

    /** A field from the compatibility block when it is there, else the top level. */
    private fun text(root: JSONObject, compatibility: JSONObject?, key: String): String {
        val nested = compatibility?.optString(key, "") ?: ""
        return if (nested.isNotEmpty()) nested else root.optString(key, "")
    }

    private fun ids(text: String): List<Int> {
        if (text.isBlank()) return emptyList()
        return text.split(',', ' ', ';').mapNotNull { it.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16) }
    }

    /** A numeric vendor id from either block; "0x5143" and 20803 are both accepted. */
    private fun vendorId(root: JSONObject, compatibility: JSONObject?): Int? {
        for (block in listOf(compatibility, root)) {
            if (block == null || !block.has("vendorId")) continue
            val raw = block.opt("vendorId")
            val value = when (raw) {
                is Number -> raw.toInt()
                is String -> raw.trim().removePrefix("0x").removePrefix("0X")
                    .toIntOrNull(16)?.takeIf { raw.startsWith("0x") || raw.startsWith("0X") }
                    ?: raw.trim().toIntOrNull()
                else -> null
            }
            if (value != null && value != 0) return value
        }
        return null
    }

    private fun families(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return text.split(',', ';').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }

    /**
     * A minimal `meta.json` for a bare library the player picked (P4-T03).
     *
     * A plain `.so` carries no package metadata, so the name is the file's own
     * stem and the family is the section it was imported into; nothing is
     * claimed about GPU ids or families the file does not state. JSON is built
     * by hand, with the only two characters that matter escaped, so the text
     * round-trips through [parse].
     */
    fun bareMeta(fileName: String, vendor: DriverVendor): String {
        val library = if (fileName.endsWith(".so")) fileName else "$fileName.so"
        val name = library.removeSuffix(".so").ifEmpty { "driver" }
        return """{"name":"${escapeJson(name)}","libraryName":"${escapeJson(library)}","vendor":"${vendor.key}"}"""
    }

    private fun escapeJson(text: String): String = text
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")
        .replace("\r", " ")

    /** The first bytes of an ELF: 64-bit, AArch64. */
    fun looksLikeArm64(header: ByteArray): Boolean {
        if (header.size < 20) return false
        for (i in ELF_MAGIC.indices) if (header[i] != ELF_MAGIC[i]) return false
        if (header[4].toInt() != 2) return false
        val machine = (header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)
        return machine == ARM64_MACHINE
    }

    /**
     * Whether the library's own bytes say Android. A glibc/desktop build links
     * against `GLIBC_*` symbols an Android app's linker namespace cannot see;
     * accepting one here would replace a working driver with a library that only
     * fails at dlopen time, after the player chose it.
     */
    fun looksLikeAndroidBinary(snippet: ByteArray): Boolean {
        val text = String(snippet, Charsets.ISO_8859_1)
        if (text.contains("GLIBC_") || text.contains("GLIBCXX_")) return false
        return true
    }

    /**
     * The whole check, in order: metadata shape, ARM64 Android binary, API,
     * vendor family, then the GPU.
     *
     * `gpu` is the pre-selection probe. When it is null the GPU-specific checks
     * are skipped rather than guessed: the package is still checked for its
     * vendor and architecture, and the import can proceed -- the driver screen
     * says the vendor could not be read, and nothing claims the package is
     * known-good for this phone.
     */
    fun vet(
        meta: DriverMeta?,
        libraryHeader: ByteArray,
        librarySnippet: ByteArray,
        apiLevel: Int,
        section: DriverVendor,
        gpu: GpuInfo?,
    ): PackageProblem {
        if (meta == null || meta.libraryName.isEmpty() || !meta.libraryName.endsWith(".so"))
            return PackageProblem.BAD_METADATA

        val declared = "${meta.platform} ${meta.packageType} ${meta.arch} ${meta.libraryName}".lowercase()
        if (declared.contains("glibc") || declared.contains("linux-gnu")) return PackageProblem.GLIBC
        if (declared.contains("emulator") || declared.contains("host") ||
            declared.contains("x86_64") || declared.contains("x86") || declared.contains("i686"))
            return PackageProblem.NOT_ANDROID
        // A declared package type has to be one this app can install. An empty
        // field is the older packages' shape and is accepted; "deb", "rpm",
        // "flatpak" and the like are not Android drivers.
        val type = meta.packageType.trim().lowercase()
        if (type.isNotEmpty() && type !in ANDROID_PACKAGE_TYPES) return PackageProblem.NOT_ANDROID
        if (!looksLikeArm64(libraryHeader)) return PackageProblem.NOT_ARM64
        if (!looksLikeAndroidBinary(librarySnippet)) return PackageProblem.GLIBC

        if (meta.minApi > 0 && apiLevel < meta.minApi) return PackageProblem.NEEDS_API

        // A package can say which family it is for, and its text can give it
        // away even when the field is absent (Turnip/PanVK names are explicit).
        val family = "${meta.vendor} ${meta.name} ${meta.description} ${meta.libraryName}".lowercase()
        val isAdreno = family.contains("turnip") || family.contains("freedreno") ||
            family.contains("adreno") || family.contains("qualcomm")
        val isMali = family.contains("panvk") || family.contains("panfrost") ||
            family.contains("panthor") || family.contains("mali") || family.contains("arm gpu")
        if (section == DriverVendor.MALI && isAdreno && !isMali) return PackageProblem.WRONG_VENDOR
        if (section == DriverVendor.ADRENO && isMali && !isAdreno) return PackageProblem.WRONG_VENDOR
        if (gpu != null) {
            if (gpu.vendor != section) return PackageProblem.WRONG_VENDOR
            if (meta.gpuIds.isNotEmpty() && gpu.deviceId !in meta.gpuIds)
                return PackageProblem.UNSUPPORTED_GPU
            if (meta.gpuFamilies.isNotEmpty()) {
                val name = gpu.name.lowercase()
                if (meta.gpuFamilies.none { name.contains(it) }) return PackageProblem.UNSUPPORTED_GPU
            }
            // Midgard is refused unless the package says it carries it: the id
            // list above is the real test when there is one, and this is the
            // floor under a package that declares nothing.
            if (gpu.isMidgard && !meta.supportsLegacy && meta.gpuIds.isEmpty())
                return PackageProblem.LEGACY_GPU
        }
        return PackageProblem.NONE
    }
}

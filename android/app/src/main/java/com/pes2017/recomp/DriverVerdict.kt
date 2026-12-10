package com.pes2017.recomp

/**
 * Whether an imported package can run on this phone (UD3).
 *
 * One place, one order, every family. The reasons a package is refused are
 * split in two on purpose:
 *
 *  - `REJECTED_*` means the file is not an Android driver at all. It is not
 *    stored, because keeping it would only invite a second attempt.
 *  - `UNSUPPORTED` means it is a real Android driver, but not for this phone
 *    (wrong family, wrong GPU, a Vulkan feature this device lacks). It is
 *    stored and listed so the player can read why, and cannot be selected.
 *
 * `UNKNOWN` is the honest answer when the GPU probe did not run: the file
 * passes every check that does not need the phone, and the row says so.
 *
 * The rules are the competitor's own portfolio (AArch64, shared object,
 * Android-not-glibc, a Vulkan entry point) plus ours (`DT_NEEDED`, 16 KB page
 * alignment, declared device ids and families, required Vulkan API and
 * extensions). Nothing here loads a driver, so no verdict is a promise that it
 * will come up: that stays a run record.
 */
enum class DriverVerdict {
    VERIFIED,
    UNKNOWN,
    UNSUPPORTED,
    REJECTED_ARCHIVE,
    REJECTED_STRUCTURE,
    REJECTED_NOT_ARM64,
    REJECTED_NOT_ANDROID,
    REJECTED_NEEDS_API;

    /** May become the active driver. */
    val selectable: Boolean get() = this == VERIFIED || this == UNKNOWN

    /** Worth keeping in the store and listing. */
    val storable: Boolean get() = when (this) {
        REJECTED_ARCHIVE, REJECTED_STRUCTURE, REJECTED_NOT_ARM64,
        REJECTED_NOT_ANDROID, REJECTED_NEEDS_API -> false
        else -> true
    }
}

/** Why a package got its verdict. The page turns this into a sentence. */
enum class DriverReason {
    NONE,
    ARCHIVE,
    STRUCTURE,
    NOT_ELF,
    NOT_ARM64,
    NOT_SHARED_OBJECT,
    NOT_ANDROID,
    NEEDS_API,
    NO_VULKAN_ENTRY,
    MISSING_DEPENDENCY,
    PAGES_4K,
    WRONG_VENDOR,
    UNSUPPORTED_GPU,
    LEGACY_GPU,
    NEEDS_VULKAN_API,
    MISSING_EXTENSION,
    UNKNOWN_GPU,
    TURNED_OFF,
}

data class DriverAssessment(
    val verdict: DriverVerdict,
    val reason: DriverReason = DriverReason.NONE,
    /** A name to show: the library, the vendor, a version, a device id. */
    val detail: String = "",
    val warnings: List<DriverReason> = emptyList(),
)

object DriverCompatibility {

    /** Which family a package claims, from its metadata and its own name. */
    fun declaredFamily(meta: DriverMeta): DriverVendor? {
        meta.vendorId?.let { id -> DriverVendor.fromVendorId(id)?.let { return it } }
        val text = "${meta.vendor} ${meta.name} ${meta.description} ${meta.libraryName}".lowercase()
        if (DriverVendor.isXclipse(text)) return DriverVendor.XCLIPSE
        return when {
            text.contains("turnip") || text.contains("freedreno") ||
                text.contains("adreno") || text.contains("qualcomm") -> DriverVendor.ADRENO
            text.contains("panvk") || text.contains("panfrost") || text.contains("panthor") ||
                text.contains("mali") || text.contains("arm gpu") -> DriverVendor.MALI
            text.contains("powervr") || text.contains("imagination") -> DriverVendor.POWERVR
            else -> null
        }
    }

    /** `VK_MAKE_VERSION(1, 1, 128)` as "1.1.128"; 0 as "". */
    fun vulkanVersion(encoded: Int): String {
        if (encoded <= 0) return ""
        val major = (encoded ushr 22) and 0x7F
        val minor = (encoded ushr 12) and 0x3FF
        val patch = encoded and 0xFFF
        return "$major.$minor.$patch"
    }

    /** "1.1" or "1.1.128" as the encoded number Vulkan uses, or 0. */
    fun decodeVulkan(version: String): Int {
        val parts = version.trim().split('.').mapNotNull { it.toIntOrNull() }
        if (parts.isEmpty()) return 0
        val major = parts.getOrElse(0) { 0 }
        val minor = parts.getOrElse(1) { 0 }
        val patch = parts.getOrElse(2) { 0 }
        return (major shl 22) or (minor shl 12) or patch
    }

    /**
     * The whole verdict, in the order the design note gives: cheap structural
     * refusals first, GPU-dependent answers last.
     */
    fun verify(
        meta: DriverMeta?,
        facts: DriverFacts,
        gpu: GpuInfo?,
        sdk: Int,
    ): DriverAssessment {
        if (meta == null || meta.libraryName.isEmpty() || !meta.libraryName.endsWith(".so")) {
            return DriverAssessment(DriverVerdict.REJECTED_STRUCTURE, DriverReason.STRUCTURE)
        }
        if (!facts.isElf) {
            return DriverAssessment(DriverVerdict.REJECTED_NOT_ARM64, DriverReason.NOT_ELF, meta.libraryName)
        }
        if (!facts.isAArch64) {
            return DriverAssessment(DriverVerdict.REJECTED_NOT_ARM64, DriverReason.NOT_ARM64, meta.libraryName)
        }
        if (!facts.isSharedObject) {
            return DriverAssessment(DriverVerdict.REJECTED_STRUCTURE, DriverReason.NOT_SHARED_OBJECT, meta.libraryName)
        }
        if (facts.looksLikeGlibc) {
            return DriverAssessment(DriverVerdict.REJECTED_NOT_ANDROID, DriverReason.NOT_ANDROID, meta.libraryName)
        }

        val declared = "${meta.platform} ${meta.packageType} ${meta.arch} ${meta.libraryName}".lowercase()
        if (declared.contains("glibc") || declared.contains("linux-gnu")) {
            return DriverAssessment(DriverVerdict.REJECTED_NOT_ANDROID, DriverReason.NOT_ANDROID, meta.platform)
        }
        if (declared.contains("emulator") || declared.contains("host") ||
            declared.contains("x86_64") || declared.contains("x86") || declared.contains("i686")
        ) {
            return DriverAssessment(DriverVerdict.REJECTED_NOT_ANDROID, DriverReason.NOT_ANDROID, meta.platform)
        }
        if (meta.packageType.isNotEmpty() && !meta.packageType.lowercase().let {
                it in setOf("adb", "adpkg", "android", "apk", "driver", "vulkan")
            }
        ) {
            return DriverAssessment(DriverVerdict.REJECTED_NOT_ANDROID, DriverReason.NOT_ANDROID, meta.packageType)
        }
        if (meta.minApi > 0 && sdk < meta.minApi) {
            return DriverAssessment(DriverVerdict.REJECTED_NEEDS_API, DriverReason.NEEDS_API, meta.minApi.toString())
        }

        val warnings = ArrayList<DriverReason>()
        if (!facts.alignedFor16k) warnings += DriverReason.PAGES_4K

        // A stored but unusable driver: it is Android, but it will not load.
        if (facts.vulkanEntry == null) {
            return DriverAssessment(
                DriverVerdict.UNSUPPORTED, DriverReason.NO_VULKAN_ENTRY, meta.libraryName, warnings,
            )
        }
        val missing = facts.needed.firstOrNull { it !in DriverFacts.PLATFORM_LIBRARIES }
        if (missing != null) {
            return DriverAssessment(
                DriverVerdict.UNSUPPORTED, DriverReason.MISSING_DEPENDENCY, missing, warnings,
            )
        }

        // Everything below needs the phone's own answer.
        if (gpu == null) {
            return DriverAssessment(DriverVerdict.UNKNOWN, DriverReason.UNKNOWN_GPU, "", warnings)
        }
        val family = declaredFamily(meta)
        val deviceFamily = gpu.vendor
        if (family != null && deviceFamily != null && family != deviceFamily) {
            return DriverAssessment(
                DriverVerdict.UNSUPPORTED, DriverReason.WRONG_VENDOR,
                "${family.key} / ${deviceFamily.key}", warnings,
            )
        }
        if (meta.gpuIds.isNotEmpty() && gpu.deviceId !in meta.gpuIds) {
            return DriverAssessment(
                DriverVerdict.UNSUPPORTED, DriverReason.UNSUPPORTED_GPU,
                "0x%04X".format(gpu.deviceId), warnings,
            )
        }
        if (meta.gpuFamilies.isNotEmpty()) {
            val name = gpu.name.lowercase()
            if (meta.gpuFamilies.none { name.contains(it) }) {
                return DriverAssessment(
                    DriverVerdict.UNSUPPORTED, DriverReason.UNSUPPORTED_GPU, gpu.name, warnings,
                )
            }
        }
        if (gpu.isMidgard && !meta.supportsLegacy && meta.gpuIds.isEmpty()) {
            return DriverAssessment(
                DriverVerdict.UNSUPPORTED, DriverReason.LEGACY_GPU, gpu.name, warnings,
            )
        }
        val required = decodeVulkan(meta.requiredVulkanApi)
        if (required > 0 && gpu.apiVersion > 0 && required > gpu.apiVersion) {
            return DriverAssessment(
                DriverVerdict.UNSUPPORTED, DriverReason.NEEDS_VULKAN_API,
                "${meta.requiredVulkanApi} > ${vulkanVersion(gpu.apiVersion)}", warnings,
            )
        }
        if (meta.requiredExtensions.isNotEmpty() && gpu.extensions.isNotEmpty()) {
            val absent = meta.requiredExtensions.firstOrNull { it !in gpu.extensions }
            if (absent != null) {
                return DriverAssessment(
                    DriverVerdict.UNSUPPORTED, DriverReason.MISSING_EXTENSION, absent, warnings,
                )
            }
        }
        return DriverAssessment(DriverVerdict.VERIFIED, DriverReason.NONE, "", warnings)
    }
}

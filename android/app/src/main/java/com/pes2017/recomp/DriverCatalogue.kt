package com.pes2017.recomp

/**
 * How well a catalogue entry is known (P4-T03, T-DRV7).
 *
 * [PROJECT_REPORTED] means the project itself states the target and the tests;
 * this build has not repeated them. [VERIFIED_BY_US] is reserved for a result
 * this project has seen on a device. Nothing here is a device test.
 */
enum class CatalogueVerification {
    NOT_TESTED,
    PROJECT_REPORTED,
    VERIFIED_BY_US,
}

/**
 * One known driver project, shown on the Graphics Drivers page.
 *
 * The catalogue is data, not a download list: entries can change without the
 * page changing, and nothing is fetched, imported or activated automatically.
 * For Adreno, importing and the validated activation flow stay available. For
 * Mali, importing is allowed and activation is not. For PowerVR and Xclipse the
 * entry is informational only.
 */
data class CatalogueEntry(
    val id: String,
    val family: DriverVendor,
    val project: String,
    val source: String,
    val version: String,
    val gpuModels: String,
    val androidRequirement: String,
    val vulkanRequirement: String,
    val abi: String,
    val testedDevices: String,
    val verification: CatalogueVerification,
    val importPermitted: Boolean,
    val activationPermitted: Boolean,
    val note: String,
)

/**
 * The curated sources (T-DRV7). The evidence for each line is recorded in
 * docs/PLAN_2026-12-11_BASELINE_GRAPHICS_WHEELS.md section 10 and in
 * docs/IMPLEMENTATION_PROGRESS.md section 0l; nothing is added here from memory
 * without that record.
 */
object DriverCatalogue {

    val entries: List<CatalogueEntry> = listOf(
        CatalogueEntry(
            id = "adreno-k11mch1",
            family = DriverVendor.ADRENO,
            project = "K11MCH1/AdrenoToolsDrivers",
            source = "https://github.com/K11MCH1/AdrenoToolsDrivers",
            version = "",
            gpuModels = "Adreno 6xx, 7xx and 8xx (the build's own metadata decides)",
            androidRequirement = "Android 8.0 or later",
            vulkanRequirement = "Vulkan 1.1 or later, as the package declares",
            abi = "arm64-v8a",
            testedDevices = "Project's own driver feed; not tested by this project",
            verification = CatalogueVerification.PROJECT_REPORTED,
            importPermitted = true,
            activationPermitted = true,
            note = "The existing Turnip/adrenotools flow: import, validate, select, " +
                "verify after load, fall back to the system driver.",
        ),
        CatalogueEntry(
            id = "mali-faux123-rg556",
            family = DriverVendor.MALI,
            project = "faux123/panvk-faux123-driver-rg556",
            source = "https://github.com/faux123/panvk-faux123-driver-rg556",
            version = "",
            gpuModels = "Retroid Pocket RG556 (Mali-G57 class)",
            androidRequirement = "As the package's metadata declares",
            vulkanRequirement = "PanVK's own Vulkan level; not verified here",
            abi = "arm64-v8a",
            testedDevices = "RG556, by the project; not tested by this project",
            verification = CatalogueVerification.PROJECT_REPORTED,
            importPermitted = true,
            activationPermitted = false,
            note = "Import and static checks only. No Mali profile is verified, so the " +
                "system Vulkan driver stays active.",
        ),
        CatalogueEntry(
            id = "mali-jimvulkan-panvk",
            family = DriverVendor.MALI,
            project = "JimVulkan/mali-panvk",
            source = "https://github.com/JimVulkan/mali-panvk",
            version = "r10",
            gpuModels = "Mali Valhall (G57/G68/G78 class); G610 is the only conformant one",
            androidRequirement = "As the package's metadata declares",
            vulkanRequirement = "Valhall builds report Vulkan 1.1",
            abi = "arm64-v8a",
            testedDevices = "The project's own list; not tested by this project",
            verification = CatalogueVerification.PROJECT_REPORTED,
            importPermitted = true,
            activationPermitted = false,
            note = "Import and static checks only. Midgard is refused; activation stays off " +
                "until a device profile is verified.",
        ),
        CatalogueEntry(
            id = "powervr-img-pvr",
            family = DriverVendor.POWERVR,
            project = "JimVulkan/img-pvr",
            source = "https://github.com/JimVulkan/img-pvr",
            version = "1.0.0",
            gpuModels = "PowerVR Rogue GE8320 only, DDK 1.11",
            androidRequirement = "A device with /dev/dri/renderD128 and DDK 1.11",
            vulkanRequirement = "Vulkan 1.3; no geometry or tessellation",
            abi = "arm64-v8a, armv7",
            testedDevices = "GE8320 with DDK 1.11, by the project",
            verification = CatalogueVerification.PROJECT_REPORTED,
            importPermitted = false,
            activationPermitted = false,
            note = "Informational only. Non-conformant and slow on the reported device; " +
                "this build does not download, import or activate it.",
        ),
        CatalogueEntry(
            id = "xclipse-jimvulkan-radv",
            family = DriverVendor.XCLIPSE,
            project = "JimVulkan/radv-xclipse",
            source = "https://github.com/JimVulkan/radv-xclipse",
            version = "1.9.0",
            gpuModels = "Samsung Xclipse 920/940 (RDNA)",
            androidRequirement = "Android 14 or later",
            vulkanRequirement = "Vulkan 1.3",
            abi = "arm64-v8a",
            testedDevices = "Xclipse devices, by the project; a GPU hang can reboot the phone",
            verification = CatalogueVerification.PROJECT_REPORTED,
            importPermitted = false,
            activationPermitted = false,
            note = "Informational only. No safe, device-specific loading method is " +
                "established, so no activation option is shown.",
        ),
    )

    fun forFamily(family: DriverVendor?): List<CatalogueEntry> =
        if (family == null) entries else entries.filter { it.family == family }

    fun byId(id: String): CatalogueEntry? = entries.firstOrNull { it.id == id }

    /** The entry a stored package most likely came from, from its name text. */
    fun matching(name: String): CatalogueEntry? {
        val text = name.lowercase()
        return entries.firstOrNull { entry ->
            val project = entry.project.substringAfter('/').lowercase()
            text.contains(project) ||
                (entry.family == DriverVendor.MALI && text.contains("panvk")) ||
                (entry.family == DriverVendor.ADRENO && (text.contains("turnip") || text.contains("adreno")))
        }
    }

    fun verificationText(entry: CatalogueEntry): String = when (entry.verification) {
        CatalogueVerification.NOT_TESTED -> "not tested"
        CatalogueVerification.PROJECT_REPORTED -> "reported by the project; not tested by us"
        CatalogueVerification.VERIFIED_BY_US -> "verified by us on a device"
    }
}

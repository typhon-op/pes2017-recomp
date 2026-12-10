package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one verdict every family goes through (UD3).
 *
 * One case per verdict, and a family sweep: Adreno, Mali, PowerVR, Xclipse and
 * an unknown package all get the same rules, so no family is refused by its
 * name alone and no family is promised a load it cannot get.
 */
class DriverVerdictTest {

    private fun meta(
        name: String = "PanVK 24.1",
        library: String = "libvulkan_panfrost.so",
        vendor: String = "mesa",
        vendorId: Int? = null,
        minApi: Int = 0,
        packageType: String = "adpkg",
        platform: String = "android",
        arch: String = "arm64",
        gpuIds: List<Int> = emptyList(),
        gpuFamilies: List<String> = emptyList(),
        supportsLegacy: Boolean = false,
        requiredVulkanApi: String = "",
        requiredExtensions: List<String> = emptyList(),
    ) = DriverMeta(
        name = name, description = "a driver", author = "mesa", version = "24.1",
        libraryName = library, vendor = vendor, minApi = minApi, packageType = packageType,
        platform = platform, arch = arch, gpuIds = gpuIds, gpuFamilies = gpuFamilies,
        supportsLegacy = supportsLegacy, vendorId = vendorId,
        requiredVulkanApi = requiredVulkanApi, requiredExtensions = requiredExtensions,
    )

    private fun facts(
        arm64: Boolean = true,
        shared: Boolean = true,
        elf: Boolean = true,
        glibc: Boolean = false,
        align: Long = 0x4000,
        needed: List<String> = listOf("libc.so"),
        entry: String? = "vk_icdGetInstanceProcAddr",
    ) = DriverFacts(
        sizeBytes = 1024, isElf = elf, is64Bit = true,
        machine = if (arm64) DriverFacts.MACHINE_AARCH64 else 0x3E,
        type = if (shared) DriverFacts.TYPE_SHARED else 2,
        loadAlignment = align, needed = needed, looksLikeGlibc = glibc, vulkanEntry = entry,
    )

    private val mali = GpuInfo(0x13B5, 0x0700, 2, 0, (1 shl 22) or (1 shl 12), "Mali-G715")
    private val adreno = GpuInfo(0x5143, 0x0605, 1, 0, (1 shl 22) or (1 shl 12), "Adreno (TM) 650")

    @Test
    fun aGoodPackageForThisGpuIsVerified() {
        val seen = DriverCompatibility.verify(meta(), facts(), mali, 34)
        assertEquals(DriverVerdict.VERIFIED, seen.verdict)
        assertEquals(DriverReason.NONE, seen.reason)
        assertTrue(seen.verdict.selectable)
        assertTrue(seen.verdict.storable)
    }

    @Test
    fun structuralRefusalsAreNotStored() {
        assertEquals(DriverVerdict.REJECTED_STRUCTURE, DriverCompatibility.verify(null, facts(), mali, 34).verdict)
        assertEquals(
            DriverVerdict.REJECTED_STRUCTURE,
            DriverCompatibility.verify(meta(library = "driver.dll"), facts(), mali, 34).verdict,
        )
        assertEquals(
            DriverVerdict.REJECTED_NOT_ARM64,
            DriverCompatibility.verify(meta(), facts(elf = false), mali, 34).verdict,
        )
        assertEquals(
            DriverVerdict.REJECTED_NOT_ARM64,
            DriverCompatibility.verify(meta(), facts(arm64 = false), mali, 34).verdict,
        )
        assertEquals(
            DriverVerdict.REJECTED_STRUCTURE,
            DriverCompatibility.verify(meta(), facts(shared = false), mali, 34).verdict,
        )
        assertEquals(
            DriverVerdict.REJECTED_NOT_ANDROID,
            DriverCompatibility.verify(meta(), facts(glibc = true), mali, 34).verdict,
        )
        assertEquals(
            DriverVerdict.REJECTED_NOT_ANDROID,
            DriverCompatibility.verify(meta(platform = "emulator"), facts(), mali, 34).verdict,
        )
        assertEquals(
            DriverVerdict.REJECTED_NEEDS_API,
            DriverCompatibility.verify(meta(minApi = 34), facts(), mali, 30).verdict,
        )
        for (verdict in listOf(
            DriverVerdict.REJECTED_STRUCTURE, DriverVerdict.REJECTED_NOT_ARM64,
            DriverVerdict.REJECTED_NOT_ANDROID, DriverVerdict.REJECTED_NEEDS_API,
        )) {
            assertFalse(verdict.storable)
            assertFalse(verdict.selectable)
        }
    }

    @Test
    fun aRealAndroidDriverThatCannotRunIsStoredAndExplained() {
        assertEquals(
            DriverReason.NO_VULKAN_ENTRY,
            DriverCompatibility.verify(meta(), facts(entry = null), mali, 34).reason,
        )
        assertEquals(
            DriverReason.MISSING_DEPENDENCY,
            DriverCompatibility.verify(meta(), facts(needed = listOf("libc.so", "libfoo.so")), mali, 34).reason,
        )
        val unsupported = DriverCompatibility.verify(meta(), facts(entry = null), mali, 34)
        assertEquals(DriverVerdict.UNSUPPORTED, unsupported.verdict)
        assertTrue(unsupported.verdict.storable)
        assertFalse(unsupported.verdict.selectable)
    }

    @Test
    fun theFiveFamiliesAreJudgedByTheSameRules() {
        // Adreno, Mali, PowerVR and Xclipse packages all pass when they fit, and
        // all take the same wrong-vendor answer when they do not.
        for ((gpu, vendorName, id) in listOf(
            Triple(adreno, "turnip", 0x5143),
            Triple(mali, "panvk", 0x13B5),
            Triple(GpuInfo(0x1010, 0x1, 2, 0, 0, "PowerVR Rogue"), "powervr", 0x1010),
            Triple(GpuInfo(0x1002, 0x1, 2, 0, 0, "Xclipse 920"), "xclipse", 0x1002),
        )) {
            val good = DriverCompatibility.verify(
                meta(name = vendorName, library = "libvulkan_$vendorName.so", vendor = vendorName),
                facts(), gpu, 34,
            )
            assertEquals("$vendorName should verify on $gpu", DriverVerdict.VERIFIED, good.verdict)
            val wrong = DriverCompatibility.verify(
                meta(name = vendorName, library = "libvulkan_$vendorName.so", vendor = vendorName),
                facts(), if (gpu === adreno) mali else adreno, 34,
            )
            assertEquals("$vendorName on the wrong GPU", DriverVerdict.UNSUPPORTED, wrong.verdict)
            assertEquals(DriverReason.WRONG_VENDOR, wrong.reason)
            assertEquals(id, DriverVendor.fromVendorId(id)?.vendorId ?: id)
        }
    }

    @Test
    fun anUnknownPackageStillGetsAVerdict() {
        // No family word and no vendor id: the name decides nothing, so the
        // checks that do not need the phone apply and the row is UNKNOWN only
        // when the GPU itself could not be read.
        val nameless = meta(name = "libvulkan_icd.so", library = "libvulkan_icd.so", vendor = "")
        assertNull(DriverCompatibility.declaredFamily(nameless))
        assertEquals(DriverVerdict.UNKNOWN, DriverCompatibility.verify(nameless, facts(), null, 34).verdict)
        assertEquals(DriverVerdict.VERIFIED, DriverCompatibility.verify(nameless, facts(), mali, 34).verdict)
    }

    @Test
    fun declaredGpuIdsFamiliesLegacyApiAndExtensionsAreChecked() {
        assertEquals(
            DriverReason.UNSUPPORTED_GPU,
            DriverCompatibility.verify(meta(gpuIds = listOf(0x0600)), facts(), mali, 34).reason,
        )
        assertEquals(
            DriverReason.UNSUPPORTED_GPU,
            DriverCompatibility.verify(meta(gpuFamilies = listOf("g57")), facts(), mali, 34).reason,
        )
        val midgard = GpuInfo(0x13B5, 0x0750, 2, 0, 0, "Mali-T760")
        assertEquals(
            DriverReason.LEGACY_GPU,
            DriverCompatibility.verify(meta(), facts(), midgard, 34).reason,
        )
        assertEquals(
            DriverReason.NEEDS_VULKAN_API,
            DriverCompatibility.verify(meta(requiredVulkanApi = "1.3"), facts(), mali, 34).reason,
        )
        val withExtensions = mali.copy(extensions = setOf("VK_KHR_swapchain"))
        assertEquals(
            DriverReason.MISSING_EXTENSION,
            DriverCompatibility.verify(
                meta(requiredExtensions = listOf("VK_EXT_descriptor_indexing")), facts(), withExtensions, 34,
            ).reason,
        )
        // When the probe has no extension list, the check is skipped rather than guessed.
        assertEquals(
            DriverVerdict.VERIFIED,
            DriverCompatibility.verify(
                meta(requiredExtensions = listOf("VK_EXT_descriptor_indexing")), facts(), mali, 34,
            ).verdict,
        )
    }

    @Test
    fun a4KbOnlyDriverVerifiesWithAWarning() {
        val seen = DriverCompatibility.verify(meta(), facts(align = 0x1000), mali, 34)
        assertEquals(DriverVerdict.VERIFIED, seen.verdict)
        assertTrue(seen.warnings.contains(DriverReason.PAGES_4K))
    }

    @Test
    fun theFamilyIsReadFromTheVendorIdFirstThenTheName() {
        assertEquals(DriverVendor.ADRENO, DriverCompatibility.declaredFamily(meta(vendorId = 0x5143)))
        assertEquals(DriverVendor.MALI, DriverCompatibility.declaredFamily(meta(vendorId = 0x13B5)))
        assertEquals(DriverVendor.XCLIPSE, DriverCompatibility.declaredFamily(meta(name = "Xclipse 920")))
        assertEquals(
            DriverVendor.POWERVR,
            DriverCompatibility.declaredFamily(meta(name = "PowerVR", library = "libvulkan_pvr.so")),
        )
        assertEquals(DriverVendor.MALI, DriverCompatibility.declaredFamily(meta()))
        assertNull(DriverCompatibility.declaredFamily(meta(name = "generic ICD", library = "libvulkan_x.so", vendor = "")))
    }

    @Test
    fun theVulkanVersionRoundTrips() {
        assertEquals("1.1.128", DriverCompatibility.vulkanVersion((1 shl 22) or (1 shl 12) or 128))
        assertEquals((1 shl 22) or (3 shl 12), DriverCompatibility.decodeVulkan("1.3"))
        assertEquals("", DriverCompatibility.vulkanVersion(0))
    }
}

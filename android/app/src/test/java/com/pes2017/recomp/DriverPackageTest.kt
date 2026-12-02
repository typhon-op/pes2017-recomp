package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What may become a driver.
 *
 * The important cases are the ones that would otherwise only fail at load
 * time, on a phone, after the player chose the package: a desktop/glibc build,
 * an x86 library, a package that is for the other GPU family, one that does not
 * claim this GPU, and one for a Midgard part. Each is a pure function here so
 * it is checked without a device.
 */
class DriverPackageTest {

    private fun arm64(): ByteArray {
        val header = ByteArray(64)
        header[0] = 0x7F
        header[1] = 'E'.code.toByte()
        header[2] = 'L'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = 2                 // 64-bit
        header[18] = 0xB7.toByte()    // AArch64
        return header
    }

    private fun x86(): ByteArray {
        val header = ByteArray(64)
        header[0] = 0x7F
        header[1] = 'E'.code.toByte()
        header[2] = 'L'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = 2
        header[18] = 0x3E             // x86-64
        return header
    }

    private fun mali(gpu: GpuInfo? = GpuInfo(0x13B5, 0x0700, 2, 0, 0, "Mali-G715")) =
        gpu

    @Test
    fun metadataIsReadIncludingTheCompatibilityBlock() {
        val meta = DriverPackage.parse(
            """
            {
              "name": "PanVK 24.1",
              "libraryName": "libvulkan_panfrost.so",
              "driverVersion": "24.1.0",
              "vendor": "mesa",
              "minApi": 29,
              "platform": "android",
              "arch": "arm64",
              "compatibility": { "gpuIds": "0700, 0701", "gpuFamilies": "G715, G615", "midgard": true }
            }
            """.trimIndent(),
        )
        assertNotNull(meta)
        assertEquals("libvulkan_panfrost.so", meta?.libraryName)
        assertEquals(29, meta?.minApi)
        assertEquals(listOf(0x0700, 0x0701), meta?.gpuIds)
        assertEquals(listOf("g715", "g615"), meta?.gpuFamilies)
        assertTrue(meta?.supportsLegacy == true)
    }

    @Test
    fun aMetadataFileWithoutALibraryIsRejected() {
        assertNull(DriverPackage.parse("""{"name":"x"}"""))
        assertNull(DriverPackage.parse("not json"))
    }

    @Test
    fun onlyA64BitAarch64ElfIsAccepted() {
        assertTrue(DriverPackage.looksLikeArm64(arm64()))
        assertFalse(DriverPackage.looksLikeArm64(x86()))
        assertFalse(DriverPackage.looksLikeArm64(ByteArray(0)))
        assertFalse(DriverPackage.looksLikeArm64(ByteArray(4)))
    }

    @Test
    fun aGlibcBinaryIsNotAnAndroidDriver() {
        assertFalse(DriverPackage.looksLikeAndroidBinary("GLIBC_2.17 GLIBCXX_3.4".toByteArray()))
        assertTrue(DriverPackage.looksLikeAndroidBinary("libc.so libm.so".toByteArray()))
    }

    @Test
    fun aGoodPanVkPackageForThisMaliGpuPasses() {
        val meta = DriverMeta(
            name = "PanVK 24.1", description = "Mesa PanVK for Mali", author = "Mesa",
            version = "24.1.0", libraryName = "libvulkan_panfrost.so", vendor = "mesa",
            minApi = 29, packageType = "adpkg", platform = "android", arch = "arm64",
            gpuIds = listOf(0x0700), gpuFamilies = emptyList(), supportsLegacy = false,
        )
        assertEquals(
            PackageProblem.NONE,
            DriverPackage.vet(meta, arm64(), ByteArray(0), 34, DriverVendor.MALI, mali()),
        )
    }

    @Test
    fun aTurnipPackageCannotBeInstalledOnMali() {
        val turnip = DriverMeta(
            name = "Turnip", description = "Mesa Turnip", author = "Mesa",
            version = "26.0", libraryName = "libvulkan_freedreno.so", vendor = "mesa",
            minApi = 0, packageType = "", platform = "", arch = "",
            gpuIds = emptyList(), gpuFamilies = emptyList(), supportsLegacy = false,
        )
        assertEquals(
            PackageProblem.WRONG_VENDOR,
            DriverPackage.vet(turnip, arm64(), ByteArray(0), 34, DriverVendor.MALI, mali()),
        )
    }

    @Test
    fun aPanVkPackageCannotBeInstalledOnAdreno() {
        val panvk = DriverMeta(
            name = "PanVK", description = "Mesa PANVK", author = "Mesa",
            version = "24.1", libraryName = "libvulkan_panfrost.so", vendor = "mesa",
            minApi = 0, packageType = "", platform = "", arch = "",
            gpuIds = emptyList(), gpuFamilies = emptyList(), supportsLegacy = false,
        )
        val adreno = GpuInfo(0x5143, 0x0000, 1, 0, 0, "Adreno (TM) 740")
        assertEquals(
            PackageProblem.WRONG_VENDOR,
            DriverPackage.vet(panvk, arm64(), ByteArray(0), 34, DriverVendor.ADRENO, adreno),
        )
    }

    @Test
    fun aPackageThatDoesNotListThisGpuIsRefused() {
        val meta = DriverMeta(
            name = "PanVK", description = "Mesa PanVK", author = "Mesa",
            version = "24.1", libraryName = "libvulkan_panfrost.so", vendor = "mesa",
            minApi = 0, packageType = "", platform = "", arch = "",
            gpuIds = listOf(0x0600), gpuFamilies = emptyList(), supportsLegacy = false,
        )
        assertEquals(
            PackageProblem.UNSUPPORTED_GPU,
            DriverPackage.vet(meta, arm64(), ByteArray(0), 34, DriverVendor.MALI, mali()),
        )
    }

    @Test
    fun aDeclaredFamilyHasToMatchTheGpuName() {
        val family = DriverMeta(
            name = "PanVK", description = "Mesa PanVK", author = "Mesa",
            version = "24.1", libraryName = "libvulkan_panfrost.so", vendor = "mesa",
            minApi = 0, packageType = "", platform = "", arch = "",
            gpuIds = emptyList(), gpuFamilies = listOf("g715"), supportsLegacy = false,
        )
        assertEquals(
            PackageProblem.NONE,
            DriverPackage.vet(family, arm64(), ByteArray(0), 34, DriverVendor.MALI, mali()),
        )
        assertEquals(
            PackageProblem.UNSUPPORTED_GPU,
            DriverPackage.vet(
                family.copy(gpuFamilies = listOf("g57")), arm64(), ByteArray(0), 34,
                DriverVendor.MALI, mali(),
            ),
        )
    }

    @Test
    fun midgardIsBlockedUnlessThePackageSaysItSupportsIt() {
        val t760 = GpuInfo(0x13B5, 0x0750, 2, 0, 0, "Mali-T760")
        val generic = DriverMeta(
            name = "PanVK", description = "Mesa PanVK", author = "Mesa",
            version = "24.1", libraryName = "libvulkan_panfrost.so", vendor = "mesa",
            minApi = 0, packageType = "", platform = "", arch = "",
            gpuIds = emptyList(), gpuFamilies = emptyList(), supportsLegacy = false,
        )
        assertEquals(
            PackageProblem.LEGACY_GPU,
            DriverPackage.vet(generic, arm64(), ByteArray(0), 34, DriverVendor.MALI, t760),
        )
        assertEquals(
            PackageProblem.NONE,
            DriverPackage.vet(
                generic.copy(supportsLegacy = true), arm64(), ByteArray(0), 34,
                DriverVendor.MALI, t760,
            ),
        )
    }

    @Test
    fun theBinaryAndApiChecks() {
        val meta = DriverMeta(
            name = "PanVK", description = "Mesa PanVK", author = "Mesa",
            version = "24.1", libraryName = "libvulkan_panfrost.so", vendor = "mesa",
            minApi = 34, packageType = "adpkg", platform = "android", arch = "arm64",
            gpuIds = emptyList(), gpuFamilies = emptyList(), supportsLegacy = false,
        )
        assertEquals(
            PackageProblem.NEEDS_API,
            DriverPackage.vet(meta, arm64(), ByteArray(0), 30, DriverVendor.MALI, mali()),
        )
        assertEquals(
            PackageProblem.NOT_ARM64,
            DriverPackage.vet(meta, x86(), ByteArray(0), 34, DriverVendor.MALI, mali()),
        )
        assertEquals(
            PackageProblem.GLIBC,
            DriverPackage.vet(
                meta.copy(minApi = 0), arm64(), "GLIBC_2.17".toByteArray(), 34,
                DriverVendor.MALI, mali(),
            ),
        )
        assertEquals(
            PackageProblem.NOT_ANDROID,
            DriverPackage.vet(
                meta.copy(minApi = 0, platform = "emulator"), arm64(), ByteArray(0), 34,
                DriverVendor.MALI, mali(),
            ),
        )
    }

    @Test
    fun aDeclaredPackageTypeHasToBeAnAndroidDriver() {
        val meta = DriverMeta(
            name = "PanVK", description = "Mesa PanVK", author = "Mesa",
            version = "24.1", libraryName = "libvulkan_panfrost.so", vendor = "mesa",
            minApi = 0, packageType = "adpkg", platform = "android", arch = "arm64",
            gpuIds = emptyList(), gpuFamilies = emptyList(), supportsLegacy = false,
        )
        assertEquals(
            PackageProblem.NONE,
            DriverPackage.vet(meta, arm64(), ByteArray(0), 34, DriverVendor.MALI, mali()),
        )
        assertEquals(
            PackageProblem.NOT_ANDROID,
            DriverPackage.vet(
                meta.copy(packageType = "deb"), arm64(), ByteArray(0), 34,
                DriverVendor.MALI, mali(),
            ),
        )
        // Older packages do not carry the field at all.
        assertEquals(
            PackageProblem.NONE,
            DriverPackage.vet(
                meta.copy(packageType = ""), arm64(), ByteArray(0), 34,
                DriverVendor.MALI, mali(),
            ),
        )
    }

    @Test
    fun anUnknownGpuSkipsOnlyTheGpuChecks() {
        val meta = DriverMeta(
            name = "PanVK", description = "Mesa PanVK", author = "Mesa",
            version = "24.1", libraryName = "libvulkan_panfrost.so", vendor = "mesa",
            minApi = 0, packageType = "", platform = "", arch = "",
            gpuIds = listOf(0x0700), gpuFamilies = emptyList(), supportsLegacy = false,
        )
        assertEquals(
            PackageProblem.NONE,
            DriverPackage.vet(meta, arm64(), ByteArray(0), 34, DriverVendor.MALI, null),
        )
    }
}

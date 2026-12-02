package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The Mali download manifest.
 *
 * This build ships no verified Mali feed (DriverDownloader.MALI_MANIFEST is
 * empty), and the page says so instead of offering a broken button. What is
 * fixed here is the format a configured feed must satisfy and how a package is
 * matched to the GPU: an entry with no https URL or no full SHA-256 is ignored
 * rather than downloaded unchecked, a declared device id has to match, a
 * declared family has to appear in the GPU's name, and a minimum API above the
 * phone's is skipped.
 */
class DriverDownloaderManifestTest {

    private val hash = "a".repeat(64)
    private val BAD_HASH = "z".repeat(64)

    @Test
    fun aConfiguredManifestIsParsedAndUnsafeEntriesAreDropped() {
        val packages = DriverDownloader.parseMaliManifest(
            """
            {
              "packages": [
                { "url": "https://example.invalid/panvk.zip", "sha256": "$hash", "version": "24.1" },
                { "url": "http://example.invalid/plain.zip", "sha256": "$hash" },
                { "url": "https://example.invalid/nohash.zip", "sha256": "abc" },
                { "url": "https://example.invalid/badhash.zip", "sha256": "${BAD_HASH}" }
              ]
            }
            """.trimIndent(),
        )
        assertNotNull(packages)
        assertEquals(1, packages?.size)
        assertEquals("https://example.invalid/panvk.zip", packages?.first()?.url)
    }

    @Test
    fun somethingThatIsNotAManifestIsNotGuessedAt() {
        assertNull(DriverDownloader.parseMaliManifest("{}"))
        assertNull(DriverDownloader.parseMaliManifest("not json"))
        assertNull(DriverDownloader.parseMaliManifest(""))
    }

    @Test
    fun aDeviceIdHasToMatch() {
        val entry = DriverDownloader.MaliPackage(
            url = "https://example.invalid/panvk.zip", sha256 = hash, version = "24.1",
            minApi = 0, gpuIds = listOf(0x0700), gpuFamilies = emptyList(),
        )
        val gpu = GpuInfo(0x13B5, 0x0700, 2, 0, 0, "Mali-G715")
        assertEquals(entry, DriverDownloader.chooseMali(listOf(entry), gpu, apiLevel = 34))
        val other = gpu.copy(deviceId = 0x0701)
        assertNull(DriverDownloader.chooseMali(listOf(entry), other, apiLevel = 34))
        // No GPU to compare against: a package that names ids claims nothing.
        assertNull(DriverDownloader.chooseMali(listOf(entry), null, apiLevel = 34))
    }

    @Test
    fun aFamilyHasToAppearInTheGpuName() {
        val entry = DriverDownloader.MaliPackage(
            url = "https://example.invalid/panvk.zip", sha256 = hash, version = "24.1",
            minApi = 0, gpuIds = emptyList(), gpuFamilies = listOf("g715"),
        )
        val gpu = GpuInfo(0x13B5, 0x0703, 2, 0, 0, "Mali-G715 Immortalis")
        assertEquals(entry, DriverDownloader.chooseMali(listOf(entry), gpu, apiLevel = 34))
        assertNull(
            DriverDownloader.chooseMali(
                listOf(entry), gpu.copy(name = "Mali-G57"), apiLevel = 34,
            ),
        )
    }

    @Test
    fun theApiFloorIsChecked() {
        val entry = DriverDownloader.MaliPackage(
            url = "https://example.invalid/panvk.zip", sha256 = hash, version = "24.1",
            minApi = 34, gpuIds = emptyList(), gpuFamilies = emptyList(),
        )
        val gpu = GpuInfo(0x13B5, 0x0700, 2, 0, 0, "Mali-G715")
        assertEquals(entry, DriverDownloader.chooseMali(listOf(entry), gpu, apiLevel = 34))
        assertNull(DriverDownloader.chooseMali(listOf(entry), gpu, apiLevel = 33))
    }

    @Test
    fun thisBuildHasNoMaliFeed() {
        // The button must say why rather than fabricate a source; when a
        // verified manifest is configured this flips and the parser above is
        // what runs.
        assertEquals(false, DriverDownloader.maliConfigured())
    }
}

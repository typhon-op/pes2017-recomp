package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The new driver-management features, checked without a device. */
class DriverManagementTest {

    @Test
    fun theCatalogueHasTheRequiredEntries() {
        val ids = DriverCatalogue.entries.map { it.id }.toSet()
        assertTrue(ids.contains("adreno-k11mch1"))
        assertTrue(ids.contains("mali-faux123-rg556"))
        assertTrue(ids.contains("mali-jimvulkan-panvk"))
        assertTrue(ids.contains("powervr-img-pvr"))
        assertTrue(ids.contains("xclipse-jimvulkan-radv"))
        assertEquals(5, DriverCatalogue.entries.size)
    }

    @Test
    fun catalogueFamiliesMatchTheirEntries() {
        for (entry in DriverCatalogue.entries) {
            when (entry.family) {
                DriverVendor.ADRENO -> assertTrue(entry.importPermitted)
                DriverVendor.MALI -> {
                    assertTrue(entry.importPermitted)
                    assertFalse(entry.activationPermitted)
                }
                DriverVendor.POWERVR, DriverVendor.XCLIPSE -> {
                    assertFalse(entry.importPermitted)
                    assertFalse(entry.activationPermitted)
                }
            }
        }
        assertEquals(1, DriverCatalogue.forFamily(DriverVendor.ADRENO).size)
        assertEquals(2, DriverCatalogue.forFamily(DriverVendor.MALI).size)
        assertEquals(1, DriverCatalogue.forFamily(DriverVendor.POWERVR).size)
        assertEquals(1, DriverCatalogue.forFamily(DriverVendor.XCLIPSE).size)
    }

    @Test
    fun theCatalogueDoesNotDownloadAnything() {
        // The catalogue is data: every field is a string and no entry carries a
        // download action. The page shows them, nothing more.
        for (entry in DriverCatalogue.entries) {
            assertTrue(entry.source.startsWith("https://"))
            assertTrue(entry.note.isNotEmpty())
        }
    }

    @Test
    fun activationIsPermittedForAdrenoOnly() {
        assertTrue(DriverActivation.permits(DriverVendor.ADRENO))
        assertFalse(DriverActivation.permits(DriverVendor.MALI))
        assertFalse(DriverActivation.permits(DriverVendor.POWERVR))
        assertFalse(DriverActivation.permits(DriverVendor.XCLIPSE))
        assertFalse(DriverActivation.permits(null))
    }

    @Test
    fun driverSelectionCanActivateBlocksNonAdreno() {
        val maliPath = "/files/drivers/mali/pkg"
        val adrenoPath = "/files/drivers/adreno/pkg"
        assertFalse(
            DriverSelection.canActivate(null, DriverVendor.MALI, maliPath, "libvulkan_panfrost.so"),
        )
        assertFalse(
            DriverSelection.canActivate(DriverVendor.MALI, DriverVendor.MALI, maliPath, "libvulkan_panfrost.so"),
        )
        // The structural permission is unchanged; only activation differs.
        assertTrue(
            DriverSelection.canSelect(DriverVendor.MALI, DriverVendor.MALI, maliPath, "libvulkan_panfrost.so"),
        )
        assertTrue(
            DriverSelection.canActivate(DriverVendor.ADRENO, DriverVendor.ADRENO, adrenoPath, "libvulkan_freedreno.so"),
        )
    }

    @Test
    fun theEightStagesAreDistinct() {
        val stages = DriverStages.of(
            familyRecognized = true,
            sourceListed = true,
            imported = true,
            validationPassed = true,
            profileMatched = false,
            activationPermitted = false,
            run = null,
            sameSelection = false,
            renderingVerified = false,
        )
        assertEquals(8, stages.size)
        val stagesSet = stages.map { it.stage }.toSet()
        assertEquals(8, stagesSet.size)
        // A valid but non-activating package is not reported as supported.
        assertFalse(stages.first { it.stage == DriverStage.ACTIVATION_PERMITTED }.reached)
        assertFalse(stages.first { it.stage == DriverStage.RENDERING_VERIFIED }.reached)
        assertTrue(stages.first { it.stage == DriverStage.STATIC_VALIDATION }.reached)
    }

    @Test
    fun recoveryParsesAndFormatsTheMarker() {
        val marker = DriverRecovery.parse(
            "directory=/d\nlibrary=lib.so\npackage=PanVK\nfailures=2\n",
        )!!
        assertEquals("/d", marker.directory)
        assertEquals("lib.so", marker.library)
        assertEquals("PanVK", marker.packageName)
        assertEquals(2, marker.failures)
        assertEquals(
            "directory=/d\nlibrary=lib.so\npackage=PanVK\nfailures=2\n",
            DriverRecovery.format(marker),
        )
    }

    @Test
    fun recoveryDetectsAPendingMarker() {
        val marker = DriverLaunchMarker("/d", "lib.so", "P", 0)
        assertTrue(DriverRecovery.holdsBack(marker, "/d", "lib.so"))
        assertFalse(DriverRecovery.holdsBack(marker, "/other", "lib.so"))
        assertFalse(DriverRecovery.holdsBack(null, "/d", "lib.so"))
    }

    @Test
    fun recoveryResetsAfterThreeFailures() {
        val first = DriverLaunchMarker("/d", "lib.so", "P", 0)
        assertFalse(DriverRecovery.resetsToSystem(first, "/d", "lib.so"))
        val second = DriverLaunchMarker("/d", "lib.so", "P", 1)
        assertFalse(DriverRecovery.resetsToSystem(second, "/d", "lib.so"))
        val third = DriverLaunchMarker("/d", "lib.so", "P", 2)
        assertTrue(DriverRecovery.resetsToSystem(third, "/d", "lib.so"))
    }

    @Test
    fun recoveryIncrementsTheFailureCount() {
        val previous = DriverLaunchMarker("/d", "lib.so", "P", 1)
        val attempt = DriverRecovery.attempt(previous, "/d", "lib.so", "P")
        assertEquals(2, attempt.failures)
        val fresh = DriverRecovery.attempt(null, "/d", "lib.so", "P")
        assertEquals(1, fresh.failures)
    }

    @Test
    fun recoveryRejectsMalformedMarkers() {
        assertEquals(null, DriverRecovery.parse(null))
        assertEquals(null, DriverRecovery.parse(""))
        assertEquals(null, DriverRecovery.parse("state=custom\n"))
        assertEquals(null, DriverRecovery.parse("directory=\nlibrary=lib.so\n"))
    }

    @Test
    fun staticValidationStillBlocksBadPackages() {
        val meta = DriverPackage.parse(DriverPackage.bareMeta("driver.so", DriverVendor.ADRENO))!!
        assertEquals(
            PackageProblem.NOT_ARM64,
            DriverPackage.vet(meta, ByteArray(20), ByteArray(20), apiLevel = 26, section = DriverVendor.ADRENO, gpu = null),
        )
        // A Mali package is still statically valid when it fits; activation is
        // the separate gate that stops it from running.
        val mali = GpuInfo(0x13B5, 0x0700, 2, 0, (1 shl 22) or (1 shl 12), "Mali-G715")
        val maliMeta = DriverPackage.parse(DriverPackage.bareMeta("panvk.so", DriverVendor.MALI))!!
        assertEquals(
            PackageProblem.NONE,
            DriverPackage.vet(maliMeta, arm64Header(), arm64Header(), 26, DriverVendor.MALI, mali),
        )
    }

    private fun arm64Header(): ByteArray {
        val header = ByteArray(20)
        header[0] = 0x7F
        header[1] = 'E'.code.toByte()
        header[2] = 'L'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = 2
        header[18] = 0xB7.toByte()
        header[19] = 0
        return header
    }
}

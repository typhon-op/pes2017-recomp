package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Vendor detection, from Vulkan's ids only.
 *
 * The Drivers page draws both sections on every phone and enables one. Which
 * one is decided by the vendor id in VkPhysicalDeviceProperties, read through
 * the system loader (runtime/android/gpu_probe.cpp); nothing here looks at a
 * device name, a manufacturer or a chipset. These checks pin that mapping and
 * the "unknown means do not guess" rule.
 */
class DriverVendorTest {

    @Test
    fun theTwoVendorIdsMapToTheirSections() {
        assertEquals(DriverVendor.ADRENO, DriverVendor.fromVendorId(0x5143))
        assertEquals(DriverVendor.MALI, DriverVendor.fromVendorId(0x13B5))
        assertNull(DriverVendor.fromVendorId(0x8086))
        assertNull(DriverVendor.fromVendorId(0))
    }

    @Test
    fun textIsHexAndAnythingElseIsUnknown() {
        assertEquals(DriverVendor.ADRENO, DriverVendor.fromText("5143"))
        assertEquals(DriverVendor.ADRENO, DriverVendor.fromText("0x5143"))
        assertEquals(DriverVendor.MALI, DriverVendor.fromText("13b5"))
        assertEquals(DriverVendor.MALI, DriverVendor.fromText("0X13B5"))
        assertNull(DriverVendor.fromText("adreno"))
        assertNull(DriverVendor.fromText(""))
        assertNull(DriverVendor.fromText(null))
    }

    @Test
    fun theProbeRecordIsParsed() {
        val info = GpuProbe.parse(
            """
            ok=1
            vendor=13B5
            device=0700
            driver=2
            version=17104896
            api=4206592
            name=Mali-G715
            """.trimIndent(),
        )
        assertEquals(DriverVendor.MALI, info?.vendor)
        assertEquals(0x0700, info?.deviceId)
        assertEquals("Mali-G715", info?.name)
        assertEquals(17104896, info?.driverVersion)
    }

    @Test
    fun aFailedProbeIsNullNeverAGuess() {
        assertNull(GpuProbe.parse("ok=0\n"))
        assertNull(GpuProbe.parse(""))
        assertNull(GpuProbe.parse(null))
        assertNull(GpuProbe.parse("ok=1\nname=Mali-G715\n"))
    }

    @Test
    fun onlyTheMatchingSectionIsEnabled() {
        assertTrue(DriverSections.enabled(DriverVendor.ADRENO, DriverVendor.ADRENO))
        assertFalse(DriverSections.enabled(DriverVendor.ADRENO, DriverVendor.MALI))
        assertTrue(DriverSections.enabled(DriverVendor.MALI, DriverVendor.MALI))
        assertFalse(DriverSections.enabled(DriverVendor.MALI, DriverVendor.ADRENO))
        // An unread vendor leaves both usable; packages are still checked.
        assertTrue(DriverSections.enabled(null, DriverVendor.ADRENO))
        assertTrue(DriverSections.enabled(null, DriverVendor.MALI))
    }

    @Test
    fun aStoredDriverKnowsItsFamily() {
        assertEquals(DriverVendor.MALI, DriverVendor.ofStorePath("/data/user/0/app/files/drivers/mali/panvk"))
        assertEquals(DriverVendor.ADRENO, DriverVendor.ofStorePath("/data/user/0/app/files/drivers/adreno/turnip"))
        // A path from before the split: no family, and the Adreno migration owns it.
        assertNull(DriverVendor.ofStorePath("/data/user/0/app/files/drivers/turnip"))
        assertNull(DriverVendor.ofStorePath(""))
    }

    @Test
    fun aSelectionMustMatchTheGpuAndItsFolder() {
        val adrenoPath = "/data/user/0/app/files/drivers/adreno/turnip"
        val maliPath = "/data/user/0/app/files/drivers/mali/panvk"
        assertTrue(DriverSelection.canSelect(DriverVendor.ADRENO, DriverVendor.ADRENO, adrenoPath, "libvulkan_freedreno.so"))
        assertFalse(DriverSelection.canSelect(DriverVendor.ADRENO, DriverVendor.ADRENO, maliPath, "libvulkan_panfrost.so"))
        assertTrue(DriverSelection.canSelect(DriverVendor.MALI, DriverVendor.MALI, maliPath, "libvulkan_panfrost.so"))
        assertFalse(DriverSelection.canSelect(DriverVendor.ADRENO, DriverVendor.MALI, maliPath, "libvulkan_panfrost.so"))
        assertFalse(DriverSelection.canSelect(DriverVendor.MALI, DriverVendor.ADRENO, adrenoPath, "libvulkan_freedreno.so"))
        // Unknown vendor leaves the section usable, but the folder still decides.
        assertTrue(DriverSelection.canSelect(null, DriverVendor.MALI, maliPath, "libvulkan_panfrost.so"))
        assertFalse(DriverSelection.canSelect(null, DriverVendor.MALI, adrenoPath, "libvulkan_freedreno.so"))
        assertFalse(DriverSelection.canSelect(null, DriverVendor.ADRENO, adrenoPath, ""))
        assertTrue(DriverSelection.isSystem(""))
    }

    @Test
    fun midgardIsRecognisedFromTheGpuName() {
        fun gpu(name: String) = GpuInfo(0x13B5, 0x0700, 0, 0, 0, name)
        assertTrue(gpu("Mali-T760").isMidgard)
        assertTrue(gpu("Mali-T860").isMidgard)
        assertFalse(gpu("Mali-G715").isMidgard)
        assertFalse(gpu("Mali-G57").isMidgard)
        assertFalse(gpu("Adreno (TM) 740").isMidgard)
    }
}

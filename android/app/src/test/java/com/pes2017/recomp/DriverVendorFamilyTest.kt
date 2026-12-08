package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The four GPU families (P4-T01): PowerVR by vendor id, Xclipse by name because
 * its vendor id is AMD's and shared with desktop parts, and the store-path guard
 * that refuses the other family's folder.
 */
class DriverVendorFamilyTest {

    private fun info(vendorId: Int, name: String) = GpuInfo(
        vendorId = vendorId,
        deviceId = 0,
        driverId = 0,
        driverVersion = 0,
        apiVersion = 0,
        name = name,
    )

    @Test
    fun theFourFamiliesHaveTheirOwnFolders() {
        assertEquals(listOf("adreno", "mali", "powervr", "xclipse"), DriverVendor.values().map { it.key })
        assertEquals(4, DriverVendor.values().map { it.folder }.toSet().size)
        assertEquals(0x1010, DriverVendor.POWERVR.vendorId)
        assertEquals("amd's id, shared with desktop Radeons", 0x1002, DriverVendor.XCLIPSE.vendorId)
    }

    @Test
    fun powerVrIsRecognisedFromTheVendorIdAlone() {
        assertEquals(DriverVendor.POWERVR, DriverVendor.fromVendorId(0x1010))
        assertEquals(DriverVendor.POWERVR, DriverVendor.fromText("1010"))
        assertEquals(DriverVendor.POWERVR, DriverVendor.fromText("0x1010"))
        assertEquals("a PowerVR GPU by its name too", DriverVendor.POWERVR, info(0x1010, "PowerVR Rogue GE8320").vendor)
    }

    @Test
    fun amdsVendorIdAloneClaimsNothing() {
        // 0x1002 on its own is AMD, and on a phone it is only Xclipse because of the
        // name: answering XCLIPSE here would mislabel anything else reporting AMD.
        assertNull(DriverVendor.fromVendorId(0x1002))
        assertNull("a device with AMD's id and no name is not classified", info(0x1002, "").vendor)
        assertNull(info(0x1002, "AMD Radeon Graphics").vendor)
    }

    @Test
    fun xclipseIsTheName() {
        assertTrue(DriverVendor.isXclipse("Xclipse 920"))
        assertTrue(DriverVendor.isXclipse("Samsung Xclipse-940"))
        assertTrue(DriverVendor.isXclipse("xclipse 530"))
        assertFalse(DriverVendor.isXclipse("Adreno (TM) 650"))
        assertFalse(DriverVendor.isXclipse(""))
        assertEquals(DriverVendor.XCLIPSE, info(0x1002, "Xclipse 920").vendor)
        assertEquals(DriverVendor.XCLIPSE, info(0, "Xclipse 920").vendor)
    }

    @Test
    fun theFamiliesThatWereThereStillAre() {
        assertEquals(DriverVendor.ADRENO, info(0x5143, "Adreno (TM) 650").vendor)
        assertEquals(DriverVendor.MALI, info(0x13B5, "Mali-G76 MC4").vendor)
        assertNull(info(0x9999, "Something Else").vendor)
        assertNull("a name alone does not make an Adreno", info(0, "Adreno (TM) 650").vendor)
    }

    @Test
    fun aStorePathIsStillFamilyChecked() {
        assertEquals(DriverVendor.POWERVR, DriverVendor.ofStorePath("/data/user/0/x/files/drivers/powervr/pkg"))
        assertEquals(DriverVendor.XCLIPSE, DriverVendor.ofStorePath("/data/user/0/x/files/drivers/xclipse/pkg"))
        assertEquals(DriverVendor.MALI, DriverVendor.ofStorePath("/data/user/0/x/files/drivers/mali/pkg"))
        assertEquals(DriverVendor.ADRENO, DriverVendor.ofStorePath("/data/user/0/x/files/drivers/adreno/pkg"))
        assertNull(DriverVendor.ofStorePath("/data/user/0/x/files/drivers/"))
        assertNull(DriverVendor.ofStorePath(""))
        // The guard a selection runs: the folder has to be the section's own family.
        assertFalse(
            "an Adreno section pointing at a Mali folder is refused",
            DriverSelection.canSelect(
                DriverVendor.ADRENO, DriverVendor.ADRENO,
                "/files/drivers/mali/pkg", "libvulkan.so",
            ),
        )
        assertTrue(
            "and the right folder is accepted",
            DriverSelection.canSelect(
                DriverVendor.ADRENO, DriverVendor.ADRENO,
                "/files/drivers/adreno/pkg", "libvulkan.so",
            ),
        )
    }

    @Test
    fun recognisingAFamilyWithNoSectionDoesNotLockTheDriverPage() {
        // Both sections stay usable on a PowerVR or Xclipse phone, as they do with no
        // probe answer at all: the page is the only way to change a driver.
        assertTrue(DriverSections.enabled(DriverVendor.POWERVR, DriverVendor.ADRENO))
        assertTrue(DriverSections.enabled(DriverVendor.POWERVR, DriverVendor.MALI))
        assertTrue(DriverSections.enabled(DriverVendor.XCLIPSE, DriverVendor.ADRENO))
        assertTrue(DriverSections.enabled(DriverVendor.XCLIPSE, DriverVendor.MALI))
        // A family that does have a section still gates the other one.
        assertTrue(DriverSections.enabled(DriverVendor.ADRENO, DriverVendor.ADRENO))
        assertFalse(DriverSections.enabled(DriverVendor.ADRENO, DriverVendor.MALI))
        assertTrue(DriverSections.enabled(DriverVendor.MALI, DriverVendor.MALI))
        assertFalse(DriverSections.enabled(DriverVendor.MALI, DriverVendor.ADRENO))
        // And an undetected GPU leaves both usable.
        assertTrue(DriverSections.enabled(null, DriverVendor.ADRENO))
        assertTrue(DriverSections.enabled(null, DriverVendor.MALI))
    }

    @Test
    fun theProbeRecordIsReadTheSameWayAsBefore() {
        val info = GpuProbe.parse("ok=1\nvendor=1010\ndevice=0000\ndriver=0\nversion=1\napi=4198400\nname=PowerVR Rogue GE8320\n")!!
        assertEquals(0x1010, info.vendorId)
        assertEquals(DriverVendor.POWERVR, info.vendor)
        // The caps= line P3-T01 added is present in a real record and changes nothing.
        val withCaps = GpuProbe.parse(
            "ok=1\nvendor=5143\ndevice=06050001\ndriver=0\nversion=1\napi=4198400\nname=Adreno (TM) 650\n" +
                "caps=vendor=5143 device=06050001 driver=0 api=4198400 astc=1 bc=0 geometry=0 wideLines=0 clipDistances=8 memoryMB=8192 software=0 name=Adreno (TM) 650\n",
        )!!
        assertEquals(DriverVendor.ADRENO, withCaps.vendor)
        assertEquals(0x06050001, withCaps.deviceId)
    }
}

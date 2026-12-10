package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A7: the newer parts have a profile, and a specific name never falls into a
 * broad entry.
 *
 * The database is read from the shipped asset, so this fails when the file a
 * phone would use loses an entry, changes the match order, or lets the generic
 * `Adreno 6` / `Adreno 7` substring answer for a part that has its own row.
 */
class GpuProfileCoverageTest {

    private fun shipped(): List<GpuProfiles.Profile> {
        val file = listOf(
            File("src/main/assets/gpu_profiles.json"),
            File("android/app/src/main/assets/gpu_profiles.json"),
        ).firstOrNull { it.isFile } ?: error("cannot find the GPU profile asset")
        return GpuProfiles.parse(file.readText()) ?: error("the shipped asset does not parse")
    }

    private fun match(name: String, vendorId: Int = 0, deviceId: Int = 0): String? =
        GpuProfiles.match(shipped(), GpuProfiles.Identity(vendorId, deviceId, name))?.id

    @Test
    fun theNewerFamiliesHaveEntries() {
        val ids = shipped().map { it.id }.toSet()
        for (id in listOf(
            "adreno-8xx", "adreno-7xx", "adreno-6xx", "mali-g68", "mali-g78",
            "mali-g710", "mali-g720", "mali-immortalis", "xclipse", "powervr",
        )) {
            assertTrue("the database has no $id entry", id in ids)
        }
    }

    @Test
    fun aSpecificAdrenoPartNeverTakesAGenericEntry() {
        assertEquals("adreno-650", match("Adreno (TM) 650", 20803))
        assertEquals("adreno-8xx", match("Adreno (TM) 830", 20803))
        assertEquals("adreno-7xx", match("Adreno (TM) 740", 20803))
        assertEquals("adreno-6xx", match("Adreno (TM) 640", 20803))
    }

    @Test
    fun aSpecificMaliOrXclipsePartNeverTakesTheWrongEntry() {
        assertEquals("mali-g710", match("Mali-G710 MC10", 5045))
        assertEquals("mali-g78", match("Mali-G78 MC4", 5045))
        assertEquals("mali-g68", match("Mali-G68 MC4", 5045))
        assertEquals("mali-immortalis", match("Immortalis-G715", 5045))
        assertEquals("xclipse", match("Xclipse 920", 0x1002))
        assertEquals("powervr", match("PowerVR Rogue GE8320", 0x1010))
    }

    @Test
    fun theSubstringEntriesComeBeforeTheBroadOnesInTheFile() {
        val list = shipped()
        fun index(id: String) = list.indexOfFirst { it.id == id }
        assertTrue(index("adreno-650") < index("adreno-6xx"))
        assertTrue(index("adreno-8xx") < index("adreno-6xx"))
        assertTrue(index("adreno-7xx") < index("adreno-6xx"))
        assertTrue(index("mali-immortalis") < index("mali-g76"))
    }

    @Test
    fun everyNewProfileIsMarkedUnverifiedAndSaysWhy() {
        val list = shipped()
        val measured = setOf("adreno-650")
        for (profile in list) {
            if (profile.id == GpuProfiles.GENERIC || profile.id in measured) continue
            assertTrue("${profile.id} must be marked unverified", profile.unverified)
            assertNotNull("${profile.id} has no note", profile.note.ifEmpty { null })
        }
    }

    @Test
    fun everyDeclaredFamilyIdIsOneTheDriverModelKnows() {
        val list = shipped()
        for (profile in list) {
            for (vendorId in profile.vendorIds) {
                val known = DriverVendor.fromVendorId(vendorId) != null || vendorId == 0x1002
                assertTrue("${profile.id} names vendor 0x%04X, which no family uses".format(vendorId), known)
            }
        }
    }
}

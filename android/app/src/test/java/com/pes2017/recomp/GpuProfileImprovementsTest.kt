package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The GPU-profile improvements (2026-12-11): the optional sunShadow field, the
 * numeric Adreno fallback, and the two entries whose values were corrected.
 */
class GpuProfileImprovementsTest {

    private fun document(vararg profiles: String) =
        """{"version":1,"profiles":[${profiles.joinToString(",")}]}"""

    private fun shipped(): List<GpuProfiles.Profile> {
        val file = listOf(
            File("src/main/assets/gpu_profiles.json"),
            File("android/app/src/main/assets/gpu_profiles.json"),
        ).firstOrNull { it.isFile } ?: error("cannot find the GPU profile asset")
        return GpuProfiles.parse(file.readText()) ?: error("the shipped asset does not parse")
    }

    private val stored = GpuRouter.Values(
        sceneScalePercent = 100, multisampling = true, fsr = true, fpsLimit = 60,
        lowMemory = false, heatScale = true, loadScale = false, maxAniso = 4,
        crowdLevel = 2, shadows = true,
    )

    // ---- sunShadow -------------------------------------------------------------

    @Test
    fun sunShadowIsOptionalAndAbsentMeansUnchanged() {
        val text = document(
            """{"id":"generic","settings":{}}""",
            """{"id":"old","vendorId":20803,"settings":{"sceneScalePercent":75}}""",
        )
        val profiles = GpuProfiles.parse(text)!!
        assertNull("an old entry states no sunShadow", profiles.first { it.id == "old" }.settings.sunShadow)
        val routed = GpuRouter.resolve(profiles.first { it.id == "old" }, stored)
        assertFalse("absent sunShadow leaves the engine default", routed.sunShadow)
    }

    @Test
    fun sunShadowParsesTrueFalseAndReachesTheValues() {
        val text = document(
            """{"id":"generic","settings":{}}""",
            """{"id":"off","settings":{"sunShadow":true}}""",
            """{"id":"on","settings":{"sunShadow":false}}""",
        )
        val profiles = GpuProfiles.parse(text)!!
        assertEquals(true, profiles.first { it.id == "off" }.settings.sunShadow)
        assertEquals(false, profiles.first { it.id == "on" }.settings.sunShadow)
        assertTrue(GpuRouter.resolve(profiles.first { it.id == "off" }, stored).sunShadow)
        assertFalse(GpuRouter.resolve(profiles.first { it.id == "on" }, stored).sunShadow)
        assertFalse("a stated false and an absent field both mean off here",
            GpuRouter.resolve(profiles.first { it.id == "on" }, stored).sunShadow)
    }

    @Test
    fun sunShadowMapsToItsOwnSwitchAndNotTheVertexBufferSwitch() {
        assertEquals("1", ImageOptions.sunShadowSwitch(true))
        assertEquals("", ImageOptions.sunShadowSwitch(false))
        // The vertex shadow buffer's switch is unchanged and independent.
        assertTrue(ImageOptions.shadowsOff(false, false))
        assertFalse(ImageOptions.shadowsOff(false, true))
    }

    @Test
    fun aSunShadowProfileDoesNotTouchTheOtherShadowField() {
        val text = document(
            """{"id":"generic","settings":{}}""",
            """{"id":"off","settings":{"sunShadow":true}}""",
        )
        val routed = GpuRouter.resolve(GpuProfiles.parse(text)!!.first { it.id == "off" }, stored)
        assertTrue("shadows (the vertex buffer) is untouched", routed.shadows)
        assertTrue("the sun pass is off", routed.sunShadow)
    }

    // ---- Adreno fallback -------------------------------------------------------

    private fun fallback(name: String) = GpuProfiles.adrenoFamily(name)

    @Test
    fun knownAdrenoModelsMapToTheirFamily() {
        assertEquals("adreno-6xx", fallback("Adreno (TM) 660"))
        assertEquals("adreno-7xx", fallback("Adreno 730"))
        assertEquals("adreno-8xx", fallback("Adreno (TM) 830"))
        assertEquals("adreno-6xx", fallback("adreno-610"))
    }

    @Test
    fun theFamilyBoundariesAreExact() {
        assertEquals("adreno-6xx", fallback("Adreno 600"))
        assertEquals("adreno-6xx", fallback("Adreno 699"))
        assertEquals("adreno-7xx", fallback("Adreno 700"))
        assertEquals("adreno-7xx", fallback("Adreno 799"))
        assertEquals("adreno-8xx", fallback("Adreno 800"))
        assertNull("below 600 there is no profile to claim", fallback("Adreno 540"))
        assertNull("a number past the 8xx family is not guessed at", fallback("Adreno 900"))
    }

    @Test
    fun malformedAndForeignNamesDoNotMatch() {
        assertNull(fallback("Adreno"))
        assertNull(fallback("Adreno 6xx"))
        assertNull(fallback("Mali-G57 MC2"))
        assertNull(fallback("PowerVR Rogue GE8320"))
        assertNull(fallback("SwiftShader"))
        assertNull(fallback(""))
    }

    @Test
    fun theFallbackOnlyRunsAfterExactNameVendorAndDeviceId() {
        val profiles = shipped()
        // An exact name still wins for the measured part.
        assertEquals("adreno-650", GpuProfiles.match(profiles, GpuProfiles.Identity(20803, 0, "Adreno (TM) 650"))?.id)
        // A device id wins over a name that would also match.
        val text = document(
            """{"id":"generic","settings":{}}""",
            """{"id":"by-id","deviceIds":[7],"settings":{}}""",
            """{"id":"adreno-6xx","names":["Adreno 6"],"settings":{}}""",
        )
        assertEquals("by-id", GpuProfiles.match(GpuProfiles.parse(text)!!, GpuProfiles.Identity(20803, 7, "Adreno 660"))?.id)
        // Unknown Adreno now gets a family profile, not generic.
        assertEquals("adreno-7xx", GpuProfiles.match(profiles, GpuProfiles.Identity(20803, 0, "Adreno (TM) 740"))?.id)
        assertEquals("adreno-6xx", GpuProfiles.match(profiles, GpuProfiles.Identity(20803, 0, "Adreno 680"))?.id)
        // A vendor-only answer still comes before the fallback.
        assertEquals("xclipse", GpuProfiles.match(profiles, GpuProfiles.Identity(4098, 0, "Samsung Xclipse 940"))?.id)
        // Unknown parts still fall to generic.
        assertEquals("generic", GpuProfiles.match(profiles, GpuProfiles.Identity(9999, 0, "Unknown GPU"))?.id)
        assertEquals("generic", GpuProfiles.match(profiles, GpuProfiles.Identity(20803, 0, "Adreno"))?.id)
        // The vendor id alone must never hand an unknown Qualcomm part the 650 config.
        assertEquals("generic", GpuProfiles.match(profiles, GpuProfiles.Identity(20803, 0, "Qualcomm unknown"))?.id)
    }

    // ---- the corrected entries -------------------------------------------------

    @Test
    fun theShippedDatabaseKeepsTheMeasuredProfileFirstAndUnchanged() {
        val list = shipped()
        val adreno = list.first { it.id == "adreno-650" }
        assertFalse("adreno-650 stays measured", adreno.unverified)
        assertEquals(75, adreno.settings.sceneScalePercent)
        assertEquals(false, adreno.settings.fsr)
        assertEquals(60, adreno.settings.fpsLimit)
        assertEquals(2, adreno.settings.crowdLevel)
        assertEquals(true, adreno.settings.shadows)
        assertNull("no profile claims a measured sun-shadow setting", adreno.settings.sunShadow)
        assertEquals("adreno-650", list[1].id)
    }

    @Test
    fun maliG52NoLongerDisablesTheCrowdOrTheVertexShadowBuffer() {
        val g52 = shipped().first { it.id == "mali-g52" }
        assertNull("the crowd level is the player's choice", g52.settings.crowdLevel)
        assertNull("the vertex shadow buffer is the player's choice", g52.settings.shadows)
        assertEquals(50, g52.settings.sceneScalePercent)
        assertEquals(30, g52.settings.fpsLimit)
        assertTrue("it is still marked unverified", g52.unverified)
        assertTrue(g52.note.isNotEmpty())
    }

    @Test
    fun powerVrIsADocumentedFallbackWithNoInventedValues() {
        val pv = shipped().first { it.id == "powervr" }
        assertTrue("it states nothing", pv.settings.empty)
        assertTrue(pv.note.contains("fallback"))
        assertEquals("powervr", GpuProfiles.match(shipped(), GpuProfiles.Identity(4112, 0, "PowerVR Rogue GE8320"))?.id)
    }

    @Test
    fun everyProfileStillSaysHowSureItIs() {
        for (profile in shipped()) {
            if (!profile.settings.empty && profile.unverified) {
                assertTrue("${profile.id} is unverified but carries no note", profile.note.isNotEmpty())
            }
        }
    }

    @Test
    fun anUnknownDatabaseStillFallsBackToGenericAndTheStoredValues() {
        val routed = GpuRouter.resolve(null, stored)
        assertEquals(stored, routed)
        val broken = GpuProfiles.parse("{\"profiles\":[]}")
        assertNull(broken)
        assertEquals("the stored values survive a broken database", stored, GpuRouter.resolve(null, stored))
    }

    @Test
    fun overridesStillOutrankAProfile() {
        val text = document(
            """{"id":"generic","settings":{}}""",
            """{"id":"p","settings":{"sunShadow":true,"sceneScalePercent":60}}""",
        )
        val profile = GpuProfiles.parse(text)!!.first { it.id == "p" }
        val routed = GpuRouter.resolve(
            profile, stored,
            overrides = GpuProfiles.Overrides(sceneScalePercent = 100),
        )
        assertEquals("the player's scene override wins", 100, routed.sceneScalePercent)
        assertTrue("there is no sunShadow override, so the profile's value applies", routed.sunShadow)
    }
}

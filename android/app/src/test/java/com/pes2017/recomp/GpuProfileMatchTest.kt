package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The GPU profile database (P3-T02): the matching order, the unverified flag, and
 * a loader that must never be the reason the settings screen fails to open.
 */
class GpuProfileMatchTest {

    private fun document(vararg profiles: String) =
        """{"version":1,"profiles":[${profiles.joinToString(",")}]}"""

    private val generic = """{"id":"generic","settings":{}}"""

    @Test
    fun theShippedDatabaseIsVersionedAndHasAGenericProfile() {
        val file = listOf(
            File("src/main/assets/gpu_profiles.json"),
            File("android/app/src/main/assets/gpu_profiles.json"),
        ).firstOrNull { it.isFile } ?: error("cannot find the GPU profile asset")

        val profiles = GpuProfiles.parse(file.readText())
        assertNotNull("the shipped gpu_profiles.json does not parse", profiles)
        val list = profiles!!
        assertTrue("the database is empty", list.isNotEmpty())
        assertEquals("exactly one generic profile", 1, list.count { it.id == GpuProfiles.GENERIC })
        assertEquals("profile ids are unique", list.size, list.map { it.id }.toSet().size)
        assertTrue("the generic profile overrides nothing", list.first { it.id == GpuProfiles.GENERIC }.settings.empty)
        // Every profile that overrides something must say how sure it is.
        for (profile in list) {
            if (!profile.settings.empty && profile.unverified) {
                assertTrue("${profile.id} is unverified but carries no note", profile.note.isNotEmpty())
            }
        }
    }

    @Test
    fun theDeviceIdWinsOverANameAndAVendor() {
        val text = document(
            generic,
            """{"id":"by-vendor","vendorId":20803,"settings":{}}""",
            """{"id":"by-name","names":["Adreno (TM) 650"],"settings":{}}""",
            """{"id":"by-id","deviceIds":[1234567],"vendorId":20803,"settings":{}}""",
        )
        val profiles = GpuProfiles.parse(text)!!
        val hit = GpuProfiles.match(profiles, GpuProfiles.Identity(20803, 1234567, "Adreno (TM) 650"))
        assertEquals("by-id", hit?.id)
    }

    @Test
    fun aNameSubstringMatchesAndTheFirstProfileInTheFileWins() {
        val text = document(
            generic,
            """{"id":"mali-g57","names":["Mali-G57"],"settings":{}}""",
            """{"id":"mali-g57-mc2","names":["Mali-G57 MC2"],"settings":{}}""",
        )
        val profiles = GpuProfiles.parse(text)!!
        // The driver reports "Mali-G57 MC2"; the broader entry comes first.
        val hit = GpuProfiles.match(profiles, GpuProfiles.Identity(5045, 0, "Mali-G57 MC2"))
        assertEquals("mali-g57", hit?.id)
    }

    @Test
    fun theVendorIsTheLastResortBeforeGeneric() {
        val text = document(
            generic,
            """{"id":"powervr","vendorId":4112,"settings":{}}""",
        )
        val profiles = GpuProfiles.parse(text)!!
        assertEquals("powervr", GpuProfiles.match(profiles, GpuProfiles.Identity(4112, 0, "PowerVR Rogue GE8320"))?.id)
        assertEquals("generic", GpuProfiles.match(profiles, GpuProfiles.Identity(4318, 0, "Unknown GPU"))?.id)
    }

    @Test
    fun aDeviceIdOnTheGenericProfileStillWins() {
        val text = document(
            """{"id":"generic","settings":{}}""",
            """{"id":"exact","deviceIds":[42],"settings":{}}""",
        )
        val profiles = GpuProfiles.parse(text)!!
        assertEquals("exact", GpuProfiles.match(profiles, GpuProfiles.Identity(0, 42, ""))?.id)
    }

    @Test
    fun noGenericProfileMeansNoAnswer() {
        val text = document("""{"id":"adreno","vendorId":20803,"settings":{}}""")
        val profiles = GpuProfiles.parse(text)!!
        assertNull("nothing matched and there is no generic entry", GpuProfiles.match(profiles, GpuProfiles.Identity(1, 2, "x")))
        assertNull("a null database matches nothing", GpuProfiles.match(null, GpuProfiles.Identity(20803, 0, "Adreno")))
    }

    @Test
    fun anUnusableDocumentIsNullRatherThanAnException() {
        assertNull("no JSON", GpuProfiles.parse(null))
        assertNull("not JSON", GpuProfiles.parse("{"))
        assertNull("empty", GpuProfiles.parse(""))
        assertNull("no version", GpuProfiles.parse("""{"profiles":[]}"""))
        assertNull("a newer schema is not guessed at", GpuProfiles.parse("""{"version":2,"profiles":[]}"""))
        assertNull("no profiles array", GpuProfiles.parse("""{"version":1}"""))
        assertNull("profiles is not an array", GpuProfiles.parse("""{"version":1,"profiles":{}}"""))
    }

    @Test
    fun oneBrokenEntryDoesNotTakeTheDatabaseWithIt() {
        val text = document(
            generic,
            """{"names":["no id"]}""",
            """{"id":"ok","vendorId":20803,"settings":{}}""",
        )
        val profiles = GpuProfiles.parse(text)!!
        assertEquals(listOf(GpuProfiles.GENERIC, "ok"), profiles.map { it.id })
    }

    @Test
    fun settingsAreNullableAndAFieldLeftOutIsNotOverridden() {
        val text = document(
            generic,
            """{"id":"partial","vendorId":20803,"unverified":false,"settings":{"fpsLimit":30,"fsr":true}}""",
        )
        val partial = GpuProfiles.parse(text)!!.first { it.id == "partial" }
        assertFalse(partial.unverified)
        assertEquals(30, partial.settings.fpsLimit!!)
        assertEquals(true, partial.settings.fsr!!)
        assertNull("a field the profile does not state", partial.settings.sceneScalePercent)
        assertNull(partial.settings.crowdLevel)
        assertNull(partial.settings.shadows)
        assertFalse("it does state something", partial.settings.empty)
    }

    @Test
    fun aSettingsValueOfTheWrongTypeIsIgnoredRatherThanThrown() {
        val text = document(
            generic,
            """{"id":"typo","settings":{"fpsLimit":"thirty","crowdLevel":"half","maxAniso":2}}""",
        )
        val typo = GpuProfiles.parse(text)!!.first { it.id == "typo" }
        assertNull("a string where a number was meant", typo.settings.fpsLimit)
        assertNull("crowdLevel given a string", typo.settings.crowdLevel)
        assertEquals("the readable field still loads", 2, typo.settings.maxAniso!!)
    }

    @Test
    fun unverifiedIsTheDefaultBecauseAnUnmarkedEntryIsAnUncheckedClaim() {
        val text = document(generic, """{"id":"bare","vendorId":1,"settings":{}}""")
        assertTrue(GpuProfiles.parse(text)!!.first { it.id == "bare" }.unverified)
    }

    @Test
    fun aVendorArrayIsAcceptedAsWellAsASingleVendor() {
        val text = document(
            generic,
            """{"id":"multi","vendorIds":[20803,5045],"settings":{}}""",
        )
        val profiles = GpuProfiles.parse(text)!!
        assertEquals("multi", GpuProfiles.match(profiles, GpuProfiles.Identity(5045, 0, ""))?.id)
        assertEquals("multi", GpuProfiles.match(profiles, GpuProfiles.Identity(20803, 0, ""))?.id)
        assertEquals("generic", GpuProfiles.match(profiles, GpuProfiles.Identity(4112, 0, ""))?.id)
    }
}

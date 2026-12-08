package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The capability router (P3-T03): a profile overrides what it states and nothing
 * else, and no profile at all is the same run the build had before the router.
 */
class GpuRouterTest {

    private val stored = GpuRouter.Values(
        sceneScalePercent = 100,
        multisampling = true,
        fsr = false,
        fpsLimit = 60,
        lowMemory = false,
        heatScale = false,
        loadScale = false,
        maxAniso = 4,
        crowdLevel = 2,
        shadows = true,
    )

    private fun profile(vararg settings: Pair<String, Any>) = GpuProfiles.Profile(
        id = "test",
        unverified = false,
        settings = GpuProfiles.parse(
            """{"version":1,"profiles":[{"id":"test","settings":{
               ${settings.joinToString(",") { "\"${it.first}\":${it.second}" }}
            }}]}""",
        )!!.first().settings,
    )

    @Test
    fun noProfileLeavesEveryStoredValueAlone() {
        assertEquals(stored, GpuRouter.resolve(null, stored))
        // And a profile that states nothing is the same answer as none at all.
        assertEquals(stored, GpuRouter.resolve(GpuProfiles.Profile(id = "generic"), stored))
    }

    @Test
    fun aStatedFieldWinsAndAnUnstatedOneDoesNot() {
        val routed = GpuRouter.resolve(
            profile("fpsLimit" to 30, "fsr" to true),
            stored,
        )
        assertEquals(30, routed.fpsLimit)
        assertTrue(routed.fsr)
        // Everything the profile did not state is exactly what the player had.
        assertEquals(stored.copy(fpsLimit = 30, fsr = true), routed)
    }

    @Test
    fun everyStatedFieldIsCarried() {
        val routed = GpuRouter.resolve(
            profile(
                "sceneScalePercent" to 50,
                "multisampling" to false,
                "fsr" to true,
                "fpsLimit" to 30,
                "lowMemory" to true,
                "heatScale" to true,
                "loadScale" to true,
                "maxAniso" to 2,
                "crowdLevel" to 0,
                "shadows" to false,
            ),
            stored,
        )
        assertEquals(
            GpuRouter.Values(
                sceneScalePercent = 50, multisampling = false, fsr = true, fpsLimit = 30,
                lowMemory = true, heatScale = true, loadScale = true, maxAniso = 2,
                crowdLevel = 0, shadows = false,
            ),
            routed,
        )
    }

    @Test
    fun theRouterLineNamesTheProfileAndTheValuesThatWereSent() {
        val line = GpuRouter.log(profile("fpsLimit" to 30), stored.copy(fpsLimit = 30))
        assertTrue("the id is in the record: $line", line.contains("profile=test"))
        assertTrue("a verified profile says so", line.contains("unverified=0"))
        assertTrue(line.contains("fps=30"))
        assertTrue(line.contains("scene=100"))
        assertTrue(line.contains("shadows=1"))
        assertFalse("one line, so the log's repeat counting is not defeated", line.contains('\n'))
    }

    @Test
    fun noProfileIsACompleteAnswerOnItsOwn() {
        val line = GpuRouter.log(null, stored)
        assertTrue(line.contains("profile=none"))
        // "none" is not a claim that the device is unverified: nothing was claimed.
        assertTrue(line.contains("unverified=1"))
        assertTrue(line.contains("scene=100"))
    }

    @Test
    fun anUnverifiedProfileSaysSoInTheRecord() {
        val unverified = GpuProfiles.Profile(id = "mali-g57", unverified = true)
        assertTrue(GpuRouter.log(unverified, stored).contains("unverified=1"))
    }
}

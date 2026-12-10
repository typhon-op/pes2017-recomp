package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The router's defaults (P3-T05): the order the layers are applied in, what
 * economy mode is allowed to do, and that an override or a reset changes exactly
 * one thing.
 *
 * Layer order, least to most specific: the stored preference, economy mode, the
 * matched profile, the player's own overrides.
 */
class CapabilityDefaultsTest {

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
    fun economyModeIsFourGigabytesAndAnUnknownDeviceIsNot() {
        assertTrue(GpuRouter.economy(2048))
        assertTrue("exactly 4 GB is economy", GpuRouter.economy(4096))
        assertFalse(GpuRouter.economy(4097))
        assertFalse(GpuRouter.economy(8192))
        assertFalse("a probe that answered nothing is not a 4 GB phone", GpuRouter.economy(0))
        assertFalse(GpuRouter.economy(-1))
    }

    @Test
    fun economyModeLowersAndNeverRaises() {
        val lowered = GpuRouter.resolve(null, stored, economy = true)
        assertEquals(50, lowered.sceneScalePercent)
        assertEquals(30, lowered.fpsLimit)
        assertEquals("A6: economy mode does not empty the stands", stored.crowdLevel, lowered.crowdLevel)
        assertFalse(lowered.multisampling)
        assertFalse(lowered.fsr)
        // Fields it has no opinion on are untouched.
        assertEquals(stored.heatScale, lowered.heatScale)
        assertEquals(stored.shadows, lowered.shadows)
        assertEquals(stored.maxAniso, lowered.maxAniso)

        // The player's cheaper choices stand: economy does not raise a 50% scene or a
        // 30 FPS limit back up.
        val cheap = stored.copy(sceneScalePercent = 50, fpsLimit = 30)
        assertEquals(cheap.copy(multisampling = false),
            GpuRouter.resolve(null, cheap, economy = true))
    }

    @Test
    fun theProfileOutranksEconomyModeAndAnOverrideOutranksTheProfile() {
        val matched = profile("sceneScalePercent" to 75, "fpsLimit" to 60)
        val routed = GpuRouter.resolve(matched, stored, economy = true)
        assertEquals("a profile is about this GPU, so it beats the RAM rule", 75, routed.sceneScalePercent)
        assertEquals(60, routed.fpsLimit)
        // The parts the profile does not state still come from economy mode.
        assertEquals("the crowd is the player's own", stored.crowdLevel, routed.crowdLevel)

        val overridden = GpuRouter.resolve(
            matched,
            stored,
            overrides = GpuProfiles.Overrides.parse("scene=100"),
            economy = true,
        )
        assertEquals("the player is the most specific thing there is", 100, overridden.sceneScalePercent)
        assertEquals("the rest is still the profile's", 60, overridden.fpsLimit)
    }

    @Test
    fun overridingOneFieldLeavesTheOthersProfileDriven() {
        val matched = profile("fpsLimit" to 30, "maxAniso" to 2, "crowdLevel" to 1)
        val routed = GpuRouter.resolve(matched, stored, overrides = GpuProfiles.Overrides.parse("fps=45"))
        assertEquals(45, routed.fpsLimit)
        assertEquals(2, routed.maxAniso)
        assertEquals(1, routed.crowdLevel)
    }

    @Test
    fun resettingToAutomaticIsTheSameRunAsNeverHavingOverridden() {
        val matched = profile("fpsLimit" to 30, "maxAniso" to 2)
        val automatic = GpuRouter.resolve(matched, stored, overrides = GpuProfiles.Overrides())
        val reset = GpuRouter.resolve(matched, stored, overrides = GpuProfiles.Overrides.parse(""))
        assertEquals(automatic, reset)
        assertTrue(GpuProfiles.Overrides.parse("").empty)
    }

    @Test
    fun anOverrideListRoundTripsAndDropsWhatItCannotRead() {
        val overrides = GpuProfiles.Overrides(
            sceneScalePercent = 50,
            multisampling = false,
            fsr = true,
            fpsLimit = 30,
            lowMemory = true,
            heatScale = true,
            loadScale = false,
            maxAniso = 2,
            crowdLevel = 1,
            shadows = false,
        )
        assertEquals(overrides, GpuProfiles.Overrides.parse(overrides.encode()))
        assertEquals(
            "junk and wrong types cost one pair, not the list",
            GpuProfiles.Overrides(fpsLimit = 45),
            GpuProfiles.Overrides.parse("fps=45;scene=wide;garbage;=1;msaa=maybe"),
        )
        assertTrue(GpuProfiles.Overrides.parse(null).empty)
        assertTrue(GpuProfiles.Overrides.parse("   ").empty)
    }

    @Test
    fun theLogSaysWhetherEconomyModeWasOn() {
        assertTrue(GpuRouter.log(null, stored, economy = true).contains("economy=1"))
        assertTrue(GpuRouter.log(null, stored).contains("economy=0"))
    }
}

package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A15: the second panel reports what the run will actually use, from the same
 * rules the run uses. The tests here are the four layers plus the two hold-back
 * rules that sit between the router and the switches.
 */
class ActiveSettingsTest {

    private val stored = GpuRouter.Values(
        sceneScalePercent = 75,
        multisampling = true,
        fsr = false,
        fpsLimit = 60,
        lowMemory = false,
        heatScale = false,
        loadScale = false,
        maxAniso = 4,
        crowdLevel = Prefs.ALL_CROWD,
        shadows = true,
    )

    private fun profile(vararg pairs: Pair<String, Int>) = GpuProfiles.Profile(
        id = "test",
        names = emptyList(),
        settings = GpuProfiles.Settings(
            fpsLimit = pairs.firstOrNull { it.first == "fpsLimit" }?.second,
            crowdLevel = pairs.firstOrNull { it.first == "crowdLevel" }?.second,
            sceneScalePercent = pairs.firstOrNull { it.first == "scene" }?.second,
        ),
    )

    private fun read(
        profile: GpuProfiles.Profile? = null,
        overrides: GpuProfiles.Overrides = GpuProfiles.Overrides(),
        economy: Boolean = false,
        internalScale: Int = 100,
        explicit: Boolean = false,
        frameGeneration: Boolean = false,
        stretch: Boolean = false,
    ) = ActiveSettings.active(
        profile = profile,
        stored = stored,
        internalScalePercent = internalScale,
        stretchToScreen = stretch,
        sceneScaleExplicit = explicit,
        frameGeneration = frameGeneration,
        overrides = overrides,
        economy = economy,
    )

    @Test
    fun withNothingMatchingThePanelShowsTheStoredValues() {
        val active = read()
        assertEquals(60, active.frameLimit)
        assertEquals(100, active.internalScalePercent)
        assertEquals(Prefs.ALL_CROWD, active.crowdLevel)
        assertEquals(75, active.scenePercent)
        assertFalse(active.stretchToScreen)
    }

    @Test
    fun aProfileChangesTheValuesItStatesAndLeavesTheRest() {
        val active = read(profile = profile("fpsLimit" to 30, "crowdLevel" to Prefs.HALF_CROWD))
        assertEquals(30, active.frameLimit)
        assertEquals(Prefs.HALF_CROWD, active.crowdLevel)
        assertEquals("the scene is still the stored one", 75, active.scenePercent)
    }

    @Test
    fun economyModeLowersTheFrameLimitAndLeavesTheStandsAlone() {
        // A6: emptying the crowd is the Lowest preset's decision, not economy mode's.
        val active = read(economy = true)
        assertEquals(GpuRouter.ECONOMY_FPS_LIMIT, active.frameLimit)
        assertEquals(Prefs.ALL_CROWD, active.crowdLevel)
    }

    @Test
    fun thePlayersOwnOverrideBeatsTheProfile() {
        val active = read(
            profile = profile("fpsLimit" to 30),
            overrides = GpuProfiles.Overrides(fpsLimit = 120),
        )
        assertEquals(120, active.frameLimit)
    }

    @Test
    fun theSceneIsHeldAt100AboveOneXUntilThePlayerMovesIt() {
        // A preset's percentage is calibrated at 1x, and the default 2x must render
        // what it always did -- the rule GameActivity applies, now stated once.
        assertEquals(100, read(internalScale = 200).scenePercent)
        assertEquals(75, read(internalScale = 200, explicit = true).scenePercent)
        // At and below 1x the rule does not apply.
        assertEquals(75, read(internalScale = 100).scenePercent)
        assertEquals(75, read(internalScale = 50).scenePercent)
    }

    @Test
    fun theFrameLimitSwitchSendsNothingFor60AndTheStoredNumberOtherwise() {
        assertEquals("", ActiveSettings.fpsSwitch(frameGeneration = false, fpsLimit = 60))
        assertEquals("30", ActiveSettings.fpsSwitch(frameGeneration = false, fpsLimit = 30))
        // A11: 120 is the 2x output -- it turns frame generation on and leaves
        // the limit at the console's 60 (E7's guard requires exactly that).
        assertEquals("", ActiveSettings.fpsSwitch(frameGeneration = false, fpsLimit = 120))
        assertTrue(ActiveSettings.offeredLimits(true).contains(120))
        assertFalse(ActiveSettings.offeredLimits(false).contains(120))
        assertTrue(ActiveSettings.panelSupports120(floatArrayOf(60f, 120f)))
        assertFalse(ActiveSettings.panelSupports120(floatArrayOf(60f, 90f)))
        // Frame generation pins 30 whatever is stored, and the panel says so.
        assertEquals("30", ActiveSettings.fpsSwitch(frameGeneration = true, fpsLimit = 60))
        assertEquals(30, read(frameGeneration = true).frameLimit)
        assertEquals(120, ActiveSettings.fpsInForce(frameGeneration = false, fpsLimit = 120))
    }

    @Test
    fun theInternalScaleIsOneOfTheRuntimesOwnSteps() {
        // A saved percentage off the ladder becomes the next step up, as the pages do it.
        assertEquals(150, read(internalScale = 133).internalScalePercent)
        assertEquals(150, read(internalScale = 150).internalScalePercent)
        assertEquals(50, read(internalScale = 0).internalScalePercent)
    }

    @Test
    fun thePanelLabelsACrowdLevelAndATemperatureTarget() {
        assertEquals(R.string.image_crowd_full, ActiveSettings.crowdLabel(Prefs.ALL_CROWD))
        assertEquals(R.string.image_crowd_half, ActiveSettings.crowdLabel(Prefs.HALF_CROWD))
        assertEquals(R.string.image_crowd_none, ActiveSettings.crowdLabel(Prefs.NO_CROWD))
        assertEquals(R.string.image_temp_off, ActiveSettings.temperatureLabel(0))
        assertEquals(R.string.image_temp_42, ActiveSettings.temperatureLabel(42))
        assertEquals(R.string.image_temp_40, ActiveSettings.temperatureLabel(40))
        assertEquals(R.string.image_temp_38, ActiveSettings.temperatureLabel(38))
    }

    @Test
    fun stretchToScreenIsReportedAsStored() {
        assertTrue(read(stretch = true).stretchToScreen)
    }
}

package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The IMAGE presets (P2-T01): the numbers behind the names.
 *
 * A preset is only a name for the preferences the app already had, so what has
 * to hold is the arithmetic — the percentages the runtime accepts, the device's
 * own height, and which preset a stored percentage belongs to.
 */
class ImagePresetsTest {

    @Test
    fun theFixedPresetsAreTheConsoleFrameInQuarterSteps() {
        assertEquals(50, ImagePresets.setting(ImagePresets.P360, 2400).renderPercent)
        assertEquals(75, ImagePresets.setting(ImagePresets.P540, 2400).renderPercent)
        assertEquals(100, ImagePresets.setting(ImagePresets.P720, 2400).renderPercent)
    }

    @Test
    fun nativeIsTheScreensOwnHeightAsAPercentageOf720() {
        assertEquals(150, ImagePresets.setting(ImagePresets.NATIVE, 1080).renderPercent)
        assertEquals(290, ImagePresets.setting(ImagePresets.NATIVE, 2090).renderPercent)
    }

    @Test
    fun aVeryTallScreenIsClampedToTheRuntimesCeiling() {
        // 2160 / 720 = 300%; 2400 would be 333% and the runtime has no such step.
        assertEquals(300, ImagePresets.setting(ImagePresets.NATIVE, 2160).renderPercent)
        assertEquals(300, ImagePresets.setting(ImagePresets.NATIVE, 3200).renderPercent)
    }

    @Test
    fun aTinyScreenIsClampedToTheRuntimesFloor() {
        assertEquals(50, ImagePresets.setting(ImagePresets.NATIVE, 320).renderPercent)
    }

    @Test
    fun onlyScreenAsksTheCompositorToFillTheDisplay() {
        assertTrue(ImagePresets.setting(ImagePresets.SCREEN, 1080).stretch)
        assertFalse(ImagePresets.setting(ImagePresets.P720, 1080).stretch)
        assertFalse(ImagePresets.setting(ImagePresets.NATIVE, 1080).stretch)
    }

    @Test
    fun theBufferIsAlwaysFullSizeBecauseTheEngineDoesTheScaling() {
        for (preset in 0 until ImagePresets.COUNT) {
            assertEquals(1f, ImagePresets.setting(preset, 1080).bufferScale, 0.0001f)
        }
    }

    @Test
    fun onlyTheStepValuesMatchANamedPreset() {
        assertEquals(ImagePresets.P360, ImagePresets.nearest(50))
        assertEquals(ImagePresets.P540, ImagePresets.nearest(75))
        assertEquals(ImagePresets.P720, ImagePresets.nearest(100))
        // The slider's other steps are deliberately nobody's preset.
        assertEquals(-1, ImagePresets.nearest(125))
        assertEquals(-1, ImagePresets.nearest(60))
    }
}

package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings > Display > Screen scaling: the two values, the default an install
 * with nothing stored gets, and what each one sends the runtime.
 *
 * Issue #8 is the case that was missing. "Widescreen (fill the screen)" was
 * Preserve under another name and only ever filled a screen *wider* than 16:9,
 * so on a tablet -- 4:3 or 16:10, narrower than the console's picture -- it did
 * nothing and the bars stayed. Stretch to fill screen is the option that fills
 * that panel, and these are the rules that make it reach the presenter.
 */
class ScreenScalingTest {

    @Test
    fun preserveIsWhatAnInstallThatNeverChoseGets() {
        assertEquals(ScreenScaling.PRESERVE, ScreenScaling.normalize(null))
        assertEquals(ScreenScaling.PRESERVE, ScreenScaling.normalize(""))
        assertEquals(ScreenScaling.PRESERVE, ScreenScaling.normalize("preserve"))
    }

    @Test
    fun aValueThisBuildDoesNotKnowIsTheDefaultRatherThanACrashInTheMenu() {
        for (unknown in listOf("STRETCH", "stretched", "fill", "1", " Preserve ")) {
            assertEquals("unknown \"$unknown\"", ScreenScaling.PRESERVE, ScreenScaling.normalize(unknown))
        }
    }

    @Test
    fun stretchIsItsOwnValue() {
        assertEquals(ScreenScaling.STRETCH, ScreenScaling.normalize(ScreenScaling.STRETCH))
        assertEquals(2, ScreenScaling.VALUES.size)
        assertEquals(listOf(ScreenScaling.PRESERVE, ScreenScaling.STRETCH), ScreenScaling.VALUES)
    }

    @Test
    fun theRuntimeIsToldTheStretchAndNothingElse() {
        // PES17_SCALING: "stretch" fills the screen; unset is the runtime's own
        // default, which is Preserve. Every other switch in the app clears to ""
        // rather than writing the default out, so a runtime that gains a third
        // policy later still decides for itself what an untouched setting means.
        assertEquals("", ScreenScaling.option(null))
        assertEquals("", ScreenScaling.option(ScreenScaling.PRESERVE))
        assertEquals("stretch", ScreenScaling.option(ScreenScaling.STRETCH))
    }

    @Test
    fun onlyPreserveWidensTheCameras() {
        // PES17_ASPECT is how Preserve fills a screen wider than 16:9. A
        // stretched frame is the panel's shape already, so widening it as well
        // would stretch the pitch twice and leave it distorted in both axes.
        assertTrue(ScreenScaling.widensCameras(ScreenScaling.PRESERVE))
        assertFalse(ScreenScaling.widensCameras(ScreenScaling.STRETCH))
        assertTrue(ScreenScaling.widensCameras(null))
    }

    @Test
    fun anInstallThatHadWidescreenOffKeepsItsSixteenByNinePicture() {
        // The old switch defaulted to on, so its key exists only once a player
        // turned it off, and that player asked for 16:9 with bars at the sides
        // rather than widened cameras. Preserve must keep that picture: no
        // PES17_ASPECT, so the presenter letterboxes as it always did here.
        assertFalse(ScreenScaling.widensCameras(ScreenScaling.PRESERVE, widescreenOff = true))
        assertTrue(ScreenScaling.widensCameras(ScreenScaling.PRESERVE, widescreenOff = false))
        assertTrue(ScreenScaling.widensCameras(null, widescreenOff = false))
        // Stretch is unaffected by it: nothing is widened under stretch anyway,
        // and choosing Stretch drops the old key (Prefs.screenScaling).
        assertFalse(ScreenScaling.widensCameras(ScreenScaling.STRETCH, widescreenOff = false))
        assertFalse(ScreenScaling.widensCameras(ScreenScaling.STRETCH, widescreenOff = true))
    }

    @Test
    fun theOldPictureIsNotAChoiceTheTwoValuesCanShow() {
        // Preserve is what the legacy state reads as -- index 0, so a radio group
        // preselecting it would show it checked while the picture is the 16:9
        // one, and a checked radio swallows its tap. That was a dead end: no way
        // back to the widened picture. Settings preselects nothing for those
        // installs and takes the tap on each button itself (SettingsActivity),
        // which this pins from the policy side.
        assertEquals(0, ScreenScaling.indexOf(null))
        assertTrue(ScreenScaling.widensCameras(ScreenScaling.PRESERVE))
        assertFalse(ScreenScaling.widensCameras(ScreenScaling.PRESERVE, widescreenOff = true))
    }

    @Test
    fun theRadioGroupShowsTheStoredValue() {
        assertEquals(0, ScreenScaling.indexOf(ScreenScaling.PRESERVE))
        assertEquals(1, ScreenScaling.indexOf(ScreenScaling.STRETCH))
        assertEquals(0, ScreenScaling.indexOf(null))
        assertEquals(0, ScreenScaling.indexOf("nonsense"))
    }
}

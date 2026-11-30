package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings > Display > Screen scaling: the three values, the default an install
 * with nothing stored gets, the picture an old-Widescreen install keeps, and
 * what each value sends the runtime.
 *
 * Issue #8 is the case that was missing. "Widescreen (fill the screen)" was
 * Preserve under another name and only ever filled a screen *wider* than 16:9,
 * so on a tablet -- 4:3 or 16:10, narrower than the console's picture -- it did
 * nothing and the bars stayed. Stretch to fill screen is the option that fills
 * that panel, and these are the rules that make it reach the presenter.
 *
 * Keep 16:9 is the other half. An install that had the old switch turned off
 * asked for the 16:9 picture with bars at the sides, and that used to be a
 * state the page could not show: it read as Preserve, so Preserve was checked
 * while the picture was not Preserve's, and a already-checked radio swallowed
 * the tap that would have got the old picture back. It is one of the three
 * values now ([ScreenScaling.migrated]), so Settings shows it selected and
 * leaving it is an ordinary change.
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
        for (unknown in listOf("STRETCH", "FIT", "stretched", "fill", "1", " Preserve ")) {
            assertEquals("unknown \"$unknown\"", ScreenScaling.PRESERVE, ScreenScaling.normalize(unknown))
        }
    }

    @Test
    fun allThreeValuesAreTheirOwn() {
        assertEquals(ScreenScaling.FIT, ScreenScaling.normalize(ScreenScaling.FIT))
        assertEquals(ScreenScaling.STRETCH, ScreenScaling.normalize(ScreenScaling.STRETCH))
        assertEquals(3, ScreenScaling.VALUES.size)
        assertEquals(
            listOf(ScreenScaling.PRESERVE, ScreenScaling.FIT, ScreenScaling.STRETCH),
            ScreenScaling.VALUES,
        )
    }

    @Test
    fun theRuntimeIsToldEachValueAndPreserveBySilence() {
        // PES17_SCALING: "fit" keeps the console's 16:9 picture, "stretch" fills
        // the screen, and unset is the runtime's own default, which is Preserve.
        // Every other switch in the app clears to "" rather than writing the
        // default out, so a runtime that gains a policy later still decides for
        // itself what an untouched setting means.
        assertEquals("", ScreenScaling.option(null))
        assertEquals("", ScreenScaling.option(ScreenScaling.PRESERVE))
        assertEquals("fit", ScreenScaling.option(ScreenScaling.FIT))
        assertEquals("stretch", ScreenScaling.option(ScreenScaling.STRETCH))
    }

    @Test
    fun onlyPreserveWidensTheCameras() {
        // PES17_ASPECT is how Preserve fills a screen wider than 16:9. Keep 16:9
        // asks for the console's picture on purpose, and a stretched frame is
        // the panel's shape already, so widening either would undo the choice.
        assertTrue(ScreenScaling.widensCameras(ScreenScaling.PRESERVE))
        assertTrue(ScreenScaling.widensCameras(null))
        assertFalse(ScreenScaling.widensCameras(ScreenScaling.FIT))
        assertFalse(ScreenScaling.widensCameras(ScreenScaling.STRETCH))
    }

    @Test
    fun anInstallThatHadWidescreenOffReadsAsKeepSixteenByNine() {
        // The old switch defaulted to on, so its key exists only once a player
        // turned it off, and that player asked for 16:9 with bars at the sides
        // rather than widened cameras. That is Keep 16:9, so it is the option
        // the page shows selected -- a picture the player can see and change.
        assertEquals(ScreenScaling.FIT, ScreenScaling.migrated(null, widescreenOff = true))
        assertEquals(ScreenScaling.FIT, ScreenScaling.migrated("", widescreenOff = true))
        assertEquals(ScreenScaling.PRESERVE, ScreenScaling.migrated(null, widescreenOff = false))
    }

    @Test
    fun anExplicitChoiceOutranksTheOldSwitch() {
        // Prefs.screenScaling removes the old key when it is written, so the two
        // should never meet -- but a stored value is the player speaking, and it
        // wins even if a stale key survives (restored backup, an old process).
        for (value in ScreenScaling.VALUES) {
            assertEquals(value, ScreenScaling.migrated(value, widescreenOff = true))
            assertEquals(value, ScreenScaling.migrated(value, widescreenOff = false))
        }
    }

    @Test
    fun theOldPictureIsAChoiceTheRadioCanShow() {
        // The point of the third value: the picture a legacy install has is a
        // value its radio can check, so the group is never left blank and no
        // button needs its own tap listener. Preserve is a different index, so
        // tapping it is a change like any other.
        val legacy = ScreenScaling.migrated(null, widescreenOff = true)
        assertEquals(1, ScreenScaling.indexOf(legacy))
        assertEquals(1, ScreenScaling.indexOf(ScreenScaling.FIT))
        assertEquals(0, ScreenScaling.indexOf(ScreenScaling.PRESERVE))
        assertTrue(ScreenScaling.indexOf(legacy) != ScreenScaling.indexOf(ScreenScaling.PRESERVE))
        // And it still sends the legacy picture: no aspect, a letterbox.
        assertFalse(ScreenScaling.widensCameras(legacy))
        assertEquals("fit", ScreenScaling.option(legacy))
    }

    @Test
    fun theRadioGroupShowsTheStoredValue() {
        assertEquals(0, ScreenScaling.indexOf(ScreenScaling.PRESERVE))
        assertEquals(1, ScreenScaling.indexOf(ScreenScaling.FIT))
        assertEquals(2, ScreenScaling.indexOf(ScreenScaling.STRETCH))
        assertEquals(0, ScreenScaling.indexOf(null))
        assertEquals(0, ScreenScaling.indexOf("nonsense"))
    }
}

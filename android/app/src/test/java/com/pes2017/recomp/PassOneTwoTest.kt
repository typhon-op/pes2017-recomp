package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pass button's tap pair: which tap carries the one-two, and when it plays.
 *
 * The shipped pass button's press is deferred for its down swipe (the player
 * switch), so the pair it completes cannot be played at the press; it waits for
 * the lift. A press that goes out at once still plays beside its own bit.
 */
class PassOneTwoTest {

    @Test
    fun theFirstTapOfAPairCarriesNothing() {
        val pass = PassOneTwo()
        assertNull("a first tap is just a pass", pass.press(1, 1_000L, deferred = true))
        assertFalse("and its lift owes no compound", pass.lift(1, 1_100L))
    }

    @Test
    fun aSecondDeferredTapOwesItsCompoundToItsLift() {
        // This is the shipped pad: pass with the player switch on its down
        // swipe, so the press holds nothing until its lift.
        val pass = PassOneTwo()
        pass.press(1, 1_000L, deferred = true)
        pass.lift(1, 1_100L)

        assertEquals(
            "the second tap completes the pair",
            PassOneTwo.Playback.ON_LIFT,
            pass.press(2, 1_250L, deferred = true),
        )
        assertTrue("its lift plays L1 + pass", pass.lift(2, 1_300L))
        assertFalse("and only that lift", pass.lift(2, 1_300L))
    }

    @Test
    fun aSecondTapSentAtOncePlaysBesideItsOwnBit() {
        // A pass button rebound so its down swipe is no longer the switch.
        val pass = PassOneTwo()
        pass.press(1, 1_000L, deferred = false)
        pass.lift(1, 1_100L)

        assertEquals(PassOneTwo.Playback.NOW, pass.press(1, 1_200L, deferred = false))
        assertFalse("nothing waits for that lift", pass.lift(1, 1_250L))
    }

    @Test
    fun aTapOutsideTheWindowStartsOver() {
        val pass = PassOneTwo()
        pass.press(1, 1_000L, deferred = true)
        pass.lift(1, 1_100L)

        assertNull("300 ms later is a first tap again", pass.press(1, 1_400L, deferred = true))
        assertFalse(pass.lift(1, 1_450L))
    }

    @Test
    fun aPairIsConsumedSoThreeTapsAreAPairAndASingle() {
        val pass = PassOneTwo()
        pass.press(1, 1_000L, deferred = true)
        pass.lift(1, 1_050L)
        assertEquals(PassOneTwo.Playback.ON_LIFT, pass.press(1, 1_100L, deferred = true))
        pass.lift(1, 1_150L)

        assertNull("the third tap is a single", pass.press(1, 1_200L, deferred = true))
    }

    @Test
    fun aCompletedPairDoesNotArmTheNextTap() {
        // The pair is used up by its own lift: arming a fresh window there would
        // turn three quick taps into two pairs.
        val pass = PassOneTwo()
        pass.press(1, 1_000L, deferred = true)
        pass.lift(1, 1_050L)
        assertEquals(PassOneTwo.Playback.ON_LIFT, pass.press(1, 1_100L, deferred = true))
        assertTrue(pass.lift(1, 1_150L))

        assertNull("a third tap right after the pair is a single", pass.press(1, 1_180L, deferred = true))
    }

    @Test
    fun resetDropsAnOwedCompound() {
        val pass = PassOneTwo()
        pass.press(1, 1_000L, deferred = true)
        pass.lift(1, 1_050L)
        assertEquals(PassOneTwo.Playback.ON_LIFT, pass.press(1, 1_100L, deferred = true))

        pass.reset()
        assertFalse("a pause plays nothing it owed", pass.lift(1, 1_150L))
        assertNull("and no pair is left half-made", pass.press(1, 1_500L, deferred = true))
    }
}

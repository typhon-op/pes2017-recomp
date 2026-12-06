package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HoldSwipeTest {

    @Test
    fun aStillFingerIsAPressNotAHold() {
        val swipe = HoldSwipe(10f)
        swipe.down(1, 100f, 100f)
        assertEquals(HoldSwipe.State.PENDING, swipe.move(1, 104f, 102f))
        assertTrue(swipe.passAllowed(1))
        assertEquals(HoldSwipe.State.NORMAL_PRESS, swipe.up(1))
    }

    @Test
    fun aLeftDragStartsTheHoldAndSuppressesThePass() {
        val swipe = HoldSwipe(10f)
        swipe.down(1, 100f, 100f)
        assertEquals(HoldSwipe.State.RT_HOLD, swipe.move(1, 84f, 102f))
        assertTrue(swipe.holds(1))
        assertFalse(swipe.passAllowed(1))
        assertEquals(HoldSwipe.State.RT_HOLD, swipe.up(1))
        assertFalse(swipe.holds(1))
    }

    @Test
    fun aMostlyVerticalDragIsNotTheHold() {
        val swipe = HoldSwipe(10f)
        swipe.down(1, 100f, 100f)
        assertEquals(HoldSwipe.State.PENDING, swipe.move(1, 92f, 70f))
    }

    @Test
    fun aShortWobbleIsNotTheHold() {
        val swipe = HoldSwipe(10f)
        swipe.down(1, 100f, 100f)
        assertEquals(HoldSwipe.State.PENDING, swipe.move(1, 94f, 100f))
    }

    @Test
    fun theHoldSurvivesTheTapGateAndDropsOnForget() {
        val swipe = HoldSwipe(10f)
        swipe.down(7, 0f, 0f)
        swipe.move(7, -20f, 0f)
        assertTrue(swipe.holding)
        swipe.up(7)
        swipe.forget(7)
        assertEquals(HoldSwipe.State.RELEASE, swipe.state(7))
    }

    @Test
    fun callIsTwoR2PressesAQuarterSecondApart() {
        val action = SwipeAction.call()
        assertTrue(action.bound)
        assertEquals(SwipeModifier.RT, action.modifier)
        val steps = SwipeSequence.steps(action)
        // Down, up, (250 ms later) down, up.
        assertEquals(4, steps.size)
        assertTrue(steps[0].rightTrigger)
        assertFalse(steps[1].rightTrigger)
        assertTrue(steps[2].rightTrigger)
        assertEquals(250L, steps[2].delayMs - steps[1].delayMs)
    }

    @Test
    fun thePassLeftSwipeHoldsR2ThroughTheDrag() {
        val left = SwipeAction.holdThrough(SwipeModifier.RT)
        assertTrue(left.bound)
        assertTrue(left.holdThrough)
        assertFalse(left.switchPlayer)
        // It is not a timed sequence: the thumb holds it and the lift releases it.
        assertTrue(SwipeSequence.steps(left).isEmpty())
    }
}

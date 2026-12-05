package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pass button's left swipe: R2 held for the whole gesture, and the pass
 * that must never be sent with it.
 *
 * Every case the request names is walked here on the state machine the overlay
 * uses, so the ordering is checked rather than assumed:
 *
 *  * a tap is an ordinary press and still sends the pass;
 *  * a hold of the button is still a hold of the button;
 *  * a short drag is not the swipe, and neither is a rightward or a diagonal one;
 *  * a recognised left swipe puts R2 down and stops the pass for the whole
 *    gesture, including the lift that ends it;
 *  * the trigger is released exactly once, on the lift, the cancel or the loss
 *    of the pointer, and a repeated swipe cannot leave it down.
 *
 * The press, move and lift ordering is the pipeline's (TouchOverlayView): the
 * button's own bit is withheld while the gesture is PENDING, so the pass cannot
 * be dispatched before the swipe is read -- the defect this replaces.
 */
class HoldSwipeTest {

    /** A thumb's landing, a few samples of travel, and a lift. */
    private class Gesture(
        val machine: HoldSwipe = HoldSwipe(thresholdPx = 40f),
        val pointer: Int = 7,
        val startX: Float = 500f,
        val startY: Float = 300f,
    ) {
        fun down() = machine.down(pointer, startX, startY)
        fun to(dx: Float, dy: Float) = machine.move(pointer, startX + dx, startY + dy)
        fun up() = machine.up(pointer)
    }

    @Test
    fun aTouchStartsPendingAndSendsNothing() {
        val g = Gesture()
        assertEquals(HoldSwipe.State.PENDING, g.down())
        assertEquals(HoldSwipe.State.PENDING, g.machine.state(g.pointer))
        assertFalse("nothing is held yet", g.machine.holds(g.pointer))
        assertTrue("the pass is not withheld yet", g.machine.passAllowed(g.pointer))
    }

    @Test
    fun aNormalTapIsANormalPress() {
        val g = Gesture()
        g.down()
        g.to(-3f, 2f)
        assertEquals(HoldSwipe.State.PENDING, g.machine.state(g.pointer))
        assertEquals("the lift is an ordinary press", HoldSwipe.State.NORMAL_PRESS, g.up())
        assertFalse(g.machine.holds(g.pointer))
        assertTrue("the pass is owed", g.machine.passAllowed(g.pointer))
    }

    @Test
    fun aHoldOfTheButtonIsStillAHoldOfTheButton() {
        val g = Gesture()
        g.down()
        // A thumb resting on the button: jitter, not travel.
        repeat(30) { g.to(it % 3 - 1f, 1f - it % 2) }
        assertEquals(HoldSwipe.State.PENDING, g.machine.state(g.pointer))
        assertEquals(HoldSwipe.State.NORMAL_PRESS, g.up())
        assertTrue(g.machine.passAllowed(g.pointer))
    }

    @Test
    fun aShortLeftMovementDoesNotActivateRt() {
        val g = Gesture()
        g.down()
        assertEquals(HoldSwipe.State.PENDING, g.to(-39f, 0f))
        assertFalse("under the travel threshold", g.machine.holds(g.pointer))
        assertEquals(HoldSwipe.State.NORMAL_PRESS, g.up())
        assertTrue(g.machine.passAllowed(g.pointer))
    }

    @Test
    fun aRecognisedLeftSwipeHoldsRtAndSuppressesThePass() {
        val g = Gesture()
        g.down()
        assertEquals(HoldSwipe.State.RT_HOLD, g.to(-40f, 0f))
        assertTrue("R2 is down", g.machine.holds(g.pointer))
        assertFalse("and the pass is not allowed", g.machine.passAllowed(g.pointer))
        assertEquals("the lift ends the hold", HoldSwipe.State.RT_HOLD, g.up())
        assertFalse("R2 is up", g.machine.holds(g.pointer))
        assertEquals(HoldSwipe.State.RELEASE, g.machine.state(g.pointer))
    }

    @Test
    fun aLongSwipeHoldStaysHeldThroughEverySample() {
        val g = Gesture()
        g.down()
        g.to(-60f, 0f)
        // The thumb keeps moving, wanders back towards the button, and turns:
        // the gesture is still the one it made, so R2 stays down.
        val samples = listOf(-90f to 4f, -70f to -20f, -20f to 0f, 0f to 0f, 30f to 40f)
        for ((dx, dy) in samples) {
            assertEquals(HoldSwipe.State.RT_HOLD, g.to(dx, dy))
            assertTrue("R2 stays down at $dx,$dy", g.machine.holds(g.pointer))
            assertFalse(g.machine.passAllowed(g.pointer))
        }
        assertEquals(HoldSwipe.State.RT_HOLD, g.up())
    }

    @Test
    fun theFingerReleaseReleasesExactlyOnce() {
        val g = Gesture()
        g.down()
        g.to(-80f, 0f)
        assertTrue(g.machine.holds(g.pointer))
        assertEquals(HoldSwipe.State.RT_HOLD, g.up())
        assertFalse("released", g.machine.holds(g.pointer))
        // A duplicated UP must not report a second hold, which is what would
        // send a second release to the title.
        assertEquals(HoldSwipe.State.NORMAL_PRESS, g.up())
        assertFalse("still up", g.machine.holds(g.pointer))
        assertFalse(g.machine.holding)
    }

    @Test
    fun actionCancelReleasesSafely() {
        val g = Gesture()
        g.down()
        g.to(-80f, -4f)
        assertTrue(g.machine.holds(g.pointer))
        assertTrue("the cancel did let go of a hold", g.machine.cancel(g.pointer))
        assertFalse(g.machine.holds(g.pointer))
        assertEquals(HoldSwipe.State.RELEASE, g.machine.state(g.pointer))
        assertFalse("a second cancel has nothing to release", g.machine.cancel(g.pointer))
        assertFalse(g.machine.holding)
    }

    @Test
    fun pointerLossLeavesNoStuckRt() {
        val g = Gesture()
        g.down()
        g.to(-120f, 10f)
        assertTrue(g.machine.holds(g.pointer))
        g.machine.cancelAll()
        assertFalse("nothing is left down", g.machine.holding)
        assertEquals(HoldSwipe.State.RELEASE, g.machine.state(g.pointer))
    }

    @Test
    fun aRightSwipeDoesNotActivateRt() {
        val g = Gesture()
        g.down()
        assertEquals(HoldSwipe.State.PENDING, g.to(80f, 0f))
        assertFalse(g.machine.holds(g.pointer))
        assertEquals(HoldSwipe.State.NORMAL_PRESS, g.up())
    }

    @Test
    fun aDiagonalSwipeDoesNotActivateRt() {
        val g = Gesture()
        g.down()
        // Forty-five degrees left and down: a real drag, but not a left swipe.
        assertEquals(HoldSwipe.State.PENDING, g.to(-80f, 80f))
        assertFalse(g.machine.holds(g.pointer))
        // And the travel has to beat the other axis by the strict rule, not
        // the nearest-axis one the button's own classifier uses: 80 against 70
        // is a drag that leans left but has not said so.
        assertEquals(HoldSwipe.State.PENDING, g.to(-80f, 70f))
        assertFalse(g.machine.holds(g.pointer))
        assertEquals(HoldSwipe.State.NORMAL_PRESS, g.up())
    }

    @Test
    fun rapidRepeatedSwipesCannotStickOrDuplicateRt() {
        val g = Gesture()
        repeat(25) { round ->
            g.down()
            g.to(-70f, 0f)
            assertTrue("round $round holds", g.machine.holds(g.pointer))
            assertEquals(HoldSwipe.State.RT_HOLD, g.up())
            assertFalse("round $round released", g.machine.holding)
            assertTrue("round $round owes the next press nothing", g.machine.passAllowed(g.pointer))
        }
    }

    /**
     * The exact defect from the earlier implementation: the normal pass click
     * dispatched before the swipe was recognised.
     *
     * Replayed here in the order the pipeline uses. The press is deferred (the
     * pass's own bit is withheld, as the pad does for the player switch), and
     * every sample asks the machine whether the pass may still be sent. The
     * answer must turn false at the instant R2 comes down and stay false for
     * the lift, so the click has no window in which to fire.
     */
    @Test
    fun theNormalPassIsNeverDispatchedWhileTheSwipeIsBeingRead() {
        val machine = HoldSwipe(thresholdPx = 40f)
        val pointer = 3
        val sentPasses = ArrayList<String>()
        var sentRt = 0
        var releasedRt = 0

        // ACTION_DOWN on pass: the press is recorded, nothing is sent.
        machine.down(pointer, 600f, 300f)
        if (machine.state(pointer) == HoldSwipe.State.NORMAL_PRESS) sentPasses += "down"

        // ACTION_MOVE: the thumb travels left, sample by sample.
        var held = false
        for (dx in listOf(-8f, -18f, -30f, -39f, -40f, -52f, -70f)) {
            val state = machine.move(pointer, 600f + dx, 300f)
            if (!held && state == HoldSwipe.State.RT_HOLD) {
                held = true
                sentRt++
            }
            if (machine.passAllowed(pointer) && state == HoldSwipe.State.NORMAL_PRESS) {
                sentPasses += "move$dx"
            }
        }

        // ACTION_UP: the hold ends; the pass is not owed because the lift was
        // an RT_HOLD, not a normal press.
        val ended = machine.up(pointer)
        if (ended == HoldSwipe.State.RT_HOLD) {
            releasedRt++
        } else {
            sentPasses += "up"
        }

        assertTrue("the swipe was recognised", held)
        assertEquals("R2 pressed once", 1, sentRt)
        assertEquals("R2 released once", 1, releasedRt)
        assertEquals("no pass was ever dispatched: $sentPasses", 0, sentPasses.size)
    }

    @Test
    fun aSecondFingerOnAnotherButtonIsUnaffected() {
        val machine = HoldSwipe(thresholdPx = 40f)
        machine.down(1, 500f, 300f)
        machine.down(2, 100f, 100f)
        machine.move(1, 400f, 300f)
        assertTrue("the first thumb holds R2", machine.holds(1))
        assertFalse("the second is untouched", machine.holds(2))
        machine.up(1)
        assertFalse(machine.holding)
        assertEquals("the second gesture is still its own", HoldSwipe.State.PENDING, machine.state(2))
        machine.cancel(2)
        assertFalse(machine.holding)
    }
}

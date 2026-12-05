package com.pes2017.recomp

import kotlin.math.abs
import kotlin.math.max

/**
 * The pass button's left swipe, which is a held trigger rather than a pass.
 *
 * PES 2017 reads R2 as a state, not as a tap: held through a pass it is the
 * controlled or finesse variant, and it has to stay down for as long as the
 * thumb says so. A scheduled pulse is the wrong shape for that -- it ends when
 * the sequence ends, not when the finger does -- so the trigger is owned by the
 * finger: it goes down the moment the drag is recognised, stays down while the
 * thumb keeps the gesture, and comes up on the lift, the cancel or the loss of
 * that pointer.
 *
 * The other half of the contract is what must *not* happen. The pass button's
 * own click is a pass; a left drag that becomes an RT hold is not. The two are
 * therefore mutually exclusive by construction: the states below are exclusive,
 * the normal press can only be sent from [State.NORMAL_PRESS], and anything that
 * ever reached [State.RT_HOLD] can never report a normal press afterwards. That
 * is the defect this replaces -- the click dispatched before the swipe was read,
 * so the pass fired, then R2 came down beside it, and the title saw a different
 * command from the one the player made.
 *
 * Recognition is the gesture's own, measured from where the thumb landed:
 * travel of at least [thresholdPx], leftwards, and more horizontal than
 * vertical by [dominance]. A right drag, a diagonal and a short nudge therefore
 * stay in [State.PENDING] and become an ordinary press, which is what keeps a
 * tap and a swipe apart without a timer.
 *
 * Free of Android types, so [HoldSwipeTest] walks every path without a phone.
 */
class HoldSwipe(
    /** How far the thumb has to travel, in pixels, before the hold is real. */
    private val thresholdPx: Float = SwipeClassifier.MIN_TRAVEL_DP,
    /** How far the horizontal travel has to beat the vertical one. */
    private val dominance: Float = DEFAULT_DOMINANCE,
) {

    /** The four states a pass gesture can be in. Exactly one at a time. */
    enum class State {
        /** Touched, not yet classified: nothing has been sent either way. */
        PENDING,

        /** A tap or a hold that never became the swipe: the pass is the command. */
        NORMAL_PRESS,

        /** The swipe was recognised: R2 is down and the pass must not be sent. */
        RT_HOLD,

        /** Lifted, cancelled or lost. Every input this gesture raised is up. */
        RELEASE,
    }

    private class Gesture(val startX: Float, val startY: Float) {
        var state = State.PENDING
    }

    private val gestures = HashMap<Int, Gesture>()

    /** The state of [pointerId]'s gesture, or null when it is not on the button. */
    fun state(pointerId: Int): State? = gestures[pointerId]?.state

    /** Whether [pointerId] is holding the trigger right now. */
    fun holds(pointerId: Int): Boolean = gestures[pointerId]?.state == State.RT_HOLD

    /** Whether any finger is holding the trigger. */
    val holding: Boolean get() = gestures.values.any { it.state == State.RT_HOLD }

    /**
     * Whether the pass button may send its own bit for [pointerId]'s gesture.
     *
     * False from the instant the swipe is recognised, and false again on the
     * lift that ends it: a gesture that ever held R2 never sends the pass.
     */
    fun passAllowed(pointerId: Int): Boolean = !holds(pointerId)

    /** A thumb lands on the pass button. Any previous gesture for it is gone. */
    fun down(pointerId: Int, x: Float, y: Float): State {
        gestures[pointerId] = Gesture(x, y)
        return State.PENDING
    }

    /**
     * One sample of the thumb's position. Returns the state after it.
     *
     * The transition into [State.RT_HOLD] is one way on purpose: once the hold
     * is recognised, wandering back towards the button does not release the
     * trigger, because the player is still holding the gesture they made. Only
     * the lift, a cancel or a lost pointer ends it.
     */
    fun move(pointerId: Int, x: Float, y: Float): State {
        val gesture = gestures[pointerId] ?: return State.RELEASE
        if (gesture.state == State.PENDING) {
            val dx = x - gesture.startX
            val dy = y - gesture.startY
            val ax = abs(dx)
            val ay = abs(dy)
            if (dx < 0f && max(ax, ay) >= thresholdPx && ax >= ay * dominance) {
                gesture.state = State.RT_HOLD
            }
        }
        return gesture.state
    }

    /**
     * The thumb lifts. Returns the state the gesture ended in and moves the
     * machine to [State.RELEASE].
     *
     * The returned value is the whole decision the caller needs: [State.RT_HOLD]
     * means the trigger has been down since recognition and this lift is its one
     * release -- no pass is sent; [State.NORMAL_PRESS] means the gesture was a
     * tap or a hold of the button and the pass is owed.
     */
    fun up(pointerId: Int): State {
        val gesture = gestures[pointerId] ?: return State.RELEASE
        val ended = when (gesture.state) {
            State.RT_HOLD -> State.RT_HOLD
            else -> State.NORMAL_PRESS
        }
        gesture.state = State.RELEASE
        return ended
    }

    /** The gesture was taken away: ACTION_CANCEL, a pause, the pad hiding. */
    fun cancel(pointerId: Int): Boolean {
        val gesture = gestures[pointerId] ?: return false
        val wasHolding = gesture.state == State.RT_HOLD
        gesture.state = State.RELEASE
        return wasHolding
    }

    /** Every gesture let go, for a pause, the editor or a lost surface. */
    fun cancelAll() {
        for (gesture in gestures.values) gesture.state = State.RELEASE
    }

    /** Forgets a released pointer, so the map cannot grow with every touch. */
    fun forget(pointerId: Int) {
        val gesture = gestures[pointerId] ?: return
        if (gesture.state == State.RELEASE) gestures.remove(pointerId)
    }

    companion object {
        /**
         * The same rule the action buttons' classifier uses: the horizontal arm
         * has to win by nearly a third, so a diagonal flick is nothing rather
         * than a guess. It is deliberately the strict value, not the pad's
         * nearest-axis one -- an accidental R2 changes a pass into a different
         * command, which is worse than a drag that has to be deliberate.
         */
        const val DEFAULT_DOMINANCE = SwipeClassifier.DEFAULT_DOMINANCE
    }
}

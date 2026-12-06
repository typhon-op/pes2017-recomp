package com.pes2017.recomp

/**
 * A drag left that turns a press into a hold.
 *
 * The pass's left swipe holds R2 for as long as the thumb keeps dragging left,
 * and sends no pass when it lifts. That cannot be decided on the press (a tap
 * must still pass) or on the lift (the modifier has to be down while the thumb
 * is on the glass), so each finger's travel is watched from where it landed:
 * once it has moved [thresholdPx] left, and that is clearly more sideways than
 * up or down, the gesture becomes an R2 hold.
 *
 * Pure arithmetic, so [HoldSwipeTest] can check every edge without a phone.
 */
class HoldSwipe(
    private val thresholdPx: Float = DEFAULT_THRESHOLD_DP,
    private val dominance: Float = DEFAULT_DOMINANCE,
) {
    enum class State { PENDING, RT_HOLD, RELEASE, NORMAL_PRESS }

    private class Gesture(val startX: Float, val startY: Float) {
        var state = State.PENDING
    }

    private val gestures = HashMap<Int, Gesture>()

    /** A finger landed: watched, but nothing held yet. */
    fun down(pointerId: Int, x: Float, y: Float): State {
        gestures[pointerId] = Gesture(x, y)
        return State.PENDING
    }

    /** A sample moved: becomes [State.RT_HOLD] once the drag is left and dominant. */
    fun move(pointerId: Int, x: Float, y: Float): State {
        val gesture = gestures[pointerId] ?: return State.RELEASE
        if (gesture.state == State.PENDING) {
            val dx = x - gesture.startX
            val dy = y - gesture.startY
            val across = kotlin.math.abs(dx)
            val down = kotlin.math.abs(dy)
            if (dx < 0f && maxOf(across, down) >= thresholdPx && across >= dominance * down) {
                gesture.state = State.RT_HOLD
            }
        }
        return gesture.state
    }

    fun state(pointerId: Int): State = gestures[pointerId]?.state ?: State.RELEASE

    /** Whether this finger is holding R2 right now. */
    fun holds(pointerId: Int): Boolean = state(pointerId) == State.RT_HOLD

    /** The pass may be sent: it may not when this finger is (or was) the hold. */
    fun passAllowed(pointerId: Int): Boolean = !holds(pointerId)

    /**
     * The lift: a press that became the hold reports [State.RT_HOLD], so the
     * caller knows to release the modifier and send nothing else.
     */
    fun up(pointerId: Int): State {
        val gesture = gestures[pointerId] ?: return State.RELEASE
        val result = if (gesture.state == State.RT_HOLD) State.RT_HOLD else State.NORMAL_PRESS
        gesture.state = State.RELEASE
        return result
    }

    /** A cancelled gesture: whether it was holding, for the release path. */
    fun cancel(pointerId: Int): Boolean {
        val gesture = gestures[pointerId] ?: return false
        val held = gesture.state == State.RT_HOLD
        gesture.state = State.RELEASE
        return held
    }

    fun cancelAll() {
        for (gesture in gestures.values) gesture.state = State.RELEASE
    }

    fun forget(pointerId: Int) {
        if (gestures[pointerId]?.state == State.RELEASE) gestures.remove(pointerId)
    }

    /** Whether any finger is holding R2 through this gesture. */
    val holding: Boolean get() = gestures.values.any { it.state == State.RT_HOLD }

    companion object {
        /** 10 dp: far enough that a tap's wobble is not a drag. */
        const val DEFAULT_THRESHOLD_DP = 10f

        /** The left travel must be at least 1.3x the vertical travel. */
        const val DEFAULT_DOMINANCE = 1.3f
    }
}

package com.pes2017.recomp

/**
 * The pass button's tap pair, whichever way its press is sent.
 *
 * Two taps of pass inside [DoubleTap.WINDOW_MS] are the one-two: the second tap
 * carries L1 + pass on top of the pass itself. A pass button whose press goes
 * out at once plays that compound at the press, beside the bit it is already
 * holding. The shipped pass button's press is held back for its down swipe (the
 * player switch), so nothing has been sent when the pair completes and the
 * compound waits for the lift that confirms the tap -- [Playback.ON_LIFT].
 *
 * A pair belongs to the button rather than the finger (one thumb lifting and
 * another landing on pass still makes a pair); [press] takes the pointer only
 * so that the lift owing the compound can be recognised.
 *
 * Free of Android types, so [PassOneTwoTest] reads the rule without a device.
 */
internal class PassOneTwo(private val pair: DoubleTap = DoubleTap()) {

    /** Where the second tap's compound is played. */
    enum class Playback { NOW, ON_LIFT }

    // The pointers whose deferred tap completed a pair and still owes the
    // compound to its lift. Kept apart from the pair itself: the pair is
    // consumed by the press that completed it, the compound by the lift.
    private val onLift = HashSet<Int>()

    // Whether the last press completed a pair, so that the lift ending it cannot
    // arm a fresh window: three quick taps are a pair and a single, not two
    // pairs.
    private var consumed = false

    /**
     * One press at [now]. Null when it was the first tap of a pair (its own pass
     * is sent by the press or its lift, as always); otherwise where the compound
     * belongs: at once for a press that is sent at once, on the lift for a
     * deferred one.
     */
    fun press(pointerId: Int, now: Long, deferred: Boolean): Playback? {
        if (!pair.press(now)) {
            consumed = false
            return null
        }
        consumed = true
        if (!deferred) return Playback.NOW
        onLift.add(pointerId)
        return Playback.ON_LIFT
    }

    /**
     * One lift at [now]: it starts the window the next press is measured
     * against. Returns whether this lift closes a pair whose compound is still
     * owed, in which case the caller plays L1 then L1 + pass instead of a bare
     * pass.
     */
    fun lift(pointerId: Int, now: Long): Boolean {
        if (consumed) {
            // The pair is used up, its own lift included.
            pair.reset()
            consumed = false
        } else {
            pair.release(now)
        }
        return onLift.remove(pointerId)
    }

    fun reset() {
        pair.reset()
        onLift.clear()
        consumed = false
    }
}

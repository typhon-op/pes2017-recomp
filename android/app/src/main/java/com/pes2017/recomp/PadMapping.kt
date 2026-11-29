package com.pes2017.recomp

import kotlin.math.abs

/**
 * A physical pad's raw axes, turned into the port's own pad state.
 *
 * The port reads one Xbox 360 pad per player -- four buttons, two shoulders,
 * two stick clicks, Start/Select, the four d-pad bits, two triggers and two
 * sticks ([NativeBridge]) -- and the touch pad, [GamepadInput] and the skill
 * scripts all state that one pad. This is the table for the physical half:
 * which raw Android axis carries which part of it, and how its numbers are
 * shaped. Buttons are not here: they arrive as keys, and their bits are
 * `GamepadInput`'s table.
 *
 * Android does not put a controller's parts in the same place from one device
 * to the next, and on this port the difference is not cosmetic:
 *
 * - the **Xbox 360** pad, wired over USB/OTG or over Bluetooth, reports its
 *   **triggers** on `Z`/`RZ` (0..1) and its right stick on `RX`/`RY`;
 * - a **DualShock 4** (USB or Bluetooth) is the same shape;
 * - an older **DirectInput**-shaped pad puts the **right stick** on `Z`/`RZ`
 *   and has no analogue triggers at all;
 * - a **DualShock 3** over USB has neither: its L2/R2 are buttons.
 *
 * Reading "Z first", which this file replaces, took the left trigger for the
 * right stick's X on every Xbox and PlayStation pad and left both triggers at
 * zero -- so an OTG controller's right stick and triggers did not work. The
 * rule below decides from the axes the device actually reports, which
 * [android.view.InputDevice] knows and a name cannot: a stick's range is
 * centred (-1..1) and a trigger's starts at zero (0..1).
 *
 * | part of the port's pad | axis, in priority order |
 * |---|---|
 * | left stick | `X` / `Y`, always |
 * | right stick | `RX` / `RY` if either is centred, else `Z` / `RZ` if either is centred, else none |
 * | LT | `LTRIGGER`, then `Z`, then `BRAKE`, then `THROTTLE` split in two |
 * | RT | `RTRIGGER`, then `RZ`, then `GAS`, then `THROTTLE` split in two |
 * | d-pad | `HAT_X` / `HAT_Y`, when the pad reports them |
 *
 * An axis is claimed once, so a trigger is never taken from the pair the right
 * stick is already using. `THROTTLE` is the pad that reports both triggers on
 * one axis (+1 is RT, -1 is LT) and is only read when no pair was found at all.
 *
 * The sticks are stated the way the port reads them: X points right, and
 * **Y is flipped**, because the guest's sticks point up and Android's point
 * down -- the same sign [RightStick] and the touch sticks already send. The
 * values are shaped the way the physical pad path has always shaped them (the
 * device's own flat zone, never less than [DEADZONE], rescaled from the edge of
 * that zone to the rim), so a pad that worked before is not made twitchy by
 * this table.
 *
 * Kept free of Android types and of state, like RsDpad was, so the whole
 * translation can be pinned by a JVM test ([PadMappingTest]) instead of by a
 * phone and a USB cable.
 */
object PadMapping {

    // The axis ids, as android.view.MotionEvent numbers them. Repeated rather
    // than imported so this file stays a pure table; PadMappingTest checks each
    // one against the constant it stands for, so the two cannot drift.
    const val AXIS_X = 0
    const val AXIS_Y = 1
    const val AXIS_Z = 11
    const val AXIS_RX = 12
    const val AXIS_RY = 13
    const val AXIS_RZ = 14
    const val AXIS_HAT_X = 15
    const val AXIS_HAT_Y = 16
    const val AXIS_LTRIGGER = 17
    const val AXIS_RTRIGGER = 18
    const val AXIS_THROTTLE = 19
    const val AXIS_GAS = 22
    const val AXIS_BRAKE = 23

    /** No axis: the part is not on this pad. */
    const val NO_AXIS = -1

    /** A trigger's full pull, as the runtime's 0..255. */
    const val TRIGGER_MAX = 255

    /** What a [Sample] says when the pad has no such trigger: leave the last value. */
    const val UNCHANGED = -1

    /**
     * The resting zone every centred axis gets, whatever the device says its
     * own flat zone is. A stick that drifts a little at rest would otherwise
     * walk the player into a wall, and one that drifts a lot is why the device's
     * figure is taken when it is larger.
     */
    const val DEADZONE = 0.08f

    /** The range every centred axis has unless the device says otherwise. */
    private val STICK = Range(-1f, 1f)

    /** The range every analogue trigger has unless the device says otherwise. */
    private val TRIGGER = Range(0f, 1f)

    /**
     * An axis's name, as Android prints it. Used by the log line a pad gets
     * when it is first resolved, so a logcat says `RX/RY` rather than `12/13`.
     */
    fun axisName(axis: Int): String = when (axis) {
        AXIS_X -> "X"
        AXIS_Y -> "Y"
        AXIS_Z -> "Z"
        AXIS_RX -> "RX"
        AXIS_RY -> "RY"
        AXIS_RZ -> "RZ"
        AXIS_HAT_X -> "HAT_X"
        AXIS_HAT_Y -> "HAT_Y"
        AXIS_LTRIGGER -> "LTRIGGER"
        AXIS_RTRIGGER -> "RTRIGGER"
        AXIS_THROTTLE -> "THROTTLE"
        AXIS_GAS -> "GAS"
        AXIS_BRAKE -> "BRAKE"
        NO_AXIS -> "none"
        else -> "axis$axis"
    }

    /**
     * One axis as the device states it. [min], [max] and [flat] are
     * [android.view.InputDevice.MotionRange]'s numbers, so this is what the
     * device knows rather than what its name suggests.
     */
    data class Range(
        val min: Float,
        val max: Float,
        val flat: Float = 0f,
    ) {
        /** A stick's range is centred on zero; a trigger's is not. */
        val centred: Boolean get() = min < 0f

        /** How far the axis travels, from rest to its far end. */
        val travel: Float get() = max - min

        /** A trigger: an axis that starts at rest and only goes up. */
        val isTrigger: Boolean get() = !centred && max > min
    }

    /**
     * One motion sample, already in the port's own numbers: sticks in -1..1
     * with the guest's Y up, triggers in 0..255, and [UNCHANGED] for a trigger
     * this pad does not have (so a digital L2/R2 press is not cleared by a
     * stick move).
     */
    data class Sample(
        val leftX: Float,
        val leftY: Float,
        val rightX: Float,
        val rightY: Float,
        val leftTrigger: Int,
        val rightTrigger: Int,
    )

    /**
     * Where one device's parts are, decided once from its ranges and kept for
     * the life of the device.
     */
    data class Roles(
        val leftX: Int = AXIS_X,
        val leftY: Int = AXIS_Y,
        val rightX: Int = NO_AXIS,
        val rightY: Int = NO_AXIS,
        val hatX: Int = NO_AXIS,
        val hatY: Int = NO_AXIS,
        val leftTrigger: Int = NO_AXIS,
        val rightTrigger: Int = NO_AXIS,
        val combinedTrigger: Int = NO_AXIS,
        val leftXRange: Range = STICK,
        val leftYRange: Range = STICK,
        val rightXRange: Range = STICK,
        val rightYRange: Range = STICK,
        val leftTriggerRange: Range = TRIGGER,
        val rightTriggerRange: Range = TRIGGER,
        val combinedRange: Range = STICK,
    ) {
        /** Whether this pad has a right stick at all. */
        val hasRightStick: Boolean get() = rightX != NO_AXIS || rightY != NO_AXIS

        /** Whether this pad reports its d-pad as a hat rather than as keys. */
        val hasHat: Boolean get() = hatX != NO_AXIS || hatY != NO_AXIS

        /** Whether this pad has an analogue trigger, so a stick move may state one. */
        val hasTrigger: Boolean
            get() = leftTrigger != NO_AXIS || rightTrigger != NO_AXIS || combinedTrigger != NO_AXIS

        /**
         * The whole pad state for one motion event. [read] is
         * `event.getAxisValue`; it is only asked for the axes this pad has.
         */
        fun sample(read: (Int) -> Float): Sample {
            val right = rightStick(read)
            val triggers = triggers(read)
            return Sample(
                leftX = stick(read(leftX), leftXRange),
                // The guest's sticks point up; Android's point down.
                leftY = -stick(read(leftY), leftYRange),
                rightX = right[0],
                rightY = right[1],
                leftTrigger = triggers[0],
                rightTrigger = triggers[1],
            )
        }

        /**
         * What was found, in words, for the one log line a pad gets when it is
         * first resolved: enough to answer "why does my controller do that"
         * from a logcat, without the controller in hand.
         */
        fun describe(): String {
            val right = if (hasRightStick) {
                "right stick ${axisName(rightX)}/${axisName(rightY)}"
            } else {
                "no right stick"
            }
            val triggers = when {
                combinedTrigger != NO_AXIS -> "LT/RT split on ${axisName(combinedTrigger)}"
                leftTrigger == NO_AXIS && rightTrigger == NO_AXIS -> "no analogue triggers"
                else -> "LT ${axisName(leftTrigger)} / RT ${axisName(rightTrigger)}"
            }
            return "$right, $triggers, ${if (hasHat) "d-pad hat" else "d-pad keys"}"
        }

        /** The right stick in the port's numbers, (0, 0) when the pad has none. */
        fun rightStick(read: (Int) -> Float): FloatArray {
            val x = if (rightX == NO_AXIS) 0f else stick(read(rightX), rightXRange)
            val y = if (rightY == NO_AXIS) 0f else -stick(read(rightY), rightYRange)
            return floatArrayOf(x, y)
        }

        /**
         * Both triggers, in 0..255, or [UNCHANGED] per side where this pad has
         * no such axis. A pad that reports both on one axis gives that axis,
         * split at its rest point.
         */
        fun triggers(read: (Int) -> Float): IntArray {
            val out = intArrayOf(UNCHANGED, UNCHANGED)
            if (leftTrigger != NO_AXIS) out[0] = trigger(read(leftTrigger), leftTriggerRange)
            if (rightTrigger != NO_AXIS) out[1] = trigger(read(rightTrigger), rightTriggerRange)
            if (out[0] != UNCHANGED || out[1] != UNCHANGED) return out
            if (combinedTrigger == NO_AXIS) return out
            val raw = read(combinedTrigger)
            val range = combinedRange
            val rest = range.min + range.travel / 2f
            val half = range.travel / 2f
            if (half <= 0f) return out
            val share = (raw - rest) / half
            // Both sides are stated: one trigger pulls while the other is let go,
            // so a stick move cannot leave the far side where it was.
            if (share > 0f) {
                out[1] = (share.coerceIn(0f, 1f) * TRIGGER_MAX).toInt()
                out[0] = 0
            } else {
                out[0] = (-share).coerceIn(0f, 1f).times(TRIGGER_MAX).toInt()
                out[1] = 0
            }
            return out
        }
    }

    /**
     * Where this device keeps its parts, from the axes it reports.
     *
     * [ranges] is every axis the device has, keyed by its Android id, with the
     * range the device states. A device that reports nothing gets a plain
     * Xbox-shaped answer, which sends nothing because no axis is present.
     */
    fun resolve(ranges: Map<Int, Range>): Roles {
        fun centred(axis: Int) = ranges[axis]?.centred == true
        fun analogue(axis: Int) = ranges[axis]?.isTrigger == true

        // The right stick: whichever pair the pad reports as centred axes. RX/RY
        // is where the Xbox and PlayStation pads put it; a DirectInput-shaped
        // pad puts it on Z/RZ, where those pads have nothing else.
        val rightX: Int
        val rightY: Int
        when {
            centred(AXIS_RX) || centred(AXIS_RY) -> { rightX = AXIS_RX; rightY = AXIS_RY }
            centred(AXIS_Z) || centred(AXIS_RZ) -> { rightX = AXIS_Z; rightY = AXIS_RZ }
            else -> { rightX = NO_AXIS; rightY = NO_AXIS }
        }

        // A trigger is never taken from the pair the right stick owns.
        fun free(axis: Int) = axis != rightX && axis != rightY

        var leftTrigger = NO_AXIS
        var rightTrigger = NO_AXIS
        if (analogue(AXIS_LTRIGGER) || analogue(AXIS_RTRIGGER)) {
            if (free(AXIS_LTRIGGER) && analogue(AXIS_LTRIGGER)) leftTrigger = AXIS_LTRIGGER
            if (free(AXIS_RTRIGGER) && analogue(AXIS_RTRIGGER)) rightTrigger = AXIS_RTRIGGER
        }
        if (leftTrigger == NO_AXIS && rightTrigger == NO_AXIS) {
            if (free(AXIS_Z) && analogue(AXIS_Z)) leftTrigger = AXIS_Z
            if (free(AXIS_RZ) && analogue(AXIS_RZ)) rightTrigger = AXIS_RZ
        }
        if (leftTrigger == NO_AXIS && rightTrigger == NO_AXIS) {
            if (free(AXIS_BRAKE) && analogue(AXIS_BRAKE)) leftTrigger = AXIS_BRAKE
            if (free(AXIS_GAS) && analogue(AXIS_GAS)) rightTrigger = AXIS_GAS
        }

        // Both triggers on one axis, only when no pair was found at all.
        val combined = if (leftTrigger == NO_AXIS && rightTrigger == NO_AXIS &&
            free(AXIS_THROTTLE) && ranges.containsKey(AXIS_THROTTLE)
        ) AXIS_THROTTLE else NO_AXIS

        return Roles(
            rightX = rightX,
            rightY = rightY,
            hatX = if (ranges.containsKey(AXIS_HAT_X)) AXIS_HAT_X else NO_AXIS,
            hatY = if (ranges.containsKey(AXIS_HAT_Y)) AXIS_HAT_Y else NO_AXIS,
            leftTrigger = leftTrigger,
            rightTrigger = rightTrigger,
            combinedTrigger = combined,
            leftXRange = ranges[AXIS_X] ?: STICK,
            leftYRange = ranges[AXIS_Y] ?: STICK,
            rightXRange = ranges[rightX] ?: STICK,
            rightYRange = ranges[rightY] ?: STICK,
            leftTriggerRange = ranges[leftTrigger] ?: TRIGGER,
            rightTriggerRange = ranges[rightTrigger] ?: TRIGGER,
            combinedRange = ranges[combined] ?: STICK,
        )
    }

    /**
     * One centred axis, with the device's own flat zone taken out and what is
     * left rescaled to the rim, so the full throw is still full and nothing
     * jumps into dead travel at the edge of the zone.
     */
    fun stick(raw: Float, range: Range): Float {
        val dead = maxOf(range.flat, DEADZONE)
        if (abs(raw) <= dead) return 0f
        val sign = if (raw < 0f) -1f else 1f
        return sign * ((abs(raw) - dead) / (1f - dead)).coerceIn(0f, 1f)
    }

    /**
     * One analogue trigger in 0..255, scaled from the axis's own range: a pad
     * that reports 0.2..1 has its rest at 0.2, not at zero.
     */
    fun trigger(raw: Float, range: Range): Int {
        val share = if (range.travel <= 0f) raw else (raw - range.min) / range.travel
        return (share.coerceIn(0f, 1f) * TRIGGER_MAX).toInt()
    }
}

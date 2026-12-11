package com.pes2017.recomp

import kotlin.math.atan2

/**
 * The two set-piece wheels: a free kick and a corner, five directions each.
 *
 * Four directions is what the skill wheels use, one per thumb quadrant. Five is
 * what a set piece needs, and 360 does not divide by 5 evenly, so the fifth
 * sector is the wedge centred on 144 degrees (up and to the left) and the ring
 * runs anticlockwise from the right exactly as the skill wheel does:
 *
 *   0 right (0 deg)   1 up (72)   2 up-left (144)   3 down-left (216)   4 down (288)
 *
 * The deadzone is the same quarter radius, so a thumb that stays put chooses
 * nothing -- there is no centre action, and there never will be one.
 *
 * The actions are the game's own set-piece commands, not skills:
 *
 *   Free kick  LB+X (chip), LB+A (short pass), LB+B (cross), LB+Y (through
 *              ball), LB+RB (the two-bumper command).
 *   Corner     the four d-pad directions, and the fifth is unassigned until the
 *              owner names it (a corner needs four, not five).
 *
 * The wheels are shown by a manual in-match toggle: no runtime signal says a
 * free kick or a corner is happening (runtime/game_phase.h says so), and a wheel
 * that appeared on a guess would be worse than one the player asks for. A tap
 * opens the window for [WINDOW_MS]; a second tap extends it.
 *
 * Pure, so the direction table and the window can be checked without a phone.
 */
object SetPieceWheel {

    const val SECTORS = 5

    /** The same hold that opens a skill wheel. */
    const val HOLD_MS = 120L

    /** Inside this fraction of the radius nothing is chosen. */
    const val DEADZONE = 0.25f

    /** How long one tap of the toggle keeps the wheels on screen. */
    const val WINDOW_MS = 12_000L

    /** The control ids, in the order the editor lists them. */
    const val FREE_KICK = "wheel_fk"
    const val CORNER = "wheel_corner"

    /** The one control that shows them. */
    const val TOGGLE = "setpiece"

    private const val STEP_DEGREES = 360.0 / SECTORS

    /** The sector under a thumb [dx], [dy] from the centre, or -1 for the deadzone. */
    fun sector(dx: Float, dy: Float, radius: Float): Int {
        if (radius <= 0f) return -1
        if (dx * dx + dy * dy < (radius * DEADZONE) * (radius * DEADZONE)) return -1
        val degrees = Math.toDegrees(atan2(-dy.toDouble(), dx.toDouble()))
        val fromRight = ((degrees % 360.0) + 360.0) % 360.0
        return (((fromRight + STEP_DEGREES / 2.0) / STEP_DEGREES).toInt()) % SECTORS
    }

    /** A held thumb has become the wheel rather than a tap. */
    fun isHold(heldMs: Long): Boolean = heldMs >= HOLD_MS

    /**
     * The five free-kick commands, in ring order from the right. Each is a
     * modifier and a button held together for one dwell, which is what
     * `SwipeSequence.steps` already builds and ends with an all-clear.
     */
    fun freeKickActions(): List<SwipeAction> = listOf(
        SwipeAction.held(SwipeModifier.LB, NativeBridge.X),
        SwipeAction.held(SwipeModifier.LB, NativeBridge.A),
        SwipeAction.held(SwipeModifier.LB, NativeBridge.B),
        SwipeAction.held(SwipeModifier.LB, NativeBridge.Y),
        SwipeAction(modifier = SwipeModifier.LB, bit = NativeBridge.RB),
    )

    /**
     * The five corner commands: the d-pad directions. The fifth is unassigned on
     * purpose -- the owner has not said what it should be, and a made-up binding
     * would be a button pressed by accident.
     */
    fun cornerActions(): List<SwipeAction> = listOf(
        SwipeAction.of(NativeBridge.UP),
        SwipeAction.of(NativeBridge.RIGHT),
        SwipeAction.of(NativeBridge.DOWN),
        SwipeAction.of(NativeBridge.LEFT),
        SwipeAction.NONE,
    )

    /** The actions of one wheel, by element id. An unknown id has none. */
    fun actionsFor(id: String): List<SwipeAction> = when (id) {
        FREE_KICK -> freeKickActions()
        CORNER -> cornerActions()
        else -> List(SECTORS) { SwipeAction.NONE }
    }

    fun isWheel(id: String): Boolean = id == FREE_KICK || id == CORNER

    /** The action a sector sends, or none for a sector that is not there. */
    fun actionAt(id: String, sector: Int): SwipeAction {
        if (sector !in 0 until SECTORS) return SwipeAction.NONE
        return actionsFor(id)[sector]
    }

    /** The sector's name, in ring order, for the editor and the ring. */
    fun sectorName(sector: Int): String = when (sector) {
        0 -> "Right"
        1 -> "Up"
        2 -> "Up-left"
        3 -> "Down-left"
        4 -> "Down"
        else -> ""
    }

    /**
     * A tap of the toggle: the window runs from now, and a tap inside a window
     * that is still open starts it again rather than stacking.
     */
    fun arm(nowMs: Long): Long = nowMs + WINDOW_MS

    /** Whether the wheels are on screen at [nowMs]. */
    fun isArmed(untilMs: Long, nowMs: Long): Boolean = untilMs > nowMs

    /** How much of the window is left, for the ring's own fade. */
    fun remainingMs(untilMs: Long, nowMs: Long): Long =
        if (untilMs > nowMs) untilMs - nowMs else 0L
}

package com.pes2017.recomp

import java.util.Locale

/**
 * What the touchscreen movement stick actually sends, direction by direction,
 * and what the MATCH/MENU switch changes about it.
 *
 * This is the mapping the source implements (TouchOverlayView.pushState,
 * StickVector, LeftStickFeel, StickSwitch, StickArrows). It deliberately does
 * not name defensive lanes: the app has no possession signal at all
 * (docs/game-state-signals.md), and no host-side rule turns the stick into a
 * lane when the opponent has the ball. Defending is the same analogue axes as
 * attacking; the title decides what the four buttons and the stick mean from
 * possession inside its own match code. The only defensive thing the app owns
 * is the manual pad stance (`Prefs.defendingPad`), which changes which
 * controls are drawn, never where the stick points.
 *
 * The rows are what a diagnostic can print and a test can pin. UP is the top
 * of the screen; the guest's Y is positive up, so the axes are sent unchanged.
 */
object LeftStickMapping {

    /** One of the eight named throws; the analogue stick also sends angles between them. */
    enum class Direction(val label: String, val x: Float, val y: Float) {
        UP("UP", 0f, 1f),
        UP_RIGHT("UP_RIGHT", 0.7071f, 0.7071f),
        RIGHT("RIGHT", 1f, 0f),
        DOWN_RIGHT("DOWN_RIGHT", 0.7071f, -0.7071f),
        DOWN("DOWN", 0f, -1f),
        DOWN_LEFT("DOWN_LEFT", -0.7071f, -0.7071f),
        LEFT("LEFT", -1f, 0f),
        UP_LEFT("UP_LEFT", -0.7071f, 0.7071f),
    }

    /**
     * One direction as both stages see it.
     *
     * [match] is the MATCH half: the analogue axis value, plus the sprint rim
     * (RB) when the thumb is past [SPRINT_PERCENT] of the socket in the first
     * stage. [menu] is the MENU half: the same axes with no RB, and -- only in
     * the title's menus, and only when the on-screen d-pad is absent and the
     * packaged engine has no d-pad synthesis -- the same direction as a d-pad
     * bit, so a menu can be walked with the stick.
     */
    data class Row(
        val direction: Direction,
        val axis: String,
        val match: String,
        val menu: String,
    )

    /** The sprint latch ships at a 92% press of the raw throw (LeftStickFeel). */
    const val SPRINT_PERCENT = 92

    private fun axisOf(direction: Direction): String =
        String.format(Locale.US, "lx=%+.4f ly=%+.4f", direction.x, direction.y)

    private fun sprintOf(direction: Direction, stage: Int): String =
        if (stage == Prefs.STAGE_ONE) {
            "RB when the throw passes $SPRINT_PERCENT% of the socket"
        } else {
            "no RB (two-stage stick: the outer ring is the run, the MENU half sends none)"
        }

    val rows: List<Row> = Direction.entries.map { direction ->
        Row(
            direction = direction,
            axis = axisOf(direction),
            match = "analogue ${direction.label}; " + sprintOf(direction, Prefs.STAGE_ONE),
            menu = "analogue ${direction.label}; no RB; " +
                "in the title's menus this becomes the ${
                    when (direction) {
                        Direction.UP -> "UP"
                        Direction.DOWN -> "DOWN"
                        Direction.LEFT -> "LEFT"
                        Direction.RIGHT -> "RIGHT"
                        else -> "two-bit combination ${direction.label}"
                    }
                } d-pad direction",
        )
    }

    /** The row for one direction, for a caller that has a bearing already. */
    fun row(direction: Direction): Row = rows[direction.ordinal]

    /**
     * The groups of four/ eight directions as a compact table: the part a
     * developer needs to reproduce a reported stick value.
     */
    fun table(): String = buildString {
        appendLine("Left Stick: touch screen -> guest pad (MATCH and MENU)")
        appendLine("stage  MATCH = standard throw + sprint rim; MENU = two-stage throw, no RB")
        appendLine("axes   lx right positive, ly up positive; magnitude 0..1; diagonals 0.7071")
        appendLine("path   StickVector -> LeftStickFeel -> nativeTouchState -> guest pad")
        for (row in rows) {
            appendLine("  ${row.direction.label.padEnd(11)} ${row.axis}  | MATCH: ${row.match}")
        }
        appendLine("menu   in the title's menus, without an on-screen d-pad, the same throw")
        appendLine("       is also sent as the matching d-pad bit(s) (StickArrows).")
        appendLine("lane   no defensive lane mapping exists: possession is not reported to")
        appendLine("       the app; the title alone reinterprets the stick and buttons.")
    }

    /** One logcat line, so the mapping can be read from a device without a build. */
    fun report(): String = table().trimEnd()

    /** The condition that would select defensive lane control, which this build has none of. */
    fun possessionRule(): String =
        "none: the engine reports no possession (nativeMatchState/nativeGamePhase only); " +
            "the stick is the same analogue axes for both teams and both attacking directions"
}

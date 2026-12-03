package com.pes2017.recomp

import kotlin.math.roundToInt

/**
 * Which way the controlled player is facing, and the transform from a catalogue
 * direction to the direction the pad has to be given for that facing.
 *
 * ## Where the facing comes from
 *
 * The title's own body heading: the `yaw` in the client-state angle block that
 * its `viewpos` command prints, read for the app by `ball::Read` and returned as
 * `nativePitchSignals()[7]` (`runtime/ball_state.h`, `runtime/android/jni.cpp`).
 * It is *not* the camera, and it is *not* the direction of travel: a player can
 * run backwards with the body still facing the other way, which is exactly the
 * case a thumb-derived guess gets wrong. [fromYaw] turns that heading into one
 * of the eight sectors.
 *
 * ## The transform, and why it is a mirror rather than a rotation
 *
 * The sheet's two columns are the evidence: facing right, the Ronaldo Chop Up
 * is RS right then LS up; facing left it is RS **left** then LS **up**. Under a
 * true rotation of the body both would flip, because "up" on screen is the far
 * touchline and a body turned round swaps its left and right. The command list
 * keeps the vertical component as it was, so the title reads the stick's
 * horizontal part against the player's own heading and its vertical part
 * against the camera -- which on the fixed broadcast camera is the same
 * direction for the whole match. Mirroring X and keeping Y is the only rule
 * that reproduces both columns, so that is what [padDirection] applies.
 *
 * For a facing that is not straight along the pitch the horizontal sign is what
 * decides: a body pointing down-left mirrors, one pointing up-right does not.
 * Facings perpendicular to the camera's axis carry no evidence in the sheet --
 * the command list has no "facing away from camera" column -- so they are left
 * unmirrored and pinned by a test rather than invented into something else.
 *
 * ## The other axis: directions that are not body-relative
 *
 * A few inputs are given toward the *opponent's goal* rather than against the
 * body (the sombrero's LS). Those are marked [SkillCatalog.Frame.PITCH] and do
 * not follow the body at all: they are resolved from which way the team attacks,
 * which the catalogue's canonical column writes as "to the right".
 *
 * Pure Kotlin: no Android types, so [SkillOrientationTest] covers every sector
 * on the host.
 */
class PlayerOrientation private constructor(
    /** Facing in 45-degree steps, counter-clockwise from screen right: 0, 4 = 180. */
    val sectors: Int,
    /** Which way this team attacks this half, for [SkillCatalog.Frame.PITCH] inputs. */
    val attackingLeft: Boolean,
) {

    /** The facing in degrees, counter-clockwise from screen right. */
    val degrees: Int get() = sectors * 45

    /**
     * Whether the body is across the pitch's X axis from the canonical column.
     *
     * Taken from a table rather than from `cos` so the perpendicular sectors are
     * a defined "no evidence" instead of a floating-point near-zero deciding it.
     */
    val mirrorsAcrossTheBody: Boolean get() = SIDE[sectors] < 0

    /** Whether this is the sheet's own "facing left" column, exactly 180 degrees. */
    val isExactlyLeft: Boolean get() = sectors == 4

    /** The same team side, with the body taken to be in the canonical column. */
    fun asCanonical(): PlayerOrientation = if (sectors == 0) this else PlayerOrientation(0, attackingLeft)

    /**
     * One catalogue direction as the pad has to receive it.
     *
     * [frame] says what the direction was written against: the body (the whole
     * catalogue) or the pitch (the goalward inputs).
     */
    fun padDirection(dir: SkillCatalog.Dir, frame: SkillCatalog.Frame): SkillCatalog.Dir = when (frame) {
        SkillCatalog.Frame.BODY -> if (mirrorsAcrossTheBody) dir.mirror else dir
        // The canonical column attacks to the right, so a goalward direction
        // written there is "right" and follows the team, never the body.
        SkillCatalog.Frame.PITCH -> if (attackingLeft) dir.mirror else dir
    }

    override fun toString(): String =
        "PlayerOrientation(${degrees}deg, attacks ${if (attackingLeft) "left" else "right"})"

    companion object {
        /**
         * The horizontal sign of each sector, counter-clockwise from screen
         * right: +1 body points along the camera's right, -1 across, 0 straight
         * up or down the screen (no evidence in the command list).
         */
        private val SIDE = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1)

        /** The sheet's own column: facing the right-hand goal, attacking right. */
        val CANONICAL = PlayerOrientation(0, false)

        /** The sheet's other column, [Facing.LEFT], which is exactly 180 degrees. */
        fun of(facing: SkillCatalog.Facing): PlayerOrientation =
            if (facing == SkillCatalog.Facing.LEFT) PlayerOrientation(4, false) else CANONICAL

        /**
         * A heading in degrees, counter-clockwise from screen right, as the
         * nearest of the eight sectors. Wraps either way; a missing sample is the
         * caller's problem, never turned into a zero here.
         *
         * The world-to-screen part is the one assumption this file cannot check:
         * the title's yaw is counter-clockwise from its +x, and the port's pad is
         * counter-clockwise from screen right, so this reads world +x as screen
         * right and world +y as screen up. A camera on the other touchline would
         * reflect the vertical and this mapping is the single place to change.
         */
        fun fromYaw(yawDegrees: Float, attackingLeft: Boolean): PlayerOrientation {
            val normalized = ((yawDegrees % 360f) + 360f) % 360f
            val sectors = ((normalized / 45f).roundToInt() % 8 + 8) % 8
            return PlayerOrientation(sectors, attackingLeft)
        }

        /**
         * What the wheel uses when the title has no heading to give -- which is
         * every build whose client-state chain is underived (see
         * docs/game-state-signals.md). The team side is the player's own switch;
         * the body is taken to be in the canonical column, because assuming a
         * mirror would make every skill wrong by default instead of right by
         * default. Callers say so in the log.
         */
        fun assumed(attackingLeft: Boolean): PlayerOrientation = PlayerOrientation(0, attackingLeft)
    }
}

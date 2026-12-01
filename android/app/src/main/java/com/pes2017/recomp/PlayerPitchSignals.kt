package com.pes2017.recomp

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The ball carrier's pitch-relative signals, as a pure classification layer.
 *
 * The arithmetic here is complete and tested, but **this build cannot fill it**:
 * the packaged v0.2.4 engine exposes no ball carrier, possession, ball position
 * or player heading to the app. `runtime/title.h` has all five addresses at 0
 * ("not derived for this title"), `player::Locate` therefore reads nothing, the
 * release engine compiles the reader out, and `nativeGamePhase` /
 * `nativeMatchState` carry only menus-vs-match and a pause. See
 * docs/game-state-signals.md.
 *
 * So this file deliberately contains no guesswork: nothing reads the joystick,
 * an animation name or a camera matrix and calls it possession. [Snapshot]
 * carries only values a future native reader can supply, [Signals] classifies
 * them, and [Unavailable] is the source every caller gets until that reader
 * exists. When it does, it fills a Snapshot and the same tests still apply.
 *
 * Conventions (from docs/game-state-signals.md, not invented here):
 *  * the ground plane is X/Y, Z is height;
 *  * yaw is degrees counter-clockwise from +X (what `atan2` answers), so
 *    (cos yaw, sin yaw) is where the body points;
 *  * facing is the title's own client heading, never the match camera.
 */
object PlayerPitchSignals {

    /** A vector on the pitch, in the title's own world units. */
    data class Vec2(val x: Float, val y: Float) {
        val length: Float get() = hypot(x, y)

        fun normalized(): Vec2 {
            val size = length
            return if (size <= 1e-6f) Vec2(0f, 0f) else Vec2(x / size, y / size)
        }

        operator fun minus(other: Vec2) = Vec2(x - other.x, y - other.y)
        operator fun plus(other: Vec2) = Vec2(x + other.x, y + other.y)
        operator fun times(scale: Float) = Vec2(x * scale, y * scale)
        infix fun dot(other: Vec2): Float = x * other.x + y * other.y

        /** The component of this vector at a right angle, for left/right of a facing. */
        infix fun cross(other: Vec2): Float = x * other.y - y * other.x
    }

    /** The eight pitch-relative directions the request names. */
    enum class Direction(val label: String) {
        UP("UP"),
        UP_RIGHT("UP_RIGHT"),
        RIGHT("RIGHT"),
        DOWN_RIGHT("DOWN_RIGHT"),
        DOWN("DOWN"),
        DOWN_LEFT("DOWN_LEFT"),
        LEFT("LEFT"),
        UP_LEFT("UP_LEFT");

        val opposite: Direction get() = entries[(ordinal + 4) % entries.size]
    }

    /**
     * A ground vector as one of the eight directions, or null for a vector too
     * short to mean a direction. The sectors are 45 degrees wide, centred on
     * the named compass point; the boundary is at 22.5 degrees.
     */
    fun direction(dx: Float, dy: Float, epsilon: Float = 1e-4f): Direction? {
        if (hypot(dx, dy) <= epsilon) return null
        val degrees = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        val fromRight = ((degrees % 360.0) + 360.0) % 360.0
        val sector = ((fromRight + 22.5) / 45.0).toInt() % 8
        return when (sector) {
            0 -> Direction.RIGHT
            1 -> Direction.UP_RIGHT
            2 -> Direction.UP
            3 -> Direction.UP_LEFT
            4 -> Direction.LEFT
            5 -> Direction.DOWN_LEFT
            6 -> Direction.DOWN
            else -> Direction.DOWN_RIGHT
        }
    }

    enum class TeamIdentity(val label: String) { HOME("HOME"), AWAY("AWAY") }

    enum class Possession(val label: String) { HOME("HOME"), AWAY("AWAY"), LOOSE("LOOSE"), UNKNOWN("UNKNOWN") }

    /** Which way a team attacks, and so where its opponent's goal is. */
    enum class AttackingDirection(val label: String, val goal: Vec2) {
        LEFT_TO_RIGHT("LEFT_TO_RIGHT", Vec2(1f, 0f)),
        RIGHT_TO_LEFT("RIGHT_TO_LEFT", Vec2(-1f, 0f)),
    }

    /** Toward, away from, or across a target. */
    enum class Relation(val label: String) {
        TOWARD("TOWARD"),
        AWAY("AWAY"),
        ACROSS("ACROSS"),
    }

    /** Moving relative to the body's own facing. */
    enum class Movement(val label: String) {
        STATIONARY("STATIONARY"),
        FORWARD("MOVING_FORWARD"),
        BACKWARD("MOVING_BACKWARD"),
        SIDEWAYS("MOVING_SIDEWAYS"),
        DIAGONALLY("MOVING_DIAGONALLY"),
    }

    /**
     * One sample of the carrier. Every field is a value the title's own match
     * state would have; none is derived from the pad. [attacking] and the goal
     * are supplied by the reader because only the match state knows the half.
     */
    data class Snapshot(
        val playerId: Int,
        val team: TeamIdentity,
        val possession: Possession,
        val position: Vec2,
        val facingYawDegrees: Float,
        val movement: Vec2 = Vec2(0f, 0f),
        val velocity: Vec2 = Vec2(0f, 0f),
        val ball: Vec2,
        val attacking: AttackingDirection,
        val nearestOpponent: Vec2? = null,
        val nearestOpponentDistance: Float? = null,
    )

    /** Everything the request asks for, in one readable record. */
    data class Signals(
        val playerId: Int,
        val team: String,
        val homeAway: String,
        val possession: String,
        val facingDirection: String?,
        val movementDirection: String?,
        val position: Vec2,
        val speed: Float,
        val ball: Vec2,
        val ballDistance: Float,
        val attackingDirection: String,
        val goalDirection: Vec2,
        val goalRelation: String,
        val opponentRelation: String?,
        val movementRelative: String,
        val movingTowardGoalWhileFacingIt: Boolean,
        val movingTowardGoalFacingElsewhere: Boolean,
        val facingGoal: Boolean,
        val facingAwayFromGoal: Boolean,
        val facingOpponent: Boolean?,
        val facingAwayFromOpponent: Boolean?,
    )

    private const val TOWARD_COS = 0.7071f   // 45 degrees either side

    /** Where a body with this yaw points. */
    fun facing(yawDegrees: Float): Vec2 {
        val radians = Math.toRadians(yawDegrees.toDouble())
        return Vec2(cos(radians).toFloat(), sin(radians).toFloat())
    }

    private fun relation(facing: Vec2, toTarget: Vec2): Relation {
        val unit = toTarget.normalized()
        if (unit.length == 0f) return Relation.ACROSS
        val dot = facing.dot(unit)
        return when {
            dot >= TOWARD_COS -> Relation.TOWARD
            dot <= -TOWARD_COS -> Relation.AWAY
            else -> Relation.ACROSS
        }
    }

    /** Forward/backward/sideways/diagonal, measured against the body's facing. */
    fun movementRelative(facing: Vec2, movement: Vec2): Movement {
        val speed = movement.length
        if (speed <= 1e-4f) return Movement.STATIONARY
        val unit = movement.normalized()
        val angle = Math.toDegrees(
            kotlin.math.acos((facing.normalized() dot unit).coerceIn(-1f, 1f).toDouble()),
        )
        return when {
            angle <= 45.0 -> Movement.FORWARD
            angle >= 135.0 -> Movement.BACKWARD
            abs(angle - 90.0) <= 15.0 -> Movement.SIDEWAYS
            else -> Movement.DIAGONALLY
        }
    }

    /** The complete classification of one snapshot. */
    fun classify(snapshot: Snapshot): Signals {
        val facing = facing(snapshot.facingYawDegrees)
        val goal = snapshot.attacking.goal.normalized()
        val toGoal = goal
        val goalRelation = relation(facing, toGoal)
        val opponent = snapshot.nearestOpponent?.let { relation(facing, it - snapshot.position) }
        val movement = movementRelative(facing, snapshot.movement)
        val towardGoal = snapshot.movement.dot(goal) > 1e-4f
        val speed = snapshot.velocity.length.takeIf { it > 1e-4f } ?: snapshot.movement.length
        return Signals(
            playerId = snapshot.playerId,
            team = snapshot.team.label,
            homeAway = snapshot.team.label,
            possession = snapshot.possession.label,
            facingDirection = direction(facing.x, facing.y)?.label,
            movementDirection = direction(snapshot.movement.x, snapshot.movement.y)?.label,
            position = snapshot.position,
            speed = speed,
            ball = snapshot.ball,
            ballDistance = (snapshot.ball - snapshot.position).length,
            attackingDirection = snapshot.attacking.label,
            goalDirection = goal,
            goalRelation = goalRelation.label,
            opponentRelation = opponent?.label,
            movementRelative = movement.label,
            movingTowardGoalWhileFacingIt = towardGoal && goalRelation == Relation.TOWARD,
            movingTowardGoalFacingElsewhere = towardGoal && goalRelation != Relation.TOWARD,
            facingGoal = goalRelation == Relation.TOWARD,
            facingAwayFromGoal = goalRelation == Relation.AWAY,
            facingOpponent = opponent?.let { it == Relation.TOWARD },
            facingAwayFromOpponent = opponent?.let { it == Relation.AWAY },
        )
    }

    /** The ball carrier as the current source sees it, or null when it cannot. */
    fun interface Source {
        fun current(): Snapshot?
    }

    /**
     * The source this build has. It answers null, and [reason] says why without
     * pretending a value exists. Nothing in the app reads the pad to fill it.
     */
    object Unavailable : Source {
        const val REASON =
            "v0.2.4 engine: no guest player, possession, ball or heading reader is exposed; " +
                "runtime/title.h addresses are 0 and the release engine compiles the reader out"

        override fun current(): Snapshot? = null

        fun status(): String = "player signals unavailable: $REASON"
    }

    /**
     * The transition between two samples, for diagnostics: a new carrier, a
     * possession change on the same player, or the ball becoming loose.
     */
    data class Change(
        val previousPlayerId: Int?,
        val playerId: Int?,
        val previousPossession: Possession?,
        val possession: Possession?,
        val carrierChanged: Boolean,
        val possessionChanged: Boolean,
    )

    /** Tracks changes between samples; pure, so possession changes are testable. */
    class Tracker {
        private var previous: Snapshot? = null

        fun update(next: Snapshot?): Change? {
            val before = previous
            previous = next
            if (before == null && next == null) return null
            val playerChanged = before?.playerId != next?.playerId
            val possessionChanged = before?.possession != next?.possession
            if (before != null && next != null && !playerChanged && !possessionChanged) return null
            return Change(
                previousPlayerId = before?.playerId,
                playerId = next?.playerId,
                previousPossession = before?.possession,
                possession = next?.possession,
                carrierChanged = playerChanged,
                possessionChanged = possessionChanged,
            )
        }
    }

    /**
     * How a team's attacking direction is chosen. The title's match state owns
     * the sides and the half; this is the rule applied to that answer, not a
     * guess at it. HOME attacks left-to-right in the first half, the teams swap
     * at half-time, and the reader passes whichever the match state reports.
     */
    fun attackingDirection(attacksLeftToRight: Boolean): AttackingDirection =
        if (attacksLeftToRight) AttackingDirection.LEFT_TO_RIGHT else AttackingDirection.RIGHT_TO_LEFT

    /** The goal direction for that side, relative to the pitch's +X. */
    fun goalDirection(attacking: AttackingDirection): Vec2 = attacking.goal
}

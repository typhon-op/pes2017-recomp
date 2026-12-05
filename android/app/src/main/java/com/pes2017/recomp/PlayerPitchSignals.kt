package com.pes2017.recomp

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The ball carrier's pitch-relative signals, as a pure classification layer.
 *
 * The packaged engine exposes the transport -- `nativePitchSignals` fills a
 * fixed twelve floats (runtime/android/jni.cpp) -- but **every field it carries
 * is still unfilled**: `runtime/title.h` has the client-state chain at 0 ("not
 * derived for this title"), so `ball::Read` reports `available = 0` and the app
 * reads UNKNOWN, and there is no address at all for the ball carrier,
 * possession or the ball. The skill wheel therefore compiles against
 * [PlayerOrientation.assumed] until the engine reports a heading
 * ([orientation]); nothing here reads the camera. See docs/game-state-signals.md.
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

    // ---- the live reader -------------------------------------------------

    /**
     * What the engine's reader answered, decoded with no Android types.
     *
     * [available] is the engine's own word for "this is a live sample". Every
     * other field is only to be read when its bit is in [fields]: the native
     * side marks what it actually read (see runtime/ball_state.h), so a field
     * it could not obtain is absent rather than zero-and-mistaken-for-real.
     */
    data class Reading(
        val available: Boolean,
        val possession: Possession,
        val carrier: Int,
        val carrierTeam: TeamIdentity?,
        val position: Vec2?,
        val facingYawDegrees: Float?,
        val ball: Vec2?,
        val fields: Int,
    ) {
        /** Whether the engine supplied everything [Snapshot] and [classify] need. */
        val complete: Boolean
            get() = available && position != null && facingYawDegrees != null && ball != null &&
                possession != Possession.UNKNOWN

        /**
         * Whether this is a body heading the wheel may compile against: a live
         * sample, the PLAYER_FACING bit, and a value behind it.
         *
         * The bit is what makes the value trustworthy: the native side sets it
         * only for a heading it actually read (runtime/ball_state.h), so a yaw
         * without it -- an older engine's leftover word, a sample that is not
         * live -- is not a heading, whatever the float says.
         */
        val hasFacing: Boolean
            get() = available && (fields and Fields.PLAYER_FACING) != 0 && facingYawDegrees != null
    }

    /** The bits [Reading.fields] carries, mirroring ball::Field. */
    object Fields {
        const val POSSESSION = 1
        const val CARRIER = 2
        const val PLAYER_POSITION = 4
        const val PLAYER_FACING = 8
        const val BALL_POSITION = 16
    }

    /**
     * Decodes the engine's fixed-shape answer. Pure, so [PlayerPitchSignalsTest]
     * covers every case -- including a missing sample -- on the host.
     *
     * A null array (an older engine without `nativePitchSignals`, a JNI failure)
     * is not an exception: it is UNKNOWN, which is the truthful answer.
     */
    fun decode(values: FloatArray?): Reading {
        if (values == null || values.size < LENGTH) {
            return Reading(false, Possession.UNKNOWN, -1, null, null, null, null, 0)
        }
        val available = values[0] >= 1f
        val fields = values[11].toInt()
        val possession = when (values[1].toInt()) {
            1 -> Possession.HOME
            2 -> Possession.AWAY
            3 -> Possession.LOOSE
            else -> Possession.UNKNOWN
        }
        val team = when (values[3].toInt()) {
            1 -> TeamIdentity.HOME
            2 -> TeamIdentity.AWAY
            else -> null
        }
        val carrier = if (fields and Fields.CARRIER != 0) values[2].toInt() else -1
        val position = if (fields and Fields.PLAYER_POSITION != 0) {
            Vec2(values[4], values[5])
        } else {
            null
        }
        val yaw = if (fields and Fields.PLAYER_FACING != 0) values[7] else null
        val ball = if (fields and Fields.BALL_POSITION != 0) Vec2(values[8], values[9]) else null
        return Reading(available, possession, carrier, team, position, yaw, ball, fields)
    }

    /** How many floats `nativePitchSignals` returns. */
    const val LENGTH = 12

    /**
     * The heading the wheel compiles against, for one reading.
     *
     * The live case is the engine's own body yaw, snapped to the nearest of the
     * eight sectors: not the camera, not the direction of travel, and not the
     * team's attacking side. [SkillPlayback.start] latches it, so the move
     * turning the body cannot change the rest of its own sequence.
     *
     * When there is no heading to read -- the client-state chain is underived
     * (runtime/title.h), an engine from before `nativePitchSignals`, a JNI
     * failure -- the answer is [PlayerOrientation.assumed]: the sheet's canonical
     * column with the player's own team side, which is what the catalogue was
     * written for. Nothing is simulated and no yaw is invented; the caller logs
     * the fallback once.
     *
     * A manual [SkillOrientation] mode does not reach this decision at all: see
     * the three-argument overload, which returns the chosen column before the
     * reading is looked at.
     */
    fun orientation(reading: Reading, attackingLeft: Boolean): PlayerOrientation {
        val yaw = reading.facingYawDegrees
        return if (reading.hasFacing && yaw != null) PlayerOrientation.fromYaw(yaw, attackingLeft)
        else PlayerOrientation.assumed(attackingLeft)
    }

    /**
     * The heading the wheel compiles against, for one reading and one
     * [SkillOrientation] mode.
     *
     * The two manual modes answer without reading the engine at all: Face Right
     * is the sheet's canonical column and Face Left its left one, whatever the
     * title reports and whatever the team's attacking side is. They therefore
     * work on every build, including one whose client-state chain is underived,
     * which is why they are a setting rather than a hidden override.
     *
     * Auto is the live decision above, fallback included, so turning the
     * setting back to Auto restores exactly what the wheel did before it
     * existed.
     */
    fun orientation(
        reading: Reading,
        attackingLeft: Boolean,
        mode: Int = SkillOrientation.AUTO,
    ): PlayerOrientation = when (SkillOrientation.normalize(mode)) {
        SkillOrientation.FACE_RIGHT -> PlayerOrientation.CANONICAL
        SkillOrientation.FACE_LEFT -> PlayerOrientation.of(SkillCatalog.Facing.LEFT)
        else -> orientation(reading, attackingLeft)
    }

    /** The same decision on the engine's raw answer, decoded here. */
    fun orientation(values: FloatArray?, attackingLeft: Boolean): PlayerOrientation =
        orientation(decode(values), attackingLeft)

    /** The same decision on the engine's raw answer, for one orientation mode. */
    fun orientation(
        values: FloatArray?,
        attackingLeft: Boolean,
        mode: Int,
    ): PlayerOrientation = orientation(decode(values), attackingLeft, mode)

    /**
     * The engine as the app actually reaches it, through JNI.
     *
     * It asks the real bridge every time: there is no cached value and nothing
     * is simulated, so what a caller sees is what the running title reported
     * this sample. On this build the engine answers `available = 0` -- its
     * carrier and possession addresses are not derived -- and this object then
     * reads UNKNOWN, which is the state the request allows for a value that
     * cannot be reliably obtained.
     */
    object LiveSource : Source {
        /** The engaged engine is the reference: no simulation, no invented ids. */
        override fun current(): Snapshot? {
            val reading = read()
            return snapshotOf(reading)
        }

        /** The engine's possession word, UNKNOWN whenever it has none. */
        fun possession(): Possession = read().possession

        /** The whole decoded answer, for a diagnostics line. */
        fun read(): Reading = decode(
            runCatching { NativeBridge.nativePitchSignals() }.getOrNull(),
        )

        override fun toString(): String =
            "LiveSource(${read().let { "available=${it.available} possession=${it.possession.label}" }})"
    }

    /**
     * A [Snapshot] from a [Reading], or null when the engine did not supply
     * everything a snapshot needs. An incomplete sample is not padded with
     * zeros: a carrier at (0, 0) facing zero is a real place on the pitch.
     */
    fun snapshotOf(
        reading: Reading,
        attacking: AttackingDirection = AttackingDirection.LEFT_TO_RIGHT,
    ): Snapshot? {
        if (!reading.complete) return null
        val position = reading.position ?: return null
        val yaw = reading.facingYawDegrees ?: return null
        val ball = reading.ball ?: return null
        val team = reading.carrierTeam ?: return null
        return Snapshot(
            playerId = reading.carrier,
            team = team,
            possession = reading.possession,
            position = position,
            facingYawDegrees = yaw,
            ball = ball,
            attacking = attacking,
        )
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

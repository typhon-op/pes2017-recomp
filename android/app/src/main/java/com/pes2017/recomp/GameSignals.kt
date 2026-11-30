package com.pes2017.recomp

/**
 * The engine's gameplay-state signals, as a touch macro will read them.
 *
 * Mirrors `runtime/game_signals.h` (documented in docs/game-signals-interface.md):
 * the same field order, the same enum values, the same ABI [VERSION]. Read it with
 * [read]; a snapshot whose groups are not valid is [Snapshot.UNKNOWN] for those
 * groups, never a default that looks like an answer.
 *
 * What this build can answer today: the pose is UNKNOWN until the engine's
 * client-chain constants are derived, and possession and the attacking direction
 * have no traced source at all. So a macro written against this interface must
 * treat UNKNOWN as "do not act", exactly as the defending pad is switched by hand
 * because possession cannot be reported yet (docs/touch-controls.md).
 */
object GameSignals {
    /** The ABI this app was built against. A mismatch means no answer, not a guess. */
    const val VERSION = 1

    /** Fields per snapshot, the length [NativeBridge.nativeGameSignals] fills. */
    const val FIELDS = 14

    private const val FLAG_POSE = 1L shl 0
    private const val FLAG_POSSESSION = 1L shl 1
    private const val FLAG_ATTACK = 1L shl 2
    private const val FLAG_PLAYER = 1L shl 3
    private const val FLAG_READ = 1L shl 4

    /** Whose ball it is. */
    enum class Possession { UNKNOWN, USER_TEAM, OPPONENT, LOOSE }

    /** Which way the controlled team attacks, normalised: never left/right of the screen. */
    enum class AttackDirection(val sign: Int) { UNKNOWN(0), LEFT(-1), RIGHT(1) }

    /** Where the body points, judged against [AttackDirection]. */
    enum class Facing { UNKNOWN, TOWARD_OPPONENT_GOAL, TOWARD_OWN_GOAL, SIDEWAYS }

    /** Where the player is travelling, in the same normalised frame. */
    enum class Movement { UNKNOWN, TOWARD_OPPONENT_GOAL, TOWARD_OWN_GOAL, LATERAL, STATIONARY }

    /** How much to trust the rest of a snapshot. */
    enum class Freshness { UNKNOWN, VALID, STALE }

    /**
     * One snapshot. Every group has its own validity flag: [poseValid],
     * [possessionValid], [attackValid] and [playerValid]. A macro must check the
     * ones it uses; [freshness] is [Freshness.VALID] only for a snapshot the guest
     * published within the engine's window (about a fifth of a second).
     *
     * Units: [x], [y] and [z] are the title's world units (ground plane and
     * height); [yaw] is degrees counter-clockwise from +X, [pitch] degrees
     * positive looking down; [tick] and [ageTicks] are pad polls, one per guest
     * frame.
     */
    data class Snapshot(
        val freshness: Freshness,
        val tick: Long,
        val ageTicks: Long,
        val possession: Possession,
        val attackDirection: AttackDirection,
        val facing: Facing,
        val movement: Movement,
        val playerId: Int,
        val teamId: Int,
        val yawDegrees: Float,
        val x: Float,
        val y: Float,
        val poseValid: Boolean,
        val possessionValid: Boolean,
        val attackValid: Boolean,
        val playerValid: Boolean,
    ) {
        /** Forward along the pitch, as a unit vector: +X or -X in the app's frame. */
        fun forwardX(): Float = attackDirection.sign.toFloat()
    }

    /**
     * The engine's latest snapshot, or null when it has none to give: a build
     * without the interface, a version this app does not know, or nothing
     * published yet.
     */
    fun read(): Snapshot? {
        val out = LongArray(FIELDS)
        val version = try { NativeBridge.nativeGameSignals(out) } catch (_: Throwable) { return null }
        if (version != VERSION) return null
        val flags = out[1]
        val fresh = when (out[2].toInt()) {
            1 -> Freshness.VALID
            2 -> Freshness.STALE
            else -> Freshness.UNKNOWN
        }
        // A snapshot with no read bit, or a stale one, carries no valid group:
        // the engine cleared them, and this is the second line of that defence.
        val usable = fresh == Freshness.VALID && (flags and FLAG_READ) != 0L
        return Snapshot(
            freshness = fresh,
            tick = out[3],
            ageTicks = out[4],
            possession = if (usable && (flags and FLAG_POSSESSION) != 0L)
                Possession.entries.getOrElse(out[5].toInt()) { Possession.UNKNOWN } else Possession.UNKNOWN,
            attackDirection = if (usable && (flags and FLAG_ATTACK) != 0L)
                when (out[6].toInt()) {
                    -1 -> AttackDirection.LEFT
                    1 -> AttackDirection.RIGHT
                    else -> AttackDirection.UNKNOWN
                } else AttackDirection.UNKNOWN,
            facing = if (usable && (flags and FLAG_POSE) != 0L)
                Facing.entries.getOrElse(out[7].toInt()) { Facing.UNKNOWN } else Facing.UNKNOWN,
            movement = if (usable && (flags and FLAG_POSE) != 0L)
                Movement.entries.getOrElse(out[8].toInt()) { Movement.UNKNOWN } else Movement.UNKNOWN,
            playerId = if (usable && (flags and FLAG_PLAYER) != 0L) out[9].toInt() else 0,
            teamId = if (usable && (flags and FLAG_PLAYER) != 0L) out[10].toInt() else 0,
            yawDegrees = if (usable) out[11] / 1000f else 0f,
            x = if (usable) out[12] / 1000f else 0f,
            y = if (usable) out[13] / 1000f else 0f,
            poseValid = usable && (flags and FLAG_POSE) != 0L,
            possessionValid = usable && (flags and FLAG_POSSESSION) != 0L,
            attackValid = usable && (flags and FLAG_ATTACK) != 0L,
            playerValid = usable && (flags and FLAG_PLAYER) != 0L,
        )
    }
}

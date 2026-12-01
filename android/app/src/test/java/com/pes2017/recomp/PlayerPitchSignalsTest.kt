package com.pes2017.recomp

import com.pes2017.recomp.PlayerPitchSignals.AttackingDirection
import com.pes2017.recomp.PlayerPitchSignals.Direction
import com.pes2017.recomp.PlayerPitchSignals.Movement
import com.pes2017.recomp.PlayerPitchSignals.Possession
import com.pes2017.recomp.PlayerPitchSignals.Relation
import com.pes2017.recomp.PlayerPitchSignals.Snapshot
import com.pes2017.recomp.PlayerPitchSignals.TeamIdentity
import com.pes2017.recomp.PlayerPitchSignals.Vec2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ball-carrier classification, checked with explicit pitch data. No test
 * fabricates a possession: the unavailable source is checked to answer null.
 */
class PlayerPitchSignalsTest {

    private fun carrier(
        yaw: Float = 0f,
        moving: Vec2 = Vec2(0f, 0f),
        attacking: AttackingDirection = AttackingDirection.LEFT_TO_RIGHT,
        opponent: Vec2? = null,
        possession: Possession = Possession.HOME,
        playerId: Int = 7,
        team: TeamIdentity = TeamIdentity.HOME,
        position: Vec2 = Vec2(0f, 0f),
        ball: Vec2 = Vec2(0.5f, 0f),
    ) = Snapshot(
        playerId = playerId,
        team = team,
        possession = possession,
        position = position,
        facingYawDegrees = yaw,
        movement = moving,
        velocity = moving,
        ball = ball,
        attacking = attacking,
        nearestOpponent = opponent,
    )

    @Test
    fun theEightPitchDirectionsAreCentredOnTheirNames() {
        assertEquals(Direction.RIGHT, PlayerPitchSignals.direction(1f, 0f))
        assertEquals(Direction.UP_RIGHT, PlayerPitchSignals.direction(1f, 1f))
        assertEquals(Direction.UP, PlayerPitchSignals.direction(0f, 1f))
        assertEquals(Direction.UP_LEFT, PlayerPitchSignals.direction(-1f, 1f))
        assertEquals(Direction.LEFT, PlayerPitchSignals.direction(-1f, 0f))
        assertEquals(Direction.DOWN_LEFT, PlayerPitchSignals.direction(-1f, -1f))
        assertEquals(Direction.DOWN, PlayerPitchSignals.direction(0f, -1f))
        assertEquals(Direction.DOWN_RIGHT, PlayerPitchSignals.direction(1f, -1f))
        assertNull(PlayerPitchSignals.direction(0f, 0f))
        assertEquals(Direction.LEFT, Direction.RIGHT.opposite)
        assertEquals(Direction.DOWN_LEFT, Direction.UP_RIGHT.opposite)
    }

    @Test
    fun theBoundaryBetweenTwoNamesIsAtTwentyTwoAndAHalfDegrees() {
        val justRight = Math.toRadians(22.0).toFloat()
        val justUp = Math.toRadians(23.0).toFloat()
        assertEquals(Direction.RIGHT, PlayerPitchSignals.direction(1f, kotlin.math.tan(justRight)))
        assertEquals(Direction.UP_RIGHT, PlayerPitchSignals.direction(1f, kotlin.math.tan(justUp)))
    }

    @Test
    fun facingAndMovementAreDifferentThings() {
        // Facing up the pitch, running forward: movement is forward.
        val forward = PlayerPitchSignals.classify(carrier(yaw = 90f, moving = Vec2(0f, 1f)))
        assertEquals(Movement.FORWARD.label, forward.movementRelative)
        assertEquals(Direction.UP.label, forward.facingDirection)
        assertEquals(Direction.UP.label, forward.movementDirection)

        // Facing up, running down: the body still points up.
        val backward = PlayerPitchSignals.classify(carrier(yaw = 90f, moving = Vec2(0f, -1f)))
        assertEquals(Movement.BACKWARD.label, backward.movementRelative)
        assertEquals(Direction.UP.label, backward.facingDirection)
        assertEquals(Direction.DOWN.label, backward.movementDirection)

        // Facing up, running right: sideways.
        val sideways = PlayerPitchSignals.classify(carrier(yaw = 90f, moving = Vec2(1f, 0f)))
        assertEquals(Movement.SIDEWAYS.label, sideways.movementRelative)

        // Facing up, running up-right: diagonal.
        val diagonal = PlayerPitchSignals.classify(carrier(yaw = 90f, moving = Vec2(1f, 1f)))
        assertEquals(Movement.DIAGONALLY.label, diagonal.movementRelative)

        val still = PlayerPitchSignals.classify(carrier(yaw = 90f))
        assertEquals(Movement.STATIONARY.label, still.movementRelative)
    }

    @Test
    fun attackingDirectionComesFromTheSideAndTheHalf() {
        assertEquals(Vec2(1f, 0f), PlayerPitchSignals.goalDirection(PlayerPitchSignals.attackingDirection(true)))
        assertEquals(Vec2(-1f, 0f), PlayerPitchSignals.goalDirection(PlayerPitchSignals.attackingDirection(false)))
        assertEquals(AttackingDirection.LEFT_TO_RIGHT, PlayerPitchSignals.attackingDirection(true))
        assertEquals(AttackingDirection.RIGHT_TO_LEFT, PlayerPitchSignals.attackingDirection(false))

        // The same body heading faces the goal in one half and away in the other.
        val facingRight = PlayerPitchSignals.classify(
            carrier(yaw = 0f, attacking = PlayerPitchSignals.attackingDirection(true)),
        )
        val facingLeft = PlayerPitchSignals.classify(
            carrier(yaw = 0f, attacking = PlayerPitchSignals.attackingDirection(false)),
        )
        assertTrue(facingRight.facingGoal)
        assertTrue(facingLeft.facingAwayFromGoal)

        val home = PlayerPitchSignals.classify(carrier(team = TeamIdentity.HOME))
        val away = PlayerPitchSignals.classify(carrier(team = TeamIdentity.AWAY, possession = Possession.AWAY))
        assertEquals("HOME", home.homeAway)
        assertEquals("AWAY", away.homeAway)
        assertFalse(home.homeAway == away.homeAway)
    }

    @Test
    fun facingTheGoalAndRunningAtItAreReportedSeparately() {
        // Facing the goal and running at it.
        val straight = PlayerPitchSignals.classify(carrier(yaw = 0f, moving = Vec2(1f, 1f)))
        assertTrue(straight.facingGoal)
        assertTrue(straight.movingTowardGoalWhileFacingIt)
        assertFalse(straight.movingTowardGoalFacingElsewhere)

        // Running at the goal while looking across the pitch: the second flag.
        val across = PlayerPitchSignals.classify(carrier(yaw = 90f, moving = Vec2(1f, 0f)))
        assertFalse(across.facingGoal)
        assertTrue(across.movingTowardGoalFacingElsewhere)
        assertFalse(across.movingTowardGoalWhileFacingIt)

        // Running away from the goal with the body facing it.
        val back = PlayerPitchSignals.classify(carrier(yaw = 0f, moving = Vec2(-1f, 0f)))
        assertTrue(back.facingGoal)
        assertFalse(back.movingTowardGoalWhileFacingIt)
        assertFalse(back.movingTowardGoalFacingElsewhere)
    }

    @Test
    fun theNearestOpponentIsClassifiedFromTheBody() {
        val opponent = Vec2(10f, 0f)
        assertEquals(Relation.TOWARD.label, PlayerPitchSignals.classify(carrier(yaw = 0f, opponent = opponent)).opponentRelation)
        assertEquals(Relation.AWAY.label, PlayerPitchSignals.classify(carrier(yaw = 180f, opponent = opponent)).opponentRelation)
        assertEquals(Relation.ACROSS.label, PlayerPitchSignals.classify(carrier(yaw = 90f, opponent = opponent)).opponentRelation)
        val noOpponent = PlayerPitchSignals.classify(carrier(yaw = 0f))
        assertNull(noOpponent.opponentRelation)
        assertNull(noOpponent.facingOpponent)
        assertNull(noOpponent.facingAwayFromOpponent)
    }

    @Test
    fun ballDistanceAndSpeedAreReportedFromTheSameSample() {
        val s = PlayerPitchSignals.classify(
            carrier(position = Vec2(10f, 20f), ball = Vec2(13f, 24f), moving = Vec2(3f, 4f)),
        )
        assertEquals(5f, s.ballDistance, 0.001f)
        assertEquals(5f, s.speed, 0.001f)
        assertEquals(10f, s.position.x, 0.001f)
        assertEquals(20f, s.position.y, 0.001f)
    }

    @Test
    fun possessionChangesAreDetectedOnTheSamePlayerAndBetweenCarriers() {
        val tracker = PlayerPitchSignals.Tracker()
        // The first sample is itself a change: nobody had the ball before it.
        val first = tracker.update(carrier(playerId = 7, possession = Possession.HOME))
        assertNotNull(first)
        assertTrue(first!!.carrierChanged)
        assertEquals(7, first.playerId)

        // Same carrier, same possession: no event.
        assertNull(tracker.update(carrier(playerId = 7, possession = Possession.HOME)))

        // The same player loses it to the opponent.
        val lost = tracker.update(carrier(playerId = 7, possession = Possession.AWAY))
        assertNotNull(lost)
        assertFalse(lost!!.carrierChanged)
        assertTrue(lost.possessionChanged)
        assertEquals(Possession.HOME, lost.previousPossession)
        assertEquals(Possession.AWAY, lost.possession)

        // A different carrier.
        val other = tracker.update(carrier(playerId = 9, possession = Possession.AWAY, team = TeamIdentity.AWAY))
        assertNotNull(other)
        assertTrue(other!!.carrierChanged)
        assertEquals(7, other.previousPlayerId)
        assertEquals(9, other.playerId)
        assertFalse(other.possessionChanged)

        // A loose ball.
        val loose = tracker.update(carrier(playerId = 9, possession = Possession.LOOSE, team = TeamIdentity.AWAY))
        assertNotNull(loose)
        assertTrue(loose!!.possessionChanged)
        assertEquals(Possession.LOOSE, loose.possession)

        // No carrier at all.
        val gone = tracker.update(null)
        assertNotNull(gone)
        assertTrue(gone!!.carrierChanged)
        assertNull(gone.playerId)
        assertNull(gone.possession)
    }

    @Test
    fun thisBuildHasNoSourceAndSaysSo() {
        // The release engine exposes no player or possession reader. The
        // signal layer answers null rather than inventing a carrier from input.
        assertNull(PlayerPitchSignals.Unavailable.current())
        val status = PlayerPitchSignals.Unavailable.status()
        assertTrue(status, status.contains("unavailable"))
        assertTrue(status, status.contains("title.h"))
        assertTrue(status, status.contains("release engine"))
    }
}

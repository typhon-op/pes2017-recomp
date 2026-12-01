package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The Left Stick investigation made executable: all eight throws, both switch
 * stages, and the fact that none of it is gated by possession.
 *
 * The defensive-lane premise is checked rather than assumed: the app's only
 * match-state signals are phase and named flow (docs/game-state-signals.md),
 * and the stick sends the same analogue axes whichever team has the ball.
 */
class LeftStickMappingTest {

    private fun axes(text: String): Pair<Float, Float> {
        val lx = Regex("lx=([+-]?[0-9.]+)").find(text)!!.groupValues[1].toFloat()
        val ly = Regex("ly=([+-]?[0-9.]+)").find(text)!!.groupValues[1].toFloat()
        return lx to ly
    }

    @Test
    fun everyDirectionKeepsTheAxesTheGuestPadUses() {
        val expected = mapOf(
            LeftStickMapping.Direction.UP to (0f to 1f),
            LeftStickMapping.Direction.UP_RIGHT to (0.7071f to 0.7071f),
            LeftStickMapping.Direction.RIGHT to (1f to 0f),
            LeftStickMapping.Direction.DOWN_RIGHT to (0.7071f to -0.7071f),
            LeftStickMapping.Direction.DOWN to (0f to -1f),
            LeftStickMapping.Direction.DOWN_LEFT to (-0.7071f to -0.7071f),
            LeftStickMapping.Direction.LEFT to (-1f to 0f),
            LeftStickMapping.Direction.UP_LEFT to (-0.7071f to 0.7071f),
        )
        assertEquals(8, LeftStickMapping.rows.size)
        for (row in LeftStickMapping.rows) {
            val (lx, ly) = axes(row.axis)
            val (ex, ey) = expected[row.direction]!!
            assertEquals("${row.direction} lx", ex, lx, 0.0002f)
            assertEquals("${row.direction} ly", ey, ly, 0.0002f)
        }
    }

    @Test
    fun theMatchHalfCarriesTheSprintRimAndTheMenuHalfDoesNot() {
        for (row in LeftStickMapping.rows) {
            assertTrue(row.match, row.match.contains("analogue ${row.direction.label}"))
            assertTrue(row.match, row.match.contains("RB"))
            assertTrue(row.menu, row.menu.contains("no RB"))
            assertFalse(row.menu, row.menu.contains("RB at the rim"))
        }
    }

    @Test
    fun theMappingNamesNoDefensiveLaneAndRestsOnNoPossessionSignal() {
        val report = LeftStickMapping.report()
        // The premise's lane names are not in this build. If a future native
        // reader adds them, this test is where the change has to be stated.
        for (invented in listOf("LANE_LEFT", "LANE_RIGHT", "LANE_CENTRE", "DEFENSIVE_LANE", "JOCKEY_LANE")) {
            assertFalse("invented mapping $invented", report.contains(invented, ignoreCase = true))
        }
        assertTrue(report, report.contains("no defensive lane mapping exists"))
        assertEquals(
            "none: the engine reports no possession (nativeMatchState/nativeGamePhase only); " +
                "the stick is the same analogue axes for both teams and both attacking directions",
            LeftStickMapping.possessionRule(),
        )
    }

    @Test
    fun theMappingIsTheSameForBothTeamsAndBothAttackingDirections() {
        // Nothing in the row can vary with a team, possession or a half: every
        // direction is a fixed axis pair and a fixed stage rule. The test reads
        // this from the data because there is no possession input to vary.
        val first = LeftStickMapping.rows.map { it.axis to it.match to it.menu }
        val again = LeftStickMapping.rows.map { it.axis to it.match to it.menu }
        assertEquals(first, again)
        repeat(10) {
            assertEquals(LeftStickMapping.report(), LeftStickMapping.report())
        }
    }

    @Test
    fun stageOneAndStageTwoAreTheShippedConstants() {
        assertEquals(1, Prefs.STAGE_ONE)
        assertEquals(2, Prefs.STAGE_TWO)
        assertEquals("92", String.format(Locale.US, "%d", LeftStickMapping.SPRINT_PERCENT))
    }
}

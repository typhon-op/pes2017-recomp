package com.pes2017.recomp

import com.pes2017.recomp.SkillCatalog.Dir
import com.pes2017.recomp.SkillCatalog.Facing
import com.pes2017.recomp.SkillCatalog.Frame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The orientation-aware compilation of the skill wheel.
 *
 * The requirement: a player picks a skill from either ring and PES plays *that*
 * skill, whichever way the controlled player is facing. The catalogue is written
 * in the sheet's "facing right" column, so the pad directions have to be turned
 * into the player's own frame before a single frame is sent.
 *
 * Everything here is pure Kotlin, so the whole of it runs on the host. What it
 * pins is the transform and its use, not the title's opinion of the result --
 * no macro has been played in the title yet (docs/skill-moves.md).
 */
class SkillOrientationTest {

    private fun orientation(degrees: Int, attackingLeft: Boolean = false) =
        PlayerOrientation.fromYaw(degrees.toFloat(), attackingLeft)

    private fun steps(id: String, o: PlayerOrientation) =
        SkillCatalog.at(SkillCatalog.indexOfId(id))!!.stepsFor(o)

    // ---- the heading itself ----------------------------------------------------

    @Test
    fun aHeadingBecomesOneOfEightSectorsAndWrapsEitherWay() {
        assertEquals(0, orientation(0).sectors)
        assertEquals(0, orientation(20).sectors)
        assertEquals(1, orientation(45).sectors)
        assertEquals(2, orientation(90).sectors)
        assertEquals(3, orientation(135).sectors)
        assertEquals(4, orientation(180).sectors)
        assertEquals(5, orientation(225).sectors)
        assertEquals(6, orientation(270).sectors)
        assertEquals(7, orientation(315).sectors)
        // Wrapping: 359 is 0, -90 is 270.
        assertEquals(0, orientation(359).sectors)
        assertEquals(6, orientation(-90).sectors)
        assertEquals(4, orientation(540).sectors)
        assertEquals(0, orientation(0).degrees)
        assertEquals(180, orientation(180).degrees)
    }

    @Test
    fun theTransformIsAMirrorOnlyWhenTheBodyPointsTheOtherWay() {
        // The sheet's own two columns: 0 is as authored, 180 is mirrored.
        assertFalse(orientation(0).mirrorsAcrossTheBody)
        assertTrue(orientation(180).mirrorsAcrossTheBody)
        // Across the pitch on the way back: mirrored.
        assertTrue(orientation(135).mirrorsAcrossTheBody)
        assertTrue(orientation(225).mirrorsAcrossTheBody)
        // Facing up or down the screen carries no evidence in the command list,
        // so it is defined as unmirrored rather than decided by a cosine.
        assertFalse(orientation(90).mirrorsAcrossTheBody)
        assertFalse(orientation(270).mirrorsAcrossTheBody)
        // And the quarter towards the right goal is as authored.
        assertFalse(orientation(45).mirrorsAcrossTheBody)
        assertFalse(orientation(315).mirrorsAcrossTheBody)
    }

    // ---- the directions --------------------------------------------------------

    @Test
    fun everyDirectionFollowsTheBody() {
        val right = orientation(0)
        val left = orientation(180)
        for (dir in Dir.entries) {
            assertEquals("$dir is as authored facing right", dir, right.padDirection(dir, Frame.BODY))
            assertEquals("$dir is mirrored facing left", dir.mirror, left.padDirection(dir, Frame.BODY))
            // Mirroring twice is the original direction, so turning round twice
            // cannot drift the catalogue.
            assertEquals(dir, left.padDirection(left.padDirection(dir, Frame.BODY), Frame.BODY))
        }
        // The cases the sheet names, spelled out.
        assertEquals(Dir.LEFT, left.padDirection(Dir.RIGHT, Frame.BODY))
        assertEquals(Dir.UP, left.padDirection(Dir.UP, Frame.BODY))
        assertEquals(Dir.UP_LEFT, left.padDirection(Dir.UP_RIGHT, Frame.BODY))
        assertEquals(Dir.DOWN_RIGHT, left.padDirection(Dir.DOWN_LEFT, Frame.BODY))
    }

    @Test
    fun aDiagonalFacingFollowsItsHorizontalSide() {
        // Facing down-left: across the pitch, so the sticks are mirrored.
        val downLeft = orientation(225)
        assertEquals(Dir.RIGHT, downLeft.padDirection(Dir.LEFT, Frame.BODY))
        // Facing up-right: the other way along the pitch, so as authored.
        val upRight = orientation(45)
        assertEquals(Dir.LEFT, upRight.padDirection(Dir.LEFT, Frame.BODY))
    }

    @Test
    fun theWholeSequenceIsTransformedNotJustItsFirstStep() {
        for (id in listOf("ronaldo-chop-up", "elastico", "step-over-up", "double-touch-up")) {
            val authored = steps(id, orientation(0))
            val mirrored = steps(id, orientation(180))
            assertEquals("$id keeps its length", authored.size, mirrored.size)
            for ((a, b) in authored.zip(mirrored)) {
                assertEquals("$id mirrors the RS", a.rs.mirror, b.rs)
                assertEquals("$id mirrors the LS", a.ls.mirror, b.ls)
                assertEquals("$id keeps its timing", a.ms, b.ms)
                assertEquals("$id keeps its buttons", a.buttons, b.buttons)
            }
        }
        // Ronaldo Chop Up, both halves, exactly as the sheet writes them.
        val right = steps("ronaldo-chop-up", orientation(0))
        val left = steps("ronaldo-chop-up", orientation(180))
        assertEquals(Dir.RIGHT, right[0].rs)
        assertEquals(Dir.UP, right[1].ls)
        assertEquals(Dir.LEFT, left[0].rs)
        assertEquals(Dir.UP, left[1].ls)
    }

    @Test
    fun theScotchFamilyKeepsItsOwnColumnAtExactlyOneHundredAndEighty() {
        val scotch = SkillCatalog.at(SkillCatalog.indexOfId("l-feint-up"))!!
        assertNotNull(scotch.leftSteps)
        // At 180 the explicit left row is used, untouched by the transform.
        assertEquals(scotch.leftSteps, scotch.stepsFor(Facing.LEFT))
        assertEquals(scotch.leftSteps, scotch.stepsFor(orientation(180)))
        // At any other mirrored facing the canonical row is transformed instead.
        assertEquals(
            scotch.steps[0].rs.mirror,
            scotch.stepsFor(orientation(225))[0].rs,
        )
    }

    // ---- directions that are not body-relative --------------------------------

    @Test
    fun theSombreroAsksForTheOpponentsGoalWhoeverThePlayerFaces() {
        val sombrero = SkillCatalog.at(SkillCatalog.indexOfId("sombrero"))!!
        assertEquals(Frame.PITCH, sombrero.steps[0].lsFrame)
        // Canonical: the goal is to the right.
        assertEquals(Dir.RIGHT, sombrero.stepsFor(orientation(0))[0].ls)
        // Facing the other way: still the same goal, so still the same input.
        assertEquals(Dir.RIGHT, sombrero.stepsFor(orientation(180))[0].ls)
        assertEquals(Dir.RIGHT, sombrero.stepsFor(orientation(225))[0].ls)
        // The half where the team attacks left moves the goal, not the body.
        val attackingLeft = orientation(180, attackingLeft = true)
        assertEquals(Dir.LEFT, sombrero.stepsFor(attackingLeft)[0].ls)
        assertEquals(Dir.LEFT, sombrero.stepsFor(orientation(0, attackingLeft = true))[0].ls)
        // Its R3 is a button, unchanged by either axis.
        assertEquals(SkillCatalog.Bits.R3, sombrero.stepsFor(attackingLeft)[0].buttons)
    }

    // ---- what a compiled macro looks like --------------------------------------

    @Test
    fun everySkillCompilesForEveryFacingAndEveryRate() {
        for (index in 0 until SkillCatalog.COUNT) {
            val skill = SkillCatalog.at(index)!!
            for (sectors in 0 until 8) {
                for (attackingLeft in booleanArrayOf(false, true)) {
                    val o = PlayerOrientation.fromYaw((sectors * 45).toFloat(), attackingLeft)
                    for (rate in intArrayOf(30, 35, 40, 45, 50, 55, 60)) {
                        val frames = SkillMacro.compile(skill, rate, o)
                        assertTrue("${skill.id} plays at $rate fps facing ${o.degrees}", frames.isNotEmpty())
                        val last = frames.last()
                        assertTrue(
                            "${skill.id} ends neutral at $rate fps facing ${o.degrees}",
                            last.buttons == 0 && last.lt == 0 && last.rt == 0 &&
                                last.lx == 0f && last.ly == 0f && last.rx == 0f && last.ry == 0f,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun aCompiledMacroCarriesTheMirroredSticksAtTheSameLength() {
        val right = orientation(0)
        val left = orientation(180)
        for (id in listOf("ronaldo-chop-up", "elastico", "fake-shot")) {
            val skill = SkillCatalog.at(SkillCatalog.indexOfId(id))!!
            val a = SkillMacro.compile(skill, 60, right)
            val b = SkillMacro.compile(skill, 60, left)
            assertEquals("$id: same number of guest frames", a.size, b.size)
            for ((x, y) in a.zip(b)) {
                assertEquals("$id: RS mirrored", x.rx, -y.rx, 0.0001f)
                assertEquals("$id: RS vertical kept", x.ry, y.ry, 0.0001f)
                assertEquals("$id: LS mirrored", x.lx, -y.lx, 0.0001f)
                assertEquals("$id: LS vertical kept", x.ly, y.ly, 0.0001f)
            }
        }
    }

    // ---- the latch -------------------------------------------------------------

    @Test
    fun theOrientationIsLatchedWhenTheMacroStartsAndHeldToTheEnd() {
        val skill = SkillCatalog.at(SkillCatalog.indexOfId("ronaldo-chop-up"))!!
        val start = orientation(180)
        SkillPlayback.stop()
        assertTrue(SkillPlayback.start(skill, 60, start))
        assertEquals("the heading it started with", start, SkillPlayback.orientation)
        // A heading that changes while it plays must not reach the sequence.
        val expect = SkillMacro.compile(skill, 60, start)
        val played = ArrayList<Pair<Float, Float>>()
        var frame = SkillPlayback.nextFrame()
        var index = 0
        while (frame != null) {
            assertEquals("frame $index is the one compiled at the start", expect[index].rx, frame.rx, 0f)
            assertEquals(expect[index].ry, frame.ry, 0f)
            played += frame.rx to frame.ry
            index++
            assertEquals("the latch stays put", start, SkillPlayback.orientation)
            frame = SkillPlayback.nextFrame()
        }
        assertEquals("the whole macro played", expect.size, index)
        assertFalse(SkillPlayback.active)
        SkillPlayback.stop()
    }

    // ---- the two catalogue fixes under a turned body ---------------------------

    @Test
    fun theBodyFeintHasNoLeftStickAtAnyFacing() {
        for (id in listOf("body-feint-up", "body-feint-down")) {
            val skill = SkillCatalog.at(SkillCatalog.indexOfId(id))!!
            for (o in listOf(orientation(0), orientation(90), orientation(180), orientation(225))) {
                val frames = SkillMacro.compile(skill, 60, o)
                assertTrue("$id throws the RS facing ${o.degrees}", frames.any { it.rx != 0f || it.ry != 0f })
                assertFalse("$id has no LS exit facing ${o.degrees}", frames.any { it.lx != 0f || it.ly != 0f })
            }
        }
    }

    @Test
    fun theHalfRouletteIsOneGestureWithNoNeutralInsideIt() {
        // Five legs of the half circle plus the exit; the step over is three plus
        // the exit. Both are sweeps, so neither may have a neutral inside.
        val legs = mapOf("half-roulette-up" to 6, "half-roulette-down" to 6, "step-over-up" to 4)
        for ((id, count) in legs) {
            val skill = SkillCatalog.at(SkillCatalog.indexOfId(id))!!
            assertEquals("$id's steps", count, skill.steps.size)
            val frames = SkillMacro.compile(skill, 60, orientation(0))
            val first = frames.indexOfFirst { it.rx != 0f || it.ry != 0f }
            val last = frames.indexOfLast { it.rx != 0f || it.ry != 0f }
            assertTrue("$id rotates", last > first)
            assertFalse(
                "$id has a neutral frame inside its rotation",
                (first + 1 until last).any { frames[it].rx == 0f && frames[it].ry == 0f },
            )
        }
    }

    // ---- the engine's own heading (nativePitchSignals) --------------------------

    /**
     * The twelve floats the engine returns, laid out as runtime/android/jni.cpp
     * writes them: live flag, possession, carrier, team, position, yaw, ball,
     * field bits. [fields] is what lets a test present a yaw the native side did
     * not set the PLAYER_FACING bit for -- a value that must not be believed.
     */
    private fun sample(
        yaw: Float,
        fields: Int = ALL_FIELDS,
        available: Float = 1f,
    ): FloatArray = FloatArray(PlayerPitchSignals.LENGTH).also { v ->
        v[0] = available
        v[1] = 1f                            // possession: HOME
        v[2] = 7f                            // the carrier's id
        v[3] = 1f                            // its team: HOME
        v[4] = 120f; v[5] = -40f; v[6] = 0f   // where it stands
        v[7] = yaw
        v[8] = 121f; v[9] = -39f; v[10] = 0f  // the ball
        v[11] = fields.toFloat()
    }

    private val ALL_FIELDS =
        PlayerPitchSignals.Fields.POSSESSION or PlayerPitchSignals.Fields.CARRIER or
            PlayerPitchSignals.Fields.PLAYER_POSITION or PlayerPitchSignals.Fields.PLAYER_FACING or
            PlayerPitchSignals.Fields.BALL_POSITION

    /** PlayerOrientation has no equals: compare what the wheel actually reads. */
    private fun assertSameOrientation(
        what: String,
        expected: PlayerOrientation,
        actual: PlayerOrientation,
    ) {
        assertEquals("$what: sectors", expected.sectors, actual.sectors)
        assertEquals("$what: degrees", expected.degrees, actual.degrees)
        assertEquals("$what: team side", expected.attackingLeft, actual.attackingLeft)
        assertEquals("$what: mirror", expected.mirrorsAcrossTheBody, actual.mirrorsAcrossTheBody)
    }

    @Test
    fun theEnginesYawFacesTheWheelForAllEightSectors() {
        for (sector in 0 until 8) {
            val reading = PlayerPitchSignals.decode(sample(sector * 45f))
            assertTrue("sector $sector is a live heading", reading.hasFacing)
            val o = PlayerPitchSignals.orientation(reading, attackingLeft = false)
            assertEquals("sector $sector", sector, o.sectors)
            assertSameOrientation("sector $sector", orientation(sector * 45), o)
            // All eight directions for each of the eight facings: 64 checks.
            for (dir in Dir.entries) {
                val expected = if (o.mirrorsAcrossTheBody) dir.mirror else dir
                assertEquals("facing ${sector * 45}: $dir", expected, o.padDirection(dir, Frame.BODY))
            }
        }
    }

    @Test
    fun everySkillPlaysTheSameFromALiveHeadingAsFromItsSheetColumn() {
        for (index in 0 until SkillCatalog.COUNT) {
            val skill = SkillCatalog.at(index)!!
            for (sector in 0 until 8) {
                val live = PlayerPitchSignals.orientation(
                    PlayerPitchSignals.decode(sample(sector * 45f)),
                    attackingLeft = false,
                )
                val sheet = orientation(sector * 45)
                val played = SkillMacro.compile(skill, 60, live)
                val authored = SkillMacro.compile(skill, 60, sheet)
                assertEquals("${skill.id} at $sector: length", authored.size, played.size)
                for ((a, b) in authored.zip(played)) {
                    assertEquals("${skill.id} at $sector: RS", a.rx, b.rx, 0f)
                    assertEquals("${skill.id} at $sector: RS y", a.ry, b.ry, 0f)
                    assertEquals("${skill.id} at $sector: LS", a.lx, b.lx, 0f)
                    assertEquals("${skill.id} at $sector: LS y", a.ly, b.ly, 0f)
                    assertEquals("${skill.id} at $sector: buttons", a.buttons, b.buttons)
                }
            }
        }
    }

    @Test
    fun aMissingHeadingIsTheAssumedColumnAndNeverAGuess() {
        val noFacingBit = ALL_FIELDS and PlayerPitchSignals.Fields.PLAYER_FACING.inv()
        val cases = listOf(
            "no array from an older engine" to null,
            "an array of the wrong shape" to FloatArray(3),
            "not a live sample" to sample(90f, available = 0f),
            "no PLAYER_FACING bit behind the yaw" to sample(90f, fields = noFacingBit),
        )
        for ((what, values) in cases) {
            val reading = PlayerPitchSignals.decode(values)
            assertFalse("$what: not a heading", reading.hasFacing)
            val o = PlayerPitchSignals.orientation(reading, attackingLeft = false)
            assertSameOrientation(what, PlayerOrientation.assumed(false), o)
            // Never guessed into a mirror: the sheet's own column stands.
            for (dir in Dir.entries) {
                assertEquals("$what: $dir is as authored", dir, o.padDirection(dir, Frame.BODY))
            }
            // The team side still reaches the goalward inputs, and only them.
            val left = PlayerPitchSignals.orientation(reading, attackingLeft = true)
            val sombrero = SkillCatalog.at(SkillCatalog.indexOfId("sombrero"))!!
            assertEquals("$what: the goal is left", Dir.LEFT, sombrero.stepsFor(left)[0].ls)
            assertEquals("$what: the goal is right", Dir.RIGHT, sombrero.stepsFor(o)[0].ls)
        }
    }

    @Test
    fun theEnginesHeadingIsOnlyBelievedWhenItIsLive() {
        // The same yaw with and without the bit the native side sets for it: the
        // float is not trusted on its own.
        val live = PlayerPitchSignals.decode(sample(180f))
        val stale = PlayerPitchSignals.decode(sample(180f, available = 0f))
        assertEquals(4, PlayerPitchSignals.orientation(live, false).sectors)
        assertEquals(0, PlayerPitchSignals.orientation(stale, false).sectors)
        assertTrue(PlayerPitchSignals.orientation(live, false).mirrorsAcrossTheBody)
        assertFalse(PlayerPitchSignals.orientation(stale, false).mirrorsAcrossTheBody)
    }
}

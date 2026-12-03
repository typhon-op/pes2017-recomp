package com.pes2017.recomp

import com.pes2017.recomp.SkillCatalog.Dir
import com.pes2017.recomp.SkillCatalog.Facing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The skill macros played the other way round the body.
 *
 * Every entry in [SkillCatalog] is authored facing right, the way the sheet is
 * written (docs/skill-moves.md). The other half plays the same entry mirrored, so
 * there is still one picker row per skill, and the choice is made once when a
 * macro starts -- the move itself turns the body, so a facing re-read mid-sequence
 * would mirror the rest of it.
 *
 * No Android types, so the whole of it runs on the host. That is the point of
 * doing this in the compiler: a mirror that was read from the engine's player pose
 * could not be tested here, and the pose is not available in this build anyway
 * (game-state-signals.md).
 */
class SkillMirrorTest {

    private fun steps(id: String, facing: Facing) =
        SkillCatalog.at(SkillCatalog.indexOfId(id))!!.stepsFor(facing)

    /** What a step's direction becomes facing left: body-relative mirrors, pitch does not. */
    private fun expected(dir: SkillCatalog.Dir, frame: SkillCatalog.Frame): SkillCatalog.Dir =
        if (frame == SkillCatalog.Frame.PITCH) dir else dir.mirror

    // ---- the direction ---------------------------------------------------------

    @Test
    fun everyDirectionMirrorsAcrossTheBodyAndBack() {
        for (dir in Dir.entries) {
            val mirror = dir.mirror
            assertEquals("$dir mirrors back to itself", dir, mirror.mirror)
            assertEquals("$dir keeps its Y", dir.y, mirror.y, 0f)
            assertEquals("$dir flips its X", -dir.x, mirror.x, 0f)
        }
        assertEquals(Dir.LEFT, Dir.RIGHT.mirror)
        assertEquals(Dir.UP_LEFT, Dir.UP_RIGHT.mirror)
        assertEquals(Dir.DOWN_LEFT, Dir.DOWN_RIGHT.mirror)
        // Straight up and straight down are the same throw facing either way.
        assertEquals(Dir.UP, Dir.UP.mirror)
        assertEquals(Dir.DOWN, Dir.DOWN.mirror)
        assertEquals(Dir.NONE, Dir.NONE.mirror)
    }

    @Test
    fun mirroringChangesTheTwoSticksAndNothingElse() {
        for (index in 0 until SkillCatalog.COUNT) {
            val skill = SkillCatalog.at(index)!!
            val right = skill.stepsFor(Facing.RIGHT)
            val left = skill.stepsFor(Facing.LEFT)
            assertEquals("${skill.id} keeps its length", right.size, left.size)
            for ((authored, mirrored) in right.zip(left)) {
                assertEquals("${skill.id} keeps its timing", authored.ms, mirrored.ms)
                assertEquals("${skill.id} keeps its buttons", authored.buttons, mirrored.buttons)
                assertEquals("${skill.id} keeps its trigger", authored.rt, mirrored.rt)
                assertEquals("${skill.id} keeps its gap", authored.gapMs, mirrored.gapMs)
                assertEquals("${skill.id} mirrors the RS", expected(authored.rs, authored.rsFrame), mirrored.rs)
                // A goalward direction is the same input whichever way the body
                // points, so it is not mirrored with the rest of the step.
                assertEquals("${skill.id} transforms the LS", expected(authored.ls, authored.lsFrame), mirrored.ls)
            }
        }
    }

    // ---- one entry, either column ---------------------------------------------

    @Test
    fun theChopAndTheElasticoPlayTheOtherWayWithNoSecondEntry() {
        // Ronaldo chop up: RS right then LS up; facing left, RS left then LS up.
        assertNull(SkillCatalog.at(SkillCatalog.indexOfId("ronaldo-chop-up"))!!.leftSteps)
        val chopRight = steps("ronaldo-chop-up", Facing.RIGHT)
        val chopLeft = steps("ronaldo-chop-up", Facing.LEFT)
        assertEquals(Dir.RIGHT, chopRight[0].rs)
        assertEquals(Dir.UP, chopRight[1].ls)
        assertEquals(Dir.LEFT, chopLeft[0].rs)
        assertEquals("a vertical exit is the same throw both ways", Dir.UP, chopLeft[1].ls)

        // Elastico: RS down-right then LS up-right; facing left both diagonals flip.
        val elasRight = steps("elastico", Facing.RIGHT)
        val elasLeft = steps("elastico", Facing.LEFT)
        assertEquals(Dir.DOWN_RIGHT, elasRight[0].rs)
        assertEquals(Dir.UP_RIGHT, elasRight[1].ls)
        assertEquals(Dir.DOWN_LEFT, elasLeft[0].rs)
        assertEquals(Dir.UP_LEFT, elasLeft[1].ls)
    }

    @Test
    fun theScotchAndTheDrawAndCloseCarryTheirOwnLeftSequence() {
        // The one family the sheet does not leave to a mirror: the two swap their
        // vertical exit when the carrier faces the other way, so both are stored.
        val up = SkillCatalog.at(SkillCatalog.indexOfId("l-feint-up"))!!
        assertNotNull("the Scotch entry has a left sequence", up.leftSteps)
        assertEquals(up.leftSteps, up.stepsFor(Facing.LEFT))
        assertEquals(Dir.LEFT, up.stepsFor(Facing.RIGHT)[0].rs)
        assertEquals(Dir.UP, up.stepsFor(Facing.RIGHT)[0].ls)
        assertEquals(Dir.RIGHT, up.leftSteps!![0].rs)
        assertEquals(Dir.UP, up.leftSteps!![0].ls)

        val down = SkillCatalog.at(SkillCatalog.indexOfId("l-feint-down"))!!
        assertNotNull("the Draw and Close entry has a left sequence", down.leftSteps)
        assertEquals(Dir.LEFT, down.stepsFor(Facing.RIGHT)[0].rs)
        assertEquals(Dir.DOWN, down.stepsFor(Facing.RIGHT)[0].ls)
        assertEquals(Dir.RIGHT, down.leftSteps!![0].rs)
        assertEquals(Dir.DOWN, down.leftSteps!![0].ls)
    }

    @Test
    fun aCompiledMacroIsMirroredAndKeepsItsFrames() {
        val skill = SkillCatalog.at(SkillCatalog.indexOfId("double-touch-up"))!!
        val right = SkillMacro.compile(skill, 60, Facing.RIGHT)
        val left = SkillMacro.compile(skill, 60, Facing.LEFT)
        assertEquals("the same number of guest frames", right.size, left.size)
        val rightExit = right.first { it.lx != 0f }
        val leftExit = left.first { it.lx != 0f }
        assertTrue("the exit points right one way", rightExit.lx > 0f)
        assertTrue("and left the other", leftExit.lx < 0f)
        assertEquals("with no change to its vertical part", rightExit.ly, leftExit.ly, 0f)
        // Buttons are not stick throws: they are the same on both sides.
        assertEquals(
            right.count { it.buttons != 0 },
            left.count { it.buttons != 0 },
        )
    }

    // ---- the two catalogue fixes ----------------------------------------------

    @Test
    fun aBodyFeintIsAFlickAndAReleaseWithNoExit() {
        for (id in listOf("body-feint-up", "body-feint-down")) {
            val skill = SkillCatalog.at(SkillCatalog.indexOfId(id))!!
            assertEquals("$id is one step", 1, skill.steps.size)
            for (facing in Facing.entries) {
                val frames = SkillMacro.compile(skill, 60, facing)
                assertTrue("$id throws the RS", frames.any { it.rx != 0f || it.ry != 0f })
                assertFalse("$id asks for no LS exit", frames.any { it.lx != 0f || it.ly != 0f })
            }
        }
    }

    @Test
    fun aStepOverRotatesThroughItsDiagonalWithoutAGap() {
        val skill = SkillCatalog.at(SkillCatalog.indexOfId("step-over-up"))!!
        val frames = SkillMacro.compile(skill, 60, Facing.RIGHT)
        val first = frames.indexOfFirst { it.rx != 0f || it.ry != 0f }
        val last = frames.indexOfLast { it.rx != 0f || it.ry != 0f }
        assertTrue("the sweep is there", first >= 0 && last > first)
        assertFalse(
            "a neutral frame inside the quarter circle",
            (first + 1 until last).any { frames[it].rx == 0f && frames[it].ry == 0f },
        )
        assertTrue("it starts right", frames[first].rx > 0f && frames[first].ry == 0f)
        assertTrue("it ends up", frames[last].rx == 0f && frames[last].ry > 0f)
        assertTrue(
            "the diagonal is inside the sweep",
            (first + 1 until last).any { frames[it].rx > 0f && frames[it].ry > 0f },
        )
        // Mirrored, the same sweep runs from the left.
        val left = SkillMacro.compile(skill, 60, Facing.LEFT)
        assertTrue(left.first { it.rx != 0f }.rx < 0f)
        assertTrue(left.last { it.rx != 0f || it.ry != 0f }.ry > 0f)
    }
}

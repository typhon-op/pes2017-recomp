package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The timed macro engine: milliseconds to guest frames at 30-60 fps, the
 * order of a skill's inputs, and the exclusive playback that locks the pad.
 *
 * No Android types are involved, so the whole of it runs on the JVM: what is
 * checked here is the arithmetic and the sequence, not the title's opinion of
 * them. docs/skill-moves.md holds the on-device checklist that has not run.
 */
class SkillMacroTest {

    // ---- milliseconds to frames ----------------------------------------------

    @Test
    fun aStepRoundsToTheNearestFrameAtEveryRateTheAppOffers() {
        // 60 ms is two frames at 30 fps, three at 35, four at 60. The point of
        // converting is that "60 ms" stays 60 ms; a fixed frame count would not.
        assertEquals(2, SkillMacro.framesFor(60, 30))
        assertEquals(2, SkillMacro.framesFor(60, 35))
        assertEquals(2, SkillMacro.framesFor(60, 40))
        assertEquals(3, SkillMacro.framesFor(60, 45))
        assertEquals(3, SkillMacro.framesFor(60, 50))
        assertEquals(3, SkillMacro.framesFor(60, 55))
        assertEquals(4, SkillMacro.framesFor(60, 60))
        // A step of no milliseconds is not a frame at all; a tiny one still is
        // one, because a direction that exists for less than a poll is lost.
        assertEquals(0, SkillMacro.framesFor(0, 60))
        assertEquals(1, SkillMacro.framesFor(1, 30))
    }

    @Test
    fun aMacroKeepsItsRealDurationAtEveryRate() {
        val skill = SkillCatalog.at(SkillCatalog.indexOfId("fake-shot"))!!
        val at60 = SkillMacro.durationFrames(skill, 60)
        val at30 = SkillMacro.durationFrames(skill, 30)
        // Half the frames at half the rate: the same wall-clock length, within
        // the one-frame rounding the accumulator allows.
        assertEquals(at60 / 2.0, at30.toDouble(), 1.5)
        val ms60 = at60 * 1000 / 60
        val ms30 = at30 * 1000 / 30
        assertTrue("60 fps: $ms60 ms, 30 fps: $ms30 ms", kotlin.math.abs(ms60 - ms30) <= 40)
    }

    @Test
    fun everyRateTheSettingOffersCompiles() {
        val skill = SkillCatalog.at(SkillCatalog.indexOfId("roulette-up"))!!
        for (rate in intArrayOf(30, 35, 40, 45, 50, 55, 60)) {
            val frames = SkillMacro.compile(skill, rate)
            assertTrue("compiled at $rate", frames.isNotEmpty())
            // The spin's nine legs plus the exit and the neutral tail.
            assertTrue("$rate fps: ${frames.size} frames", frames.size >= SkillMacro.framesFor(9 * 75 + 140, rate))
        }
    }

    // ---- the sequence --------------------------------------------------------

    @Test
    fun aFakeShotPressesXThenAThenTheExit() {
        val frames = SkillMacro.compile(
            SkillCatalog.at(SkillCatalog.indexOfId("fake-shot"))!!, 60,
        )
        val firstX = frames.indexOfFirst { it.buttons == SkillCatalog.Bits.X }
        val firstA = frames.indexOfFirst { it.buttons == SkillCatalog.Bits.A }
        val exit = frames.indexOfFirst { it.lx != 0f || it.ly != 0f }
        assertTrue("X is pressed", firstX >= 0)
        assertTrue("A follows X", firstA > firstX)
        assertTrue("the LS exit follows the buttons", exit > firstA)
        // Nothing of the pair is held at the same time, or the title would read
        // a different action.
        assertFalse(frames[firstA].buttons and SkillCatalog.Bits.X != 0)
    }

    @Test
    fun theRightStickComesBeforeTheLeftOnATwoPartSkill() {
        val frames = SkillMacro.compile(
            SkillCatalog.at(SkillCatalog.indexOfId("double-touch-up"))!!, 60,
        )
        val rs = frames.indexOfFirst { it.rx != 0f || it.ry != 0f }
        val ls = frames.indexOfFirst { it.lx != 0f || it.ly != 0f }
        assertTrue("the RS flick is there", rs >= 0)
        assertTrue("the LS exit comes after it", ls > rs)
        // The flick is up and the exit is right, exactly as the sheet says.
        assertTrue("RS up", frames[rs].ry > 0f && frames[rs].rx == 0f)
        assertTrue("LS right", frames[ls].lx > 0f && frames[ls].ly == 0f)
    }

    @Test
    fun aStepOverSweepsFromRightToUpBeforeTheExit() {
        val frames = SkillMacro.compile(
            SkillCatalog.at(SkillCatalog.indexOfId("step-over-up"))!!, 60,
        )
        // Collect the RS direction of each frame, collapsing the repeats.
        val directions = ArrayList<Pair<Float, Float>>()
        for (frame in frames) {
            if (frame.rx == 0f && frame.ry == 0f) continue
            val last = directions.lastOrNull()
            if (last == null || last.first != frame.rx || last.second != frame.ry) {
                directions.add(frame.rx to frame.ry)
            }
        }
        assertEquals("right, up-right, up: one quarter circle", 3, directions.size)
        assertTrue("first leg is right", directions[0].first > 0f && directions[0].second == 0f)
        assertTrue("through the diagonal", directions[1].first > 0f && directions[1].second > 0f)
        assertTrue("last leg is up", directions[2].first == 0f && directions[2].second > 0f)
    }

    @Test
    fun theRouletteGoesAllTheWayRoundInOrder() {
        val frames = SkillMacro.compile(
            SkillCatalog.at(SkillCatalog.indexOfId("roulette-up"))!!, 60,
        )
        val seen = ArrayList<Pair<Float, Float>>()
        for (frame in frames) {
            if (frame.rx == 0f && frame.ry == 0f) continue
            val last = seen.lastOrNull()
            if (last == null || last.first != frame.rx || last.second != frame.ry) {
                seen.add(frame.rx to frame.ry)
            }
        }
        // Eight directions plus the ninth leg back to the start.
        assertEquals(9, seen.size)
        assertTrue("starts right", seen[0].first > 0f && seen[0].second == 0f)
        assertTrue("ends right", seen[8].first > 0f && seen[8].second == 0f)
        // Counter-clockwise: the first quarter turns up, not down.
        assertTrue("up-right second", seen[1].first > 0f && seen[1].second > 0f)
    }

    @Test
    fun aDoubleTapHasAGapBetweenThePresses() {
        val frames = SkillMacro.compile(
            SkillCatalog.at(SkillCatalog.indexOfId("speed-burst"))!!, 60,
        )
        val presses = frames.withIndex().filter { it.value.buttons == SkillCatalog.Bits.RB }
        assertTrue("two presses", presses.size >= 2)
        val gap = presses.map { it.index }.zipWithNext().any { (a, b) ->
            // At least one neutral frame between two presses of the same bit.
            (a + 1 until b).any { frames[it].buttons == 0 }
        }
        assertTrue("the pair is separated, so it reads as a double tap", gap)
    }

    @Test
    fun aComboRunsItsFourInputsInTheSheetsOrder() {
        // Fake shot -> Ronaldo chop: X, A, an RS flick right, then the LS up.
        val frames = SkillMacro.compile(
            SkillCatalog.at(SkillCatalog.indexOfId("fake-chop-up"))!!, 60,
        )
        val x = frames.indexOfFirst { it.buttons == SkillCatalog.Bits.X }
        val a = frames.indexOfFirst { it.buttons == SkillCatalog.Bits.A }
        val chop = frames.indexOfFirst { it.rx != 0f }
        val exit = frames.indexOfFirst { it.lx != 0f || it.ly != 0f }
        assertTrue("X first", x >= 0)
        assertTrue("then A", a > x)
        assertTrue("then the RS flick", chop > a)
        assertTrue("then the LS exit", exit > chop)
        // The flick is right and the exit up, the chop's own directions.
        assertTrue(frames[chop].rx > 0f && frames[chop].ry == 0f)
        assertTrue(frames[exit].ly > 0f && frames[exit].lx == 0f)
    }

    @Test
    fun aShieldComboHoldsRtThenDragsAndTurns() {
        // Shield -> drag back -> turn up: RT + LS, RS down, LS left, LS up-right.
        val frames = SkillMacro.compile(
            SkillCatalog.at(SkillCatalog.indexOfId("shield-drag-turn-up"))!!, 60,
        )
        assertTrue("the shield holds RT", frames.first().rt == 255)
        assertTrue("with the LS already pushing", frames.first().ly > 0f)
        val drag = frames.indexOfFirst { it.rx == 0f && it.ry < 0f }
        val left = frames.indexOfFirst { it.lx < 0f }
        val turn = frames.indexOfFirst { it.lx > 0f && it.ly > 0f }
        assertTrue("the drag comes after the shield", drag > 0)
        assertTrue("then the LS left", left > drag)
        assertTrue("then the turn", turn > left)
        // RT is a hold of the first leg only: every later frame has let go, or
        // the turn would still be a shield.
        assertTrue("RT is released", frames.drop(drag).all { it.rt == 0 })
    }

    @Test
    fun theDeflectionsAreThePadScaledOnes() {
        // The RS throw, on a skill that has one.
        val flick = SkillMacro.compile(
            SkillCatalog.at(SkillCatalog.indexOfId("body-feint-up"))!!, 60,
        )
        val rs = flick.first { it.rx != 0f || it.ry != 0f }
        assertEquals(SkillMacro.RS_MAGNITUDE, kotlin.math.hypot(rs.rx, rs.ry), 0.001f)
        // The knock-on is the manual's RT then LS, so it has no RS half at all
        // (the third step this entry used to hold was not in the game) and its
        // LS is the full throw.
        val knock = SkillMacro.compile(
            SkillCatalog.at(SkillCatalog.indexOfId("knock-forward"))!!, 60,
        )
        assertFalse("the knock-on has no RS half", knock.any { it.rx != 0f || it.ry != 0f })
        assertTrue("the knock-on holds RT", knock.any { it.rt != 0 })
        val ls = knock.first { it.lx != 0f || it.ly != 0f }
        assertEquals(SkillMacro.LS_MAGNITUDE, kotlin.math.hypot(ls.lx, ls.ly), 0.001f)
    }

    // ---- exclusive playback --------------------------------------------------

    @Test
    fun aMacroPlaysOnceAndASecondCannotStartOverIt() {
        val skill = SkillCatalog.at(SkillCatalog.indexOfId("rainbow-flick"))!!
        SkillPlayback.stop()
        assertTrue(SkillPlayback.start(skill, 60))
        assertTrue(SkillPlayback.active)
        assertNotNull(SkillPlayback.nextFrame())
        assertFalse("a second skill is refused while one plays", SkillPlayback.start(skill, 60))
        var frames = 0
        while (SkillPlayback.nextFrame() != null) frames++
        assertFalse(SkillPlayback.active)
        assertEquals(0, SkillPlayback.remaining)
        // Once it has finished, the next one is allowed.
        assertTrue(SkillPlayback.start(skill, 60))
        SkillPlayback.stop()
        assertFalse(SkillPlayback.active)
    }

    @Test
    fun stoppingReleasesEverythingAndForgetsTheSkill() {
        val skill = SkillCatalog.at(SkillCatalog.indexOfId("roulette-down"))!!
        SkillPlayback.stop()
        SkillPlayback.start(skill, 30)
        SkillPlayback.nextFrame()
        SkillPlayback.stop()
        assertFalse(SkillPlayback.active)
        assertNull(SkillPlayback.nextFrame())
        assertNull(SkillPlayback.skill)
    }

    @Test
    fun twoPlaybacksUseTheSameLockWhicheverButtonAsked() {
        // The overlay routes both skill buttons through the one player; there
        // is no per-button queue, so one button's macro cannot run inside the
        // other's.
        val first = SkillCatalog.at(SkillCatalog.indexOfId("step-over-down"))!!
        val second = SkillCatalog.at(SkillCatalog.indexOfId("sombrero"))!!
        SkillPlayback.stop()
        assertTrue(SkillPlayback.start(first, 60))
        assertFalse(SkillPlayback.start(second, 60))
        SkillPlayback.stop()
        assertTrue(SkillPlayback.start(second, 60))
        SkillPlayback.stop()
        assertNotEquals(SkillMacro.durationFrames(first, 60), SkillMacro.durationFrames(second, 60))
    }
}

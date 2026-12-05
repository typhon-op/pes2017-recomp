package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Skill Orientation setting: Auto, Face Right and Face Left.
 *
 * Auto follows the title's own body heading (with the team side as its
 * fallback), and the two manual modes always play one column of the sheet
 * without reading the engine at all. The three are checked here on the host,
 * because the whole decision ([PlayerPitchSignals.orientation]) is pure Kotlin;
 * the page that stores the choice only writes it into [Prefs].
 */
class SkillOrientationSettingTest {

    /** A reading with a heading of [yaw] degrees, as `nativePitchSignals` gives it. */
    private fun facing(yaw: Float): FloatArray =
        floatArrayOf(1f, 1f, 7f, 1f, 10f, 10f, 8f, yaw, 0f, 0f, 0f, 8f)

    /** A reading with no heading at all: this build's own answer. */
    private val noHeading = floatArrayOf(1f, 0f, -1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)

    @Test
    fun autoFollowsTheHeadingAndFallsBackToTheTeamSide() {
        // 90 degrees counter-clockwise from screen right is the up sector.
        assertEquals(
            2,
            PlayerPitchSignals.orientation(facing(90f), false, SkillOrientation.AUTO).sectors,
        )
        // With no heading, Auto is the sheet's canonical column with the side.
        assertEquals(
            0,
            PlayerPitchSignals.orientation(noHeading, false, SkillOrientation.AUTO).sectors,
        )
        assertTrue(
            PlayerPitchSignals.orientation(noHeading, true, SkillOrientation.AUTO).attackingLeft,
        )
        // Any stored number that is not one of the three modes is Auto.
        assertEquals(SkillOrientation.AUTO, SkillOrientation.normalize(3))
        assertEquals(SkillOrientation.AUTO, SkillOrientation.normalize(-1))
        assertEquals(SkillOrientation.DEFAULT, SkillOrientation.AUTO)
        assertTrue(SkillOrientation.followsHeading(SkillOrientation.AUTO))
        assertFalse(SkillOrientation.followsHeading(SkillOrientation.FACE_RIGHT))
        assertFalse(SkillOrientation.followsHeading(SkillOrientation.FACE_LEFT))
    }

    @Test
    fun faceRightAlwaysPlaysTheCanonicalColumn() {
        // Whatever the engine reports and whoever the team attacks for, Face
        // Right is the sheet's own right-facing column.
        for (yaw in floatArrayOf(0f, 90f, 180f, 270f, 45f)) {
            for (attackingLeft in booleanArrayOf(false, true)) {
                assertEquals(
                    "Face Right at yaw $yaw, attacks left $attackingLeft",
                    0,
                    PlayerPitchSignals.orientation(facing(yaw), attackingLeft, SkillOrientation.FACE_RIGHT).sectors,
                )
            }
        }
        assertEquals(
            0,
            PlayerPitchSignals.orientation(noHeading, false, SkillOrientation.FACE_RIGHT).sectors,
        )
        assertEquals(
            0,
            PlayerPitchSignals.orientation(noHeading, true, SkillOrientation.FACE_RIGHT).sectors,
        )
    }

    @Test
    fun faceLeftAlwaysPlaysTheLeftColumnAndWorksWithoutAHeading() {
        // The sheet's own 180-degree column, on every reading -- including the
        // one this build actually gives, which has no heading in it.
        for (yaw in floatArrayOf(0f, 90f, 180f, 270f)) {
            for (attackingLeft in booleanArrayOf(false, true)) {
                assertEquals(
                    "Face Left at yaw $yaw, attacks left $attackingLeft",
                    4,
                    PlayerPitchSignals.orientation(facing(yaw), attackingLeft, SkillOrientation.FACE_LEFT).sectors,
                )
            }
        }
        assertEquals(
            4,
            PlayerPitchSignals.orientation(noHeading, false, SkillOrientation.FACE_LEFT).sectors,
        )
        assertEquals(
            4,
            PlayerPitchSignals.orientation(noHeading, true, SkillOrientation.FACE_LEFT).sectors,
        )
    }

    @Test
    fun amanualModeIsIndependentOfTheHeadingAndOfTheTeamSide() {
        // A manual mode answers the same on a reading with a heading and on one
        // without it, which is what makes it usable on this build.
        for (mode in intArrayOf(SkillOrientation.FACE_RIGHT, SkillOrientation.FACE_LEFT)) {
            for (attackingLeft in booleanArrayOf(false, true)) {
                val withHeading = PlayerPitchSignals.orientation(facing(135f), attackingLeft, mode)
                val without = PlayerPitchSignals.orientation(noHeading, attackingLeft, mode)
                assertEquals(withHeading.sectors, without.sectors)
                assertEquals(withHeading.attackingLeft, without.attackingLeft)
            }
        }
    }

    @Test
    fun autoWithACanonicalReadingIsTheSameAsFaceRight() {
        // Auto is the default, so turning the setting off restores exactly what
        // the wheel played before it existed.
        for (id in listOf("drag-back-up", "rainbow-flick", "double-touch-up", "l-feint-down")) {
            val skill = SkillCatalog.at(SkillCatalog.indexOfId(id))!!
            val auto = SkillMacro.compile(
                skill, 60, PlayerPitchSignals.orientation(facing(0f), false, SkillOrientation.AUTO),
            )
            val right = SkillMacro.compile(
                skill, 60, PlayerPitchSignals.orientation(facing(0f), false, SkillOrientation.FACE_RIGHT),
            )
            assertEquals("$id: Auto equals Face Right on a canonical reading", auto.size, right.size)
            var direction = "time"
            for (frame in auto.indices) {
                direction = "frame $frame of $id"
                assertEquals(direction, auto[frame].rx, right[frame].rx, 0f)
                assertEquals(direction, auto[frame].ry, right[frame].ry, 0f)
                assertEquals(direction, auto[frame].lx, right[frame].lx, 0f)
                assertEquals(direction, auto[frame].ly, right[frame].ly, 0f)
                assertEquals(direction, auto[frame].buttons, right[frame].buttons)
                assertEquals(direction, auto[frame].rt, right[frame].rt)
            }
        }
    }

    @Test
    fun faceLeftIsTheSheetLeftColumnAndThePlaybackLatchesIt() {
        val drag = SkillCatalog.at(SkillCatalog.indexOfId("drag-back-up"))!!
        val left = PlayerPitchSignals.orientation(noHeading, false, SkillOrientation.FACE_LEFT)
        val frames = SkillMacro.compile(drag, 60, left)
        // The right-stick half of drag-back-up is the same; its left-stick
        // exit (LS left) is mirrored to the right in the left-facing column.
        val canonical = SkillMacro.compile(drag, 60)
        val rightExit = canonical.lastOrNull { it.lx != 0f || it.ly != 0f }
        val leftExit = frames.lastOrNull { it.lx != 0f || it.ly != 0f }
        assertTrue("the macro has an exit", rightExit != null && leftExit != null)
        assertEquals(-1f, rightExit!!.lx, 0f)
        assertEquals(0f, rightExit.ly, 0f)
        assertEquals(1f, leftExit!!.lx, 0f)
        assertEquals(0f, leftExit.ly, 0f)
        // And the playback latches the choice, so the move turning the body
        // cannot mirror the rest of its own sequence.
        SkillPlayback.stop()
        assertTrue(SkillPlayback.start(drag, 60, left, SkillTuning.DEFAULTS))
        assertEquals(left.sectors, SkillPlayback.orientation.sectors)
        while (SkillPlayback.nextFrame() != null) Unit
        assertEquals(left.sectors, SkillPlayback.orientation.sectors)
        assertFalse(SkillPlayback.active)
        SkillPlayback.stop()
    }
}

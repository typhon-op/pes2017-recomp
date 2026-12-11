package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The five-direction set-piece wheel, without a phone.
 *
 * The fifth direction is not an extra quadrant: 72-degree sectors starting at
 * the right put the fifth wedge at 144 degrees (up and to the left). The deadzone
 * stays a quarter radius and there is no centre action. The corner wheel's fifth
 * sector is deliberately unassigned.
 */
class SetPieceWheelTest {

    private fun sectorAt(degrees: Double): Int {
        val radians = Math.toRadians(degrees)
        return SetPieceWheel.sector(
            (kotlin.math.cos(radians) * 100.0).toFloat(),
            (-kotlin.math.sin(radians) * 100.0).toFloat(),
            100f,
        )
    }

    @Test
    fun theFiveSectorsStartAtTheRight() {
        assertEquals(0, sectorAt(0.0))
        assertEquals(1, sectorAt(72.0))
        assertEquals(2, sectorAt(144.0))
        assertEquals(3, sectorAt(216.0))
        assertEquals(4, sectorAt(288.0))
    }

    @Test
    fun eachSectorIsSeventyTwoDegreesWide() {
        assertEquals(0, sectorAt(35.0))
        assertEquals(1, sectorAt(37.0))
        assertEquals(4, sectorAt(320.0))
        assertEquals(0, sectorAt(359.0))
    }

    @Test
    fun theCentreChoosesNothing() {
        assertEquals(-1, SetPieceWheel.sector(0f, 0f, 100f))
        // A quarter of the radius is inside the deadzone.
        assertEquals(-1, SetPieceWheel.sector(20f, 0f, 100f))
        assertEquals(0, SetPieceWheel.sector(40f, 0f, 100f))
        assertEquals(-1, SetPieceWheel.sector(1f, 0f, 0f))
    }

    @Test
    fun theFreeKickWheelSendsTheFiveSetPieceCommands() {
        val actions = SetPieceWheel.freeKickActions()
        assertEquals(5, actions.size)
        assertTrue(actions.all { it.bound })
        assertEquals(SwipeModifier.LB, actions[0].modifier)
        assertEquals(NativeBridge.X, actions[0].bit)
        assertEquals(NativeBridge.A, actions[1].bit)
        assertEquals(NativeBridge.B, actions[2].bit)
        assertEquals(NativeBridge.Y, actions[3].bit)
        assertEquals(NativeBridge.RB, actions[4].bit)
    }

    @Test
    fun theCornerWheelIsFourDirectionsAndOneUnassigned() {
        val actions = SetPieceWheel.cornerActions()
        assertEquals(5, actions.size)
        assertEquals(NativeBridge.UP, actions[0].bit)
        assertEquals(NativeBridge.RIGHT, actions[1].bit)
        assertEquals(NativeBridge.DOWN, actions[2].bit)
        assertEquals(NativeBridge.LEFT, actions[3].bit)
        assertFalse(actions[4].bound)
    }

    @Test
    fun anUnknownSectorSendsNothing() {
        assertFalse(SetPieceWheel.actionAt(SetPieceWheel.CORNER, -1).bound)
        assertFalse(SetPieceWheel.actionAt(SetPieceWheel.CORNER, 5).bound)
        assertFalse(SetPieceWheel.actionAt("something-else", 0).bound)
    }

    @Test
    fun theWindowIsTwelveSecondsAndATapRenewsIt() {
        val until = SetPieceWheel.arm(1_000L)
        assertEquals(1_000L + SetPieceWheel.WINDOW_MS, until)
        assertTrue(SetPieceWheel.isArmed(until, 1_000L))
        assertTrue(SetPieceWheel.isArmed(until, until - 1))
        assertFalse(SetPieceWheel.isArmed(until, until))
        assertEquals(0L, SetPieceWheel.remainingMs(until, until + 5))
        assertEquals(SetPieceWheel.WINDOW_MS, SetPieceWheel.remainingMs(SetPieceWheel.arm(5_000L), 5_000L))
    }

    @Test
    fun thePadCarriesTheThreeControlsAndTheSkillWheelIsUntouched() {
        val pad = ControlLayout.parse(BuiltinLayout.JSON, 800f, 360f)
            ?: error("the shipped pad must parse")
        assertEquals(ControlKind.SET_PIECE_SHOW, pad.find(SetPieceWheel.TOGGLE)?.kind)
        assertEquals(ControlKind.SET_PIECE, pad.find(SetPieceWheel.FREE_KICK)?.kind)
        assertEquals(ControlKind.SET_PIECE, pad.find(SetPieceWheel.CORNER)?.kind)
        // Off until the player puts them on the pad, like the swipe patch.
        assertFalse(pad.find(SetPieceWheel.FREE_KICK)!!.visible)
        assertFalse(pad.find(SetPieceWheel.CORNER)!!.visible)
        // The two skill wheels are untouched: same ids, same kind, same four.
        assertEquals(ControlKind.TRICK, pad.find("trick")?.kind)
        assertEquals(ControlKind.TRICK, pad.find("trick2")?.kind)
    }

    @Test
    fun theSkillWheelKeepsItsFourSectors() {
        // T-W1 changes the new wheels only.
        assertEquals(4, TrickWheel.SECTORS)
    }
}

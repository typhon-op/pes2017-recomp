package com.pes2017.recomp

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The physical pad's axis table, pinned device family by device family.
 *
 * [GamepadInput] needs a phone and a cable, but the decision this file tests is
 * pure and it is the whole translation from what a controller reports to the
 * pad state `nativePadState` takes. The families below are the ones a USB/OTG
 * controller arrives as -- an Xbox pad, a DualShock, an older DirectInput pad,
 * a wheel, a pad with both triggers on one axis -- and a wrong answer here is a
 * stick that walks on its own or a trigger that never fires, with nothing on
 * screen to say which entry is wrong.
 */
class PadMappingTest {

    private val stick = PadMapping.Range(-1f, 1f)
    private val trigger = PadMapping.Range(0f, 1f)

    private fun pad(vararg axes: Pair<Int, PadMapping.Range>) = PadMapping.resolve(axes.toMap())

    /** The Xbox 360 pad's ranges, wired over USB/OTG and over Bluetooth alike. */
    private fun xbox360() = pad(
        PadMapping.AXIS_X to stick, PadMapping.AXIS_Y to stick,
        PadMapping.AXIS_RX to stick, PadMapping.AXIS_RY to stick,
        PadMapping.AXIS_Z to trigger, PadMapping.AXIS_RZ to trigger,
        PadMapping.AXIS_HAT_X to stick, PadMapping.AXIS_HAT_Y to stick,
    )

    /** One motion sample, as `event.getAxisValue` would answer it. */
    private fun values(vararg axes: Pair<Int, Float>): (Int) -> Float {
        val held = axes.toMap()
        return { axis -> held[axis] ?: 0f }
    }

    @Test
    fun theAxisIdsAreTheOnesMotionEventNumbers() {
        // The table repeats the ids so it stays free of Android types; this is
        // what keeps the copies honest.
        assertEquals(MotionEvent.AXIS_X, PadMapping.AXIS_X)
        assertEquals(MotionEvent.AXIS_Y, PadMapping.AXIS_Y)
        assertEquals(MotionEvent.AXIS_Z, PadMapping.AXIS_Z)
        assertEquals(MotionEvent.AXIS_RX, PadMapping.AXIS_RX)
        assertEquals(MotionEvent.AXIS_RY, PadMapping.AXIS_RY)
        assertEquals(MotionEvent.AXIS_RZ, PadMapping.AXIS_RZ)
        assertEquals(MotionEvent.AXIS_HAT_X, PadMapping.AXIS_HAT_X)
        assertEquals(MotionEvent.AXIS_HAT_Y, PadMapping.AXIS_HAT_Y)
        assertEquals(MotionEvent.AXIS_LTRIGGER, PadMapping.AXIS_LTRIGGER)
        assertEquals(MotionEvent.AXIS_RTRIGGER, PadMapping.AXIS_RTRIGGER)
        assertEquals(MotionEvent.AXIS_THROTTLE, PadMapping.AXIS_THROTTLE)
        assertEquals(MotionEvent.AXIS_GAS, PadMapping.AXIS_GAS)
        assertEquals(MotionEvent.AXIS_BRAKE, PadMapping.AXIS_BRAKE)
    }

    @Test
    fun theXboxPadPutsItsTriggersOnZAndItsRightStickOnRx() {
        val roles = xbox360()
        assertEquals(PadMapping.AXIS_RX, roles.rightX)
        assertEquals(PadMapping.AXIS_RY, roles.rightY)
        assertEquals(PadMapping.AXIS_Z, roles.leftTrigger)
        assertEquals(PadMapping.AXIS_RZ, roles.rightTrigger)

        val sample = roles.sample(values(PadMapping.AXIS_RX to 1f, PadMapping.AXIS_RZ to 1f))
        assertEquals(1f, sample.rightX, 0f)
        assertEquals(255, sample.leftTrigger + sample.rightTrigger)

        // Pulling the left trigger must not move the right stick: Z driving the
        // right stick's X is the bug this table replaced.
        val held = roles.sample(values(PadMapping.AXIS_Z to 1f))
        assertEquals(0f, held.rightX, 0f)
        assertEquals(255, held.leftTrigger)
        assertNotEquals(roles.rightX, roles.leftTrigger)
    }

    @Test
    fun aDualShockFourReportsTheSameArrangement() {
        // USB or Bluetooth, the ranges are the Xbox pad's -- so the same answer.
        val roles = xbox360()
        assertEquals(PadMapping.AXIS_RX, roles.rightX)
        assertEquals(PadMapping.AXIS_Z, roles.leftTrigger)
        assertEquals(PadMapping.AXIS_RZ, roles.rightTrigger)
    }

    @Test
    fun anOlderPadKeepsItsRightStickOnZ() {
        // A DirectInput-shaped pad: Z/RZ centred, the right stick, and no
        // analogue trigger at all (its L2/R2 arrive as keys).
        val roles = pad(
            PadMapping.AXIS_X to stick, PadMapping.AXIS_Y to stick,
            PadMapping.AXIS_Z to stick, PadMapping.AXIS_RZ to stick,
            PadMapping.AXIS_HAT_X to stick, PadMapping.AXIS_HAT_Y to stick,
        )
        assertEquals(PadMapping.AXIS_Z, roles.rightX)
        assertEquals(PadMapping.AXIS_RZ, roles.rightY)
        assertFalse(roles.hasTrigger)
        assertEquals(1f, roles.sample(values(PadMapping.AXIS_Z to 1f)).rightX, 0f)
        // No trigger axis, so a digital L2/R2 press is never cleared by a stick
        // move: both sides come back as "leave the last value".
        val sample = roles.sample(values(PadMapping.AXIS_Z to 1f))
        assertEquals(PadMapping.UNCHANGED, sample.leftTrigger)
        assertEquals(PadMapping.UNCHANGED, sample.rightTrigger)
    }

    @Test
    fun theNamedTriggersWinWhenThePadReportsBoth() {
        // A DualShock 4 on a newer Android reports LTRIGGER/RTRIGGER *and*
        // Z/RZ. The named pair is the trigger, so nothing is read twice.
        val roles = pad(
            PadMapping.AXIS_X to stick, PadMapping.AXIS_Y to stick,
            PadMapping.AXIS_RX to stick, PadMapping.AXIS_RY to stick,
            PadMapping.AXIS_LTRIGGER to trigger, PadMapping.AXIS_RTRIGGER to trigger,
            PadMapping.AXIS_Z to trigger, PadMapping.AXIS_RZ to trigger,
        )
        assertEquals(PadMapping.AXIS_LTRIGGER, roles.leftTrigger)
        assertEquals(PadMapping.AXIS_RTRIGGER, roles.rightTrigger)
    }

    @Test
    fun brakeAndGasAreTheTriggersOnAWheel() {
        val roles = pad(
            PadMapping.AXIS_X to stick, PadMapping.AXIS_Y to stick,
            PadMapping.AXIS_RX to stick, PadMapping.AXIS_RY to stick,
            PadMapping.AXIS_BRAKE to trigger, PadMapping.AXIS_GAS to trigger,
        )
        assertEquals(PadMapping.AXIS_BRAKE, roles.leftTrigger)
        assertEquals(PadMapping.AXIS_GAS, roles.rightTrigger)
        val sample = roles.sample(values(PadMapping.AXIS_GAS to 1f))
        assertEquals(255, sample.rightTrigger)
        assertEquals(0, sample.leftTrigger)
    }

    @Test
    fun oneSharedTriggerAxisIsSplitInTwo() {
        // The cheap OTG pad that puts both triggers on one centred axis: +1 is
        // RT, -1 is LT, and the rest point is the middle of that axis.
        val roles = pad(
            PadMapping.AXIS_X to stick, PadMapping.AXIS_Y to stick,
            PadMapping.AXIS_RX to stick, PadMapping.AXIS_RY to stick,
            PadMapping.AXIS_THROTTLE to stick,
        )
        assertEquals(PadMapping.AXIS_THROTTLE, roles.combinedTrigger)

        val right = roles.sample(values(PadMapping.AXIS_THROTTLE to 1f))
        assertEquals(0, right.leftTrigger)
        assertEquals(255, right.rightTrigger)

        val left = roles.sample(values(PadMapping.AXIS_THROTTLE to -1f))
        assertEquals(255, left.leftTrigger)
        assertEquals(0, left.rightTrigger)

        val rest = roles.sample(values(PadMapping.AXIS_THROTTLE to 0f))
        assertEquals(0, rest.leftTrigger)
        assertEquals(0, rest.rightTrigger)
    }

    @Test
    fun theGuestSticksPointUp() {
        val roles = xbox360()
        val up = roles.sample(values(PadMapping.AXIS_Y to -1f, PadMapping.AXIS_RY to -1f))
        assertEquals(1f, up.leftY, 0f)
        assertEquals(1f, up.rightY, 0f)

        val down = roles.sample(values(PadMapping.AXIS_Y to 1f, PadMapping.AXIS_RY to 1f))
        assertEquals(-1f, down.leftY, 0f)
        assertEquals(-1f, down.rightY, 0f)
    }

    @Test
    fun aRestingStickSendsNothing() {
        assertEquals(0f, PadMapping.stick(0f, stick), 0f)
        assertEquals(0f, PadMapping.stick(0.08f, stick), 0f)
        assertEquals(0f, PadMapping.stick(-0.08f, stick), 0f)
        // The device's own flat zone is used when it is the wider one.
        assertEquals(0f, PadMapping.stick(0.3f, PadMapping.Range(-1f, 1f, 0.3f)), 0f)
        // Past it the rest of the throw is rescaled, so full is still full and
        // the edge of the zone is not a jump into dead travel.
        val expected = (0.54f - 0.08f) / 0.92f
        assertEquals(expected, PadMapping.stick(0.54f, stick), 1e-5f)
        assertEquals(1f, PadMapping.stick(1f, stick), 0f)
        assertEquals(-1f, PadMapping.stick(-1f, stick), 0f)
        assertEquals(-expected, PadMapping.stick(-0.54f, stick), 1e-5f)
    }

    @Test
    fun aTriggerIsScaledFromItsOwnRange() {
        assertEquals(0, PadMapping.trigger(0f, trigger))
        assertEquals(255, PadMapping.trigger(1f, trigger))
        assertEquals(255, PadMapping.trigger(2f, trigger))
        assertEquals(0, PadMapping.trigger(-1f, trigger))
        // A pad whose trigger rests at 0.2 pulls from there, not from zero.
        val late = PadMapping.Range(0.2f, 1f)
        assertEquals(0, PadMapping.trigger(0.2f, late))
        assertEquals(255, PadMapping.trigger(1f, late))
        assertEquals((0.125f * 255f).toInt(), PadMapping.trigger(0.3f, late))
    }

    @Test
    fun aPadWithNoRightStickStatesNeutralRightAxes() {
        val roles = pad(PadMapping.AXIS_X to stick, PadMapping.AXIS_Y to stick)
        assertFalse(roles.hasRightStick)
        val sample = roles.sample(values(PadMapping.AXIS_X to 1f))
        assertEquals(1f, sample.leftX, 0f)
        assertEquals(0f, sample.rightX, 0f)
        assertEquals(0f, sample.rightY, 0f)
    }

    @Test
    fun theLogLineNamesWhatWasFound() {
        // This is the one line a pad gets in logcat, so its wording is pinned:
        // "right stick RX/RY, LT Z / RT RZ, d-pad hat" is the answer to "why
        // does my controller do that" when there is no controller in hand.
        assertEquals(
            "right stick RX/RY, LT Z / RT RZ, d-pad hat",
            xbox360().describe(),
        )
        val directInput = pad(
            PadMapping.AXIS_X to stick, PadMapping.AXIS_Y to stick,
            PadMapping.AXIS_Z to stick, PadMapping.AXIS_RZ to stick,
        )
        assertEquals(
            "right stick Z/RZ, no analogue triggers, d-pad keys",
            directInput.describe(),
        )
        val shared = pad(
            PadMapping.AXIS_X to stick, PadMapping.AXIS_Y to stick,
            PadMapping.AXIS_RX to stick, PadMapping.AXIS_RY to stick,
            PadMapping.AXIS_THROTTLE to stick,
        )
        assertEquals(
            "right stick RX/RY, LT/RT split on THROTTLE, d-pad keys",
            shared.describe(),
        )
        assertEquals("none", PadMapping.axisName(PadMapping.NO_AXIS))
    }

    @Test
    fun theHatIsReadOnlyWhenThePadReportsOne() {
        assertTrue(xbox360().hasHat)
        val keysOnly = pad(
            PadMapping.AXIS_X to stick, PadMapping.AXIS_Y to stick,
            PadMapping.AXIS_RX to stick, PadMapping.AXIS_RY to stick,
        )
        assertFalse(keysOnly.hasHat)
    }
}

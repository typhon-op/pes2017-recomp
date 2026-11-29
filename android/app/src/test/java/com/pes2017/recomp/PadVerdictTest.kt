package com.pes2017.recomp

import android.view.InputDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The table that decides what a device is, read from the same side a logcat is.
 *
 * Each reason is pinned because it is what someone with a controller that does
 * nothing reads at the one moment they need it: "sources KEYBOARD|MOUSE: no
 * JOYSTICK or GAMEPAD source" ends the search, "it did not work" starts one.
 */
class PadVerdictTest {

    private val pad = InputDevice.SOURCE_JOYSTICK or InputDevice.SOURCE_GAMEPAD

    @Test
    fun aVirtualDeviceIsNamedAsOne() {
        assertEquals(
            PadVerdict.VIRTUAL,
            PadVerdict.reject(virtual = true, external = true, sources = pad),
        )
    }

    @Test
    fun aPhoneOwnedDeviceIsNotAPad() {
        assertEquals(
            PadVerdict.INTERNAL,
            PadVerdict.reject(virtual = false, external = false, sources = pad),
        )
    }

    @Test
    fun aReceiverWithoutAPadSourceSaysWhichIsMissing() {
        val reason = PadVerdict.reject(
            virtual = false,
            external = true,
            sources = InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_MOUSE,
        )
        assertEquals(PadVerdict.NO_PAD_SOURCE, reason)
    }

    @Test
    fun anOtgPadIsAcceptedOnEitherSourceAlone() {
        assertNull(PadVerdict.reject(false, true, InputDevice.SOURCE_JOYSTICK))
        assertNull(PadVerdict.reject(false, true, InputDevice.SOURCE_GAMEPAD))
        assertNull(PadVerdict.reject(false, true, pad))
        // A USB pad in its PS3 or D-input mode often also names keys and a d-pad,
        // and one of those sources alone must not be enough to turn it away.
        assertNull(
            PadVerdict.reject(
                false,
                true,
                InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_DPAD or InputDevice.SOURCE_JOYSTICK,
            ),
        )
    }

    @Test
    fun theSourcesAreSpelledTheWayAndroidNamesThem() {
        assertEquals("none", PadVerdict.sources(0))
        assertEquals("KEYBOARD", PadVerdict.sources(InputDevice.SOURCE_KEYBOARD))
        assertEquals(
            "KEYBOARD|MOUSE",
            PadVerdict.sources(InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_MOUSE),
        )
        assertEquals(
            "DPAD|GAMEPAD|JOYSTICK",
            PadVerdict.sources(pad or InputDevice.SOURCE_DPAD),
        )
    }

    @Test
    fun anUnnamedSourceBitIsPrintedRatherThanDropped() {
        assertEquals("0x80000000", PadVerdict.sources(0x80000000.toInt()))
        assertEquals(
            "JOYSTICK|0x80000000",
            PadVerdict.sources(InputDevice.SOURCE_JOYSTICK or 0x80000000.toInt()),
        )
    }
}

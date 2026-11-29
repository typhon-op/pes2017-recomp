package com.pes2017.recomp

import android.view.InputDevice

/**
 * What the app decides about a device it can see, and why.
 *
 * A device is played through only when it is external, is not virtual, and
 * names a joystick or gamepad source. Which of those it failed is the
 * difference between "the controller is not plugged in" and "the controller is
 * plugged in and the driver describes it as a keyboard", and neither shows up
 * anywhere else -- so the same table that decides also says it, in logcat.
 *
 * Pure: primitives in, a sentence out, so the wording is pinned by a JVM test
 * rather than read off a phone.
 */
object PadVerdict {

    /** A decoy: the system or another app makes one up; there is no hardware. */
    const val VIRTUAL = "virtual device, not hardware"

    /** The phone's own buttons, sensors and screen: hardware, but not a pad. */
    const val INTERNAL = "built into the phone, not an external pad"

    /** A receiver or cable that only reports keys or a mouse. */
    const val NO_PAD_SOURCE = "no JOYSTICK or GAMEPAD source"

    /**
     * Why a device is not a pad, or null when it is one.
     *
     * The checks run in this order, and each reason is the thing a reader of
     * the log has to act on: not the controller at all, not a controller the
     * phone owns, and -- the one an OTG pad hits -- a device whose driver
     * offers no pad source.
     */
    fun reject(virtual: Boolean, external: Boolean, sources: Int): String? = when {
        virtual -> VIRTUAL
        !external -> INTERNAL
        sources and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK &&
            sources and InputDevice.SOURCE_GAMEPAD != InputDevice.SOURCE_GAMEPAD -> NO_PAD_SOURCE
        else -> null
    }

    /**
     * The sources a device names, printed as it names them, in a fixed order so
     * two lines for the same pad read the same way.
     */
    fun sources(sources: Int): String {
        if (sources == 0) return "none"
        val named = ArrayList<String>()
        var known = 0
        for (i in BITS.indices) {
            val bit = BITS[i]
            if (sources and bit != bit) continue
            named.add(NAMES[i])
            known = known or bit
        }
        // Whatever else a vendor set is shown rather than dropped: a hex tail is
        // the difference between "we were told nothing" and "we were told
        // something we have no name for".
        val rest = sources and known.inv()
        if (rest != 0) named.add("0x" + Integer.toHexString(rest))
        return named.joinToString("|")
    }

    /** The bits that get a name, in the order they are printed. */
    private val BITS = intArrayOf(
        InputDevice.SOURCE_KEYBOARD,
        InputDevice.SOURCE_DPAD,
        InputDevice.SOURCE_GAMEPAD,
        InputDevice.SOURCE_JOYSTICK,
        InputDevice.SOURCE_TOUCHSCREEN,
        InputDevice.SOURCE_MOUSE,
        InputDevice.SOURCE_STYLUS,
        InputDevice.SOURCE_TRACKBALL,
        InputDevice.SOURCE_TOUCHPAD,
        InputDevice.SOURCE_ROTARY_ENCODER,
    )

    private val NAMES = arrayOf(
        "KEYBOARD", "DPAD", "GAMEPAD", "JOYSTICK", "TOUCHSCREEN",
        "MOUSE", "STYLUS", "TRACKBALL", "TOUCHPAD", "ROTARY_ENCODER",
    )
}

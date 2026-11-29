package com.pes2017.recomp

import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * A physical controller, turned into the same state the touch pad produces.
 *
 * Android reports pads through two channels -- keys for the buttons, motion
 * events for the sticks and triggers -- and a device can appear on either
 * before the other. Both are funnelled here so the runtime sees one pad per
 * player, whichever way its parts arrived.
 *
 * The whole thing can be switched off (Prefs.gamepadEnabled). That is not a
 * nicety: plenty of phones enumerate something as a gamepad that is not one,
 * and a stick reading half-left that nobody is touching makes the game
 * unplayable in a way nothing else explains.
 */
class GamepadInput {

    private var enabled = true

    /** Said in the log when the count changes, so a slot that should not be
     *  connected shows up there rather than as a mystery second player. */
    private var reportedPads = 0

    /** First player slot a physical pad takes; 1 leaves slot 0 to the touch controls. */
    var firstSlot = 0
        set(value) {
            val v = value.coerceIn(0, 1)
            if (field == v) return
            field = v
            // Every pad is let go and numbered again from the new base. A state
            // push does not make a slot connected (runtime/android/input.cpp),
            // so the last state goes out before the disconnect, and only for
            // slots that really have a device on them.
            for (slot in 0 until 4) {
                val had = slots.containsValue(slot)
                buttons[slot] = 0; axes[slot].fill(0f); triggers[slot].fill(0)
                if (had) {
                    push(slot)
                    NativeBridge.nativePadConnected(slot, false)
                }
            }
            slots.clear()
            if (enabled) refreshDevices()
        }

    /** Android device id -> player slot, 0..3. */
    private val slots = HashMap<Int, Int>()

    /**
     * Android device id -> where that device keeps its sticks and triggers
     * ([PadMapping]). A wired, OTG pad and a Bluetooth one do not agree about
     * that, and the ranges a device reports are what settles it, once, rather
     * than a "Z first" guess on every event.
     */
    private val mappings = HashMap<Int, PadMapping.Roles>()

    /** Device ids already explained in the log, so one line each rather than one
     *  every time the devices are read again. */
    private val explained = HashSet<Int>()
    private val buttons = IntArray(4)
    private val axes = Array(4) { FloatArray(4) }       // lx, ly, rx, ry
    private val triggers = Array(4) { IntArray(2) }

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (!value) {
            // Everything let go, or whatever was held stays held forever. Only
            // the slots with a device on them: a state push is not what makes
            // a slot connected.
            for (slot in 0 until 4) {
                if (!slots.containsValue(slot)) continue
                buttons[slot] = 0
                axes[slot].fill(0f)
                triggers[slot][0] = 0
                triggers[slot][1] = 0
                push(slot)
            }
        }
        NativeBridge.nativePadEnabled(value)
        if (value) refreshDevices()
    }

    fun isEnabled(): Boolean = enabled

    /**
     * Lets go of every slot a physical pad is on. A skill macro takes the pad
     * for its whole length, and a state the runtime already holds would
     * otherwise be merged into every frame of it: `push` only mutes the slot
     * the next event belongs to, and a button held down with no new event never
     * sends one. Called once when a macro starts, and by the overlay's
     * everything-up path.
     */
    fun muteAll() {
        for (slot in 0 until 4) {
            if (!slots.containsValue(slot)) continue
            buttons[slot] = 0
            axes[slot].fill(0f)
            triggers[slot][0] = 0
            triggers[slot][1] = 0
            push(slot)
        }
    }

    /** Called at start-up and whenever a device is added or removed. */
    fun refreshDevices() {
        val seen = HashSet<Int>()
        val candidateDevices = ArrayList<InputDevice>()
        val present = HashSet<Int>()
        for (id in InputDevice.getDeviceIds()) {
            present.add(id)
            val device = InputDevice.getDevice(id)
            if (device == null) {
                explain(id, GONE)
                continue
            }
            val reason = PadVerdict.reject(device.isVirtual, device.isExternal, device.sources)
            if (reason != null) {
                explain(device, reason)
                continue
            }
            seen.add(id)
            candidateDevices.add(device)
        }
        // A device that is unplugged and comes back is explained again if it is
        // still not a pad; one that stays in stays quiet.
        explained.retainAll(present)

        // Sort candidates so external controllers (Bluetooth and USB) are prioritized
        // and assigned to slot 0 (Player 1).
        candidateDevices.sortBy { device ->
            // External controllers are given priority (false < true; negated so external comes first)
            !device.isExternal
        }

        for (device in candidateDevices) {
            val id = device.id
            if (!slots.containsKey(id)) {
                val slot = (firstSlot until 4).firstOrNull { free -> !slots.containsValue(free) }
                if (slot == null) {
                    explain(device, CROWDED)
                    continue
                }
                slots[id] = slot
                if (enabled) NativeBridge.nativePadConnected(slot, true)
            }
        }

        val gone = slots.keys.filter { it !in seen }
        for (id in gone) {
            val slot = slots.remove(id) ?: continue
            mappings.remove(id)
            buttons[slot] = 0
            axes[slot].fill(0f)
            triggers[slot][0] = 0
            triggers[slot][1] = 0
            NativeBridge.nativePadConnected(slot, false)
        }
        reportPads()
    }

    /**
     * Says once, in logcat, why a device that is plugged in is not being played
     * through -- with the sources it names, which are what settles it. A pad
     * whose driver offers it as a keyboard otherwise does nothing at all, and a
     * cable that is working looks exactly like one that is not.
     */
    private fun explain(device: InputDevice, reason: String) {
        if (!explained.add(device.id)) return
        Log.i(
            TAG,
            "input: skipped \"${device.name}\" (id ${device.id}) " +
                "sources ${PadVerdict.sources(device.sources)}: $reason",
        )
    }

    private fun explain(deviceId: Int, reason: String) {
        if (!explained.add(deviceId)) return
        Log.i(TAG, "input: skipped id $deviceId: $reason")
    }

    /** The number of pads the app believes in, said once whenever it changes. */
    private fun reportPads() {
        val count = slots.size
        if (count == reportedPads) return
        reportedPads = count
        Log.i(TAG, "input: $count pad(s) connected")
    }

    fun hasAnyPad(): Boolean = slots.isNotEmpty()

    /**
     * Whether a device may take a controller slot.
     *
     * Virtual devices and internal/built-in devices (sensors, accelerometers,
     * built-in hardware controls) must never occupy one, and a device has to
     * name a pad source. The reason it was turned away is [PadVerdict]'s, so
     * the log and this answer cannot disagree.
     */
    fun isPad(device: InputDevice): Boolean =
        PadVerdict.reject(device.isVirtual, device.isExternal, device.sources) == null

    private fun slotFor(deviceId: Int): Int {
        slots[deviceId]?.let { return it }
        val dev = InputDevice.getDevice(deviceId)
        if (dev == null) {
            explain(deviceId, GONE)
            return -1
        }
        val reason = PadVerdict.reject(dev.isVirtual, dev.isExternal, dev.sources)
        if (reason != null) {
            // An event from a device that is not a pad used to vanish here. It is
            // said once, with the same reason the enumeration gives.
            explain(dev, reason)
            return -1
        }
        // A device that sent an event before the enumeration saw it.
        val slot = (firstSlot until 4).firstOrNull { free -> !slots.containsValue(free) } ?: firstSlot
        slots[deviceId] = slot
        NativeBridge.nativePadConnected(slot, true)
        return slot
    }

    /** True when the event was a pad's and has been dealt with. */
    fun onKey(event: KeyEvent): Boolean {
        if (!enabled) return false
        // A macro is being played: the pad is not heard, so a run repeats exactly.
        if (Macro.playing) return false
        val source = event.source
        val fromPad = source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
        if (!fromPad) return false
        val bit = bitFor(event.keyCode)
        // A trigger reported as a button (a DualShock 3 over USB, most pads in
        // their PS3 mode) states the trigger rather than a bit. A pad that has
        // the axis as well simply overwrites this on its next motion event.
        val trigger = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_L2 -> 0
            KeyEvent.KEYCODE_BUTTON_R2 -> 1
            else -> -1
        }
        if (bit == 0 && trigger < 0) return false
        val slot = slotFor(event.deviceId)
        if (slot < 0 || slot >= 4) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> when {
                bit != 0 -> buttons[slot] = buttons[slot] or bit
                else -> triggers[slot][trigger] = PadMapping.TRIGGER_MAX
            }

            KeyEvent.ACTION_UP -> when {
                bit != 0 -> buttons[slot] = buttons[slot] and bit.inv()
                else -> triggers[slot][trigger] = 0
            }

            else -> return false
        }
        push(slot)
        return true
    }

    fun onMotion(event: MotionEvent): Boolean {
        if (!enabled) return false
        if (Macro.playing) return false
        // A pad names either source, and a USB one in its PS3 or D-input mode
        // often names only the joystick while a Bluetooth one names both.
        val fromPad = event.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK ||
            event.source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD
        if (!fromPad) return false
        if (event.action != MotionEvent.ACTION_MOVE) return false
        val slot = slotFor(event.deviceId)
        if (slot < 0 || slot >= 4) return false

        // The device's own ranges say which axis is which part (PadMapping):
        // an Xbox pad's triggers are on Z/RZ, an older pad's right stick is.
        val roles = rolesFor(event.deviceId)
        val sample = roles.sample { event.getAxisValue(it) }
        axes[slot][0] = sample.leftX
        axes[slot][1] = sample.leftY
        axes[slot][2] = sample.rightX
        axes[slot][3] = sample.rightY
        // A pad with no trigger axis leaves the value a digital L2/R2 button
        // put there alone; otherwise every stick move would clear the press.
        if (sample.leftTrigger != PadMapping.UNCHANGED) triggers[slot][0] = sample.leftTrigger
        if (sample.rightTrigger != PadMapping.UNCHANGED) triggers[slot][1] = sample.rightTrigger

        // Some pads report the d-pad as a hat rather than as keys. Only those
        // are read, so a pad whose d-pad is keys does not have its held bit
        // cleared by every stick move.
        if (roles.hasHat) {
            val hatX = if (roles.hatX == PadMapping.NO_AXIS) 0f else event.getAxisValue(roles.hatX)
            val hatY = if (roles.hatY == PadMapping.NO_AXIS) 0f else event.getAxisValue(roles.hatY)
            var bits = buttons[slot] and
                (NativeBridge.UP or NativeBridge.DOWN or NativeBridge.LEFT or NativeBridge.RIGHT).inv()
            if (hatX < -0.5f) bits = bits or NativeBridge.LEFT
            if (hatX > 0.5f) bits = bits or NativeBridge.RIGHT
            if (hatY < -0.5f) bits = bits or NativeBridge.UP
            if (hatY > 0.5f) bits = bits or NativeBridge.DOWN
            buttons[slot] = bits
        }

        push(slot)
        return true
    }

    /**
     * Where one device keeps its parts, asked of the device once and kept.
     *
     * A device that has not been enumerated yet has no ranges to offer; that
     * answer is not kept, so the next event asks again.
     */
    private fun rolesFor(deviceId: Int): PadMapping.Roles {
        mappings[deviceId]?.let { return it }
        val device = InputDevice.getDevice(deviceId)
        val ranges = HashMap<Int, PadMapping.Range>()
        device?.motionRanges?.forEach { range ->
            ranges[range.axis] = PadMapping.Range(range.min, range.max, range.flat)
        }
        val roles = PadMapping.resolve(ranges)
        if (device != null) {
            mappings[deviceId] = roles
            // Said once per pad, and only here: this is the line a logcat is
            // read for when a controller does something unexpected, so it names
            // the axes rather than their numbers (`adb logcat -s PES17.Input`).
            Log.i(TAG, "input: ${device.name} (id $deviceId) -> ${roles.describe()}")
        }
        return roles
    }

    private fun push(slot: Int) {
        // A skill macro owns the pad while it plays. A physical stick or button
        // arriving inside its RS/LS sequence would be merged into the same
        // frame, so the pad is muted -- with a neutral state, not silence, or
        // the runtime would keep the last one it was given.
        if (SkillPlayback.active) {
            NativeBridge.nativePadState(slot, 0, 0, 0, 0f, 0f, 0f, 0f)
            return
        }
        Macro.record(
            slot, buttons[slot], triggers[slot][0], triggers[slot][1],
            axes[slot][0], axes[slot][1], axes[slot][2], axes[slot][3],
        )
        NativeBridge.nativePadState(
            slot, buttons[slot], triggers[slot][0], triggers[slot][1],
            axes[slot][0], axes[slot][1], axes[slot][2], axes[slot][3],
        )
    }

    private companion object {
        const val TAG = "PES17.Input"
        const val GONE = "gone before its sources could be read"
        const val CROWDED = "all four player slots are taken"
    }

    private fun bitFor(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> NativeBridge.A
        KeyEvent.KEYCODE_BUTTON_B -> NativeBridge.B
        KeyEvent.KEYCODE_BUTTON_X -> NativeBridge.X
        KeyEvent.KEYCODE_BUTTON_Y -> NativeBridge.Y
        KeyEvent.KEYCODE_BUTTON_L1 -> NativeBridge.LB
        KeyEvent.KEYCODE_BUTTON_R1 -> NativeBridge.RB
        KeyEvent.KEYCODE_BUTTON_THUMBL -> NativeBridge.L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> NativeBridge.R3
        KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> NativeBridge.START
        KeyEvent.KEYCODE_BUTTON_SELECT -> NativeBridge.BACK
        KeyEvent.KEYCODE_DPAD_UP -> NativeBridge.UP
        KeyEvent.KEYCODE_DPAD_DOWN -> NativeBridge.DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> NativeBridge.LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> NativeBridge.RIGHT
        else -> 0
    }
}

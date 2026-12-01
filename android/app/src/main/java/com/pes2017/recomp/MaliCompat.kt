package com.pes2017.recomp

import android.content.Context
import java.io.File

/**
 * The Mali / Helio compatibility choice, `mali_compat_mode`.
 *
 * The runtime makes the real decision from the device's own Vulkan answers
 * (runtime/gpu/vulkan/mali_compat.h): Auto turns the workaround on only for an
 * ARM Mali GPU that cannot sample BC textures and can sample ASTC 4x4, Off
 * never does, and On applies it wherever it is technically possible. This file
 * is only the saved word, the list the menu shows, the "anything unexpected is
 * Auto" rule and the record of what the runtime last did with it -- kept apart
 * from the screens so the settings page, the saved value and the running game
 * agree on one list.
 */
object MaliCompat {

    /** What `PES17_MALI_COMPAT` accepts, in the order the menu lists it. */
    val VALUES = arrayOf("auto", "off", "on")

    /** Auto: the device's capability queries decide. */
    const val DEFAULT = "auto"

    /**
     * The file `vk::mali::Configure` writes at every start, in the app's own
     * folder (PES17_MALI_STATUS): the mode that ran, whether the ASTC path was
     * used and the runtime's reason. Internal storage, so it is the game's own
     * record and not something on the card can forge.
     */
    const val STATUS_FILE = "mali_compat_status.txt"

    /** What the runtime did at the last start, as recorded in [STATUS_FILE]. */
    data class LastRun(val mode: String, val active: Boolean, val reason: String)

    /**
     * [value] as one of [VALUES]. A missing, empty or hand-edited value is Auto,
     * never a workaround the player did not ask for.
     */
    fun normalize(value: String?): String =
        if (value != null && VALUES.contains(value)) value else DEFAULT

    /**
     * The status record as [LastRun], or null when there is none or it does not
     * say both what ran and whether it was active. Unknown keys are ignored and a
     * missing reason is empty, so a future writer can add fields without breaking
     * an older page; a record naming a mode this build does not know is rejected
     * rather than guessed at.
     */
    fun parseStatus(text: String): LastRun? {
        var mode: String? = null
        var active: Boolean? = null
        var reason = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val equals = line.indexOf('=')
            if (equals <= 0) continue
            val value = line.substring(equals + 1).trim()
            when (line.substring(0, equals).trim()) {
                "mode" -> if (VALUES.contains(value)) mode = value else return null
                "active" -> active = when (value) {
                    "1" -> true
                    "0" -> false
                    else -> return null
                }
                "reason" -> reason = value
            }
        }
        return LastRun(mode ?: return null, active ?: return null, reason)
    }

    /** [parseStatus] of the game's own record; null until a run has written one. */
    fun lastRun(context: Context): LastRun? = try {
        val file = File(context.filesDir, STATUS_FILE)
        if (file.isFile) parseStatus(file.readText()) else null
    } catch (_: Throwable) {
        null
    }
}

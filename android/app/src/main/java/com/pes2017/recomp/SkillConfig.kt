package com.pes2017.recomp

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * The tuning file's home on the device: `<external files>/pes17-skill-macros.json`.
 *
 * This is the only Android-aware part of the tuning path. It reads the file,
 * writes the documented shape the first time there is none, and hands
 * [SkillTuning] the text: the parse, every range check and the compile itself
 * stay pure (`SkillTuning`, `SkillMacro`), and `SkillTuningTest` covers them
 * on the host without this class.
 *
 * Reading never fails the app: a folder that cannot be created, a file that
 * cannot be read, an empty or broken file all give [SkillTuning.DEFAULTS],
 * which is the catalogue's own timings -- what the wheel played before the
 * file existed.
 *
 * The file is read once per process (when the overlay first needs it) and on
 * [reload]. It is deliberately not read on every press: a file read in the
 * middle of a match is a stall, and a half-written file is not a thing to
 * pick up while the player is dribbling.
 */
class SkillConfig(private val context: Context) {

    /** The folder the file lives in, or the app's own if no external one exists. */
    val folder: File
        get() = context.getExternalFilesDir(null) ?: context.filesDir

    /** The tuning file itself. */
    val file: File get() = File(folder, SkillTuning.FILE_NAME)

    /** What the file asked for, or the built-in values when it said nothing. */
    var values: SkillTuning.Values = SkillTuning.DEFAULTS
        private set

    init {
        reload()
    }

    /**
     * Reads the file again. The first call also writes the documented shape
     * when the file is absent, so a player can open the folder and see what
     * may be edited instead of having to be told the format.
     */
    fun reload() {
        val target = file
        try {
            if (!target.isFile) {
                target.parentFile?.mkdirs()
                target.writeText(SkillTuning.encode(SkillTuning.DEFAULTS))
            }
            values = SkillTuning.parse(target.readText())
        } catch (error: Throwable) {
            values = SkillTuning.DEFAULTS
        }
    }

    /** One line for the log and the debug HUD, not a value per key. */
    fun status(): String {
        val current = values
        if (current.isBuiltIn) return "skill tuning: built-in (${file.name})"
        return String.format(
            Locale.US,
            "skill tuning: %d timing(s), %d skill(s), rs %.2f ls %.2f, %d deg (%s)",
            current.timings.size,
            current.perSkill.size,
            current.rsMagnitude,
            current.lsMagnitude,
            current.directionSteps * 45,
            file.name,
        )
    }
}

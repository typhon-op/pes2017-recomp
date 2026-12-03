package com.pes2017.recomp

import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * The wheel's tunable half: the throws, the hold lengths and the direction
 * offset a build reads from a JSON file beside the app.
 *
 * Everything here is pure Kotlin plus `org.json`. No Android type is touched,
 * no `View`, no `Context`, no `SharedPreferences`: [SkillMacro] compiles a
 * macro with a [Values], [SkillConfig] only supplies the file, and
 * [SkillTuningTest] runs the whole of the parse and the compile on the host.
 *
 * ## Why a file at all
 *
 * The catalogue's timings are tuning values, not Konami's (`SkillCatalog`
 * says so), and the device checklist in docs/skill-moves.md is what turns them
 * into measured ones. That checklist needs the move replayed with a different
 * hold length or a different throw, which a rebuild cannot offer on a phone.
 * This file is the way in: it lives at
 * `<external files>/pes17-skill-macros.json`, the overlay reloads it when the
 * process starts, and an absent, unreadable, malformed or out-of-range file is
 * the built-in defaults -- never a failure, never a half-applied override.
 *
 * ## What may be tuned
 *
 * - `timings`: milliseconds per named step, keyed as [SkillCatalog.Step.key]
 *   names them (`flick`, `leg`, `exit`, `hold`, `tap`, `beat`, `both`, `run`),
 *   plus the two gaps (`gap`, `doubleGap`). A key that is absent keeps the
 *   catalogue's own value for that step; `hold` replaces *every* step that
 *   holds (including the 400 ms close control), which is what a tuner asking
 *   for "a longer hold" means.
 * - `skills`: the same keys, per catalogue id, over the global ones.
 * - `throws`: the deflections both sticks are given, 0.05..1.0.
 * - `directionDegrees`: a rotation applied to every catalogue direction after
 *   the facing transform, in whole 45-degree steps. Zero is "trust the sheet";
 *   anything else is a phone whose two axes do not read as screen right/up and
 *   a player who has measured it.
 *
 * Range checks are clamped, not rejected: a typo in one value must not throw
 * away the rest of the file.
 */
object SkillTuning {

    /** The file name, inside the app's external files folder. */
    const val FILE_NAME = "pes17-skill-macros.json"

    /** A timing outside 0..2000 ms is a typo, and is clamped to it. */
    const val MIN_TIMING = 0
    const val MAX_TIMING = 2000

    /** A throw outside 0.05..1.0 is a typo, and is clamped to it. */
    const val MIN_THROW = 0.05f
    const val MAX_THROW = 1.0f

    /** The global gap keys; a step's own gapMs picks one of them. */
    const val KEY_GAP = "gap"
    const val KEY_DOUBLE_GAP = "doubleGap"

    /**
     * One parse's answer: what the file asked for, with the built-in value
     * wherever it said nothing. [DEFAULTS] is "the file said nothing at all".
     */
    data class Values(
        val timings: Map<String, Int> = emptyMap(),
        val perSkill: Map<String, Map<String, Int>> = emptyMap(),
        val rsMagnitude: Float = SkillMacro.RS_MAGNITUDE,
        val lsMagnitude: Float = SkillMacro.LS_MAGNITUDE,
        val directionSteps: Int = 0,
    ) {

        /** Whether this is the built-in set, so a caller can skip the work. */
        val isBuiltIn: Boolean
            get() = timings.isEmpty() && perSkill.isEmpty() &&
                rsMagnitude == SkillMacro.RS_MAGNITUDE && lsMagnitude == SkillMacro.LS_MAGNITUDE &&
                directionSteps == 0

        /**
         * The milliseconds a step named [key] in [skill] is held for: the
         * skill's own entry, then the global one, then the catalogue's.
         */
        fun msFor(skill: String, key: String, fallback: Int): Int {
            if (key.isEmpty()) return fallback
            perSkill[skill]?.get(key)?.let { return it }
            return timings[key] ?: fallback
        }

        /** The gap a step's own default gap becomes, or that default. */
        fun gapFor(fallback: Int): Int = when (fallback) {
            SkillCatalog.Timing.NEUTRAL -> timings[KEY_GAP] ?: fallback
            SkillCatalog.Timing.DOUBLE_GAP -> timings[KEY_DOUBLE_GAP] ?: fallback
            else -> fallback
        }

        /** One catalogue direction, rotated by the file's offset. */
        fun direction(dir: SkillCatalog.Dir): SkillCatalog.Dir = dir.rotated(directionSteps)

        /** A throw, or null when the file set neither ("each stick its own"). */
        fun rsThrow(): Float = rsMagnitude

        fun lsThrow(): Float = lsMagnitude
    }

    /** The built-in set: the catalogue's timings, the sheet's two columns. */
    val DEFAULTS = Values()

    /**
     * Reads [text] as the tuning file. Never throws: anything that is not the
     * shape this file documents gives [DEFAULTS], and every value that is out
     * of range is clamped.
     */
    fun parse(text: String?): Values {
        if (text.isNullOrBlank()) return DEFAULTS
        val root = try {
            JSONObject(text)
        } catch (error: Throwable) {
            return DEFAULTS
        }
        val timings = readTimings(root.optJSONObject("timings"))
        val perSkill = LinkedHashMap<String, Map<String, Int>>()
        val skills = root.optJSONObject("skills")
        if (skills != null) {
            for (id in skills.keys()) {
                val one = readTimings(skills.optJSONObject(id))
                if (one.isNotEmpty()) perSkill[id] = one
            }
        }
        val throws = root.optJSONObject("throws")
        val rs = throwValue(throws, "rs", SkillMacro.RS_MAGNITUDE)
        val ls = throwValue(throws, "ls", SkillMacro.LS_MAGNITUDE)
        val steps = stepsFor(number(root, "directionDegrees"))
        return Values(timings, perSkill, rs, ls, steps)
    }

    /**
     * The same as [parse], and this is what is written the first time the app
     * runs: the shape with nothing overridden, so every key a tuner may set is
     * named and none of them changes a macro.
     */
    fun encode(values: Values): String {
        val root = JSONObject()
        root.put("version", 1)
        root.put(
            "_how",
            "Skill wheel tuning, read when the game starts. Every key is optional: " +
                "\"timings\" is milliseconds per step (tap, flick, leg, beat, hold, both, exit, run, " +
                "gap, doubleGap), \"skills\" is the same per catalogue id, \"throws\" is the stick " +
                "deflection (0.05 to 1.0), and \"directionDegrees\" rotates every catalogue " +
                "direction after the player-facing transform. An unreadable or out-of-range file " +
                "falls back to the built-in values. Close the game, edit, and reopen it.",
        )
        val timings = JSONObject()
        for ((key, ms) in values.timings) timings.put(key, ms)
        root.put("timings", timings)
        val skills = JSONObject()
        for ((id, one) in values.perSkill) {
            val entry = JSONObject()
            for ((key, ms) in one) entry.put(key, ms)
            skills.put(id, entry)
        }
        root.put("skills", skills)
        val throws = JSONObject()
        throws.put("rs", values.rsMagnitude.toDouble())
        throws.put("ls", values.lsMagnitude.toDouble())
        root.put("throws", throws)
        root.put("directionDegrees", values.directionSteps * 45)
        return root.toString(2)
    }

    /** A number, or 0 when the key is absent or is not a finite number. */
    internal fun number(objects: JSONObject?, key: String, fallback: Double = 0.0): Double {
        if (objects == null) return fallback
        val value = objects.optDouble(key, fallback)
        return if (value.isFinite()) value else fallback
    }

    /**
     * The directions a rotation offset names. Whole 45-degree steps, wrapped
     * either way, so a negative offset is the same as its positive turn.
     */
    fun stepsFor(degrees: Double): Int {
        if (!degrees.isFinite()) return 0
        val wrapped = ((degrees % 360.0) + 360.0) % 360.0
        return ((wrapped / 45.0).roundToInt() % 8 + 8) % 8
    }

    private fun readTimings(objects: JSONObject?): Map<String, Int> {
        if (objects == null) return emptyMap()
        val found = LinkedHashMap<String, Int>()
        for (key in objects.keys()) {
            val value = objects.optInt(key, Int.MIN_VALUE)
            if (value == Int.MIN_VALUE) continue
            found[key] = value.coerceIn(MIN_TIMING, MAX_TIMING)
        }
        return found
    }

    private fun throwValue(objects: JSONObject?, key: String, fallback: Float): Float {
        if (objects == null) return fallback
        val value = objects.optDouble(key, fallback.toDouble())
        if (!value.isFinite()) return fallback
        return value.toFloat().coerceIn(MIN_THROW, MAX_THROW)
    }
}

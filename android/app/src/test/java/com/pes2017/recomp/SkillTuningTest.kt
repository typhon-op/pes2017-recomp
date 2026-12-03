package com.pes2017.recomp

import com.pes2017.recomp.SkillCatalog.Dir
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The on-device tuning file, parsed and compiled on the host.
 *
 * [SkillTuning] is pure (no Android type), so every shape the file may take --
 * absent, blank, broken, half-written, out of range -- is a test here instead
 * of a surprise on a phone. What it pins is the fallback rule: a file that is
 * not what it documents changes nothing, and a file that is changes only what
 * it names.
 */
class SkillTuningTest {

    private fun skill(id: String): SkillCatalog.Skill =
        SkillCatalog.at(SkillCatalog.indexOfId(id)) ?: error("no catalogue entry $id")

    private fun orientation(sectors: Int) = PlayerOrientation.fromYaw((sectors * 45).toFloat(), false)

    private fun rsFrames(id: String, tuning: SkillTuning.Values, rate: Int = 60): Int =
        SkillMacro.compile(skill(id), rate, orientation(0), tuning).count { it.rx != 0f || it.ry != 0f }

    private fun lsFrames(id: String, tuning: SkillTuning.Values, rate: Int = 60): Int =
        SkillMacro.compile(skill(id), rate, orientation(0), tuning).count { it.lx != 0f || it.ly != 0f }

    // ---- the fallback ----------------------------------------------------------

    @Test
    fun anAbsentBrokenOrForeignFileIsTheBuiltInValues() {
        val cases = linkedMapOf(
            "no file at all" to null,
            "an empty file" to "",
            "only whitespace" to "   \n\t ",
            "not JSON" to "timings = flick: 120",
            "a bare array" to "[1, 2, 3]",
            "a truncated object" to "{\"timings\": {\"flick\": ",
            "a number" to "42",
        )
        for ((what, text) in cases) {
            val values = SkillTuning.parse(text)
            assertTrue("$what falls back to the built-in values", values.isBuiltIn)
            assertTrue("$what: timings", values.timings.isEmpty())
            assertTrue("$what: skills", values.perSkill.isEmpty())
            assertEquals("$what: rs throw", SkillMacro.RS_MAGNITUDE, values.rsMagnitude, 0f)
            assertEquals("$what: ls throw", SkillMacro.LS_MAGNITUDE, values.lsMagnitude, 0f)
            assertEquals("$what: no rotation", 0, values.directionSteps)
        }
    }

    @Test
    fun aKeyTheFileDoesNotNameKeepsTheCataloguesOwnValue() {
        val values = SkillTuning.parse("{\"timings\": {\"exit\": 200}}")
        assertFalse(values.isBuiltIn)
        // The exit moved; the flick it follows did not.
        assertEquals("chop: RS still the catalogue's", 5, rsFrames("ronaldo-chop-up", values))
        assertEquals("chop: the exit is longer", 12, lsFrames("ronaldo-chop-up", values))
        assertEquals("a skill without an exit is unchanged", 5, rsFrames("body-feint-up", values))
        // An empty object is not an override.
        val empty = SkillTuning.parse("{\"timings\": {}, \"skills\": {}}")
        assertTrue("an empty file is the built-in values", empty.isBuiltIn)
    }

    @Test
    fun aValueOutOfRangeIsClampedAndTheRestOfTheFileIsKept() {
        val values = SkillTuning.parse(
            "{\"timings\": {\"flick\": -40, \"exit\": 99999, \"tap\": \"abc\"}, " +
                "\"throws\": {\"rs\": 4.0, \"ls\": -1}}",
        )
        assertEquals("a negative flick is 0 ms", 0, values.timings["flick"])
        assertEquals("a huge exit is 2000 ms", 2000, values.timings["exit"])
        assertFalse("a string is not a timing", values.timings.containsKey("tap"))
        assertEquals("a throw above 1 is 1", 1f, values.rsMagnitude, 0f)
        assertEquals("a throw below 0.05 is 0.05", 0.05f, values.lsMagnitude, 1e-6f)
        // The file is still applied: a typo in one value is not a reason to
        // drop the exit that was valid.
        val chop = SkillMacro.compile(skill("ronaldo-chop-up"), 60, orientation(0), values)
        assertEquals("the clamped exit is visible", 0.05f, chop.last { it.lx != 0f || it.ly != 0f }.ly, 1e-6f)
    }

    // ---- what may be tuned -----------------------------------------------------

    @Test
    fun aLongerFlickIsLongerInFramesAndInTime() {
        val values = SkillTuning.parse("{\"timings\": {\"flick\": 120}}")
        // 120 ms is 7 frames at 60 fps and 4 at 30.
        assertEquals("the RS hold at 60 fps", 7, rsFrames("ronaldo-chop-up", values))
        assertEquals("the RS hold at 30 fps", 4, rsFrames("ronaldo-chop-up", values, 30))
        // The whole move is a flick longer, not a different move.
        val builtIn = SkillMacro.durationFrames(skill("ronaldo-chop-up"), 60, orientation(0))
        val tunedFrames = SkillMacro.durationFrames(skill("ronaldo-chop-up"), 60, orientation(0), values)
        // 120 ms is three frames longer at 60 fps than 80 ms (rounding 4.8 up
        // to 5 and 7.2 down to 7), and the move is exactly that much longer.
        assertEquals("120 ms is 24 frames where 80 ms is 21", 24, tunedFrames)
        assertEquals("and three frames longer than the built-in move", builtIn + 3, tunedFrames)
        val builtInMs = SkillMacro.durationMs(skill("ronaldo-chop-up"), 60, orientation(0))
        val tunedMs = SkillMacro.durationMs(skill("ronaldo-chop-up"), 60, orientation(0), values)
        assertTrue("the tuned move is longer in time too", tunedMs > builtInMs)
    }

    @Test
    fun aPerSkillOverrideBeatsTheGlobalOneForThatSkillOnly() {
        val values = SkillTuning.parse(
            "{\"timings\": {\"flick\": 120}, \"skills\": {\"elastico\": {\"flick\": 40}}}",
        )
        // The elastico's own flick wins; the chop keeps the global one.
        assertEquals("elastico: its own flick", 2, rsFrames("elastico", values))
        assertEquals("chop: the global flick", 7, rsFrames("ronaldo-chop-up", values))
        // A skill named in the file but not in the catalogue is ignored, not
        // a reason to fail.
        val unknown = SkillTuning.parse("{\"skills\": {\"no-such-skill\": {\"flick\": 300}}}")
        assertEquals("an unknown id changes nothing", 5, rsFrames("body-feint-up", unknown))
    }

    @Test
    fun theThrowsAndTheDirectionOffsetAreWhatThePadReceives() {
        val half = SkillTuning.parse("{\"throws\": {\"rs\": 0.5, \"ls\": 0.25}}")
        val chop = SkillMacro.compile(skill("ronaldo-chop-up"), 60, orientation(0), half)
        val rs = chop.last { it.rx != 0f }
        assertEquals("the RS throw", 0.5f, rs.rx, 1e-6f)
        val ls = chop.last { it.lx != 0f || it.ly != 0f }
        assertEquals("the LS throw", 0.25f, ls.ly, 1e-6f)

        // A quarter turn of the pad's axes: the chop's right becomes up.
        val turned = SkillTuning.parse("{\"directionDegrees\": 90}")
        val at90 = SkillMacro.compile(skill("ronaldo-chop-up"), 60, orientation(0), turned)
        assertEquals("the rotated RS", Dir.UP, dirOf(at90.last { it.rx != 0f || it.ry != 0f }.rx, at90.last { it.rx != 0f || it.ry != 0f }.ry, SkillMacro.RS_MAGNITUDE))
        // The exit is up; a quarter turn counter-clockwise takes "up" to
        // "left", which is where a pad whose axes are turned by 90 puts it.
        val exit = at90.last { it.lx != 0f || it.ly != 0f }
        assertEquals("the rotated LS", Dir.LEFT, dirOf(exit.lx, exit.ly, SkillMacro.LS_MAGNITUDE))
        // And a negative offset is the same turn the other way round.
        assertEquals(6, SkillTuning.stepsFor(-90.0))
        assertEquals(2, SkillTuning.stepsFor(450.0))
        assertEquals(0, SkillTuning.stepsFor(Double.NaN))
        val negative = SkillTuning.parse("{\"directionDegrees\": -90}")
        val atMinus90 = SkillMacro.compile(skill("ronaldo-chop-up"), 60, orientation(0), negative)
        assertEquals("a negative turn is the other way", Dir.DOWN,
            dirOf(atMinus90.last { it.rx != 0f || it.ry != 0f }.rx, atMinus90.last { it.rx != 0f || it.ry != 0f }.ry, SkillMacro.RS_MAGNITUDE))
    }

    private fun dirOf(x: Float, y: Float, magnitude: Float): Dir =
        Dir.entries.firstOrNull { abs(it.x - x / magnitude) < 1e-4f && abs(it.y - y / magnitude) < 1e-4f }
            ?: error("no direction at ($x, $y)")

    // ---- no regression ---------------------------------------------------------

    @Test
    fun theBuiltInValuesCompileExactlyAsTheWheelDidBeforeTheFile() {
        for (index in 0 until SkillCatalog.COUNT) {
            val skill = SkillCatalog.at(index)!!
            for (sector in 0 until 8) {
                for (attackingLeft in booleanArrayOf(false, true)) {
                    val orientation = PlayerOrientation.fromYaw((sector * 45).toFloat(), attackingLeft)
                    for (rate in intArrayOf(30, 60)) {
                        val plain = SkillMacro.compile(skill, rate, orientation)
                        val tuned = SkillMacro.compile(skill, rate, orientation, SkillTuning.DEFAULTS)
                        assertEquals("${skill.id} at $sector/$rate: length", plain.size, tuned.size)
                        for ((a, b) in plain.zip(tuned)) {
                            assertEquals("${skill.id} at $sector/$rate: rx", a.rx, b.rx, 0f)
                            assertEquals("${skill.id} at $sector/$rate: ry", a.ry, b.ry, 0f)
                            assertEquals("${skill.id} at $sector/$rate: lx", a.lx, b.lx, 0f)
                            assertEquals("${skill.id} at $sector/$rate: ly", a.ly, b.ly, 0f)
                            assertEquals("${skill.id} at $sector/$rate: buttons", a.buttons, b.buttons)
                            assertEquals("${skill.id} at $sector/$rate: rt", a.rt, b.rt)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun theTemplateTheAppWritesIsTheBuiltInValues() {
        val text = SkillTuning.encode(SkillTuning.DEFAULTS)
        val parsed = SkillTuning.parse(text)
        assertTrue("the template parses as the built-in values", parsed.isBuiltIn)
        assertTrue("the template names the file's keys", text.contains("timings"))
        assertTrue("the template explains itself", text.contains("_how"))
        // A tuned file round-trips through its own encoder.
        val tuned = SkillTuning.parse("{\"timings\": {\"flick\": 120}, \"throws\": {\"rs\": 0.7}, \"directionDegrees\": 135}")
        val again = SkillTuning.parse(SkillTuning.encode(tuned))
        assertEquals("timings survive a round trip", tuned.timings, again.timings)
        assertEquals("the throw survives", tuned.rsMagnitude, again.rsMagnitude, 0f)
        assertEquals("the turn survives", tuned.directionSteps, again.directionSteps)
    }
}

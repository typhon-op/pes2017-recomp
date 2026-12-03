package com.pes2017.recomp

import com.pes2017.recomp.SkillCatalog.Dir
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The ten dribbling families, compiled for the player's actual body heading.
 *
 * Written test-first against [SkillFamilies], [PlayerOrientation] and
 * [SkillMacro]: every expectation below is a literal from the sheet
 * (docs/skill-moves.md) and this file's own mirror table, never a value read
 * back out of the code it checks. All of it runs on the host -- no Android
 * type is reached.
 *
 * The four things the request asks this to pin:
 *
 *  * the exact (RS, LS) vectors, for every family, at every facing and both
 *    attaching sides;
 *  * the order of the sequence, for the moves that have more than one leg;
 *  * the hold and release lengths, at two frame rates;
 *  * the clean handoff: the macro's last frames release everything and the
 *    pad goes back to the thumb.
 *
 * It does not prove that the title plays the move -- no macro has been played
 * in it (docs/skill-moves.md, "What a device must still prove").
 */
class SkillFamilyTest {

    /** The families the request names, in its order. */
    private val REQUIRED = listOf(
        "body-feint", "double-touch", "ronaldo-chop", "scotch", "elastico",
        "step-over", "spin", "sombrero", "pre-receive", "kick-feint",
    )

    /**
     * The sheet's evidence, sector by sector (0 = facing screen right, 45 =
     * up-right, counter-clockwise): a body pointed across the pitch has its
     * sticks mirrored, one straight up or down the screen carries no evidence
     * and is left unmirrored. This is the same claim as PlayerOrientation's
     * SIDE table, written here from the two columns the sheet prints, so the
     * two must agree -- a mistake in either fails.
     */
    private val MIRRORS = booleanArrayOf(false, false, false, true, true, true, false, false)

    private fun orientation(sectors: Int, attackingLeft: Boolean = false): PlayerOrientation =
        PlayerOrientation.fromYaw((sectors * 45).toFloat(), attackingLeft)

    private fun skill(id: String): SkillCatalog.Skill =
        SkillCatalog.at(SkillCatalog.indexOfId(id)) ?: error("no catalogue entry $id")

    private fun relative(dir: Dir, sectors: Int): Dir = if (MIRRORS[sectors]) dir.mirror else dir

    /** The eight sectors, named the way the request names the facings. */
    private val FACINGS = linkedMapOf(
        "toward the goal" to 0,
        "up the pitch at 45" to 1,
        "perpendicular (up)" to 2,
        "up the pitch at 45 the other way" to 3,
        "backward" to 4,
        "down the pitch at 45" to 5,
        "perpendicular (down)" to 6,
        "down the pitch at 45 the other way" to 7,
    )

    // ---- 1. the families -------------------------------------------------------

    @Test
    fun theTenFamiliesArePresentAndEveryEntryResolves() {
        assertEquals("the number of families", 10, SkillFamilies.ALL.size)
        assertEquals("the families, in the request's order", REQUIRED, SkillFamilies.ALL.map { it.id })
        val seen = HashSet<String>()
        for (family in SkillFamilies.ALL) {
            assertTrue("${family.id} has entries", family.ids.isNotEmpty())
            assertEquals("${family.id}: ids and indices", family.ids.size, family.indices.size)
            for (index in family.indices) {
                assertTrue("${family.id} names a catalogue index, not -1", index >= 0)
                assertTrue("${family.id} names a real skill", SkillCatalog.valid(index))
            }
            assertEquals("${family.id}: resolved skills", family.ids.size, family.skills().size)
            for (id in family.ids) {
                assertTrue("${family.id}: $id is listed once", seen.add(id))
                assertEquals("$id belongs to ${family.id}", family, SkillFamilies.of(id))
            }
        }
        assertEquals("every family is reachable by id", SkillFamilies.ALL.size,
            SkillFamilies.ALL.count { SkillFamilies.at(it.id) === it })
    }

    /**
     * The two names with no entry of their own are the sheet's "no macro",
     * not a gap this file fills with an invented one.
     */
    @Test
    fun aNameTheSheetDoesNotGiveAMacroHasNoEntry() {
        // The pre-receive flick is the player's own R3 hold (row 33); the
        // dummy is the one thing in the family that is a macro.
        assertTrue(SkillCatalog.indexOfId("pre-receive-flick") < 0)
        assertTrue(SkillCatalog.indexOfId("dummy") < 0)
        assertEquals(listOf("let-ball-run"), SkillFamilies.at("pre-receive")!!.ids)
        // The Bergkamp flick and the advanced sombrero share the sombrero's
        // input, so they are its comment, not a second entry.
        assertTrue(SkillCatalog.indexOfId("bergkamp-flick") < 0)
        assertEquals(listOf("sombrero"), SkillFamilies.at("sombrero")!!.ids)
    }

    // ---- 2. the exact vectors, every facing, both attacking sides -------------

    /** One probe per family: the entry whose first held sticks pin the family. */
    private class Probe(
        val family: String,
        val id: String,
        /** The authored RS, facing right, or null when the first step has none. */
        val rs: Dir?,
        /** The authored LS, facing right, or null. */
        val ls: Dir?,
        /** True for the sombrero: its LS is written against the pitch. */
        val pitch: Boolean = false,
    )

    private val PROBES = listOf(
        Probe("body-feint", "body-feint-up", Dir.UP, null),
        Probe("double-touch", "double-touch-up", Dir.UP, Dir.RIGHT),
        Probe("ronaldo-chop", "ronaldo-chop-up", Dir.RIGHT, Dir.UP),
        Probe("scotch", "l-feint-up", Dir.LEFT, Dir.UP),
        Probe("elastico", "elastico", Dir.DOWN_RIGHT, Dir.UP_RIGHT),
        Probe("step-over", "step-over-up", Dir.RIGHT, Dir.UP_RIGHT),
        Probe("spin", "roulette-up", Dir.RIGHT, Dir.RIGHT),
        Probe("sombrero", "sombrero", null, Dir.RIGHT, pitch = true),
        Probe("pre-receive", "let-ball-run", null, null),
        Probe("kick-feint", "cruyff-up", null, Dir.UP_LEFT),
    )

    private fun rsOf(frame: PadFrame): Dir = direction(frame.rx / SkillMacro.RS_MAGNITUDE, frame.ry / SkillMacro.RS_MAGNITUDE)

    private fun lsOf(frame: PadFrame): Dir = direction(frame.lx / SkillMacro.LS_MAGNITUDE, frame.ly / SkillMacro.LS_MAGNITUDE)

    private fun direction(x: Float, y: Float): Dir =
        Dir.entries.firstOrNull { it.x == x && it.y == y }
            ?: error("no catalogue direction at ($x, $y)")

    @Test
    fun everyFamilyThrowsTheSticksTheSheetNamesForItsFacing() {
        for (probe in PROBES) {
            val skill = skill(probe.id)
            for ((facing, sector) in FACINGS) {
                for (attackingLeft in booleanArrayOf(false, true)) {
                    val frames = SkillMacro.compile(skill, 60, orientation(sector, attackingLeft))
                    val what = "${probe.id} ($facing, attacks ${if (attackingLeft) "left" else "right"})"
                    probe.rs?.let { authored ->
                        val held = frames.firstOrNull { it.rx != 0f || it.ry != 0f }
                        assertNotNull("$what: the RS is never thrown", held)
                        val frame = held!!
                        assertEquals("$what: RS direction", relative(authored, sector), rsOf(frame))
                        assertEquals(
                            "$what: the RS deflection",
                            relative(authored, sector).x * SkillMacro.RS_MAGNITUDE,
                            frame.rx, 1e-4f,
                        )
                        assertEquals(
                            "$what: the RS deflection y",
                            relative(authored, sector).y * SkillMacro.RS_MAGNITUDE,
                            frame.ry, 1e-4f,
                        )
                    } ?: assertFalse("$what: no RS is ever thrown", frames.any { it.rx != 0f || it.ry != 0f })
                    probe.ls?.let { authored ->
                        val held = frames.firstOrNull { it.lx != 0f || it.ly != 0f }
                        assertNotNull("$what: the LS is never thrown", held)
                        val frame = held!!
                        val expected = if (probe.pitch) {
                            // Toward the opponent's goal: the same input
                            // whoever the player is facing, and the side is
                            // the team's, not the body's.
                            if (attackingLeft) Dir.LEFT else Dir.RIGHT
                        } else {
                            relative(authored, sector)
                        }
                        assertEquals("$what: LS direction", expected, lsOf(frame))
                        assertEquals("$what: the LS deflection", expected.x * SkillMacro.LS_MAGNITUDE, frame.lx, 1e-4f)
                        assertEquals("$what: the LS deflection y", expected.y * SkillMacro.LS_MAGNITUDE, frame.ly, 1e-4f)
                    } ?: assertFalse("$what: no LS is ever thrown", frames.any { it.lx != 0f || it.ly != 0f })
                }
            }
        }
    }

    // ---- 3. the order of the sequence -----------------------------------------

    /** The distinct RS directions, in the order the macro throws them. */
    private fun rsOrder(frames: List<PadFrame>): List<Dir> {
        val order = ArrayList<Dir>()
        var previous: Dir? = null
        for (frame in frames) {
            if (frame.rx == 0f && frame.ry == 0f) {
                previous = null
                continue
            }
            val dir = rsOf(frame)
            if (dir != previous) order += dir
            previous = dir
        }
        return order
    }

    @Test
    fun theSunburstSkillsKeepTheSheetsOrderAndTurnWithTheBody() {
        // The 360: right, up-right, up, up-left, left, down-left, down,
        // down-right, and right again to close the circle.
        val roulette = listOf(
            Dir.RIGHT, Dir.UP_RIGHT, Dir.UP, Dir.UP_LEFT,
            Dir.LEFT, Dir.DOWN_LEFT, Dir.DOWN, Dir.DOWN_RIGHT, Dir.RIGHT,
        )
        assertEquals(roulette, rsOrder(SkillMacro.compile(skill("roulette-up"), 60, orientation(0))))
        assertEquals(roulette.map { it.mirror }, rsOrder(SkillMacro.compile(skill("roulette-up"), 60, orientation(4))))

        // The quarter circle and the half circle keep their leg counts and
        // their order; only the signs change.
        val quarter = listOf(Dir.RIGHT, Dir.UP_RIGHT, Dir.UP)
        assertEquals(quarter, rsOrder(SkillMacro.compile(skill("step-over-up"), 60, orientation(0))))
        assertEquals(quarter.map { it.mirror }, rsOrder(SkillMacro.compile(skill("step-over-up"), 60, orientation(4))))

        val multiple = listOf(
            Dir.RIGHT, Dir.DOWN_RIGHT, Dir.DOWN, Dir.DOWN_RIGHT,
            Dir.RIGHT, Dir.UP_RIGHT, Dir.UP,
        )
        assertEquals(multiple, rsOrder(SkillMacro.compile(skill("multiple-step-overs"), 60, orientation(0))))
        assertEquals(multiple.map { it.mirror },
            rsOrder(SkillMacro.compile(skill("multiple-step-overs"), 60, orientation(4))))

        // The one-leg moves stay one leg; no face invents a second one.
        for (sector in 0 until 8) {
            for (id in listOf("elastico", "reverse-elastico", "hocus-pocus", "ronaldo-chop-up")) {
                assertEquals("$id at $sector stays one RS leg", 1,
                    rsOrder(SkillMacro.compile(skill(id), 60, orientation(sector))).size)
            }
        }
    }

    // ---- 4. the hold and release lengths ---------------------------------------

    /**
     * The whole macro in guest frames, at 60 fps and at 30 fps, literal from
     * the catalogue's timings: 80/140/160/220/360 ms and the 45 ms gaps.
     */
    private val TOTALS = linkedMapOf(
        "body-feint-up" to intArrayOf(10, 5),
        "double-touch-up" to intArrayOf(21, 11),
        "ronaldo-chop-up" to intArrayOf(21, 11),
        "l-feint-up" to intArrayOf(15, 8),
        "elastico" to intArrayOf(21, 11),
        "step-over-up" to intArrayOf(27, 14),
        "roulette-up" to intArrayOf(54, 27),
        "sombrero" to intArrayOf(15, 8),
        "let-ball-run" to intArrayOf(27, 14),
        "cruyff-up" to intArrayOf(32, 16),
    )

    private fun count(frames: List<PadFrame>, predicate: (PadFrame) -> Boolean): Int =
        frames.count(predicate)

    private fun rsFrames(frames: List<PadFrame>): Int = count(frames) { it.rx != 0f || it.ry != 0f }

    private fun lsFrames(frames: List<PadFrame>): Int = count(frames) { it.lx != 0f || it.ly != 0f }

    private fun neutralFrames(frames: List<PadFrame>): Int = count(frames) {
        it.rx == 0f && it.ry == 0f && it.lx == 0f && it.ly == 0f && it.buttons == 0 && it.rt == 0
    }

    @Test
    fun everyFamilyKeepsItsRealDurationAtBothFrameRates() {
        assertEquals("a probe per family", 10, TOTALS.size)
        for ((id, totals) in TOTALS) {
            val skill = skill(id)
            for (rate in intArrayOf(60, 30)) {
                val frames = SkillMacro.compile(skill, rate, orientation(0))
                val expected = if (rate == 60) totals[0] else totals[1]
                assertEquals("$id at $rate fps: frames", expected, frames.size)
                assertEquals("$id at $rate fps: durationFrames",
                    expected, SkillMacro.durationFrames(skill, rate, orientation(0)))
                assertEquals("$id at $rate fps: durationMs",
                    expected * 1000 / rate, SkillMacro.durationMs(skill, rate, orientation(0)))
            }
            // The same move is the same length in milliseconds at either rate,
            // within the one-frame rounding the compile is allowed.
            val at60 = SkillMacro.durationMs(skill, 60, orientation(0))
            val at30 = SkillMacro.durationMs(skill, 30, orientation(0))
            assertTrue(
                "$id: $at60 ms at 60 fps is not within a frame of $at30 ms at 30 fps",
                abs(at60 - at30) <= 34,
            )
        }
    }

    @Test
    fun theHoldAndReleaseLengthsAreTheCatalogueTimings() {
        // The flick is held and released once; the exit is held and released
        // once; both are followed by the neutral tail, never left held.
        assertEquals("body feint: one RS hold", 5, rsFrames(SkillMacro.compile(skill("body-feint-up"), 60, orientation(0))))
        assertEquals("body feint has no LS", 0, lsFrames(SkillMacro.compile(skill("body-feint-up"), 60, orientation(0))))

        val chop = SkillMacro.compile(skill("ronaldo-chop-up"), 60, orientation(0))
        assertEquals("chop: RS", 5, rsFrames(chop))
        assertEquals("chop: LS", 8, lsFrames(chop))
        assertEquals("chop: neutral gaps and tail", 8, neutralFrames(chop))

        val stepOver = SkillMacro.compile(skill("step-over-up"), 60, orientation(0))
        assertEquals("step over: three legs", 14, rsFrames(stepOver))
        assertEquals("step over: the exit", 8, lsFrames(stepOver))

        val roulette = SkillMacro.compile(skill("roulette-up"), 60, orientation(0))
        assertEquals("roulette: nine legs", 41, rsFrames(roulette))
        assertEquals("roulette: the exit", 8, lsFrames(roulette))

        assertEquals("sombrero: no RS", 0, rsFrames(SkillMacro.compile(skill("sombrero"), 60, orientation(0))))
        assertEquals("sombrero: the LS hold", 10, lsFrames(SkillMacro.compile(skill("sombrero"), 60, orientation(0))))

        val dummy = SkillMacro.compile(skill("let-ball-run"), 60, orientation(0))
        assertEquals("dummy: no sticks", 0, rsFrames(dummy) + lsFrames(dummy))
        assertTrue("dummy: RB is held", dummy.any { it.buttons == SkillCatalog.Bits.RB })

        // At 30 fps the same move is half the frames, because the frames are
        // twice as long: the milliseconds are what the title sees.
        assertEquals("chop at 30 fps: RS", 2,
            rsFrames(SkillMacro.compile(skill("ronaldo-chop-up"), 30, orientation(0))))
        assertEquals("chop at 30 fps: LS", 4,
            lsFrames(SkillMacro.compile(skill("ronaldo-chop-up"), 30, orientation(0))))
    }

    // ---- 5. the clean handoff --------------------------------------------------

    @Test
    fun everyMacroReleasesTheSticksAndHandsThePadBack() {
        SkillPlayback.stop()
        for (probe in PROBES) {
            val skill = skill(probe.id)
            val orientation = orientation(3, attackingLeft = true)
            val frames = SkillMacro.compile(skill, 60, orientation)
            // The release tail: the last three frames hold nothing at all, so
            // the thumb's next state is not merged with a held button or a
            // held stick.
            for (tail in 1..3) {
                val frame = frames[frames.size - tail]
                assertEquals("${probe.id}: buttons on the tail", 0, frame.buttons)
                assertEquals("${probe.id}: RT on the tail", 0, frame.rt)
                assertEquals("${probe.id}: LS x on the tail", 0f, frame.lx, 0f)
                assertEquals("${probe.id}: LS y on the tail", 0f, frame.ly, 0f)
                assertEquals("${probe.id}: RS x on the tail", 0f, frame.rx, 0f)
                assertEquals("${probe.id}: RS y on the tail", 0f, frame.ry, 0f)
            }
            // Played through, the playback is empty and says so; the pad is
            // the thumb's again, and no frame is left to send.
            assertTrue("${probe.id}: starts", SkillPlayback.start(skill, 60, orientation, SkillTuning.DEFAULTS))
            var played = 0
            var frame = SkillPlayback.nextFrame()
            while (frame != null) {
                played++
                frame = SkillPlayback.nextFrame()
            }
            assertEquals("${probe.id}: every frame played", frames.size, played)
            assertFalse("${probe.id}: no longer active", SkillPlayback.active)
            assertNull("${probe.id}: nothing left to send", SkillPlayback.nextFrame())
            val last = SkillPlayback.lastFrame
            assertNotNull("${probe.id}: the last emitted frame is kept", last)
            assertEquals("${probe.id}: the last frame is neutral", 0f, last!!.rx, 0f)
            assertEquals("${probe.id}: the last frame is neutral", 0f, last.ly, 0f)
            // stop() forgets the last frame too, so a HUD left open after a
            // cancel cannot show a move that is no longer playing.
            SkillPlayback.stop()
            assertNull("${probe.id}: stop() clears the last frame", SkillPlayback.lastFrame)
        }
    }
}

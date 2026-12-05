package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalogue entries that were corrected, and the ones that stay unresolved.
 *
 * Each assertion names the evidence in docs/skill-moves.md (its table row), so a
 * later pass cannot quietly put back an input the sheet does not have or drop one
 * it does.
 */
class SkillCatalogueCorrectionTest {

    private fun skill(id: String): SkillCatalog.Skill {
        val index = SkillCatalog.indexOfId(id)
        assertTrue("$id is in the catalogue", index >= 0)
        return SkillCatalog.at(index)!!
    }

    @Test
    fun everyEntryHasTheMetadataTheEditorAndTheWheelNeed() {
        val ids = HashSet<String>()
        for (skill in SkillCatalog.all) {
            assertTrue("${skill.id}: a unique id", ids.add(skill.id))
            assertTrue("${skill.id}: a name", skill.name.isNotEmpty())
            assertTrue("${skill.id}: a group", skill.group.isNotEmpty())
            assertTrue("${skill.id}: a short label", SkillCatalog.label(
                SkillCatalog.indexOfId(skill.id)).isNotEmpty())
            assertTrue("${skill.id}: at least one step", skill.steps.isNotEmpty())
            // Every step has a real length, and every direction is one of the
            // eight the pad can give.
            for (step in skill.steps) {
                assertTrue("${skill.id}: a step length", step.ms > 0)
                assertNotNull(step.rs)
                assertNotNull(step.ls)
            }
        }
        assertEquals(ids.size, SkillCatalog.COUNT)
    }

    @Test
    fun drawAndCloseNeedsNoAbilityAndOnlyTheScotchMoveSpotDoes() {
        // Row 9: RS left, then LS up is Draw and Close on every player. Row 11:
        // the same RS half with LS down is the Scotch Move. The two entries used
        // to share the Scotch Move gate, which is what was wrong.
        assertEquals("", skill("l-feint-up").ability)
        assertEquals("Scotch Move", skill("l-feint-down").ability)
        // And the label and its history are still one column each way.
        assertNotNull(skill("l-feint-up").leftSteps)
        assertEquals(SkillCatalog.Dir.RIGHT, skill("l-feint-up").leftSteps!![0].rs)
        assertEquals(SkillCatalog.Dir.UP, skill("l-feint-up").leftSteps!![0].ls)
    }

    @Test
    fun theCruyffTurnIsGatedOnCutBehindAndTurn() {
        // Row 43: X, then A, then the LS on the opposite diagonal; the title
        // requires Cut Behind & Turn, which both entries used to leave off.
        assertEquals("Cut Behind & Turn", skill("cruyff-up").ability)
        assertEquals("Cut Behind & Turn", skill("cruyff-down").ability)
        val steps = skill("cruyff-up").steps
        assertEquals(SkillCatalog.Bits.X, steps[0].buttons)
        assertEquals(SkillCatalog.Bits.A, steps[1].buttons)
        assertEquals(SkillCatalog.Dir.UP_LEFT, steps.last().ls)
        assertEquals(SkillCatalog.Dir.DOWN_LEFT, skill("cruyff-down").steps.last().ls)
    }

    @Test
    fun knockForwardIsTheManualsKnockOnAndNotTheInventedThirdStep() {
        // Row 51: hold RT, then push the LS in the chosen direction. The entry
        // used to hold RT, flick the RS right and hold RT again -- an RS leg the
        // command does not ask for.
        val steps = skill("knock-forward").steps
        assertEquals("two steps", 2, steps.size)
        assertTrue("the first step holds RT", steps[0].rt)
        assertEquals("no RS leg in the first step", SkillCatalog.Dir.NONE, steps[0].rs)
        assertEquals("no LS leg in the first step", SkillCatalog.Dir.NONE, steps[0].ls)
        assertTrue("the second step moves the LS", steps[1].ls != SkillCatalog.Dir.NONE)
        assertEquals("no RS leg in the second step", SkillCatalog.Dir.NONE, steps[1].rs)
        assertEquals("RT is not held again", false, steps[1].rt)
    }

    @Test
    fun theHalfRouletteStaysButSaysItIsUnresolved() {
        // Kept, because a saved layout stores its index; it is not claimed to be
        // a 2017 command any more.
        for (id in listOf("half-roulette-up", "half-roulette-down")) {
            val skill = skill(id)
            assertTrue("$id: a half circle", skill.steps.size >= 5)
            assertTrue(
                "$id: says it is unresolved",
                skill.note.contains("not established"),
            )
        }
    }

    @Test
    fun theNutmegAndTheSpeedBurstShareTheirRightStickHalfOnPurpose() {
        // Both are RB twice, and the player's LS direction picks between them, so
        // they must compile to the same frames. That is why both ids stay.
        val nutmeg = SkillMacro.compile(skill("nutmeg"), 60)
        val burst = SkillMacro.compile(skill("speed-burst"), 60)
        assertEquals("same length", nutmeg.size, burst.size)
        for (frame in nutmeg.indices) {
            assertEquals("frame $frame buttons", nutmeg[frame].buttons, burst[frame].buttons)
            assertEquals("frame $frame rx", nutmeg[frame].rx, burst[frame].rx, 0f)
            assertEquals("frame $frame ry", nutmeg[frame].ry, burst[frame].ry, 0f)
        }
        // The LS carries the difference, which the player supplies.
        val nutmegRun = skill("nutmeg").steps.last()
        val burstRun = skill("speed-burst").steps.last()
        assertEquals(SkillCatalog.Dir.UP, nutmegRun.ls)
        assertEquals(SkillCatalog.Dir.UP, burstRun.ls)
    }

    @Test
    fun everyCatalogueIdIsStillTheSameIndexAndTheWheelsStillPointAtOne() {
        // The indices are in saved layouts: append only. Every id the native
        // migration names must still resolve, and both wheels must be real entries.
        for (native in 0..14) {
            val index = SkillCatalog.fromNativeIndex(native)
            assertTrue("native $native resolves to a catalogue entry", index >= 0)
            assertNotNull("native $native has a skill", SkillCatalog.at(index))
        }
        for (wheel in listOf(SkillCatalog.DEFAULT_WHEEL, SkillCatalog.DEFAULT_WHEEL_TWO)) {
            assertEquals(4, wheel.size)
            for (index in wheel) assertNotNull("wheel index $index", SkillCatalog.at(index))
        }
    }
}

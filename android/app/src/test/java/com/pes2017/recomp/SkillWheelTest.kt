package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

/**
 * The two skill buttons' data: [SkillCatalog], the `trick` / `trick2` elements
 * and the layout migration.
 *
 * The wheel is only a picker: it plays a whole timed macro through
 * [SkillPlayback]. What is checked here is that the catalogue covers the sheet,
 * that the four sectors of both buttons ship bound and independent, that an
 * index the app should not have accepted is refused rather than stored, and
 * that a layout saved by the old eight-sector build keeps its moves.
 */
class SkillWheelTest {

    // ---- the catalogue --------------------------------------------------------

    @Test
    fun theCatalogueCoversTheSheet() {
        assertEquals("every skill in the mapping list", 50, SkillCatalog.COUNT)
        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        val shorts = mutableSetOf<String>()
        for (index in 0 until SkillCatalog.COUNT) {
            val skill = SkillCatalog.at(index)
            assertNotNull("skill $index exists", skill)
            assertTrue("skill $index has an id", skill!!.id.isNotEmpty())
            assertTrue("skill $index has a name", SkillCatalog.name(index).isNotEmpty())
            assertTrue("skill $index has a short label", SkillCatalog.short(index).isNotEmpty())
            assertTrue("skill $index has a group", SkillCatalog.group(index).isNotEmpty())
            assertTrue("skill $index is valid", SkillCatalog.valid(index))
            assertTrue("skill $index is named once", ids.add(skill.id))
            assertTrue("skill $index name is unique", names.add(SkillCatalog.name(index)))
            assertTrue("skill $index short is unique", shorts.add(SkillCatalog.short(index)))
            assertFalse("skill $index has steps", skill.steps.isEmpty())
        }
        assertFalse(SkillCatalog.valid(-1))
        assertFalse(SkillCatalog.valid(SkillCatalog.COUNT))
        assertEquals(null, SkillCatalog.at(-1))
    }

    @Test
    fun everySkillHasOneShortLabelWithNoInstructionsInIt() {
        val labels = mutableSetOf<String>()
        // Words that mean an instruction rather than a name. A label is what a
        // button shows; the button, the direction and the timing belong to
        // SkillCatalog.describe and to the details page.
        // Whole words only: "Burst" contains the letters of RS and is still a
        // name, while a standalone "RS" or "LS" is an instruction.
        val instruction = Regex("\\b(then|LS|RS|hold|click|ms)\\b", RegexOption.IGNORE_CASE)
        for (index in 0 until SkillCatalog.COUNT) {
            val label = SkillCatalog.label(index)
            assertTrue("skill $index has a label", label.isNotEmpty())
            assertTrue("skill $index label is unique", labels.add(label))
            assertTrue("skill $index label fits a button: '$label'", label.length <= 24)
            assertFalse(
                "skill $index label carries no instruction: '$label'",
                instruction.containsMatchIn(label),
            )
        }
        // The names the sheet gives by hand, so a reworded catalogue is caught.
        assertEquals("Double Touch Up", SkillCatalog.label(SkillCatalog.indexOfId("double-touch-up")))
        assertEquals("Reverse Elastico", SkillCatalog.label(SkillCatalog.indexOfId("reverse-elastico")))
        assertEquals("Roulette Up", SkillCatalog.label(SkillCatalog.indexOfId("roulette-up")))
        assertEquals("Fake Shot → Chop Up", SkillCatalog.label(SkillCatalog.indexOfId("fake-chop-up")))
    }

    @Test
    fun theRingLabelFitsTheWedge() {
        // The four-sector ring draws these inside a wedge, so a long one is
        // clipped rather than wrapped.
        for (index in 0 until SkillCatalog.COUNT) {
            val short = SkillCatalog.short(index)
            assertTrue("skill $index ring label fits: '$short'", short.length <= 8)
        }
    }

    @Test
    fun theDetailsKeepTheWholeMappingAndSequence() {
        for (index in 0 until SkillCatalog.COUNT) {
            val detail = SkillCatalog.describe(index)
            assertTrue("skill $index details name it", detail.contains(SkillCatalog.label(index)))
            assertTrue(
                "skill $index details keep the catalogue name",
                detail.contains(SkillCatalog.name(index)),
            )
            // One numbered line per step of the macro that actually plays.
            for (step in 1..SkillCatalog.at(index)!!.steps.size) {
                assertTrue("skill $index step $step is described", detail.contains("\n$step. "))
            }
            if (SkillCatalog.ability(index).isNotEmpty()) {
                assertTrue(
                    "skill $index details keep its ability",
                    detail.contains(SkillCatalog.ability(index)),
                )
            }
        }
        // A move with an RS/LS half says both, in words.
        val elastico = SkillCatalog.describe(SkillCatalog.indexOfId("elastico"))
        assertTrue(elastico, elastico.contains("RS down-right"))
        assertTrue(elastico, elastico.contains("LS up-right"))
        assertTrue(elastico, elastico.contains("Flip Flap"))
    }

    @Test
    fun everyGroupHoldsTheSkillsTheSheetPutsThere() {
        assertEquals(
            listOf("Dribbling", "Flicks", "Step overs", "Spins", "Directional", "Combos"),
            SkillCatalog.groups(),
        )
        assertEquals(9, SkillCatalog.inGroup("Dribbling").size)
        assertEquals(8, SkillCatalog.inGroup("Flicks").size)
        assertEquals(5, SkillCatalog.inGroup("Step overs").size)
        assertEquals(6, SkillCatalog.inGroup("Spins").size)
        assertEquals(11, SkillCatalog.inGroup("Directional").size)
        assertEquals(11, SkillCatalog.inGroup("Combos").size)
    }

    @Test
    fun theAbilitiesAreTheOnesTheSheetNames() {
        assertEquals("Flip Flap", SkillCatalog.ability(SkillCatalog.indexOfId("elastico")))
        assertEquals("Flip Flap", SkillCatalog.ability(SkillCatalog.indexOfId("reverse-elastico")))
        assertEquals("Flip Flap", SkillCatalog.ability(SkillCatalog.indexOfId("hocus-pocus")))
        assertEquals("Sombrero", SkillCatalog.ability(SkillCatalog.indexOfId("sombrero")))
        assertEquals("Marseille Turn", SkillCatalog.ability(SkillCatalog.indexOfId("mcgeady-up")))
        assertEquals("", SkillCatalog.ability(SkillCatalog.indexOfId("rainbow-flick")))
    }

    @Test
    fun everyMacroHasAWholeTimedSequence() {
        for (index in 0 until SkillCatalog.COUNT) {
            val skill = SkillCatalog.at(index)!!
            for (rate in intArrayOf(30, 35, 40, 45, 50, 55, 60)) {
                val frames = SkillMacro.compile(skill, rate)
                assertTrue("${skill.id} plays at $rate fps", frames.isNotEmpty())
                // At least one frame carries an input, and the macro ends neutral
                // so the release edge is clean.
                assertTrue(
                    "${skill.id} moves something at $rate fps",
                    frames.any {
                        it.buttons != 0 || it.lt != 0 || it.rt != 0 ||
                            it.rx != 0f || it.ry != 0f || it.lx != 0f || it.ly != 0f
                    },
                )
                assertTrue("${skill.id} ends neutral", frames.last().isNeutral())
            }
        }
    }

    private fun PadFrame.isNeutral(): Boolean =
        buttons == 0 && lt == 0 && rt == 0 && lx == 0f && ly == 0f && rx == 0f && ry == 0f

    // ---- the default buttons --------------------------------------------------

    @Test
    fun bothSkillButtonsShipBoundAndIndependent() {
        val layout = ControlLayout.defaults(800f, 360f)
        val first = layout.find("trick")
        val second = layout.find("trick2")
        assertNotNull("the first skill button is part of the default pad", first)
        assertNotNull("the second skill button is part of the default pad", second)
        assertEquals(ControlKind.TRICK, first!!.kind)
        assertEquals(ControlKind.TRICK, second!!.kind)
        assertEquals("both ship visible", true, first.visible && second.visible)
        // Both are outside the phase mask: the engine naming a menu cannot take
        // them away (ControlLayoutPhaseTest pins the shownIn rule).
        assertEquals(PhaseMask.ALWAYS, first.shownWhen)
        assertEquals(PhaseMask.ALWAYS, second.shownWhen)
        // Independent geometry: moving one must not move the other.
        assertTrue(first.xFrac != second.xFrac)

        for ((button, default) in listOf(first to SkillCatalog.DEFAULT_WHEEL,
            second to SkillCatalog.DEFAULT_WHEEL_TWO)) {
            val bound = mutableSetOf<Int>()
            assertEquals("four sectors", TrickWheel.SECTORS, button.trickMoves.size)
            for (sector in 0 until TrickWheel.SECTORS) {
                val move = button.trickMove(sector)
                assertTrue("sector $sector plays a catalogue move", SkillCatalog.valid(move))
                assertEquals("sector $sector keeps its default", default[sector], move)
                assertTrue("sector $sector is not a duplicate", bound.add(move))
            }
            assertEquals("the four sectors are four different moves", 4, bound.size)
        }
        // The two buttons may share a move; the defaults simply do not.
        val all = (0 until TrickWheel.SECTORS).map { first.trickMove(it) } +
            (0 until TrickWheel.SECTORS).map { second.trickMove(it) }
        assertEquals("eight distinct default macros", 8, all.toSet().size)
    }

    @Test
    fun anUnboundSectorPlaysNothingAndABadIndexIsRefused() {
        val wheel = ControlLayout.defaults(800f, 360f).find("trick")!!
        wheel.setTrickMove(0, -1)
        assertEquals(-1, wheel.trickMove(0))
        wheel.setTrickMove(0, SkillCatalog.COUNT)
        assertEquals("an index past the catalogue is not stored", -1, wheel.trickMove(0))
        wheel.setTrickMove(-1, 2)
        wheel.setTrickMove(TrickWheel.SECTORS, 2)
        assertEquals("off the wheel stays off the wheel", -1, wheel.trickMove(-1))
        assertEquals(-1, wheel.trickMove(TrickWheel.SECTORS))
        // Every catalogue entry is bindable, the last included.
        wheel.setTrickMove(0, SkillCatalog.COUNT - 1)
        assertEquals(SkillCatalog.COUNT - 1, wheel.trickMove(0))
    }

    @Test
    fun theButtonsHaveThePadBitsTheMacrosPress() {
        // The catalogue repeats the bits so it stays free of Android; this is
        // the check that they are still the pad's own values.
        assertEquals(NativeBridge.R3, SkillCatalog.Bits.R3)
        assertEquals(NativeBridge.RB, SkillCatalog.Bits.RB)
        assertEquals(NativeBridge.A, SkillCatalog.Bits.A)
        assertEquals(NativeBridge.B, SkillCatalog.Bits.B)
        assertEquals(NativeBridge.X, SkillCatalog.Bits.X)
    }

    // ---- migration ------------------------------------------------------------

    @Test
    fun aLegacyEightSectorLayoutKeepsItsMovesInFour() {
        // The old default wheel, index for index: ronaldo chop, elastico, body
        // feint, rainbow, drag back, step over, double touch, roulette.
        val legacy = JSONObject(
            """
            {
              "version": 9, "w": 800.0, "h": 360.0, "profile": "modern",
              "elements": [
                { "id": "trick", "trick": [6, 7, 4, 2, 3, 5, 0, 1] }
              ]
            }
            """.trimIndent(),
        )
        val layout = ControlLayout.parse(legacy.toString(), 800f, 360f)
        assertNotNull(layout)
        val wheel = layout!!.find("trick")!!
        // New sector i takes old sector 2i: right, up, left, down.
        assertEquals(SkillCatalog.indexOfId("ronaldo-chop-up"), wheel.trickMove(0))
        assertEquals(SkillCatalog.indexOfId("body-feint-up"), wheel.trickMove(1))
        assertEquals(SkillCatalog.indexOfId("drag-back-up"), wheel.trickMove(2))
        assertEquals(SkillCatalog.indexOfId("double-touch-up"), wheel.trickMove(3))
        // The second button keeps the defaults it never had a file for.
        val second = layout.find("trick2")!!
        assertEquals(SkillCatalog.DEFAULT_WHEEL_TWO[0], second.trickMove(0))
    }

    @Test
    fun aLegacyEmptyCardinalFallsBackToItsDiagonal() {
        val legacy = JSONObject(
            """
            {
              "version": 9, "w": 800.0, "h": 360.0, "profile": "modern",
              "elements": [ { "id": "trick", "trick": [-1, 7, -1, -1, -1, -1, -1, -1] } ]
            }
            """.trimIndent(),
        )
        val wheel = ControlLayout.parse(legacy.toString(), 800f, 360f)!!.find("trick")!!
        // Every cardinal was empty, so the one diagonal the player had bound is
        // borrowed by the nearest sector -- right -- and only there: a stored
        // binding is never duplicated onto a second sector.
        assertEquals(SkillCatalog.indexOfId("elastico"), wheel.trickMove(0))
        assertEquals(-1, wheel.trickMove(1))
        assertEquals(-1, wheel.trickMove(2))
        assertEquals(-1, wheel.trickMove(3))
    }

    @Test
    fun aRoundTripKeepsBothButtonsAndTheirCatalogIndices() {
        val layout = ControlLayout.defaults(800f, 360f)
        layout.find("trick")!!.setTrickMove(0, SkillCatalog.indexOfId("rainbow-flick"))
        layout.find("trick2")!!.setTrickMove(2, SkillCatalog.indexOfId("rainbow-flick"))
        layout.find("trick2")!!.setTrickMove(3, SkillCatalog.indexOfId("hocus-pocus"))
        val restored = ControlLayout.parse(layout.toJson(), 800f, 360f)
        assertNotNull(restored)
        assertEquals(
            SkillCatalog.indexOfId("rainbow-flick"),
            restored!!.find("trick")!!.trickMove(0),
        )
        // The same macro may sit on both buttons: the arrays are independent.
        assertEquals(
            SkillCatalog.indexOfId("rainbow-flick"),
            restored.find("trick2")!!.trickMove(2),
        )
        assertEquals(
            SkillCatalog.indexOfId("hocus-pocus"),
            restored.find("trick2")!!.trickMove(3),
        )
    }

    @Test
    fun theOneTapPaletteIsGoneFromTheShippedPad() {
        // Roulette, D.touch, Rainbow, Drag BK and BODY FNT were the five one-tap
        // palette buttons. They are removed outright now, so the shipped pad
        // carries no SKILL control at all: nothing draws them, nothing
        // hit-tests them, and there is no entry left to switch back on.
        val layout = ControlLayout.defaults(800f, 360f)
        assertEquals(0, layout.elements.count { it.kind == ControlKind.SKILL })
        for (id in listOf(
            "skill_roulette", "skill_double_touch", "skill_rainbow",
            "skill_drag_back", "skill_body_feint",
        )) {
            assertNull("$id is not on the shipped pad", layout.find(id))
        }
        // The two skill wheels are not the palette: both stay, both visible.
        assertEquals(2, layout.elements.count { it.kind == ControlKind.TRICK })
        assertTrue(layout.find("trick")!!.visible)
    }
}

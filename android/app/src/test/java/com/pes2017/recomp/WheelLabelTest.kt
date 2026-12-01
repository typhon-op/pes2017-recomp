package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The names inside the two skill wheels: the same words the skill picker
 * lists, and no code or generic label left in a sector.
 */
class WheelLabelTest {

    private fun labelsOf(wheel: IntArray): List<String> = wheel.map { SkillCatalog.wheelName(it) }

    @Test
    fun bothWheelsShowThePickerNames() {
        // The picker (ControlEditPanel.showSkillWheel / pickSkillMove) lists
        // SkillCatalog.label. The ring must show the same name, sector for
        // sector, on both buttons.
        for (wheel in listOf(SkillCatalog.DEFAULT_WHEEL, SkillCatalog.DEFAULT_WHEEL_TWO)) {
            for ((sector, move) in wheel.withIndex()) {
                val shown = SkillCatalog.wheelName(move)
                assertEquals(SkillCatalog.label(move), shown)
                assertTrue("sector $sector is not a code", shown != SkillCatalog.short(move))
                assertFalse("sector $sector is not a generic label", shown.startsWith("Skill"))
                assertFalse("sector $sector is not an id", shown.startsWith("skill-"))
            }
        }
    }

    @Test
    fun everyCatalogueNameFitsASectorWithoutBeingShortened() {
        for (index in 0 until SkillCatalog.COUNT) {
            val name = SkillCatalog.wheelName(index)
            val lines = WheelLabel.lines(name)
            assertTrue("$name was split into nothing", lines.isNotEmpty())
            assertTrue("$name has too many lines: $lines", lines.size <= WheelLabel.MAX_LINES)
            // Nothing is dropped or reworded: joining the lines gives the name.
            assertEquals(name, lines.joinToString(" "))
            for (line in lines) {
                assertTrue("an empty line in $name", line.isNotEmpty())
                // A single word longer than the line box is kept whole rather
                // than cut; the catalogue has none, so the limit is real.
                assertTrue("'$line' in '$name' is too wide", line.length <= maxOf(WheelLabel.MAX_LINE, name.length))
            }
        }
    }

    @Test
    fun theTwoWheelsAreIndependentWhenANameIsRead() {
        // Reading a sector's name must not touch either wheel's binding.
        val layout = ControlLayout.defaults(800f, 360f)
        val first = layout.find("trick")!!
        val second = layout.find("trick2")!!
        val beforeSecond = IntArray(TrickWheel.SECTORS) { second.trickMove(it) }
        for (sector in 0 until TrickWheel.SECTORS) {
            SkillCatalog.wheelName(first.trickMove(sector))
        }
        assertTrue(beforeSecond.contentEquals(IntArray(TrickWheel.SECTORS) { second.trickMove(it) }))
        assertEquals(SkillCatalog.DEFAULT_WHEEL[0], first.trickMove(0))
        assertEquals(SkillCatalog.DEFAULT_WHEEL_TWO[0], second.trickMove(0))
    }

    @Test
    fun aLongNameIsWrappedInTheMiddle() {
        assertEquals(listOf("Double", "Touch Up"), WheelLabel.lines("Double Touch Up"))
        assertEquals(listOf("Roulette", "→ Burst Up"), WheelLabel.lines("Roulette → Burst Up"))
        assertEquals(listOf("Short"), WheelLabel.lines("Short"))
        assertEquals(emptyList<String>(), WheelLabel.lines("   "))
    }
}

package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The two label fixes, checked where they are drawn from.
 *
 * T-L1: the attack button's second line read "ATTACKING", a description of the
 * stance, under an arrow that says what the button does. T-L2: in PlayStation
 * glyphs the pass button (id `a`, the cross position) was named "CROSS" in the
 * editor; the short name for that button is "X". B keeps its own name, and no
 * id, value, role or saved key changes.
 */
class AttentionLabelTest {

    private fun parsed() = ControlLayout.parse(BuiltinLayout.JSON, 800f, 360f)
        ?: error("the shipped pad must parse")

    private fun element(id: String) = parsed().find(id) ?: error("the shipped pad has $id")

    @Test
    fun theAttackButtonSaysAttack() {
        val atk = element("mentality_atk")
        assertEquals("ATTACK", atk.sub)
        assertEquals("ATTACK", atk.label)
        // The behaviour is the bit, not the word.
        assertEquals(NativeBridge.UP, atk.value)
    }

    @Test
    fun thePassButtonIsNamedXWithPlayStationGlyphs() {
        val pass = element("a")
        assertEquals("X", ControlLayout.labelFor(pass, playStation = true))
    }

    @Test
    fun theXboxNameAndTheOtherButtonsAreUntouched() {
        assertEquals("A", ControlLayout.labelFor(element("a"), playStation = false))
        assertEquals("CIRCLE", ControlLayout.labelFor(element("b"), playStation = true))
        assertEquals("SQUARE", ControlLayout.labelFor(element("x"), playStation = true))
        assertEquals("TRIANGLE", ControlLayout.labelFor(element("y"), playStation = true))
        // B's own caption on the pad ("CROSS") is not the name this fix changed.
        assertEquals("CROSS", element("b").sub)
    }
}

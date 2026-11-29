package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pad this build ships is the player's reference layout.
 *
 * [BuiltinLayout] is parsed on a first install and by "Reset to default", and a
 * parse that fails falls back to the factory pad without saying so -- which
 * looks like the reference was ignored. So the numbers below are the reference
 * file's own: the four actions, the sticks, the shoulder row and the mentality
 * pair, at the fractions and sizes it was exported with.
 */
class BuiltinLayoutTest {

    private fun parsed() = ControlLayout.parse(BuiltinLayout.JSON, 800f, 360f)
        ?: error("the shipped pad must parse")

    private fun element(id: String) = parsed().find(id) ?: error("the shipped pad has $id")

    @Test
    fun theReferenceLayoutParses() {
        assertNotNull(parsed())
        // Version 10 is the format this build writes and reads.
        assertTrue(BuiltinLayout.JSON.contains("\"version\": 10"))
    }

    @Test
    fun theActionsAreWhereTheReferencePutThem() {
        val a = element("a")
        assertEquals(0.8685259222984314f, a.xFrac, 0.000001f)
        assertEquals(0.8598616123199463f, a.yFrac, 0.000001f)
        assertEquals(64f, a.sizeDp, 0.001f)

        val x = element("x")
        assertEquals(0.7944223284721375f, x.xFrac, 0.000001f)
        assertEquals(0.7145328521728516f, x.yFrac, 0.000001f)

        val y = element("y")
        assertEquals(0.8685259222984314f, y.xFrac, 0.000001f)
        assertEquals(0.5536332130432129f, y.yFrac, 0.000001f)

        val b = element("b")
        assertEquals(0.9426294565200806f, b.xFrac, 0.000001f)
        assertEquals(0.7145328521728516f, b.yFrac, 0.000001f)
    }

    @Test
    fun theSticksAndShouldersAreWhereTheReferencePutThem() {
        val stick = element("stick")
        assertEquals(0.10145379602909088f, stick.xFrac, 0.000001f)
        assertEquals(0.765017569065094f, stick.yFrac, 0.000001f)
        assertEquals(127.84f, stick.sizeDp, 0.01f)
        assertEquals(0.40f, stick.alpha, 0.001f)

        val right = element("right_stick")
        assertEquals(0.6403730511665344f, right.xFrac, 0.000001f)
        assertEquals(0.6782612204551697f, right.yFrac, 0.000001f)
        assertEquals(100f, right.sizeDp, 0.001f)

        assertEquals(56f, element("lt").sizeDp, 0.001f)
        assertEquals(56f, element("rt").sizeDp, 0.001f)
        // The reference ships the right bumper hidden and the right trigger on.
        assertFalse("rb ships hidden", element("rb").visible)
        assertTrue("rt ships visible", element("rt").visible)
    }

    @Test
    fun theShippedL1IsAlwaysOnThePad() {
        // The reference export shipped L1 as an attacking control, which is what
        // made it vanish in menus and on the defending pad. The pad this build
        // starts from says ALWAYS.
        val lb = element("lb")
        assertEquals(PhaseMask.ALWAYS, lb.shownWhen)
        for (stance in PadStance.values()) {
            for (phase in GamePhase.entries) {
                assertTrue("L1 in $phase / $stance", lb.shownIn(phase, stance))
            }
        }
    }

    @Test
    fun theMentalityPairIsOnThePadAndAlwaysShown() {
        val attack = element("mentality_atk")
        val defend = element("mentality_def")
        assertEquals(0.6071235537528992f, attack.xFrac, 0.000001f)
        assertEquals(0.9120933413505554f, attack.yFrac, 0.000001f)
        assertEquals(0.3847433924674988f, defend.xFrac, 0.000001f)
        assertEquals(0.9146807789802551f, defend.yFrac, 0.000001f)
        // Not a match-only control any more: part of the pad, in every phase.
        for (phase in GamePhase.entries) {
            assertTrue("ATTACK in $phase", attack.shownIn(phase))
            assertTrue("DEFENSE in $phase", defend.shownIn(phase))
        }
        assertTrue(attack.visible)
        assertTrue(defend.visible)
    }

    @Test
    fun theStarterAndAResetAreTheSameReferencePad() {
        val starter = ControlLayout.starterLayout(800f, 360f)
        val pass = starter.find("a") ?: error("the starter pad has a pass button")
        assertEquals(0.8685259222984314f, pass.xFrac, 0.000001f)
        assertTrue("the pass down swipe is the player switch", pass.swipeAction(Swipe.DOWN).switchPlayer)
        // The tap is the pass: the button's own bit, and its role.
        assertEquals(NativeBridge.A, pass.value)
        assertEquals(ControlRole.PASS, pass.role)
    }
}

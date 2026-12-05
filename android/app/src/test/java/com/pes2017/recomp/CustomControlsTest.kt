package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sixteen custom controls (six latching toggles and ten swipe buttons) are
 * no longer part of the visible pad. They keep their factory slot and any
 * settings a saved layout gave them, stay out of the way until Add a Control
 * puts one back, and stop at six and ten.
 */
class CustomControlsTest {

    private fun pad() = ControlLayout.starterLayout(800f, 360f)

    @Test
    fun `a fresh pad shows none of the custom controls`() {
        val layout = pad()
        for (family in ControlLayout.CustomFamily.values()) {
            for (id in family.ids()) {
                val element = layout.find(id) ?: error("the factory pad still carries $id")
                assertTrue("$id starts stowed", element.stowed)
                assertFalse("$id is not on the attacking pad", element.visibleIn(PadStance.ATTACK))
                assertFalse("$id is not on the defending pad", element.visibleIn(PadStance.DEFEND))
                assertFalse(
                    "$id is not drawn in play",
                    element.shownIn(GamePhase.MATCH, PadStance.ATTACK),
                )
            }
            assertEquals("${family.prefix} starts empty", 0, layout.customCount(family))
        }
    }

    @Test
    fun `six toggles can be added and the seventh is refused`() {
        val layout = pad()
        val added = (1..6).map { layout.addCustom(ControlLayout.CustomFamily.TOGGLE) }
        assertEquals(
            listOf("tg1", "tg2", "tg3", "tg4", "tg5", "tg6"),
            added.map { it!!.id },
        )
        for (toggle in added.filterNotNull()) {
            assertEquals(ControlKind.LATCH, toggle.kind)
            assertFalse("$toggle.id is on the pad", toggle.stowed)
            assertTrue("$toggle.id is visible", toggle.visible)
            assertTrue(
                "$toggle.id is drawn in play",
                toggle.shownIn(GamePhase.MATCH, PadStance.ATTACK),
            )
            assertEquals(ToggleAction.NOTHING, toggle.toggleAction)
        }
        assertEquals(6, layout.customCount(ControlLayout.CustomFamily.TOGGLE))
        assertFalse(layout.canAddCustom(ControlLayout.CustomFamily.TOGGLE))
        assertNull(layout.addCustom(ControlLayout.CustomFamily.TOGGLE))
        assertEquals(6, layout.customCount(ControlLayout.CustomFamily.TOGGLE))
    }

    @Test
    fun `ten swipes can be added and the eleventh is refused`() {
        val layout = pad()
        val added = (1..10).map { layout.addCustom(ControlLayout.CustomFamily.SWIPE) }
        assertEquals(
            (1..10).map { "c$it" },
            added.map { it!!.id },
        )
        for (swipe in added.filterNotNull()) {
            assertEquals(ControlKind.CUSTOM, swipe.kind)
            assertFalse("${swipe.id} is on the pad", swipe.stowed)
            assertTrue("${swipe.id} is visible", swipe.visible)
        }
        assertEquals(10, layout.customCount(ControlLayout.CustomFamily.SWIPE))
        assertFalse(layout.canAddCustom(ControlLayout.CustomFamily.SWIPE))
        assertNull(layout.addCustom(ControlLayout.CustomFamily.SWIPE))
        assertEquals(10, layout.customCount(ControlLayout.CustomFamily.SWIPE))
    }

    @Test
    fun `the two families have separate limits`() {
        val layout = pad()
        repeat(6) { layout.addCustom(ControlLayout.CustomFamily.TOGGLE) }
        assertNull(layout.addCustom(ControlLayout.CustomFamily.TOGGLE))
        repeat(10) { assertNotNull(layout.addCustom(ControlLayout.CustomFamily.SWIPE)) }
        assertNull(layout.addCustom(ControlLayout.CustomFamily.SWIPE))
        assertEquals(6, layout.customCount(ControlLayout.CustomFamily.TOGGLE))
        assertEquals(10, layout.customCount(ControlLayout.CustomFamily.SWIPE))
    }

    @Test
    fun `a hidden control still counts toward its family limit`() {
        val layout = pad()
        repeat(6) { layout.addCustom(ControlLayout.CustomFamily.TOGGLE) }
        layout.find("tg6")!!.visible = false
        assertFalse(layout.canAddCustom(ControlLayout.CustomFamily.TOGGLE))
        assertNull(layout.addCustom(ControlLayout.CustomFamily.TOGGLE))
    }

    @Test
    fun `removing a custom control frees its slot and keeps its settings`() {
        val layout = pad()
        repeat(6) { layout.addCustom(ControlLayout.CustomFamily.TOGGLE) }
        val third = layout.find("tg3")!!
        third.toggleAction = ToggleAction.MANUAL_GK
        third.label = "GK"
        third.xFrac = 0.42f

        assertTrue(layout.remove("tg3"))
        assertEquals(5, layout.customCount(ControlLayout.CustomFamily.TOGGLE))
        assertTrue(layout.canAddCustom(ControlLayout.CustomFamily.TOGGLE))
        assertFalse("a removed toggle is not on the pad", layout.find("tg3")!!.visibleIn(PadStance.ATTACK))

        val back = layout.addCustom(ControlLayout.CustomFamily.TOGGLE)!!
        assertEquals("tg3", back.id)
        assertEquals(ToggleAction.MANUAL_GK, back.toggleAction)
        assertEquals("GK", back.label)
        assertEquals(0.42f, back.xFrac, 0.0001f)
        assertEquals(6, layout.customCount(ControlLayout.CustomFamily.TOGGLE))
    }

    @Test
    fun `a saved layout with the sixteen visible keeps their settings but hides them`() {
        val old = """
            {"version":10,"w":800.0,"h":360.0,"elements":[
              {"id":"c1","x":0.2,"y":0.2,"size":48.0,"alpha":0.4,"visible":true,
               "label":"LOB","swipes":[1,2,4,8,0]},
              {"id":"tg1","x":0.3,"y":0.3,"size":52.0,"alpha":0.4,"visible":true,
               "label":"GK","toggleAction":"MANUAL_GK"},
              {"id":"a","x":0.86,"y":0.85,"size":64.0}
            ]}
        """.trimIndent()
        val layout = ControlLayout.parse(old)!!
        val c1 = layout.find("c1")!!
        val tg1 = layout.find("tg1")!!
        assertTrue(c1.stowed)
        assertTrue(tg1.stowed)
        assertFalse(c1.visibleIn(PadStance.ATTACK))
        assertFalse(tg1.shownIn(GamePhase.MATCH, PadStance.ATTACK))
        assertEquals("LOB", c1.label)
        // The saved file's own bits, not the runtime's: the migration keeps them.
        assertEquals(1, c1.swipeUp)
        assertEquals(ToggleAction.MANUAL_GK, tg1.toggleAction)
        assertEquals(0, layout.customCount(ControlLayout.CustomFamily.SWIPE))
        assertEquals(0, layout.customCount(ControlLayout.CustomFamily.TOGGLE))

        val readded = layout.addCustom(ControlLayout.CustomFamily.SWIPE)!!
        assertEquals("c1", readded.id)
        assertEquals("LOB", readded.label)
        assertEquals(1, readded.swipeUp)
        assertEquals(2, readded.swipeDown)
        assertEquals(1, layout.customCount(ControlLayout.CustomFamily.SWIPE))
    }

    @Test
    fun `added controls survive a save and load`() {
        val layout = pad()
        layout.addCustom(ControlLayout.CustomFamily.TOGGLE)!!.apply {
            toggleAction = ToggleAction.MANUAL_GK
            label = "GK"
        }
        layout.addCustom(ControlLayout.CustomFamily.SWIPE)!!.apply {
            label = "LOB"
            swipeUp = NativeBridge.A
            swipeDownMod = SwipeModifier.LB
        }

        val restored = ControlLayout.parse(layout.toJson())!!
        assertEquals(1, restored.customCount(ControlLayout.CustomFamily.TOGGLE))
        assertEquals(1, restored.customCount(ControlLayout.CustomFamily.SWIPE))
        assertFalse(restored.find("tg1")!!.stowed)
        assertEquals("GK", restored.find("tg1")!!.label)
        assertEquals(ToggleAction.MANUAL_GK, restored.find("tg1")!!.toggleAction)
        assertTrue(restored.find("tg2")!!.stowed)
        assertEquals("LOB", restored.find("c1")!!.label)
        assertEquals(NativeBridge.A, restored.find("c1")!!.swipeUp)
        assertEquals(SwipeModifier.LB, restored.find("c1")!!.swipeDownMod)
        assertTrue(restored.find("c2")!!.stowed)
        assertTrue(restored.find("tg1")!!.shownIn(GamePhase.MATCH, PadStance.ATTACK))
    }

    @Test
    fun `reset all clears the custom controls again`() {
        val layout = pad()
        layout.addCustom(ControlLayout.CustomFamily.TOGGLE)
        layout.addCustom(ControlLayout.CustomFamily.SWIPE)
        layout.resetAll()
        assertEquals(0, layout.customCount(ControlLayout.CustomFamily.TOGGLE))
        assertEquals(0, layout.customCount(ControlLayout.CustomFamily.SWIPE))
        assertFalse(layout.find("tg1")!!.visibleIn(PadStance.ATTACK))
        assertFalse(layout.find("c1")!!.visibleIn(PadStance.ATTACK))
    }

    @Test
    fun `resetting an added control keeps it on the pad`() {
        val layout = pad()
        val toggle = layout.addCustom(ControlLayout.CustomFamily.TOGGLE)!!
        toggle.label = "GK"
        toggle.toggleAction = ToggleAction.MANUAL_GK
        layout.reset("tg1")
        val reset = layout.find("tg1")!!
        assertFalse("a reset keeps the player's control", reset.stowed)
        assertTrue(reset.visibleIn(PadStance.ATTACK))
        assertEquals("TG1", reset.label)
        assertEquals(ToggleAction.NOTHING, reset.toggleAction)
        assertEquals(1, layout.customCount(ControlLayout.CustomFamily.TOGGLE))
    }
}

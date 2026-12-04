package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cross button's down swipe is a real R2 hold, not a repeated tap.
 *
 * What is pinned here is the whole contract the request names, in the layers
 * that can be checked without a phone:
 *
 *  * a hold-through binding holds a modifier and no button of its own, so the
 *    press the thumb already made is not also sent (a plain cross tap is
 *    untouched because an ordinary tap has no such binding on it);
 *  * it schedules no steps at all, which is what stops "tap R2, tap R2" from
 *    being what a swipe produces;
 *  * the shipped cross button's down swipe is that binding, and it survives a
 *    save and reload -- a hold that turned back into a tap after a restart
 *    would be the same defect one launch later;
 *  * the ordinary modifier binding beside it is unchanged, so a chip shot on
 *    another direction still plays as the pulse it always was.
 *
 * The press/hold/release timing itself is TouchOverlayView's (the finger owns
 * the hold; clearLiveSwipe is the one release path), and needs a device.
 */
class HoldThroughTest {

    @Test
    fun aHoldThroughIsBoundAndHoldsNoButton() {
        val hold = SwipeAction.hold(SwipeModifier.RT)
        assertTrue("a hold is a bound swipe", hold.bound)
        assertEquals("it holds no button of its own", 0, hold.bit)
        assertEquals(SwipeModifier.RT, hold.modifier)
        assertTrue(hold.holdThrough)
        assertFalse("a hold is not a double tap", hold.doubleTap)
        assertFalse("a hold is not a flick", hold.flick != SwipeFlick.NONE)
    }

    @Test
    fun aHoldThroughSchedulesNoSteps() {
        // The overlay's scheduled sequences are what a swipe sends when the
        // finger cannot own the hold. A hold-through binding must produce none:
        // any step here would be the repeat the request forbids.
        assertTrue(SwipeSequence.steps(SwipeAction.hold(SwipeModifier.RT)).isEmpty())
        assertTrue(SwipeSequence.steps(SwipeAction.hold(SwipeModifier.LT)).isEmpty())
    }

    @Test
    fun anOrdinaryModifierTapStillSchedulesItsPulse() {
        // The binding beside it is untouched: R2 with a button is still the
        // three-step held pair it always was.
        val steps = SwipeSequence.steps(SwipeAction.held(SwipeModifier.RT, NativeBridge.X))
        assertEquals(3, steps.size)
        assertTrue(steps.first().rightTrigger)
        assertTrue(steps.last().buttons == 0 && !steps.last().rightTrigger)
    }

    @Test
    fun aHoldThroughIsNeverThePlayerSwitch() {
        // The switch is LB alone; the same shape on R2 must not be read as one,
        // or the left swipe would change player instead of holding the trigger.
        assertFalse(SwipeAction.hold(SwipeModifier.RT).switchPlayer)
        assertTrue(SwipeAction.switchPlayer().switchPlayer)
        assertFalse(SwipeAction.hold(SwipeModifier.LB).switchPlayer)
    }

    @Test
    fun aHoldThroughIsNotADoubleTapOrAFlick() {
        val hold = SwipeAction.hold(SwipeModifier.RT)
        assertEquals(SwipeSequence.HOLD_MS, hold.holdMs)
        val steps = SwipeSequence.steps(hold)
        assertTrue("no press, no gap, no second press", steps.isEmpty())
    }

    @Test
    fun theShippedCrossDownSwipeIsARealR2Hold() {
        val pad = ControlLayout.defaults(800f, 360f)
        val cross = pad.find("b")
        assertNotNull("the shipped pad has the cross button", cross)
        val down = cross!!.swipeAction(Swipe.DOWN)
        assertTrue("cross's down swipe is a hold-through binding", down.holdThrough)
        assertEquals(SwipeModifier.RT, down.modifier)
        assertEquals("it does not also send cross", 0, down.bit)
        assertTrue(down.bound)
    }

    @Test
    fun theShippedShootLeftSwipeIsTheFakeShot() {
        val pad = ControlLayout.defaults(800f, 360f)
        val left = pad.find("x")!!.swipeAction(Swipe.LEFT)
        assertTrue("X's left swipe is the fake shot", left.fakeShot)
        assertFalse("it is not the old trigger hold", left.holdThrough)
        assertTrue(left.bound)
    }

    @Test
    fun aSavedPadKeepsTheHoldThroughBinding() {
        val pad = ControlLayout.defaults(800f, 360f)
        val text = pad.toJson()
        assertTrue("the hold is written as its own field", text.contains("\"h\": true")
            || text.contains("\"h\":true"))
        val reloaded = ControlLayout.parse(text, 800f, 360f)
        assertNotNull("the pad reloads", reloaded)
        val down = reloaded!!.find("b")!!.swipeAction(Swipe.DOWN)
        assertTrue("a restart does not turn the hold back into a tap", down.holdThrough)
        assertEquals(SwipeModifier.RT, down.modifier)
        assertEquals(0, down.bit)
    }

    @Test
    fun aSavedPadKeepsTheFakeShotBinding() {
        val pad = ControlLayout.defaults(800f, 360f)
        val text = pad.toJson()
        assertTrue("the fake shot is written as its own field", text.contains("\"fs\": true")
            || text.contains("\"fs\":true"))
        val reloaded = ControlLayout.parse(text, 800f, 360f)
        assertNotNull("the pad reloads", reloaded)
        assertTrue("a restart does not turn the fake shot back into a tap",
            reloaded!!.find("x")!!.swipeAction(Swipe.LEFT).fakeShot)
    }

    @Test
    fun anOlderPadWithNoHoldFieldLoadsAsATap() {
        // A layout written before this feature has no "h": it must keep the
        // meaning it was written with, not gain a hold nobody asked for.
        val json = """
            {"version": 10, "w": 800, "h": 360, "elements": [
              {"id": "x", "swipes": [16384, 16384, 0, 16384, 0],
               "swipeActions": [ {"b": 16384, "m": "LB"}, {"b": 16384, "m": "RT"},
                                 {"b": 16384, "m": "LT"}, {"b": 16384, "m": "RB"} ]}
            ]}
        """.trimIndent()
        val pad = ControlLayout.parse(json, 800f, 360f)
        assertNotNull(pad)
        assertFalse(pad!!.find("x")!!.swipeAction(Swipe.LEFT).holdThrough)
    }

    @Test
    fun theHoldGroupOffersR2First() {
        val holds = SwipeCatalogue.holds
        assertTrue("R2 is the shipped hold", holds.isNotEmpty() &&
            holds.first().holdThrough && holds.first().modifier == SwipeModifier.RT)
        assertTrue("every entry is a hold", holds.all { it.holdThrough })
        assertTrue("they are all bindable", holds.all { it.bound })
        assertTrue("the editor lists them", SwipeCatalogue.all.containsAll(holds))
    }

    @Test
    fun aHoldReadsAsAHoldNotAsACombination() {
        val x = ControlElement("x", ControlKind.BUTTON, NativeBridge.X, "X", 0.5f, 0.5f, 64f)
        assertEquals("RT Hold", SwipeLabels.describe(x, SwipeAction.hold(SwipeModifier.RT)))
    }

    @Test
    fun theRemovedSkillButtonsAreGoneFromTheShippedPad() {
        // Roulette, D.touch, Rainbow, Drag BK and BODY FNT were part of the old
        // palette. They are removed from the layout, so nothing draws them and
        // nothing hit-tests them; an old saved pad cannot bring them back,
        // because a layout only accepts controls its defaults still know.
        val gone = listOf(
            "skill_roulette", "skill_double_touch", "skill_rainbow",
            "skill_drag_back", "skill_body_feint",
        )
        val pad = ControlLayout.defaults(800f, 360f)
        for (id in gone) {
            assertTrue("$id is no longer a control", pad.find(id) == null)
        }
        val json = """
            {"version": 10, "w": 800, "h": 360, "elements": [
              {"id": "skill_roulette", "x": 0.5, "y": 0.5, "visible": true},
              {"id": "skill_body_feint", "x": 0.5, "y": 0.5, "visible": true}
            ]}
        """.trimIndent()
        val reloaded = ControlLayout.parse(json, 800f, 360f)
        assertNotNull(reloaded)
        for (id in gone) {
            assertTrue("$id cannot come back from a saved pad", reloaded!!.find(id) == null)
        }
    }
}

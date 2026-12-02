package com.pes2017.recomp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Graphics & performance page's cycles, checked as arithmetic: Build 24's
 * option lists, one option a press, and the last press wrapping to the first.
 */
class GraphicsOptionsTest {

    @Test
    fun internalRenderOffersTheFiveMultipliers() {
        assertArrayEquals(intArrayOf(50, 75, 100, 125, 150), GraphicsOptions.INTERNAL_PERCENT)
    }

    @Test
    fun internalRenderCycles50To150AndBack() {
        assertEquals(75, GraphicsOptions.step(GraphicsOptions.INTERNAL_PERCENT, 50, 1))
        assertEquals(125, GraphicsOptions.step(GraphicsOptions.INTERNAL_PERCENT, 100, 1))
        // The press after 1.5x is 0.5x: one press is one option, never a jump.
        assertEquals(50, GraphicsOptions.step(GraphicsOptions.INTERNAL_PERCENT, 150, 1))
        assertEquals(150, GraphicsOptions.step(GraphicsOptions.INTERNAL_PERCENT, 50, -1))
    }

    @Test
    fun theMultiplierPrintsWithDecimalsOnlyWhereItNeedsThem() {
        assertEquals("0.5x", GraphicsOptions.multiplierLabel(50))
        assertEquals("0.75x", GraphicsOptions.multiplierLabel(75))
        assertEquals("1x", GraphicsOptions.multiplierLabel(100))
        assertEquals("1.25x", GraphicsOptions.multiplierLabel(125))
        assertEquals("1.5x", GraphicsOptions.multiplierLabel(150))
    }

    @Test
    fun aboveNativeUsesTheRuntimesSmallestWholeStep() {
        // PES17_SCALE is a whole multiplier: 1.25x and 1.5x both ask for 2x.
        assertEquals(1, GraphicsOptions.frameScale(50))
        assertEquals(1, GraphicsOptions.frameScale(100))
        assertEquals(2, GraphicsOptions.frameScale(125))
        assertEquals(2, GraphicsOptions.frameScale(150))
        // Below native the multiplier is the scene's own size; at native the player's
        // scene setting is.
        assertEquals(50, GraphicsOptions.scenePercent(50, 75))
        assertEquals(75, GraphicsOptions.scenePercent(75, 75))
        assertEquals(75, GraphicsOptions.scenePercent(100, 75))
    }

    @Test
    fun sceneQualityOnlyAppliesAtNative() {
        // PES17_SCENE_SCALE and PES17_HEAT_SCALE are read only at the native multiplier:
        // below it the multiplier sets the scene's size, above it the frame multiplier
        // does, so both pages disable those controls there.
        assertTrue(GraphicsOptions.sceneScaleApplies(100))
        assertFalse(GraphicsOptions.sceneScaleApplies(50))
        assertFalse(GraphicsOptions.sceneScaleApplies(75))
        assertFalse(GraphicsOptions.sceneScaleApplies(125))
        assertFalse(GraphicsOptions.sceneScaleApplies(150))
    }

    @Test
    fun sceneResolutionKeepsBuild24sFourOptions() {
        assertArrayEquals(intArrayOf(50, 60, 75, 100), GraphicsOptions.SCENE_PERCENT)
    }

    @Test
    fun sceneResolutionCycles50To100AndBack() {
        var scene = 50
        val seen = ArrayList<Int>()
        repeat(4) {
            seen += scene
            scene = GraphicsOptions.step(GraphicsOptions.SCENE_PERCENT, scene, 1)
        }
        assertEquals(listOf(50, 60, 75, 100), seen)
        // 100% is reachable, and the press after it is 50%.
        assertEquals(50, scene)
        // Backwards wraps the other way.
        assertEquals(100, GraphicsOptions.step(GraphicsOptions.SCENE_PERCENT, 50, -1))
    }

    @Test
    fun frameRateLimitKeepsEveryFiveFpsStep() {
        assertArrayEquals(
            intArrayOf(30, 35, 40, 45, 50, 55, 60),
            GraphicsOptions.FPS_LIMIT,
        )
    }

    @Test
    fun frameRateLimitWalksEveryValueThen60PressesStraightTo30() {
        var fps = 30
        val seen = ArrayList<Int>()
        repeat(GraphicsOptions.FPS_LIMIT.size) {
            seen += fps
            fps = GraphicsOptions.step(GraphicsOptions.FPS_LIMIT, fps, 1)
        }
        // 30 -> every intermediate value, in order, -> 60.
        assertEquals(listOf(30, 35, 40, 45, 50, 55, 60), seen)
        // The very next press, with 60 on screen, is 30 -- not 60 again.
        assertEquals(30, fps)
        // And one press is exactly one option, never a jump above 60.
        assertEquals(30, GraphicsOptions.step(GraphicsOptions.FPS_LIMIT, 60, 1))
    }

    @Test
    fun frameRateLimitWrapsBackwardsToo() {
        assertEquals(60, GraphicsOptions.step(GraphicsOptions.FPS_LIMIT, 30, -1))
        assertEquals(55, GraphicsOptions.step(GraphicsOptions.FPS_LIMIT, 60, -1))
    }

    @Test
    fun aSavedValueNotOnTheListBecomesTheNextOptionAndStillMovesOneStep() {
        // An older build could save 55% scene and 5-step render multipliers; the
        // page must still land on one of the four options and move by one.
        assertEquals(60, GraphicsOptions.normalize(GraphicsOptions.SCENE_PERCENT, 55))
        assertEquals(100, GraphicsOptions.normalize(GraphicsOptions.SCENE_PERCENT, 100))
        assertEquals(50, GraphicsOptions.normalize(GraphicsOptions.SCENE_PERCENT, 49))
        assertEquals(75, GraphicsOptions.step(GraphicsOptions.SCENE_PERCENT, 55, 1))
        assertEquals(50, GraphicsOptions.normalize(GraphicsOptions.INTERNAL_PERCENT, 0))
        assertEquals(150, GraphicsOptions.normalize(GraphicsOptions.INTERNAL_PERCENT, 400))
        assertEquals(60, GraphicsOptions.normalize(GraphicsOptions.FPS_LIMIT, 58))
        assertEquals(30, GraphicsOptions.normalize(GraphicsOptions.FPS_LIMIT, 1))
    }

    @Test
    fun everyPressAdvancesExactlyOneOptionAndAFullTurnReturns() {
        for (options in listOf(
            GraphicsOptions.INTERNAL_PERCENT,
            GraphicsOptions.SCENE_PERCENT,
            GraphicsOptions.FPS_LIMIT,
        )) {
            for (start in options) {
                var value = start
                for (step in 1..options.size) {
                    val next = GraphicsOptions.step(options, value, 1)
                    assertEquals(options[(options.indexOf(value) + 1) % options.size], next)
                    value = next
                }
                // One full turn of the list is back where it started.
                assertEquals(start, value)
            }
        }
    }
}

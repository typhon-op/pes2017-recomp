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
    fun internalResolutionKeepsItsQuarterStepsWithoutTheTwoThatFailed() {
        assertArrayEquals(
            intArrayOf(75, 100, 125, 175, 200, 300),
            GraphicsOptions.INTERNAL_SCALE,
        )
        // 0.5x and 1.5x are not selectable anywhere: they black-screened the
        // match, so the one list every page reads must not carry them.
        assertFalse(GraphicsOptions.INTERNAL_SCALE.contains(50))
        assertFalse(GraphicsOptions.INTERNAL_SCALE.contains(150))
        // The genuine neighbours stay, 1.75x included.
        assertTrue(GraphicsOptions.INTERNAL_SCALE.contains(175))
        assertArrayEquals(intArrayOf(50, 150), GraphicsOptions.RETIRED_INTERNAL_SCALE)
    }

    @Test
    fun internalResolutionCyclesBackToTheLightest() {
        assertEquals(100, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 75, 1))
        assertEquals(175, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 125, 1))
        // The press after 300% is 75%: the one the page used to swallow.
        assertEquals(75, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 300, 1))
        // And the press before 75% is 300%.
        assertEquals(300, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 75, -1))
    }

    @Test
    fun savedRetiredRendersMigrateToTheSafeNeighbour() {
        // A phone that saved 0.5x comes up on 0.75x (up one step, the lightest
        // supported picture) and one that saved 1.5x on 1.25x (down one step,
        // away from the sharp end that failed) -- never a black screen.
        assertEquals(75, GraphicsOptions.migrateInternal(50))
        assertEquals(125, GraphicsOptions.migrateInternal(150))
        // A preset that pinned one is migrated the same way, and every other
        // saved value keeps exactly its old meaning.
        for (value in GraphicsOptions.INTERNAL_SCALE) {
            assertEquals(value, GraphicsOptions.migrateInternal(value))
        }
        assertEquals(100, GraphicsOptions.migrateInternal(0))
        assertEquals(300, GraphicsOptions.migrateInternal(400))
        // And a press on a migrated value moves by one supported option.
        assertEquals(100, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE,
            GraphicsOptions.migrateInternal(50), 1))
    }

    @Test
    fun sceneQualityAppliesAtEveryScale() {
        // PES17_SCENE_SCALE and PES17_HEAT_SCALE are read at every PES17_SCALE now:
        // at 1x and below they size the console's frame, above 1x the scene on
        // top of the multiplier. So neither page disables those controls.
        for (scale in GraphicsOptions.INTERNAL_SCALE) {
            assertTrue("scene scale must apply at $scale%", GraphicsOptions.sceneScaleApplies(scale))
        }
    }

    @Test
    fun internalScaleReadsAsMultipliers() {
        // Appearance only: the stored percentages do not change, the label does.
        assertEquals("0.5x", GraphicsOptions.scaleLabel(50))
        assertEquals("0.75x", GraphicsOptions.scaleLabel(75))
        assertEquals("1x", GraphicsOptions.scaleLabel(100))
        assertEquals("1.25x", GraphicsOptions.scaleLabel(125))
        assertEquals("1.5x", GraphicsOptions.scaleLabel(150))
        assertEquals("1.75x", GraphicsOptions.scaleLabel(175))
        assertEquals("2x", GraphicsOptions.scaleLabel(200))
        assertEquals("3x", GraphicsOptions.scaleLabel(300))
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
        // An older build could save 55% scene and a whole render multiplier; the
        // page must still land on one of the options and move by one.
        assertEquals(60, GraphicsOptions.normalize(GraphicsOptions.SCENE_PERCENT, 55))
        assertEquals(100, GraphicsOptions.normalize(GraphicsOptions.SCENE_PERCENT, 100))
        assertEquals(50, GraphicsOptions.normalize(GraphicsOptions.SCENE_PERCENT, 49))
        assertEquals(75, GraphicsOptions.step(GraphicsOptions.SCENE_PERCENT, 55, 1))
        // A stored whole multiplier (1x, 2x) read as a percent lands on 100% and 200%.
        assertEquals(100, GraphicsOptions.normalize(GraphicsOptions.INTERNAL_SCALE, 100))
        assertEquals(200, GraphicsOptions.normalize(GraphicsOptions.INTERNAL_SCALE, 200))
        assertEquals(75, GraphicsOptions.normalize(GraphicsOptions.INTERNAL_SCALE, 0))
        assertEquals(300, GraphicsOptions.normalize(GraphicsOptions.INTERNAL_SCALE, 400))
        assertEquals(60, GraphicsOptions.normalize(GraphicsOptions.FPS_LIMIT, 58))
        assertEquals(30, GraphicsOptions.normalize(GraphicsOptions.FPS_LIMIT, 1))
    }

    @Test
    fun everyPressAdvancesExactlyOneOptionAndAFullTurnReturns() {
        for (options in listOf(
            GraphicsOptions.INTERNAL_SCALE,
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

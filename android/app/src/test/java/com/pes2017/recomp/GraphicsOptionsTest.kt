package com.pes2017.recomp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphicsOptionsTest {

    @Test
    fun internalResolutionOffersEveryQuarterStepFromHalfToThree() {
        assertArrayEquals(
            intArrayOf(50, 75, 100, 125, 150, 175, 200, 300),
            GraphicsOptions.INTERNAL_SCALE,
        )
    }

    @Test
    fun internalResolutionCyclesThroughEveryOptionAndBackToHalf() {
        assertEquals(75, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 50))
        assertEquals(100, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 75))
        assertEquals(125, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 100))
        assertEquals(150, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 125))
        assertEquals(175, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 150))
        assertEquals(200, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 175))
        assertEquals(300, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 200))
        // The press after 3x is 0.5x, and the one before it is 3x.
        assertEquals(50, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 300))
        assertEquals(300, GraphicsOptions.step(GraphicsOptions.INTERNAL_SCALE, 50, -1))
    }

    @Test
    fun scaleLabelsNameTheFractionsTheRuntimeIsHanded() {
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
    fun sceneQualityAndHeatApplyAtEveryScale() {
        // PES17_SCENE_SCALE and PES17_HEAT_SCALE share the multiplier: a 0.75x
        // scene at 2x is 1.5x the title's frame, and the heat rule lowers it by
        // the same fraction everywhere, including 2x and 3x.
        for (scale in GraphicsOptions.INTERNAL_SCALE) {
            assertTrue("scale $scale", GraphicsOptions.sceneScaleApplies(scale))
        }
        assertFalse(GraphicsOptions.sceneScaleApplies(0))
    }

    @Test
    fun sceneResolutionKeepsBuild24sFourOptions() {
        assertArrayEquals(intArrayOf(50, 60, 75, 100), GraphicsOptions.SCENE_PERCENT)
    }

    @Test
    fun aSavedValueBetweenOptionsBecomesTheNextOneUp() {
        // A build-24 55% scene had no option in the four; it is drawn at 60%,
        // which is what the page shows and what is saved next.
        assertEquals(60, GraphicsOptions.normalize(GraphicsOptions.SCENE_PERCENT, 55))
        // An old 1/2/3 multiplier is a percentage now.
        assertEquals(200, GraphicsOptions.normalize(GraphicsOptions.INTERNAL_SCALE, 200))
    }
}

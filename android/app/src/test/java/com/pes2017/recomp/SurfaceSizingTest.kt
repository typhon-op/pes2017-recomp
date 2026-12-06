package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfaceSizingTest {

    private val widescreen = 2400f / 1080f

    @Test
    fun contentAspectKeeps169UnlessWidescreenWidensIt() {
        assertEquals(16f / 9f, SurfaceSizing.contentAspect(false, widescreen), 0.0001f)
        assertEquals(widescreen, SurfaceSizing.contentAspect(true, widescreen), 0.0001f)
        // A screen narrower than 16:9 is not widened by the cameras.
        assertEquals(16f / 9f, SurfaceSizing.contentAspect(true, 4f / 3f), 0.0001f)
        // And the runtime's own widest shape caps it.
        assertEquals(3f, SurfaceSizing.contentAspect(true, 4f), 0.0001f)
    }

    @Test
    fun stretchOffKeepsTheWindowSurfaceSoThePresenterLetterboxes() {
        val size = SurfaceSizing.presentationSize(2400, 1080, 1f, stretch = false, 16f / 9f)
        assertEquals(2400, size[0])
        assertEquals(1080, size[1])
    }

    @Test
    fun stretchOnFitsTheContentShapeInsideTheWindow() {
        // 20:9 phone, 16:9 content: the surface is 1920x1080, stretched by the
        // compositor to 2400x1080 -- no bars, 16:9's shape traded for the fill.
        val size = SurfaceSizing.presentationSize(2400, 1080, 1f, stretch = true, 16f / 9f)
        assertEquals(1920, size[0])
        assertEquals(1080, size[1])
    }

    @Test
    fun stretchOnKeepsTheWidescreenCameraShape() {
        // With widescreen on, the frame is already the phone's shape, so there
        // is nothing to trade: the surface fills it exactly.
        val size = SurfaceSizing.presentationSize(2400, 1080, 1f, stretch = true, widescreen)
        assertEquals(2400, size[0])
        assertEquals(1080, size[1])
    }

    @Test
    fun displayResolutionScalesTheChosenSizeAndKeepsItsFloors() {
        val half = SurfaceSizing.presentationSize(2400, 1080, 0.5f, stretch = true, 16f / 9f)
        assertEquals(960, half[0])
        assertEquals(540, half[1])
        val tiny = SurfaceSizing.presentationSize(100, 100, 0.1f, stretch = false, 16f / 9f)
        assertTrue(tiny[0] >= 320 && tiny[1] >= 240)
    }
}

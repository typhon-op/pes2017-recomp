package com.pes2017.recomp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stretch to Screen: the buffer the SurfaceView is given on each screen shape.
 *
 * The presenter letterboxes a 16:9 picture inside whatever buffer it is given.
 * These checks pin the arithmetic that makes the buffer a 16:9 rectangle on a
 * screen that is not 16:9, which the compositor then scales to the view.
 */
class SurfaceSizingTest {

    private fun size(w: Int, h: Int, scale: Float = 1f, stretch: Boolean = false, aspect: Float = SurfaceSizing.CONTENT_ASPECT) =
        SurfaceSizing.presentationSize(w, h, scale, stretch, aspect)

    @Test
    fun offIsExactlyTheSizeTheAppAlwaysSent() {
        assertArrayEquals(intArrayOf(2400, 1080), size(2400, 1080))
        assertArrayEquals(intArrayOf(1200, 540), size(2400, 1080, 0.5f))
        assertArrayEquals(intArrayOf(1600, 1200), size(1600, 1200))
        // The minimum has always applied, whatever the view or the scale.
        assertArrayEquals(intArrayOf(320, 240), size(200, 150))
        assertArrayEquals(intArrayOf(320, 240), size(2400, 1080, 0.1f))
    }

    @Test
    fun aTabletGetsA169BufferToStretchVertically() {
        // 4:3 is taller than 16:9: fit the width, and the compositor stretches
        // the 900 rows over the tablet's 1200.
        assertArrayEquals(intArrayOf(1600, 900), size(1600, 1200, stretch = true))
        assertArrayEquals(intArrayOf(800, 450), size(1600, 1200, 0.5f, true))
        // 16:10 behaves the same way, by less.
        assertArrayEquals(intArrayOf(1920, 1080), size(1920, 1200, stretch = true))
    }

    @Test
    fun aTallPhoneGetsA169BufferToStretchHorizontally() {
        // 20:9 is wider than 16:9: fit the height, and the compositor stretches
        // the 1920 columns over the phone's 2400.
        assertArrayEquals(intArrayOf(1920, 1080), size(2400, 1080, stretch = true))
        // The scale is clamped at 1: the buffer never grows past the view's fit.
        assertArrayEquals(intArrayOf(1920, 1080), size(2400, 1080, 2f, true))
    }

    @Test
    fun a16By9ScreenIsUntouchedByStretch() {
        assertArrayEquals(intArrayOf(1920, 1080), size(1920, 1080, stretch = true))
        assertArrayEquals(intArrayOf(960, 540), size(1920, 1080, 0.5f, true))
    }

    @Test
    fun widescreenAndStretchAgreeOnAWidePhone() {
        // Widescreen already widens the cameras to the screen, so the picture
        // and the buffer are the screen's shape: filling it is not a stretch.
        val aspect = SurfaceSizing.contentAspect(widescreen = true, screenAspect = 2400f / 1080f)
        assertEquals(2400f / 1080f, aspect, 0.0001f)
        assertArrayEquals(intArrayOf(2400, 1080), size(2400, 1080, stretch = true, aspect = aspect))
    }

    @Test
    fun widescreenDoesNothingOnATabletSoStretchStillWorks() {
        // main.cpp only widens for an aspect above 16:9; a 4:3 tablet keeps the
        // console frame, so the content aspect is 16:9 whatever the switch says.
        val aspect = SurfaceSizing.contentAspect(widescreen = true, screenAspect = 4f / 3f)
        assertEquals(SurfaceSizing.CONTENT_ASPECT, aspect, 0.0001f)
        assertArrayEquals(intArrayOf(1600, 900), size(1600, 1200, stretch = true, aspect = aspect))
    }

    @Test
    fun theFrameAspectIsClampedToTheRuntimeRange() {
        assertEquals(SurfaceSizing.WIDESCREEN_MAX, SurfaceSizing.contentAspect(true, 4f), 0.0001f)
        assertEquals(SurfaceSizing.CONTENT_ASPECT, SurfaceSizing.contentAspect(false, 4f), 0.0001f)
        val size = size(3000, 1000, stretch = true, aspect = 4f)
        // 3:1 picture in a 3:1 view: exactly the view, no crop.
        assertArrayEquals(intArrayOf(3000, 1000), size)
    }

    @Test
    fun aBufferIsNeverZeroAndNeverLargerThanTheFit() {
        for (w in intArrayOf(320, 800, 1600, 2400, 3000)) {
            for (h in intArrayOf(240, 480, 900, 1080, 1600)) {
                val s = size(w, h, stretch = true)
                assertTrue("$w x $h gave $s", s[0] > 0 && s[1] > 0)
                assertTrue("$w x $h gave $s", s[0] <= maxOf(w, SurfaceSizing.MIN_WIDTH))
                assertTrue("$w x $h gave $s", s[1] <= maxOf(h, SurfaceSizing.MIN_HEIGHT))
            }
        }
    }
}

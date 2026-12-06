package com.pes2017.recomp

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The size the game's surface is told to be, in pixels.
 *
 * The SurfaceView fills the window, so whatever buffer size it is given is
 * stretched over the whole screen by the compositor. Two things decide that
 * size:
 *
 *  - [contentAspect]: the shape the finished frame is shown at. Widescreen
 *    widens the title's cameras to the phone's shape, so the frame is shown at
 *    that shape; otherwise the console's 16:9 is kept.
 *  - Stretch to Screen: on a phone that is not 16:9, giving the surface the
 *    content's shape and letting the compositor stretch it to the window fills
 *    the screen with no black bars. Off keeps a window-shaped surface, and the
 *    presenter letterboxes the 16:9 frame inside it.
 *
 * Free of Android types, so [SurfaceSizingTest] can walk it without a phone.
 */
object SurfaceSizing {

    /** The console's own frame shape, and the default when nothing widens it. */
    const val ASPECT_16_9 = 16f / 9f

    /** The widest shape the runtime's own camera widening accepts (PES17_ASPECT). */
    const val ASPECT_MAX = 3f

    /** The narrowest content shape accepted, so a broken reading cannot collapse it. */
    const val ASPECT_MIN = 0.5f

    /**
     * The frame's shape for a screen of [screenAspect]: the screen's own when
     * widescreen widened the cameras, otherwise 16:9. A screen narrower than
     * 16:9 keeps 16:9 -- widescreen fills the sides, not the top.
     */
    fun contentAspect(widescreen: Boolean, screenAspect: Float): Float =
        if (widescreen && screenAspect > ASPECT_16_9) min(screenAspect, ASPECT_MAX) else ASPECT_16_9

    /**
     * The surface's pixel size.
     *
     * [stretch] gives it the content's shape (as large as fits in the window),
     * which the compositor stretches to the window: the whole screen, with the
     * picture's proportions traded for it. Off gives it the window's own size,
     * so the presenter can letterbox the frame and keep its shape. Both are
     * then scaled by [resolutionScale] (the display-resolution setting), with
     * the same floors the surface has always had.
     */
    fun presentationSize(
        width: Int,
        height: Int,
        resolutionScale: Float,
        stretch: Boolean,
        contentAspect: Float = ASPECT_16_9,
    ): IntArray {
        val w = max(width, 1)
        val h = max(height, 1)
        val scale = resolutionScale.coerceIn(0.1f, 1f)
        var outW = w
        var outH = h
        if (stretch) {
            val aspect = contentAspect.coerceIn(ASPECT_MIN, ASPECT_MAX)
            val fitWidth = w / aspect
            if (fitWidth > h) outW = (h * aspect).roundToInt() else outH = fitWidth.roundToInt()
        }
        return intArrayOf(
            max(320, (outW * scale).roundToInt()),
            max(240, (outH * scale).roundToInt()),
        )
    }
}

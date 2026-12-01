package com.pes2017.recomp

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The size the SurfaceView's buffer is given, in pixels.
 *
 * The game itself always draws the console's 1280x720 frame (times PES17_SCALE).
 * The presenter fits that frame into the window at its own proportions and
 * fills the rest with black, so a window that is not 16:9 shows bars. The
 * SurfaceView is a compositor layer: [android.view.SurfaceHolder.setFixedSize]
 * chooses the buffer it draws into, and the compositor scales that buffer to
 * the view's bounds. Giving it a 16:9 buffer is therefore enough to stretch the
 * finished picture to the whole screen, with no extra render pass, no change to
 * PES17_SCALE and no change to the title's cameras or gameplay.
 *
 * Kept free of Android types so [SurfaceSizingTest] covers every screen shape.
 */
object SurfaceSizing {

    /** The console's frame: the picture the presenter letterboxes by default. */
    const val CONTENT_ASPECT = 16f / 9f

    /** The widest aspect the runtime's PES17_ASPECT accepts (main.cpp's Widen). */
    const val WIDESCREEN_MAX = 3f

    /** The floor the existing resolution setting has always used for a buffer. */
    const val MIN_WIDTH = 320
    const val MIN_HEIGHT = 240

    /**
     * The aspect of the picture the presenter will produce.
     *
     * Widescreen widens the cameras only on a screen wider than 16:9. On a
     * tablet (4:3, 16:10) the runtime ignores PES17_ASPECT, so the picture is
     * still the console's 16:9 frame and that is what has to be stretched.
     */
    fun contentAspect(widescreen: Boolean, screenAspect: Float): Float =
        if (widescreen && screenAspect > CONTENT_ASPECT) {
            screenAspect.coerceAtMost(WIDESCREEN_MAX)
        } else {
            CONTENT_ASPECT
        }

    /**
     * The buffer size for [viewWidth] x [viewHeight].
     *
     * Off: the view's own size times the resolution scale, exactly what the
     * app has always sent. On: the largest [frameAspect] rectangle that fits
     * the view, times the scale. The two differ whenever the view is not that
     * shape, and the compositor stretches the buffer to fill the view -- which
     * is the whole feature.
     */
    fun presentationSize(
        viewWidth: Int,
        viewHeight: Int,
        scale: Float,
        stretch: Boolean,
        frameAspect: Float = CONTENT_ASPECT,
    ): IntArray {
        val width = max(viewWidth, 1)
        val height = max(viewHeight, 1)
        val amount = scale.coerceIn(0.1f, 1f)
        var wantedWidth = width
        var wantedHeight = height
        if (stretch) {
            val aspect = frameAspect.coerceIn(0.5f, WIDESCREEN_MAX)
            val byWidth = width / aspect
            if (byWidth <= height) {
                wantedHeight = byWidth.roundToInt()
            } else {
                wantedWidth = (height * aspect).roundToInt()
            }
        }
        wantedWidth = max(MIN_WIDTH, (wantedWidth * amount).roundToInt())
        wantedHeight = max(MIN_HEIGHT, (wantedHeight * amount).roundToInt())
        return intArrayOf(wantedWidth, wantedHeight)
    }
}

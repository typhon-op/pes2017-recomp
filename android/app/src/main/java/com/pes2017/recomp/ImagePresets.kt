package com.pes2017.recomp

/**
 * The named resolutions the Imagem screen offers (P2-T01).
 *
 * They are names for numbers the app already had: the internal render scale
 * (`PES17_SCALE`, [Prefs.renderScale]) and the surface-buffer scale plus the
 * stretch-to-screen switch ([SurfaceSizing]). Naming them is the whole feature;
 * nothing new is sent to the engine, so a preset writes the same preferences the
 * existing settings screen writes.
 *
 * Kept free of Android types so [ImagePresetsTest] covers the arithmetic.
 */
object ImagePresets {

    const val P360 = 0
    const val P540 = 1
    const val P720 = 2
    const val NATIVE = 3
    const val SCREEN = 4

    const val COUNT = 5

    /** The console's frame height, which the percentage is relative to. */
    const val CONSOLE_HEIGHT = 720

    /** The runtime's own floor and ceiling for PES17_SCALE (50% .. 300%). */
    const val MIN_PERCENT = 50
    const val MAX_PERCENT = 300

    /** What one preset sets. */
    data class Setting(
        /** PES17_SCALE, in per cent. */
        val renderPercent: Int,
        /** The SurfaceView buffer scale (`Prefs.resolutionScale`). */
        val bufferScale: Float,
        /** Whether that buffer is stretched to fill the screen. */
        val stretch: Boolean,
    )

    /**
     * [screenHeightPx] is the display's real height; NATIVE and SCREEN are
     * relative to it, the fixed presets to the console's 720.
     */
    fun setting(preset: Int, screenHeightPx: Int): Setting {
        val percent = when (preset) {
            P360 -> percentForHeight(360)
            P540 -> percentForHeight(540)
            P720 -> 100
            else -> nativePercent(screenHeightPx)
        }
        return Setting(
            renderPercent = percent,
            bufferScale = 1f,
            // SCREEN is the one preset that also asks the compositor to fill the
            // display; the rest leave that choice where the player had it.
            stretch = preset == SCREEN,
        )
    }

    /** 360 -> 50, 540 -> 75, 720 -> 100, rounded to whole per cent. */
    fun percentForHeight(height: Int): Int {
        val safe = height.coerceAtLeast(1)
        return ((safe * 100f) / CONSOLE_HEIGHT).toInt().coerceIn(MIN_PERCENT, MAX_PERCENT)
    }

    /** The device's own height as a percentage of the console frame. */
    fun nativePercent(screenHeightPx: Int): Int =
        percentForHeight(screenHeightPx).coerceIn(MIN_PERCENT, MAX_PERCENT)

    /**
     * Which preset a stored percentage corresponds to, or -1 when it is one of
     * the quarter steps the advanced slider can also produce.
     */
    fun nearest(renderPercent: Int): Int = when (renderPercent) {
        50 -> P360
        75 -> P540
        100 -> P720
        else -> -1
    }
}

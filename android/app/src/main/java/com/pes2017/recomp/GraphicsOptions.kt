package com.pes2017.recomp

import java.util.Locale

/**
 * The options the Graphics & performance page offers, and the arithmetic that
 * walks them. Build 24 had these three lists; the page's controls step through
 * them one option a press and wrap from the last back to the first, so 1.5x
 * reads 0.5x next, 100% reads 50% next and 60 FPS reads 30 FPS next.
 *
 * Kept apart from the screens so the same lists and the same wraparound are used
 * by the in-match page (QuickGraphics), the launcher's Settings tab
 * (SettingsActivity) and the saved values (Prefs) -- there is only one answer to
 * "what comes after 60 FPS".
 */
object GraphicsOptions {

    /**
     * Internal render multiplier, as a percentage of the console's 1280x720
     * frame: 0.5x, 0.75x, 1x, 1.25x and 1.5x.
     *
     * Below native the runtime draws the scene that much smaller
     * (PES17_SCENE_SCALE, 0.5 to 1); at native the scene's own size (the
     * "Scene resolution" row) is used. Above native the runtime draws every
     * surface wider and taller (PES17_SCALE), which the engine only does in
     * whole steps: 1.25x and 1.5x both ask for the 2x frame, the smallest step
     * above native it has.
     */
    val INTERNAL_PERCENT = intArrayOf(50, 75, 100, 125, 150)

    /** Scene resolution, PES17_SCENE_SCALE: the four sizes Build 24 offered. */
    val SCENE_PERCENT = intArrayOf(50, 60, 75, 100)

    /**
     * Frame rate limit, PES17_FPS_LIMIT: 30 to 60 in Build 24's own steps of 5.
     * Every intermediate value stays: 30, 35, 40, 45, 50, 55, 60.
     */
    val FPS_LIMIT = intArrayOf(30, 35, 40, 45, 50, 55, 60)

    /**
     * Anisotropic filtering cap, PES17_MAX_ANISO: how many texture samples the
     * title's own request may become. Android already caps it at 4x, so the steps
     * above 4 only undo that on a phone with room to spare; 2 and 1 are for a GPU
     * that is filling the frame with the pitch, where the far end is what is being
     * drawn (docs/performance.md).
     */
    val MAX_ANISO = intArrayOf(1, 2, 4, 8, 16)

    /**
     * "0.5x", "0.75x", "1x", "1.25x", "1.5x": the multiplier as the pages print
     * it. Whole multipliers lose their decimals (100 reads "1x", not "1.00x").
     */
    fun multiplierLabel(percent: Int): String {
        val text = String.format(Locale.US, "%.2f", percent / 100.0)
            .trimEnd('0')
            .trimEnd('.')
        return "${text}x"
    }

    /**
     * PES17_SCALE, the frame's whole-number multiplier: 1 up to native, 2 above
     * it. The engine draws at whole multiples only, so 1.25x and 1.5x land on
     * the 2x frame -- the smallest step above native it offers.
     */
    fun frameScale(percent: Int): Int = if (percent > 100) 2 else 1

    /**
     * The scene size (PES17_SCENE_SCALE, a percentage of 1280x720) the match is
     * drawn at: the multiplier itself below native, the player's own scene
     * setting at native, and the scene setting again above it (the frame
     * multiplier sets the size there, so the value is inert).
     */
    fun scenePercent(percent: Int, scenePercent: Int): Int =
        if (percent < 100) percent else scenePercent

    /**
     * [value] as one of [options]. A saved value that is not on the list (an older
     * build's 55% scene, or a hand-written number) becomes the next option up, so
     * what the page shows is one of the four or seven choices and is exactly what
     * is handed to the renderer.
     */
    fun normalize(options: IntArray, value: Int): Int =
        options.firstOrNull { it >= value } ?: options.last()

    /**
     * Whether the scene's drawn size can be chosen at all: the runtime reads PES17_SCENE_SCALE
     * and PES17_HEAT_SCALE only at the native internal multiplier. Below native the multiplier
     * sets the scene's size itself, and above it the frame multiplier does
     * (runtime/gpu/vulkan/renderer.cpp), so the quality slider and the heat rule are inert there
     * and both pages disable them rather than let them look live.
     */
    fun sceneScaleApplies(renderPercent: Int): Boolean = renderPercent == 100

    /**
     * One press further along [options], wrapping at both ends: a step of 1 from
     * the last option is the first, and a step of -1 from the first is the last.
     * The index of the current value is found through [normalize], so a stored
     * value that is not on the list still moves by exactly one option.
     */
    fun step(options: IntArray, value: Int, delta: Int = 1): Int {
        val current = options.indexOf(normalize(options, value))
        val size = options.size
        return options[((current + delta) % size + size) % size]
    }
}

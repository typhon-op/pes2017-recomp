package com.pes2017.recomp

/**
 * The options the Graphics & performance page offers, and the arithmetic that
 * walks them. Build 24 had these three lists; the page's controls step through
 * them one option a press and wrap from the last back to the first, so 3x reads
 * 1x next, 100% reads 50% next and 60 FPS reads 30 FPS next.
 *
 * Kept apart from the screens so the same lists and the same wraparound are used
 * by the in-match page (QuickGraphics), the launcher's Settings tab
 * (SettingsActivity) and the saved values (Prefs) -- there is only one answer to
 * "what comes after 60 FPS".
 */
object GraphicsOptions {

    /**
     * Internal resolution, PES17_SCALE, in percent: half the console's frame up
     * to three times it, in quarter steps. The runtime reads the value as the
     * multiplier (50 is 0.5x), so a hundredth keeps every step exact and lets
     * the labels be made from the same number the renderer is handed.
     *
     * 0.5x and 1.5x are the two scales whose match view comes out black (the
     * runtime snaps them to the next quarter step and reports what it applied),
     * and the page says so beside the value.
     */
    val INTERNAL_SCALE = intArrayOf(50, 75, 100, 125, 150, 175, 200, 300)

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
     * [value] as one of [options]. A saved value that is not on the list (an older
     * build's 55% scene, or a hand-written number) becomes the next option up, so
     * what the page shows is one of the four or seven choices and is exactly what
     * is handed to the renderer.
     */
    fun normalize(options: IntArray, value: Int): Int =
        options.firstOrNull { it >= value } ?: options.last()

    /**
     * How an internal-resolution option reads: "0.5x", "0.75x", "1x", "1.25x",
     * "1.5x", "1.75x", "2x", "3x". The scale is stored in percent, so the
     * fraction is the number itself, never a rounded float.
     */
    fun scaleLabel(percent: Int): String {
        if (percent % 100 == 0) return "${percent / 100}x"
        val whole = percent / 100
        val fraction = percent % 100
        val digits = if (fraction % 10 == 0) "${fraction / 10}" else String.format("%02d", fraction)
        return "$whole.$digits" + "x"
    }

    /**
     * Whether the scene's drawn size and the heat rule can be chosen at all.
     *
     * They apply at every internal scale: the multiplier and the scene share
     * multiply (a 0.75x scene at 1.5x draws at 1.125x the title's frame), so
     * "lower the picture" works the same below, at and above native resolution.
     * The runtime combines the two factors (runtime/gpu/vulkan/renderer_state.h).
     */
    fun sceneScaleApplies(renderScale: Int): Boolean = renderScale > 0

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

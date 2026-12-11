package com.pes2017.recomp

/**
 * What the IMAGE page's second half can honestly offer (P2-T02).
 *
 * The vocabulary here is the competitor's — dynamic resolution, a frame-rate
 * choice, sharpening modes, shadows, crowd levels — but every one of them has to
 * land on a switch the runtime already reads. This object is where that
 * translation lives, so the screen states what it does and a test can pin it:
 *
 *   dynamic resolution -> Prefs.heatScale / Prefs.loadScale (PES17_HEAT_SCALE,
 *                         PES17_LOAD_SCALE), plus Prefs.coolerBias for the
 *                         earlier-acting heat rule (PES17_COOLER_BIAS)
 *   frame rate         -> Prefs.fpsLimit                   (PES17_FPS_LIMIT)
 *   sharpening         -> Prefs.fsr + Prefs.fsrSharpness   (PES17_UPSCALER=fsr,
 *                         PES17_FSR_SHARPNESS)
 *   shadows            -> Prefs.shadows                    (PES17_NO_SHADOW)
 *   crowd              -> Prefs.crowd                      (PES17_NO_CROWD)
 *
 * Three of the competitor's choices have no switch behind them, and are not
 * offered rather than offered and ignored:
 *
 *   * 120 FPS was one of them until A11, because `PES17_FPS_LIMIT` could only cap
 *     below the title's own 60. It can now go above it: above 60 the run leaves
 *     the display's blank and the title's own limiter paces it (whole
 *     milliseconds, so 120 keeps 125 -- runtime/frame_rate.h). The option is
 *     offered for what it does, and the hint says what it costs.
 *   * a standalone CAS pass -- the only sharpening in the runtime is FSR 1's
 *     RCAS pass, and it samples EASU's output, so it cannot be run alone
 *     (runtime/gpu/vulkan/upscaler.cpp). The page names it "FSR 1 (RCAS)".
 *   * a crowd level between full and none -- `PES17_CROWD_LEVEL` is that level
 *     now (P3-T04), so full, half and none are all offered.
 *
 * Free of Android types so [ImageOptionsTest] covers it on the host.
 */
object ImageOptions {

    /**
     * The frame rates the page offers: half the console's pacing, the console's
     * own, and the doubled-rate path above it (A11).
     */
    val FRAME_RATES = intArrayOf(30, 60, 120)

    /** The rate the title itself draws at: the top of its own limiter, and 60 is the console's pacing. */
    const val TITLE_RATE = 60

    /**
     * Whether [fps] takes the run above the console's pacing rather than capping
     * it below. Above [TITLE_RATE] the run is paced by the title's limiter off the
     * display's blank instead of by the display itself.
     */
    fun aboveConsoleRate(fps: Int): Boolean = fps > TITLE_RATE

    /**
     * Whether the title's vertex shadow buffer is off (PES17_NO_SHADOW=1).
     * Low-memory mode asks for it and so does the switch; either is enough.
     */
    fun shadowsOff(lowMemory: Boolean, shadows: Boolean): Boolean = lowMemory || !shadows

    /**
     * The value `PES17_SUN_SHADOW_OFF` is sent: "1" skips the sun shadow pass and
     * clears its map to far depth; "" leaves the engine's default. This is not
     * [shadowsOff]: that one is the guest vertex shadow buffer.
     */
    fun sunShadowSwitch(off: Boolean): String = if (off) "1" else ""

    /**
     * Whether cooler mode is doing anything: it biases the heat rule, so it reads
     * as inert until that rule is on.
     */
    fun coolerActive(heatScale: Boolean, coolerBias: Boolean): Boolean = heatScale && coolerBias

    /** Whether [fps] is one of [FRAME_RATES]; a stored value outside them is not. */
    fun offersFrameRate(fps: Int): Boolean = FRAME_RATES.contains(fps)
}

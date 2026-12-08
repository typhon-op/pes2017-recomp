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
 *   * 120 FPS — the guest draws at 60 ([TITLE_RATE]); `PES17_FPS_LIMIT` can cap
 *     lower, never higher, so a 120 would be a number with nothing to do. The
 *     doubled-rate path that does exist is frame generation, which is its own
 *     switch with its own conditions (runtime/gpu/vulkan/framegen.h).
 *   * a standalone CAS pass — the only sharpening in the runtime is FSR 1's
 *     RCAS pass, and it samples EASU's output, so it cannot be run alone
 *     (runtime/gpu/vulkan/upscaler.cpp). The page names it "FSR 1 (RCAS)".
 *   * a crowd level between full and none — the runtime has one crowd switch.
 *     An intermediate level is `PES17_CROWD_LEVEL`, which is P3-T04's to add.
 *
 * Free of Android types so [ImageOptionsTest] covers it on the host.
 */
object ImageOptions {

    /** The frame rates the page offers: the console's own and half of it. */
    val FRAME_RATES = intArrayOf(30, 60)

    /** The rate the title itself draws at, which no option can raise. */
    const val TITLE_RATE = 60

    /**
     * Whether the title's vertex shadow buffer is off (PES17_NO_SHADOW=1).
     * Low-memory mode asks for it and so does the switch; either is enough.
     */
    fun shadowsOff(lowMemory: Boolean, shadows: Boolean): Boolean = lowMemory || !shadows

    /**
     * Whether cooler mode is doing anything: it biases the heat rule, so it reads
     * as inert until that rule is on.
     */
    fun coolerActive(heatScale: Boolean, coolerBias: Boolean): Boolean = heatScale && coolerBias

    /** Whether [fps] is one of [FRAME_RATES]; a stored value outside them is not. */
    fun offersFrameRate(fps: Int): Boolean = FRAME_RATES.contains(fps)
}

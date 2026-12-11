package com.pes2017.recomp

import java.util.Locale

/**
 * The capability router (P3-T03): what a matched GPU profile changes about a run.
 *
 * A profile states only the options it overrides, and every one of them is an
 * option the run would otherwise take from the player's preferences. So the
 * router is a pure function from (profile, preferences) to the values handed to
 * the engine:
 *
 *   * a profile field that is stated replaces the stored value **for this run
 *     only** — nothing is written back, so "reset to automatic" is the absence of
 *     an override rather than an undo, and a player who changes a control is not
 *     fighting a value the router quietly stored;
 *   * a profile with nothing stated, no matched profile, or no database at all
 *     returns the stored values unchanged, which is what makes an absent or
 *     broken `gpu_profiles.json` behaviourally identical to the build before the
 *     router existed;
 *   * [log] writes the one line a run is attributed to, naming the profile and
 *     the values that were actually sent (P3-T01 logs the capabilities beside it).
 *
 * Free of Android types so [GpuRouterTest] covers the rules on the host.
 */
object GpuRouter {

    /**
     * Every option a profile may override, in the form the engine is sent.
     * `sceneScalePercent` is `PES17_SCENE_SCALE` in per cent, `shadows` and
     * `lowMemory` both feed `PES17_NO_SHADOW` (see [ImageOptions.shadowsOff]).
     */
    data class Values(
        val sceneScalePercent: Int,
        val multisampling: Boolean,
        val fsr: Boolean,
        val fpsLimit: Int,
        val lowMemory: Boolean,
        val heatScale: Boolean,
        val loadScale: Boolean,
        val maxAniso: Int,
        /** `PES17_CROWD_LEVEL`: 0 none, 1 half, 2 all (see `Prefs.crowdLevel`). */
        val crowdLevel: Int,
        val shadows: Boolean,
        /**
         * Whether the sun shadow pass is off. Not [shadows] (the vertex shadow
         * buffer); absent in a profile means false here, which leaves the
         * engine's default of drawing shadows unchanged.
         */
        val sunShadow: Boolean = false,
    )

    /** Economy mode's ceiling: 4 GB of RAM, the phones it exists for (P3-T05). */
    const val ECONOMY_MEMORY_MB = 4096L

    /** The smallest scene and frame rate the pages offer, which economy mode picks. */
    const val ECONOMY_SCENE_PERCENT = 50
    const val ECONOMY_FPS_LIMIT = 30

    /** Whether a device with this much RAM runs economy mode. An unknown (0) does not. */
    fun economy(totalMemoryMB: Long): Boolean = totalMemoryMB in 1..ECONOMY_MEMORY_MB

    /**
     * The values a run starts with, layered from the least to the most specific:
     *
     *   1. what the player has stored — today's behaviour, and all there is on a
     *      device with no database;
     *   2. economy mode, on a phone with 4 GB or less: it only ever lowers (a scene
     *      above 50%, a limit above 30, FSR and multisampling), and never raises a
     *      cheaper choice the player already made. It does **not** touch the crowd:
     *      emptying the stands is the Lowest preset's decision (A6), and a phone
     *      that only needed a cheaper frame does not also lose its atmosphere;
     *   3. the matched profile's stated fields — a profile is about this GPU, so it
     *      outranks the RAM rule;
     *   4. the player's own overrides — the most specific thing there is.
     *
     * A layer that states nothing leaves the one below it alone, which is why an
     * empty override list and "reset to automatic" are the same run.
     */
    fun resolve(
        profile: GpuProfiles.Profile?,
        stored: Values,
        overrides: GpuProfiles.Overrides = GpuProfiles.Overrides(),
        economy: Boolean = false,
    ): Values {
        var values = if (economy) cheaper(stored) else stored
        profile?.settings?.let { values = values.with(it) }
        return values.with(overrides)
    }

    /**
     * Economy mode: the cheaper of each choice, never the dearer. The crowd level
     * is left as the player stored it -- an economy phone plays the same match
     * with the same stands, at 50% scene and 30 FPS.
     */
    private fun cheaper(values: Values): Values = values.copy(
        sceneScalePercent = minOf(values.sceneScalePercent, ECONOMY_SCENE_PERCENT),
        fpsLimit = minOf(values.fpsLimit, ECONOMY_FPS_LIMIT),
        multisampling = false,
        fsr = false,
    )

    private fun Values.with(settings: GpuProfiles.Settings): Values = copy(
        sceneScalePercent = settings.sceneScalePercent ?: sceneScalePercent,
        multisampling = settings.multisampling ?: multisampling,
        fsr = settings.fsr ?: fsr,
        fpsLimit = settings.fpsLimit ?: fpsLimit,
        lowMemory = settings.lowMemory ?: lowMemory,
        heatScale = settings.heatScale ?: heatScale,
        loadScale = settings.loadScale ?: loadScale,
        maxAniso = settings.maxAniso ?: maxAniso,
        crowdLevel = settings.crowdLevel ?: crowdLevel,
        shadows = settings.shadows ?: shadows,
        sunShadow = settings.sunShadow ?: sunShadow,
    )

    private fun Values.with(overrides: GpuProfiles.Overrides): Values = copy(
        sceneScalePercent = overrides.sceneScalePercent ?: sceneScalePercent,
        multisampling = overrides.multisampling ?: multisampling,
        fsr = overrides.fsr ?: fsr,
        fpsLimit = overrides.fpsLimit ?: fpsLimit,
        lowMemory = overrides.lowMemory ?: lowMemory,
        heatScale = overrides.heatScale ?: heatScale,
        loadScale = overrides.loadScale ?: loadScale,
        maxAniso = overrides.maxAniso ?: maxAniso,
        crowdLevel = overrides.crowdLevel ?: crowdLevel,
        shadows = overrides.shadows ?: shadows,
    )

    /**
     * The router's line for `game.log`: which profile, whether it was measured, and
     * the values the run actually got. `profile=none` is a complete answer — no
     * database, no match, or a probe that never ran — and means the stored values
     * were used as they are.
     */
    fun log(profile: GpuProfiles.Profile?, values: Values, economy: Boolean = false): String {
        val id = profile?.id ?: "none"
        val unverified = if (profile == null || profile.unverified) 1 else 0
        return String.format(
            Locale.US,
            "gpu: profile=%s unverified=%d economy=%d scene=%d msaa=%d fsr=%d fps=%d lowMemory=%d heat=%d load=%d aniso=%d crowd=%d shadows=%d sunShadow=%d",
            id, unverified, bit(economy), values.sceneScalePercent, bit(values.multisampling),
            bit(values.fsr), values.fpsLimit, bit(values.lowMemory), bit(values.heatScale),
            bit(values.loadScale), values.maxAniso, values.crowdLevel, bit(values.shadows),
            bit(values.sunShadow),
        )
    }

    private fun bit(value: Boolean): Int = if (value) 1 else 0
}

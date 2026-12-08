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
    )

    /** [profile]'s stated fields over [stored]; everything else is the player's. */
    fun resolve(profile: GpuProfiles.Profile?, stored: Values): Values {
        val settings = profile?.settings ?: return stored
        return Values(
            sceneScalePercent = settings.sceneScalePercent ?: stored.sceneScalePercent,
            multisampling = settings.multisampling ?: stored.multisampling,
            fsr = settings.fsr ?: stored.fsr,
            fpsLimit = settings.fpsLimit ?: stored.fpsLimit,
            lowMemory = settings.lowMemory ?: stored.lowMemory,
            heatScale = settings.heatScale ?: stored.heatScale,
            loadScale = settings.loadScale ?: stored.loadScale,
            maxAniso = settings.maxAniso ?: stored.maxAniso,
            crowdLevel = settings.crowdLevel ?: stored.crowdLevel,
            shadows = settings.shadows ?: stored.shadows,
        )
    }

    /**
     * The router's line for `game.log`: which profile, whether it was measured, and
     * the values the run actually got. `profile=none` is a complete answer — no
     * database, no match, or a probe that never ran — and means the stored values
     * were used as they are.
     */
    fun log(profile: GpuProfiles.Profile?, values: Values): String {
        val id = profile?.id ?: "none"
        val unverified = if (profile == null || profile.unverified) 1 else 0
        return String.format(
            Locale.US,
            "gpu: profile=%s unverified=%d scene=%d msaa=%d fsr=%d fps=%d lowMemory=%d heat=%d load=%d aniso=%d crowd=%d shadows=%d",
            id, unverified, values.sceneScalePercent, bit(values.multisampling), bit(values.fsr),
            values.fpsLimit, bit(values.lowMemory), bit(values.heatScale), bit(values.loadScale),
            values.maxAniso, values.crowdLevel, bit(values.shadows),
        )
    }

    private fun bit(value: Boolean): Int = if (value) 1 else 0
}

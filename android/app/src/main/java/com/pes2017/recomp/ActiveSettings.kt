package com.pes2017.recomp

/**
 * What a run will actually use, for the second panel on the IMAGE page (A15).
 *
 * The page already has a panel that explains the option the player has selected
 * (`image_current`). This is the other question: not "what did I pick" but "what
 * will the engine be given". The two disagree whenever something between the
 * stored value and the run changes it -- a matched GPU profile, economy mode on
 * a 4 GB phone, or a per-field override -- and a page that only showed the
 * stored value would be describing a run that will not happen.
 *
 * The values come from [GpuRouter.resolve], the same function
 * `GameActivity.applyOptions()` calls, with the same four layers in the same
 * order, plus the two rules that sit between the router and the switches: the
 * scene size is held at 100% above 1x unless the player moved it, and frame
 * generation forces 30. Both rules live here and `GameActivity` calls them, so
 * the panel cannot drift from the `gpu: profile=…` line in `game.log`.
 *
 * The internal resolution and Stretch to Screen are not routed values: the
 * router carries `PES17_SCENE_SCALE` and the rest of the engine's switches, and
 * `PES17_SCALE` and the SurfaceView's fit are read straight from the stored
 * preference. So they are passed in as they are stored.
 *
 * Free of Android types so [ActiveSettingsTest] covers it on the host.
 */
object ActiveSettings {

    /**
     * The numbers the panel reports, in the order it shows them.
     *
     * @param frameLimit `PES17_FPS_LIMIT` in force: the cap the run keeps.
     * @param internalScalePercent `PES17_SCALE`: the multiplier's percentage.
     * @param crowdLevel `PES17_CROWD_LEVEL`: 0 none, 1 half, 2 all.
     * @param scenePercent `PES17_SCENE_SCALE`: how large the 3D scene is drawn.
     * @param stretchToScreen whether the finished picture fills the screen.
     */
    data class Active(
        val frameLimit: Int,
        val internalScalePercent: Int,
        val crowdLevel: Int,
        val scenePercent: Int,
        val stretchToScreen: Boolean,
    )

    /**
     * The values a run gets, with [profile], [overrides] and [economy] applied
     * exactly as the run applies them.
     *
     * @param sceneScaleExplicit whether the player moved the scene size; above
     *   1x it is held at 100% until they have, because a preset's percentage is
     *   calibrated at 1x and the default 2x must render what it always did.
     * @param frameGeneration whether frame generation is on, which sets 30.
     */
    fun active(
        profile: GpuProfiles.Profile?,
        stored: GpuRouter.Values,
        internalScalePercent: Int,
        stretchToScreen: Boolean,
        sceneScaleExplicit: Boolean,
        frameGeneration: Boolean,
        overrides: GpuProfiles.Overrides = GpuProfiles.Overrides(),
        economy: Boolean = false,
    ): Active {
        val routed = GpuRouter.resolve(profile, stored, overrides, economy)
        val internal = GraphicsOptions.normalize(
            GraphicsOptions.INTERNAL_SCALE, internalScalePercent,
        )
        return Active(
            frameLimit = fpsInForce(frameGeneration, routed.fpsLimit),
            internalScalePercent = internal,
            crowdLevel = routed.crowdLevel,
            scenePercent = scenePercent(routed.sceneScalePercent, internal, sceneScaleExplicit),
            stretchToScreen = stretchToScreen,
        )
    }

    /** The scene percentage the run is given (`PES17_SCENE_SCALE`), at or below 100. */
    fun scenePercent(routedPercent: Int, internalScalePercent: Int, sceneScaleExplicit: Boolean): Int =
        if (internalScalePercent > 100 && !sceneScaleExplicit) 100 else routedPercent

    /**
     * The `PES17_FPS_LIMIT` value the run is given. `""` is the console's own
     * pacing and is what a 60 asks for: the switch can cap below it and nothing
     * asks it to go above it (runtime/frame_rate.h).
     *
     * Frame generation is the one other writer: it draws 30 and fills the blanks,
     * so it pins the limit at 30 whatever is stored.
     */
    fun fpsSwitch(frameGeneration: Boolean, fpsLimit: Int): String = when {
        frameGeneration -> "30"
        fpsLimit == ImageOptions.TITLE_RATE -> ""
        else -> fpsLimit.toString()
    }

    /** The limit in force: 30 under frame generation, else the stored one. */
    fun fpsInForce(frameGeneration: Boolean, fpsLimit: Int): Int =
        if (frameGeneration) 30 else fpsLimit

    /**
     * The temperature target's label: the four targets [Prefs.TEMPERATURE_LIMITS]
     * offers, and Off for anything else, which is what 0 means.
     */
    fun temperatureLabel(limit: Int): Int = when (limit) {
        42 -> R.string.image_temp_42
        40 -> R.string.image_temp_40
        38 -> R.string.image_temp_38
        else -> R.string.image_temp_off
    }

    /** The crowd level's own name, which is the string resource it is labelled with. */
    fun crowdLabel(level: Int): Int = when (level) {
        Prefs.NO_CROWD -> R.string.image_crowd_none
        Prefs.HALF_CROWD -> R.string.image_crowd_half
        else -> R.string.image_crowd_full
    }
}

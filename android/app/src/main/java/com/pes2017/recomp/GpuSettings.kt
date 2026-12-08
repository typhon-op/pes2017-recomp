package com.pes2017.recomp

/**
 * What the GPU page (P4-T02) shows and what its per-field controls write.
 *
 * The page is a view over state that already exists: the probe's [GpuInfo], the
 * profile database ([GpuProfiles]), the run's stored values and the player's
 * overrides (`Prefs.shellProfileOverrides`). Nothing here stores anything, and
 * the effective values it reports are computed by [GpuRouter.resolve] — the same
 * function the run uses — so the page cannot disagree with the `gpu: profile=…`
 * line in `game.log`.
 *
 * A field's control is a cycle: AUTO (no override, the profile decides) → each
 * value the app offers → AUTO again. The cycle starts from the value in force,
 * so the first tap is the next one the player can actually see change rather
 * than a jump back to the top of the list.
 *
 * Free of Android types so [GpuSettingsTest] covers the cycling on the host.
 */
object GpuSettings {

    /**
     * One overridable field: the key [GpuProfiles.Overrides] encodes it under and
     * the values the page offers, cheapest last for the flags so a tap is always
     * "the next value" and never a surprise.
     */
    enum class Field(val key: String, val values: List<Int>) {
        SCENE("scene", GraphicsOptions.INTERNAL_SCALE.toList()),
        FPS("fps", ImageOptions.FRAME_RATES.toList()),
        ANISO("aniso", GraphicsOptions.MAX_ANISO.toList()),
        /** `PES17_CROWD_LEVEL`: full, half, none. */
        CROWD("crowd", listOf(2, 1, 0)),
        MSAA("msaa", listOf(1, 0)),
        FSR("fsr", listOf(1, 0)),
        LOW_MEMORY("lowMemory", listOf(1, 0)),
        HEAT("heat", listOf(1, 0)),
        LOAD("load", listOf(1, 0)),
        SHADOWS("shadows", listOf(1, 0)),
        ;

        /** Whether this field is shown on/off rather than as a number. */
        val flag: Boolean get() = values == listOf(1, 0)
    }

    /** The player's override for [field], or `null` when the profile decides. */
    fun override(overrides: GpuProfiles.Overrides, field: Field): Int? = when (field) {
        Field.SCENE -> overrides.sceneScalePercent
        Field.FPS -> overrides.fpsLimit
        Field.ANISO -> overrides.maxAniso
        Field.CROWD -> overrides.crowdLevel
        Field.MSAA -> overrides.multisampling?.let(::bit)
        Field.FSR -> overrides.fsr?.let(::bit)
        Field.LOW_MEMORY -> overrides.lowMemory?.let(::bit)
        Field.HEAT -> overrides.heatScale?.let(::bit)
        Field.LOAD -> overrides.loadScale?.let(::bit)
        Field.SHADOWS -> overrides.shadows?.let(::bit)
    }

    /** [overrides] with [field] set to [value], or cleared when [value] is null. */
    fun with(overrides: GpuProfiles.Overrides, field: Field, value: Int?): GpuProfiles.Overrides =
        when (field) {
            Field.SCENE -> overrides.copy(sceneScalePercent = value)
            Field.FPS -> overrides.copy(fpsLimit = value)
            Field.ANISO -> overrides.copy(maxAniso = value)
            Field.CROWD -> overrides.copy(crowdLevel = value)
            Field.MSAA -> overrides.copy(multisampling = value?.let(::flag))
            Field.FSR -> overrides.copy(fsr = value?.let(::flag))
            Field.LOW_MEMORY -> overrides.copy(lowMemory = value?.let(::flag))
            Field.HEAT -> overrides.copy(heatScale = value?.let(::flag))
            Field.LOAD -> overrides.copy(loadScale = value?.let(::flag))
            Field.SHADOWS -> overrides.copy(shadows = value?.let(::flag))
        }

    /**
     * The value a tap on [field] writes: the next one after [effective] (the value
     * actually in force, override or profile or stored), or `null` — AUTO — after
     * the last. A value the app does not offer starts the cycle at the first.
     */
    fun next(field: Field, effective: Int): Int? {
        val at = field.values.indexOf(effective)
        val next = if (at < 0) 0 else at + 1
        return if (next >= field.values.size) null else field.values[next]
    }

    /** The value [field] resolves to in [values] (already routed by [GpuRouter]). */
    fun value(values: GpuRouter.Values, field: Field): Int = when (field) {
        Field.SCENE -> values.sceneScalePercent
        Field.FPS -> values.fpsLimit
        Field.ANISO -> values.maxAniso
        Field.CROWD -> values.crowdLevel
        Field.MSAA -> bit(values.multisampling)
        Field.FSR -> bit(values.fsr)
        Field.LOW_MEMORY -> bit(values.lowMemory)
        Field.HEAT -> bit(values.heatScale)
        Field.LOAD -> bit(values.loadScale)
        Field.SHADOWS -> bit(values.shadows)
    }

    private fun bit(value: Boolean): Int = if (value) 1 else 0
    private fun flag(value: Int): Boolean = value != 0
}

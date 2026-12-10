package com.pes2017.recomp

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import kotlin.math.roundToInt

/**
 * The IMAGE section: named resolutions and the picture's fit (P2-T01), then
 * sharpening, dynamic resolution, the frame-rate choice, shadows and the crowd
 * (P2-T02).
 *
 * Every control writes a preference the engine already reads, with the same
 * writer the existing screens use, so this page owns no state of its own:
 *
 *   presets            -> Prefs.renderScale, Prefs.resolutionScale, Prefs.stretchToScreen
 *   "Widen the view"   -> Prefs.widescreen        (PES17_ASPECT)
 *   "Fill the screen"  -> Prefs.stretchToScreen   (SurfaceSizing)
 *   "Sharper (FSR)"    -> Prefs.fsr               (PES17_UPSCALER)
 *   the sharpness bar  -> Prefs.fsrSharpness      (PES17_FSR_SHARPNESS)
 *   the heat rule      -> Prefs.heatScale         (PES17_HEAT_SCALE)
 *   the GPU-load rule  -> Prefs.loadScale         (PES17_LOAD_SCALE)
 *   "Cooler"           -> Prefs.coolerBias        (PES17_COOLER_BIAS)
 *   30 / 60            -> Prefs.fpsLimit          (PES17_FPS_LIMIT)
 *   shadows            -> Prefs.shadows           (PES17_NO_SHADOW)
 *   crowd              -> Prefs.crowdLevel        (PES17_CROWD_LEVEL, 0/1/2)
 *   the slider         -> Prefs.renderScale       (PES17_SCALE)
 *
 * [ImageOptions] is what the page can and cannot offer: 120 FPS, a standalone
 * CAS pass and a crowd level between full and none have no switch behind them
 * yet, and the page does not pretend otherwise.
 *
 * A switch is registered only after its state is written, so rebuilding the
 * screen cannot overwrite the player's choice with what a fresh view happens to
 * hold -- the bug the launcher's auto-start switch had.
 */
class ImageSettingsActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs
    private lateinit var current: TextView

    /** The second panel (A15): the values the run will really be given. */
    private lateinit var activePanel: TextView
    private lateinit var advancedPanel: View
    private lateinit var advancedValue: TextView
    private lateinit var scaleBar: SeekBar
    private lateinit var fpsValue: TextView
    private lateinit var sharpnessBar: SeekBar
    private lateinit var cooler: SwitchCompat

    private val presetButtons: List<Button> by lazy {
        listOf(R.id.preset_360, R.id.preset_540, R.id.preset_720, R.id.preset_native, R.id.preset_screen)
            .map { findViewById(it) }
    }

    private val fpsButtons: List<Button> by lazy {
        listOf(R.id.image_fps_30, R.id.image_fps_60, R.id.image_fps_120).map { findViewById(it) }
    }

    /** The three crowd levels in the order the buttons are drawn (P3-T04). */
    private val crowdLevels = intArrayOf(Prefs.ALL_CROWD, Prefs.HALF_CROWD, Prefs.NO_CROWD)

    private val crowdButtons: List<Button> by lazy {
        listOf(R.id.image_crowd_full, R.id.image_crowd_half, R.id.image_crowd_none)
            .map { findViewById(it) }
    }

    /** The four temperature targets in the order the buttons are drawn (PES17_TEMP_LIMIT). */
    private val temperatureButtons: List<Button> by lazy {
        listOf(R.id.image_temp_off, R.id.image_temp_42, R.id.image_temp_40, R.id.image_temp_38)
            .map { findViewById(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        prefs = Prefs(this)
        setContentView(R.layout.activity_image_settings)

        current = findViewById(R.id.image_current)
        activePanel = findViewById(R.id.image_active)
        advancedPanel = findViewById(R.id.image_advanced_panel)
        advancedValue = findViewById(R.id.image_advanced_value)
        scaleBar = findViewById(R.id.image_scale)
        fpsValue = findViewById(R.id.image_fps_value)
        sharpnessBar = findViewById(R.id.image_sharpness)

        findViewById<Button>(R.id.image_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.image_advanced).setOnClickListener {
            advancedPanel.visibility =
                if (advancedPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        presetButtons.forEachIndexed { preset, button ->
            button.setOnClickListener { applyPreset(preset) }
        }

        val widescreen = findViewById<SwitchCompat>(R.id.image_widescreen)
        val stretch = findViewById<SwitchCompat>(R.id.image_stretch)

        widescreen.isChecked = prefs.widescreen
        widescreen.setOnCheckedChangeListener { _, checked -> prefs.widescreen = checked }

        stretch.isChecked = prefs.stretchToScreen
        stretch.setOnCheckedChangeListener { _, checked ->
            prefs.stretchToScreen = checked
            updateSummary()
        }

        // ---- sharpening: FSR 1 is the only sharpener the runtime has ----------
        bindSwitch(R.id.image_fsr, prefs.fsr) { prefs.fsr = it; updateSummary() }

        // The runtime's own scale, 0 (sharpest) to 2 (softest), in tenths.
        sharpnessBar.max = SHARPNESS_STEPS
        sharpnessBar.progress = (prefs.fsrSharpness * SHARPNESS_STEPS / SHARPNESS_MAX).roundToInt()
            .coerceIn(0, SHARPNESS_STEPS)
        sharpnessBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                prefs.fsrSharpness = progress * SHARPNESS_MAX / SHARPNESS_STEPS
                updateSummary()
            }

            override fun onStartTrackingTouch(bar: SeekBar) {}

            override fun onStopTrackingTouch(bar: SeekBar) {}
        })

        // ---- dynamic resolution: the two rules, and the cooler bias ----------
        bindSwitch(R.id.image_heat, prefs.heatScale) { prefs.heatScale = it; updateSummary() }
        bindSwitch(R.id.image_load, prefs.loadScale) { prefs.loadScale = it }
        cooler = bindSwitch(R.id.image_cooler, prefs.coolerBias) { prefs.coolerBias = it }

        // ---- frame rate: 30 or 60, never above what the title draws ----------
        fpsButtons.forEachIndexed { index, button ->
            button.setOnClickListener {
                prefs.fpsLimit = ImageOptions.FRAME_RATES[index]
                updateSummary()
            }
        }

        // ---- shadows and crowd -----------------------------------------------
        bindSwitch(R.id.image_shadows, prefs.shadows) { prefs.shadows = it }
        crowdButtons.forEachIndexed { index, button ->
            button.setOnClickListener {
                prefs.crowdLevel = crowdLevels[index]
                updateSummary()
            }
        }
        temperatureButtons.forEachIndexed { index, button ->
            button.setOnClickListener {
                prefs.temperatureLimit = Prefs.TEMPERATURE_LIMITS[index]
                updateSummary()
            }
        }

        // The steps the runtime accepts, not an arbitrary 0..100 range.
        scaleBar.max = GraphicsOptions.INTERNAL_SCALE.size - 1
        scaleBar.progress = GraphicsOptions.INTERNAL_SCALE.indexOf(
            GraphicsOptions.normalize(GraphicsOptions.INTERNAL_SCALE, prefs.renderScale),
        ).coerceAtLeast(0)
        scaleBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                prefs.renderScale = GraphicsOptions.INTERNAL_SCALE[progress]
                updateSummary()
            }

            override fun onStartTrackingTouch(bar: SeekBar) {}

            override fun onStopTrackingTouch(bar: SeekBar) {}
        })

        updateSummary()
    }

    /**
     * Sets a switch to the stored value and registers the writer afterwards, so
     * showing the value cannot be mistaken for the player changing it.
     */
    private fun bindSwitch(id: Int, value: Boolean, onChange: (Boolean) -> Unit): SwitchCompat {
        val view = findViewById<SwitchCompat>(id)
        view.isChecked = value
        view.setOnCheckedChangeListener { _, checked -> onChange(checked) }
        return view
    }

    private fun applyPreset(preset: Int) {
        val setting = ImagePresets.setting(preset, screenHeight())
        prefs.renderScale = setting.renderPercent
        prefs.resolutionScale = setting.bufferScale
        if (preset == ImagePresets.SCREEN) prefs.stretchToScreen = true
        // The slider and the summary follow the preset that was just chosen.
        scaleBar.progress = GraphicsOptions.INTERNAL_SCALE.indexOf(
            GraphicsOptions.normalize(GraphicsOptions.INTERNAL_SCALE, prefs.renderScale),
        ).coerceAtLeast(0)
        findViewById<SwitchCompat>(R.id.image_stretch).isChecked = prefs.stretchToScreen
        updateSummary()
    }

    /** The display's real height, which NATIVE and SCREEN are relative to. */
    private fun screenHeight(): Int = resources.displayMetrics.heightPixels

    private fun updateSummary() {
        val buffer = (prefs.resolutionScale * 100f).toInt()
        advancedValue.text = getString(R.string.resolution, prefs.renderScale)
        val fill = if (prefs.stretchToScreen) getString(R.string.image_on) else getString(R.string.image_off)
        current.text = getString(R.string.image_summary, prefs.renderScale, buffer, fill)

        presetButtons.forEachIndexed { preset, button ->
            button.isSelected = isPresetActive(preset)
        }

        findViewById<TextView>(R.id.image_fsr_label).text =
            getString(R.string.fsr_sharp, prefs.fsrSharpness)

        // Cooler mode biases the heat rule, so it is only usable with that rule on
        // (the same test [ImageOptions] states, with the bias itself ignored).
        val coolerUsable = ImageOptions.coolerActive(prefs.heatScale, coolerBias = true)
        cooler.isEnabled = coolerUsable
        cooler.alpha = if (coolerUsable) 1f else DISABLED_ALPHA

        fpsValue.text = getString(R.string.fps_limit, prefs.fpsLimit)
        fpsButtons.forEachIndexed { index, button ->
            button.isSelected = prefs.fpsLimit == ImageOptions.FRAME_RATES[index]
        }

        crowdButtons.forEachIndexed { index, button ->
            button.isSelected = prefs.crowdLevel == crowdLevels[index]
        }

        temperatureButtons.forEachIndexed { index, button ->
            button.isSelected = prefs.temperatureLimit == Prefs.TEMPERATURE_LIMITS[index]
        }

        // The second panel (A15). It is not the option above it: the selected
        // option is what the player chose, and this is what the run will use once
        // the profile, economy mode, the override list and the two hold-back
        // rules have had their say -- resolved by the same function the run calls.
        val active = ActiveSettings.active(
            profile = activeProfile(),
            stored = storedValues(),
            internalScalePercent = prefs.renderScale,
            stretchToScreen = prefs.stretchToScreen,
            sceneScaleExplicit = prefs.sceneScaleExplicit,
            frameGeneration = prefs.frameGeneration,
            overrides = GpuProfiles.Overrides.parse(prefs.shellProfileOverrides),
            economy = economy(),
        )
        activePanel.text = getString(
            R.string.active_summary,
            active.frameLimit,
            active.internalScalePercent,
            getString(ActiveSettings.crowdLabel(active.crowdLevel)),
            active.scenePercent,
        )
    }

    /** The options a run starts from, exactly as `GameActivity.applyOptions()` reads them. */
    private fun storedValues(): GpuRouter.Values = GpuRouter.Values(
        sceneScalePercent = prefs.sceneScalePercent,
        multisampling = prefs.multisampling,
        fsr = prefs.fsr,
        fpsLimit = prefs.fpsLimit,
        lowMemory = prefs.lowMemory,
        heatScale = prefs.heatScale,
        loadScale = prefs.loadScale,
        maxAniso = prefs.maxAniso,
        crowdLevel = prefs.crowdLevel,
        shadows = prefs.shadows,
    )

    /**
     * The profile the next run uses: the player's pick, else the match of the
     * cached probe. A page with no answer resolves to null, which routes nothing.
     */
    private fun activeProfile(): GpuProfiles.Profile? = try {
        val profiles = GpuProfiles.load(assets)
        val chosen = prefs.shellProfileId
        if (chosen.isNotEmpty()) profiles?.firstOrNull { it.id == chosen }
        else prefs.gpuInfo()?.let { info ->
            GpuProfiles.match(profiles, GpuProfiles.Identity(info.vendorId, info.deviceId, info.name))
        }
    } catch (_: Throwable) {
        null
    }

    private fun economy(): Boolean = GpuRouter.economy(totalMemoryMB())

    /** The phone's RAM in MB, for economy mode; 0 when it cannot be read. */
    private fun totalMemoryMB(): Long = try {
        val manager = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val info = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        info.totalMem / (1024L * 1024L)
    } catch (_: Throwable) {
        0L
    }

    /**
     * A preset is marked for the value it would write, so a stored percentage
     * that came from the slider does not light one of them up as if it had.
     */
    private fun isPresetActive(preset: Int): Boolean {
        val setting = ImagePresets.setting(preset, screenHeight())
        if (prefs.renderScale != setting.renderPercent) return false
        return when (preset) {
            ImagePresets.SCREEN -> prefs.stretchToScreen
            ImagePresets.NATIVE -> !prefs.stretchToScreen
            else -> !prefs.stretchToScreen || prefs.renderScale != ImagePresets.nativePercent(screenHeight())
        }
    }

    private companion object {
        /** PES17_FSR_SHARPNESS runs 0 (sharpest) to 2 (softest) in tenths. */
        const val SHARPNESS_MAX = 2f
        const val SHARPNESS_STEPS = 20
        const val DISABLED_ALPHA = 0.4f
    }
}

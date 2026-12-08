package com.pes2017.recomp

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat

/**
 * The IMAGE section (P2-T01): named resolutions, the picture's fit, and the
 * numeric scale behind a disclosure.
 *
 * Every control writes a preference the engine already reads, with the same
 * writer the existing screens use, so this page owns no state of its own:
 *
 *   presets           -> Prefs.renderScale, Prefs.resolutionScale, Prefs.stretchToScreen
 *   "Widen the view"  -> Prefs.widescreen        (PES17_ASPECT)
 *   "Fill the screen" -> Prefs.stretchToScreen   (SurfaceSizing)
 *   "Sharper (FSR)"   -> Prefs.fsr               (PES17_UPSCALER)
 *   the slider        -> Prefs.renderScale       (PES17_SCALE)
 *
 * A switch is registered only after its state is written, so rebuilding the
 * screen cannot overwrite the player's choice with what a fresh view happens to
 * hold -- the bug the launcher's auto-start switch had.
 */
class ImageSettingsActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs
    private lateinit var current: TextView
    private lateinit var advancedPanel: View
    private lateinit var advancedValue: TextView
    private lateinit var scaleBar: SeekBar

    private val presetButtons: List<Button> by lazy {
        listOf(R.id.preset_360, R.id.preset_540, R.id.preset_720, R.id.preset_native, R.id.preset_screen)
            .map { findViewById(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        prefs = Prefs(this)
        setContentView(R.layout.activity_image_settings)

        current = findViewById(R.id.image_current)
        advancedPanel = findViewById(R.id.image_advanced_panel)
        advancedValue = findViewById(R.id.image_advanced_value)
        scaleBar = findViewById(R.id.image_scale)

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
        val fsr = findViewById<SwitchCompat>(R.id.image_fsr)

        widescreen.isChecked = prefs.widescreen
        widescreen.setOnCheckedChangeListener { _, checked -> prefs.widescreen = checked }

        stretch.isChecked = prefs.stretchToScreen
        stretch.setOnCheckedChangeListener { _, checked ->
            prefs.stretchToScreen = checked
            updateSummary()
        }

        fsr.isChecked = prefs.fsr
        fsr.setOnCheckedChangeListener { _, checked -> prefs.fsr = checked }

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
}

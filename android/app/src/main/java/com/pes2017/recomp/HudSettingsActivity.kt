package com.pes2017.recomp

import android.os.Bundle
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat

/**
 * HUD (P7-T01): the readout's detail, corner, size and solidity.
 *
 * Every control writes a `shellHud*` key, which is the additive copy P6-T01
 * seeded from the old `hudLevel`/`showStats`. The match reads the shell keys
 * (P8-T02), so this page and the in-match pause menu's own HUD rows are two
 * views of the same state and cannot disagree — the menu writes both.
 *
 * The page offers no item that the runtime cannot fill: the four levels are the
 * runtime's own `hudLevel`, and the geometry is [HudGeometry], which is the
 * arithmetic the match applies.
 */
class HudSettingsActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs
    private lateinit var opacityLabel: TextView

    private val levelButtons: List<Button> by lazy {
        listOf(R.id.hud_level_minimal, R.id.hud_level_normal, R.id.hud_level_complete)
            .map { findViewById(it) }
    }

    private val positionButtons: List<Button> by lazy {
        listOf(R.id.hud_pos_tl, R.id.hud_pos_tr, R.id.hud_pos_bl, R.id.hud_pos_br)
            .map { findViewById(it) }
    }

    private val sizeButtons: List<Button> by lazy {
        listOf(R.id.hud_size_small, R.id.hud_size_normal, R.id.hud_size_large)
            .map { findViewById(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        prefs = Prefs(this)
        setContentView(R.layout.activity_hud_settings)

        findViewById<Button>(R.id.hud_back).setOnClickListener { finish() }
        opacityLabel = findViewById(R.id.hud_opacity_label)

        val visible = findViewById<SwitchCompat>(R.id.hud_visible)
        visible.isChecked = prefs.shellHudVisible
        visible.setOnCheckedChangeListener { _, checked -> prefs.shellHudVisible = checked }

        val levels = listOf(Prefs.HUD_MINIMAL, Prefs.HUD_NORMAL, Prefs.HUD_COMPLETE)
        levelButtons.forEachIndexed { index, button ->
            button.setOnClickListener {
                prefs.shellHudLevel = levels[index]
                // The in-match menu still edits hudLevel; keeping them equal
                // means a player who sets a level here sees it there too.
                prefs.hudLevel = levels[index]
                refresh()
            }
        }

        val positions = listOf(
            HudGeometry.TOP_START, HudGeometry.TOP_END,
            HudGeometry.BOTTOM_START, HudGeometry.BOTTOM_END,
        )
        positionButtons.forEachIndexed { index, button ->
            button.setOnClickListener {
                prefs.shellHudPosition = positions[index]
                refresh()
            }
        }

        val sizes = listOf(HudGeometry.SIZE_SMALL, HudGeometry.SIZE_NORMAL, HudGeometry.SIZE_LARGE)
        sizeButtons.forEachIndexed { index, button ->
            button.setOnClickListener {
                prefs.shellHudSize = sizes[index]
                refresh()
            }
        }

        val opacity = findViewById<SeekBar>(R.id.hud_opacity)
        opacity.max = 100 - HudGeometry.MIN_OPACITY
        opacity.progress = prefs.shellHudOpacity - HudGeometry.MIN_OPACITY
        opacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                prefs.shellHudOpacity = progress + HudGeometry.MIN_OPACITY
                refresh()
            }

            override fun onStartTrackingTouch(bar: SeekBar) {}

            override fun onStopTrackingTouch(bar: SeekBar) {}
        })

        refresh()
    }

    private fun refresh() {
        findViewById<SwitchCompat>(R.id.hud_visible).isChecked = prefs.shellHudVisible
        levelButtons.forEachIndexed { index, button ->
            button.isSelected = prefs.shellHudLevel == (index + 1)
        }
        positionButtons.forEachIndexed { index, button ->
            button.isSelected = prefs.shellHudPosition == index
        }
        sizeButtons.forEachIndexed { index, button ->
            button.isSelected = prefs.shellHudSize == index
        }
        val opacity = findViewById<SeekBar>(R.id.hud_opacity)
        opacity.progress = prefs.shellHudOpacity - HudGeometry.MIN_OPACITY
        opacityLabel.text = getString(R.string.hud_opacity_value, prefs.shellHudOpacity)
    }
}

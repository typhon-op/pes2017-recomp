package com.pes2017.recomp

import android.content.Intent
import android.os.Bundle
import android.widget.Button

/**
 * CONTROLS (P5-T01): one place for every control surface.
 *
 * The shell's header row of tabs is a navigation bar, not a menu, so the many
 * control screens the app already has need a hub of their own. Every card here
 * opens the screen it names; nothing is reimplemented and no screen is
 * duplicated, so a fix in the editor is a fix from every entry point. The
 * in-match pause menu keeps its own entries and is deliberately not routed
 * through this page — in a match the pad's MENU control is the only thing a
 * thumb can reach.
 */
class ControlsHubActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        prefs = Prefs(this)
        setContentView(R.layout.activity_controls_hub)

        findViewById<Button>(R.id.controls_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.controls_edit).setOnClickListener {
            startActivity(Intent(this, ControlsEditorActivity::class.java))
        }
        findViewById<Button>(R.id.controls_left_stick).setOnClickListener {
            startActivity(Intent(this, LeftStickActivity::class.java))
        }
        findViewById<Button>(R.id.controls_left_stick_preview).setOnClickListener {
            startActivity(Intent(this, LeftStickPreviewActivity::class.java))
        }
        findViewById<Button>(R.id.controls_layouts).setOnClickListener {
            startActivity(Intent(this, LayoutsActivity::class.java))
        }
        // Feel and options: stick mode, button style, vibration, effects and
        // restore. It is the same page the old launcher opens; the hub is an
        // entry point, not a second copy of it.
        findViewById<Button>(R.id.controls_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        // The supported stick shows which mode the match will use, so changing
        // it on the settings page is visible here without reopening the hub.
        findViewById<Button>(R.id.controls_left_stick).text = getString(
            R.string.left_stick_menu,
        ) + " · " + when (prefs.stickMode) {
            Prefs.STICK_FIXED -> getString(R.string.stick_mode_fixed)
            else -> getString(R.string.stick_mode_move)
        }
    }
}

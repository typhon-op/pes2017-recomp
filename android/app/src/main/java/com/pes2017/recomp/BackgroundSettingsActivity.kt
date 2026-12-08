package com.pes2017.recomp

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SwitchCompat

/**
 * BACKGROUND (P7-T02): the plain gradient, or a clip the player picked.
 *
 * The page never copies the file: the system picker hands out a read grant, the
 * grant is kept ([android.content.ContentResolver.takePersistableUriPermission])
 * and the home screen plays the clip through it. Choosing the gradient again
 * leaves the grant in place, so switching back and forth costs one tap and
 * re-asking for the file.
 *
 * The choice is additive shell state ([Prefs.shellBackgroundMode] and its two
 * companions): no old key is read or written, and a phone that never opens this
 * page keeps the gradient it has always drawn.
 */
class BackgroundSettingsActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs
    private lateinit var current: TextView
    private lateinit var choose: Button
    private lateinit var remove: Button

    private val modes: List<Button> by lazy {
        listOf(R.id.background_gradient, R.id.background_video).map { findViewById(it) }
    }

    private val pickVideo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) useVideo(uri)
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        prefs = Prefs(this)
        setContentView(R.layout.activity_background_settings)

        current = findViewById(R.id.background_current)
        choose = findViewById(R.id.background_choose)
        remove = findViewById(R.id.background_remove)

        findViewById<Button>(R.id.background_back).setOnClickListener { finish() }

        modes[LauncherBackground.MODE_GRADIENT].setOnClickListener {
            prefs.shellBackgroundMode = LauncherBackground.MODE_GRADIENT
            refresh()
        }
        modes[LauncherBackground.MODE_VIDEO].setOnClickListener {
            // With no clip yet, the choice opens the picker instead of leaving
            // the home screen on an empty video slot.
            if (prefs.shellBackgroundUri.isEmpty()) pick() else {
                prefs.shellBackgroundMode = LauncherBackground.MODE_VIDEO
                refresh()
            }
        }

        choose.setOnClickListener { pick() }

        remove.setOnClickListener {
            prefs.shellBackgroundUri = ""
            prefs.shellBackgroundMode = LauncherBackground.MODE_GRADIENT
            refresh()
        }

        val sound = findViewById<SwitchCompat>(R.id.background_sound)
        sound.isChecked = prefs.shellBackgroundSound
        sound.setOnCheckedChangeListener { _, checked -> prefs.shellBackgroundSound = checked }

        refresh()
    }

    private fun pick() {
        try {
            pickVideo.launch(arrayOf("video/*"))
        } catch (_: Throwable) {
            // A phone with no document picker keeps the gradient.
            prefs.shellBackgroundMode = LauncherBackground.MODE_GRADIENT
            refresh()
        }
    }

    /** Keeps the grant, so the clip outlives this screen and the next launch. */
    private fun useVideo(uri: Uri) {
        val kept = try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            true
        } catch (_: Throwable) {
            // Some providers hand out no persistable grant. The clip still plays
            // for this run; the next launch falls back to the gradient.
            false
        }
        prefs.shellBackgroundUri = uri.toString()
        prefs.shellBackgroundMode = LauncherBackground.MODE_VIDEO
        if (!kept) prefs.shellBackgroundMode = LauncherBackground.MODE_VIDEO
    }

    private fun refresh() {
        val video = prefs.shellBackgroundMode == LauncherBackground.MODE_VIDEO &&
            prefs.shellBackgroundUri.isNotEmpty()
        modes[LauncherBackground.MODE_GRADIENT].isSelected = !video
        modes[LauncherBackground.MODE_VIDEO].isSelected = video
        remove.isEnabled = prefs.shellBackgroundUri.isNotEmpty()
        choose.setText(
            if (prefs.shellBackgroundUri.isEmpty()) R.string.background_choose
            else R.string.background_replace,
        )
        current.text = if (video) {
            getString(
                R.string.background_current,
                prefs.shellBackgroundUri.substringAfterLast('/'),
            )
        } else {
            getString(R.string.background_none)
        }
    }
}

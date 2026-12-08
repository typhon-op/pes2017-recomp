package com.pes2017.recomp

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.VideoView

/**
 * The home screen's background (P7-T02).
 *
 * Two kinds, and the plain one is the default:
 *
 *  * **Gradient** — a two-stop fill between the theme's page and panel colours,
 *    drawn by a [GradientDrawable]. It costs one draw per frame of the shell,
 *    starts with the screen, and follows Light and Dark Mode because both stops
 *    are theme attributes rather than fixed colours.
 *  * **Video** — a clip the player picked with the system's file picker, read
 *    through the grant the picker gave ([Prefs.shellBackgroundUri]) with its
 *    sound off unless the player turned it on. It is decoded only while the
 *    home screen is in front: [refresh] is called from `onResume` and [release]
 *    from `onPause`, so nothing is decoded while a match runs or the app is in
 *    the background.
 *
 * A revoked grant, a file that was deleted or a document provider that will not
 * answer falls back to the gradient: the shell must always have a background,
 * and a missing video is not an error a player can act on from here.
 */
class LauncherBackground(private val activity: Activity, private val prefs: Prefs) {

    private var host: FrameLayout? = null
    private var gradient: View? = null
    private var video: VideoView? = null
    private var playing: Uri? = null

    /** Puts the background behind [host]'s existing content and shows it. */
    fun attach(host: FrameLayout) {
        this.host = host
        refresh()
    }

    /**
     * Brings the background up to date with the player's choice, on the screen
     * that is already open. Idempotent: it is called on every resume.
     */
    fun refresh() {
        val host = this.host ?: return
        val wanted = chosenVideo()
        if (wanted == null) {
            stopVideo(host)
            showGradient(host)
            return
        }
        hideGradient()
        playVideo(host, wanted)
    }

    /** Stops the video and lets go of its surface; the shell keeps its gradient. */
    fun release() {
        host?.let { stopVideo(it) }
    }

    /** The video the player chose, or null when the gradient is what shows. */
    private fun chosenVideo(): Uri? {
        if (prefs.shellBackgroundMode != MODE_VIDEO) return null
        val raw = prefs.shellBackgroundUri
        if (raw.isEmpty()) return null
        val uri = try {
            Uri.parse(raw)
        } catch (_: Throwable) {
            return null
        }
        // The picker's grant is what makes the file readable later. A grant
        // that was revoked (the player cleared the app's storage, or the
        // provider dropped it) is not something this screen can re-ask for
        // silently, so the gradient shows instead.
        val granted = try {
            activity.contentResolver.persistedUriPermissions.any {
                it.isReadPermission && it.uri == uri
            }
        } catch (_: Throwable) {
            false
        }
        return if (granted) uri else null
    }

    private fun showGradient(host: FrameLayout) {
        val view = gradient ?: buildGradient().also {
            gradient = it
            host.addView(it, 0, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        view.visibility = View.VISIBLE
    }

    private fun hideGradient() {
        gradient?.visibility = View.GONE
    }

    private fun buildGradient(): View = View(activity).apply {
        isClickable = false
        isFocusable = false
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                WrapperTheme.color(activity, R.attr.pesPage, R.color.pes_page),
                WrapperTheme.color(activity, R.attr.pesPanel, R.color.pes_panel),
            ),
        )
    }

    private fun playVideo(host: FrameLayout, uri: Uri) {
        if (video != null && playing == uri) {
            if (!video!!.isPlaying) video!!.start()
            return
        }
        stopVideo(host)
        val view = VideoView(activity)
        view.setZOrderOnTop(false)
        view.setOnPreparedListener { player ->
            player.isLooping = true
            if (!prefs.shellBackgroundSound) player.setVolume(0f, 0f)
            view.start()
        }
        // A clip that will not open (a codec the phone lacks, a document that
        // is gone) leaves the shell on its gradient rather than on a black hole.
        view.setOnErrorListener { _, _, _ ->
            stopVideo(host)
            showGradient(host)
            true
        }
        host.addView(view, 0, FrameLayout.LayoutParams(MATCH, MATCH))
        video = view
        playing = uri
        view.setVideoURI(uri)
    }

    private fun stopVideo(host: FrameLayout) {
        val view = video ?: return
        video = null
        playing = null
        try {
            view.stopPlayback()
        } catch (_: Throwable) {
        }
        host.removeView(view)
    }

    companion object {
        /** The plain background: no clip, no decoding. */
        const val MODE_GRADIENT = 0

        /** A clip the player picked. */
        const val MODE_VIDEO = 1

        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    }
}

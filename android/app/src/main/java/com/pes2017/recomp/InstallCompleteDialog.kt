package com.pes2017.recomp

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import androidx.appcompat.app.AppCompatDialog
import kotlin.math.min

/**
 * The card shown when the install finishes: KICK OFF and CLOSE.
 *
 * It is not an AlertDialog with `setPositiveButton`/`setNegativeButton`. Those
 * two labels are drawn by AppCompat's alert button bar, styled from the
 * activity's theme, and in this app they came out invisible: the bar resolved
 * the page's button style, whose ink is white, but not the page's button
 * background, so two white labels sat on nothing. A label nobody can read is
 * not a button, whatever the click handler does.
 *
 * So the card owns everything: its own dark surface
 * ([R.drawable.bg_install_card]), two real [Button]s with explicit
 * backgrounds, inks, minimum heights and wrapping labels, and a width measured
 * from the screen rather than from the theme's dialog minimum. KICK OFF is
 * white inside a crystal-blue outline; CLOSE is crystal blue on a dark chip.
 * Both fills are opaque, so neither can disappear into the card behind it.
 *
 * The colours are fixed rather than themed on purpose: the popup is part of the
 * install flow and is seen once, in whichever mode the player happens to be in.
 * A fixed deep-navy card with white and crystal inks is readable in both, which
 * a themed surface with inherited ink was not.
 */
object InstallCompleteDialog {

    /** What the player chose. */
    enum class Choice { KICK_OFF, CLOSE }

    fun show(activity: Activity, onChoice: (Choice) -> Unit): AppCompatDialog {
        val dialog = AppCompatDialog(activity, R.style.Theme_PES17_Card)
        dialog.setContentView(R.layout.dialog_install_complete)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setCancelable(true)

        var chosen = false
        fun decide(choice: Choice) {
            if (chosen) return
            chosen = true
            dialog.dismiss()
            onChoice(choice)
        }

        dialog.findViewById<Button>(R.id.install_card_kick_off)
            ?.setOnClickListener { decide(Choice.KICK_OFF) }
        dialog.findViewById<Button>(R.id.install_card_close)
            ?.setOnClickListener { decide(Choice.CLOSE) }
        // Back is the same answer as CLOSE: it leaves the screen, it does not
        // start a match the player did not ask for.
        dialog.setOnCancelListener { decide(Choice.CLOSE) }

        // A window of its own: the card needs air around it, and a dialog at the
        // theme's minimum width would squeeze two 16 sp labels in landscape.
        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.62f)
        }

        dialog.setOnShowListener {
            val metrics = activity.resources.displayMetrics
            val density = metrics.density
            val margin = (16f * density).toInt()
            // Almost the whole width on a phone, a comfortable card on a tablet.
            // The height stays wrapped: the card is short, and a fixed height
            // would leave a band of navy under the buttons on a tall screen.
            val width = min(metrics.widthPixels - margin, (520f * density).toInt())
            dialog.window?.setLayout(
                width.coerceAtLeast((220f * density).toInt()),
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        dialog.show()
        return dialog
    }
}

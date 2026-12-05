package com.pes2017.recomp

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatDialog
import androidx.core.content.ContextCompat
import kotlin.math.min

/**
 * The LANGUAGE screen: one row per language, the current one marked, opened
 * from the main menu directly under CHECK FOR UPDATES and from the first-install
 * page before any game file exists.
 *
 * A dialog rather than a full screen, because it is a choice, not a page: the
 * list is short, the menu underneath stays where it was, and Back closes it the
 * way it closes every other prompt in the launcher. Picking a language hands it
 * to [Localization], which saves it and recreates the caller in it.
 *
 * The dialog is built from the wrapper's own palette, not from AppCompat's
 * stock single-choice list. That list is what made the submenu look grey in
 * Dark Mode: it takes its surface, item ink and selection colour from the stock
 * dialog theme, so it did not follow the navy main menu that opened it. Here
 * every piece is a theme attribute -- `?attr/pesCard` for the card,
 * `?attr/pesText` / `?attr/pesMuted` for the inks, `?attr/pesRowTop` and
 * `?attr/pesInfoText` for the chosen row -- and the theme is chosen from
 * [Prefs.darkMode] at the moment the dialog opens, so Light Mode gets the light
 * card and Dark Mode the dark one.
 */
object LanguagePicker {

    fun show(activity: Activity, prefs: Prefs) {
        val dark = prefs.darkMode
        val dialog = AppCompatDialog(
            activity,
            if (dark) R.style.Theme_PES17_Dialog_Dark else R.style.Theme_PES17_Dialog,
        )
        dialog.setContentView(R.layout.dialog_language)
        dialog.setCanceledOnTouchOutside(true)

        val rows = dialog.findViewById<LinearLayout>(R.id.language_rows)
        val selected = Localization.tagOf(prefs)
        if (rows != null) {
            for (tag in Localization.TAGS) {
                rows.addView(
                    row(activity, tag, tag == selected) { chosen ->
                        dialog.dismiss()
                        Localization.select(activity, prefs, chosen)
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(activity, 6) },
                )
            }
        }
        dialog.findViewById<Button>(R.id.language_close)?.setOnClickListener { dialog.dismiss() }

        dialog.setOnShowListener {
            val metrics = activity.resources.displayMetrics
            val width = min(
                metrics.widthPixels - dp(activity, 32),
                (480f * metrics.density).toInt(),
            )
            // The list scrolls inside this height, so eight rows and the header
            // fit a landscape phone instead of pushing CLOSE off the window.
            dialog.window?.setLayout(
                width.coerceAtLeast(dp(activity, 240)),
                (metrics.heightPixels * 0.86f).toInt(),
            )
        }
        dialog.show()
    }

    /** One language: its own name, the chosen row banded and marked. */
    private fun row(
        activity: Activity,
        tag: String,
        chosen: Boolean,
        onPick: (String) -> Unit,
    ): TextView {
        val name = activity.getString(Localization.label(tag))
        val view = TextView(activity).apply {
            text = if (chosen) "\u2713  $name" else name
            textSize = 16f
            typeface = Typeface.create(
                "sans-serif-condensed",
                if (chosen) Typeface.BOLD_ITALIC else Typeface.NORMAL,
            )
            letterSpacing = 0.02f
            gravity = Gravity.CENTER_VERTICAL or
                if (activity.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                    Gravity.END
                } else {
                    Gravity.START
                }
            setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12))
            minHeight = dp(activity, 48)
            setTextColor(
                WrapperTheme.color(
                    activity,
                    if (chosen) R.attr.pesInfoText else R.attr.pesText,
                    if (chosen) R.color.pes_blue else R.color.pes_text,
                ),
            )
            background = ContextCompat.getDrawable(
                activity,
                if (chosen) R.drawable.bg_language_row_selected else R.drawable.bg_language_row,
            )
            isClickable = true
            isFocusable = true
            setOnClickListener { onPick(tag) }
        }
        return view
    }

    private fun dp(activity: Activity, value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()
}


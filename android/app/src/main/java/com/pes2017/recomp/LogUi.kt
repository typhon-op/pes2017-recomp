package com.pes2017.recomp

import android.content.Intent
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * The log screens: the summary, the whole log, and EXPORT REPORT.
 *
 * They lived in `MainActivity` and the shell needs them too (P1-T04's parity
 * audit: a launcher that cannot show the log is a launcher that cannot receive a
 * bug report). The behaviour is unchanged -- the viewer is bounded so CLOSE,
 * THE WHOLE LOG and EXPORT REPORT stay reachable, and only the surrounding
 * chrome is translated while the log lines themselves are kept exactly as the
 * runtime wrote them.
 */
object LogUi {

    /** The summary of the log, with the whole thing one button away. */
    fun show(activity: AppCompatActivity, nativeReady: Boolean) {
        val session = if (nativeReady) safely { NativeBridge.nativeLogTail() } else ""
        val renderer = if (nativeReady) safely { NativeBridge.nativeRendererInfo() } else ""
        showText(activity, LogSummary.build(activity, renderer, session), 11f)
    }

    /** Everything, as it was, for when the summary is not enough. */
    fun showWhole(activity: AppCompatActivity, nativeReady: Boolean) {
        val session = if (nativeReady) safely { NativeBridge.nativeLogTail() } else ""
        showText(activity, LogSummary.whole(activity, session), 10f)
    }

    private fun safely(call: () -> String): String = try {
        call()
    } catch (_: Throwable) {
        ""
    }

    private fun showText(activity: AppCompatActivity, text: String, textSize: Float) {
        val density = activity.resources.displayMetrics.density
        val body = TextView(activity)
        body.setPadding(32, 24, 32, 24)
        body.textSize = textSize
        body.setTextIsSelectable(true)
        body.text = text
        val scroll = ScrollView(activity).apply {
            isFillViewport = false
            addView(body, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val note = EditText(activity).apply {
            hint = activity.getString(R.string.log_note_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 3
            setSingleLine(false)
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
            // The viewer takes a fixed share of the window; the note box sits
            // under it, and both stay above the dialog's own button row.
            addView(
                scroll,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (activity.resources.displayMetrics.heightPixels * 0.45f).toInt()
                        .coerceAtLeast((120 * density).toInt()),
                ),
            )
            addView(
                note,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    val margin = (12 * density).toInt()
                    setMargins(margin, (8 * density).toInt(), margin, 0)
                },
            )
        }
        DialogActions.show(
            activity,
            activity.getString(R.string.view_log),
            column,
            listOf(
                DialogAction(activity.getString(R.string.close), filled = true),
                DialogAction(activity.getString(R.string.log_everything)) {
                    showWhole(activity, NativeBridge.isLoaded())
                },
                DialogAction(activity.getString(R.string.log_export_report)) {
                    share(activity, report(activity, note.text.toString(), text))
                },
            ),
        )
    }

    /**
     * What EXPORT REPORT sends: the player's note, when there is one, above the
     * whole log. The log lines themselves are untouched -- a report with a
     * translated error message would be a report nobody can search for.
     */
    private fun report(activity: AppCompatActivity, note: String, summary: String): String {
        val whole = wholeLog(activity)
        if (note.isBlank()) return whole
        return buildString {
            append(activity.getString(R.string.log_note_label)).append('\n')
            append(note.trim()).append("\n\n")
            append(whole.ifBlank { summary })
        }
    }

    /** What Share sends: every log and crash file, not the summary. */
    private fun wholeLog(activity: AppCompatActivity): String {
        val session = if (NativeBridge.isLoaded()) safely { NativeBridge.nativeLogTail() } else ""
        return LogSummary.whole(activity, session)
    }

    private fun share(activity: AppCompatActivity, text: String) {
        val intent = Intent(Intent.ACTION_SEND)
        intent.type = "text/plain"
        intent.putExtra(Intent.EXTRA_SUBJECT, "PES 2017 log")
        intent.putExtra(Intent.EXTRA_TEXT, text.takeLast(200_000))
        activity.startActivity(Intent.createChooser(intent, activity.getString(R.string.share)))
    }
}

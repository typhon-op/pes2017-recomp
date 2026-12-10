package com.pes2017.recomp

import androidx.annotation.StringRes

/**
 * The colour of the run's light (A13): the two rings [StickArt] draws outside
 * the movement socket while a sprint is being sent.
 *
 * Ten colours, and the first is the blue every build before this one drew. The
 * colour is the whole of the setting: the rings, their widths and the moment
 * they appear are unchanged, so a player who leaves it alone sees exactly the
 * stick they had, and a player who changes it still runs the same way -- the
 * light is a drawing, never an input. RB stays the button it always was
 * ([TouchOverlayView]'s `sprintRunning`), and the latch at the rim is untouched.
 *
 * Free of Android drawing types so [SprintGlowTest] covers the lookup on the
 * host: the colours are plain ARGB values and the names are resource ids.
 */
object SprintGlow {

    /** The colour the pad shipped with, and the answer for an unknown name. */
    const val DEFAULT = "blue"

    /**
     * One choice: the name stored in [Prefs.sprintGlow], the string resource the
     * page labels it with, and the colour itself.
     *
     * @param color ARGB, as [android.graphics.Color] wants it.
     */
    class Option(val id: String, @StringRes val labelRes: Int, val color: Int)

    /**
     * The ten colours, in the order the settings row draws them: the shipped
     * blue first, then around the wheel. Every one is bright enough to read over
     * a pitch at the alpha [StickArt] uses, which is why there is no dark entry.
     */
    val OPTIONS: List<Option> = listOf(
        Option("blue", R.string.sprint_glow_blue, 0xFF3B82F6.toInt()),
        Option("cyan", R.string.sprint_glow_cyan, 0xFF22D3EE.toInt()),
        Option("green", R.string.sprint_glow_green, 0xFF22C55E.toInt()),
        Option("lime", R.string.sprint_glow_lime, 0xFFA3E635.toInt()),
        Option("amber", R.string.sprint_glow_amber, 0xFFF59E0B.toInt()),
        Option("orange", R.string.sprint_glow_orange, 0xFFF97316.toInt()),
        Option("red", R.string.sprint_glow_red, 0xFFEF4444.toInt()),
        Option("pink", R.string.sprint_glow_pink, 0xFFEC4899.toInt()),
        Option("violet", R.string.sprint_glow_violet, 0xFFA855F7.toInt()),
        Option("white", R.string.sprint_glow_white, 0xFFF8FAFC.toInt()),
    )

    /**
     * [id] as one of [OPTIONS]' names. A name this build does not know -- a
     * stored value from a build that had a colour since removed, or a damaged
     * preference -- reads as [DEFAULT] rather than as no light at all.
     */
    fun normalize(id: String?): String =
        if (id != null && OPTIONS.any { it.id == id }) id else DEFAULT

    /** The colour for [id], defaulting exactly as [normalize] does. */
    fun color(id: String?): Int =
        OPTIONS.firstOrNull { it.id == normalize(id) }?.color ?: OPTIONS.first().color

    /** The option for [id], for a page that needs the label as well as the colour. */
    fun option(id: String?): Option =
        OPTIONS.firstOrNull { it.id == normalize(id) } ?: OPTIONS.first()
}

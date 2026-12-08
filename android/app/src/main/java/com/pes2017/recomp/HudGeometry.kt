package com.pes2017.recomp

/**
 * Where the performance HUD sits, how big it is and how solid it is (P7-T01).
 *
 * The HUD itself is the container the match has always drawn; this is only the
 * arithmetic its page needs, kept free of Android types so the corners, the
 * sizes and the opacity can be tested on the host. A position is one of four
 * corners, because a thumb on a phone can reach two of them and a HUD in the
 * middle of the pitch is in the way of the ball.
 */
object HudGeometry {

    const val TOP_START = 0
    const val TOP_END = 1
    const val BOTTOM_START = 2
    const val BOTTOM_END = 3

    const val SIZE_SMALL = 0
    const val SIZE_NORMAL = 1
    const val SIZE_LARGE = 2

    /** The smallest solid the HUD may be: below this it is unreadable, so it is not offered. */
    const val MIN_OPACITY = 40

    data class Placement(
        val top: Boolean,
        val start: Boolean,
        /** The text size the HUD uses, in sp. */
        val textSize: Float,
        /** The gap from the screen's own edges, in dp. */
        val marginDp: Int,
    )

    fun placement(position: Int, size: Int): Placement = Placement(
        top = position == TOP_START || position == TOP_END,
        start = position == TOP_START || position == BOTTOM_START,
        textSize = when (size) {
            SIZE_SMALL -> 9f
            SIZE_LARGE -> 14f
            else -> 11f
        },
        // A larger HUD needs a wider berth from the cutout and the gesture bar.
        marginDp = when (size) {
            SIZE_LARGE -> 14
            SIZE_SMALL -> 6
            else -> 10
        },
    )

    /** Solid between [MIN_OPACITY] and 100 per cent; anything else is clamped, never guessed. */
    fun alpha(opacity: Int): Float = opacity.coerceIn(MIN_OPACITY, 100) / 100f
}

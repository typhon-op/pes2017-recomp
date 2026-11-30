package com.pes2017.recomp

/**
 * How the finished frame is fitted to the screen: Settings > Display > Screen
 * scaling (docs/switches.md, `PES17_SCALING`).
 *
 * - [PRESERVE] keeps the picture's shape, and fills a screen *wider* than 16:9
 *   by widening the title's cameras to it (`PES17_ASPECT`), so a phone has no
 *   bars; a 4:3 or 16:10 tablet shows the 16:9 frame letterboxed above and below
 *   the pitch rather than a squashed one. The default, and what the app did
 *   before this choice existed.
 * - [FIT] is the console's own 16:9 picture, as large as fits and centred: bars
 *   at the sides of a phone's tall screen, above and below on a 4:3 tablet. That
 *   is the picture an install whose old "Widescreen (fill the screen)" switch
 *   was off already had, and it is a choice of its own now rather than a state
 *   the page could not show ([migrated]).
 * - [STRETCH] covers the whole panel whatever its shape, so a tablet has no
 *   black bars. The picture is stretched to the screen's aspect: nothing in the
 *   renderer changes resolution, only the destination rectangle of the blit
 *   that puts the finished frame on the screen
 *   (`runtime/gpu/vulkan/frame_geometry.h`).
 *
 * None of them changes the renderer's resolution, and none moves the touch pad:
 * it is laid out in window space ([TouchOverlayView]), never in the frame's, so
 * every control stays under the same thumb and the same finger position. There
 * is no finger-to-picture mapping to keep in step, because the pad sends a
 * controller state, not a screen position (`docs/touch-controls.md`).
 *
 * Kept free of Android types, like [TouchClaims], so the mapping to the
 * runtime's switches can be tested on the host ([ScreenScalingTest]).
 */
object ScreenScaling {

    /** Keep the picture's shape; a screen wider than 16:9 is filled by widening the cameras. */
    const val PRESERVE = "preserve"

    /** Keep the console's 16:9 picture, letterboxed: bars at the sides of a tall screen. */
    const val FIT = "fit"

    /** Stretch the picture over the whole panel. */
    const val STRETCH = "stretch"

    /** The values, in the order Settings lists them. */
    val VALUES = listOf(PRESERVE, FIT, STRETCH)

    /** The stored value, or [PRESERVE] for an unset key or a value this build does not know. */
    fun normalize(value: String?): String = when (value) {
        STRETCH -> STRETCH
        FIT -> FIT
        else -> PRESERVE
    }

    /**
     * The value an install is on: its own choice, or -- for one that has never
     * made it -- the picture its old "Widescreen (fill the screen)" switch left
     * it with. That switch defaulted to on and only wrote its key when a player
     * changed it, so a key holding `false` is someone who asked for 16:9 with
     * bars at the sides ([FIT]) rather than widened cameras ([PRESERVE]).
     *
     * Reading the old key instead of rewriting it is what makes the old picture
     * a real option: Settings shows it selected like any other, and tapping
     * [PRESERVE] is a change rather than a no-op on an already-checked radio.
     * [Prefs.screenScaling] writes whatever is chosen and drops the old key, so
     * the migration ends at the player's first choice.
     */
    fun migrated(stored: String?, widescreenOff: Boolean): String =
        if (stored.isNullOrEmpty()) {
            if (widescreenOff) FIT else PRESERVE
        } else {
            normalize(stored)
        }

    /**
     * What `PES17_SCALING` is given: `"fit"` or `"stretch"`; `""` (unset) is the
     * runtime's own default, which is to keep the picture's shape and widen the
     * cameras. The switch is a string rather than a flag so a policy can be
     * added without a second variable to keep in step.
     */
    fun option(value: String?): String = normalize(value).let { if (it == PRESERVE) "" else it }

    /**
     * Whether the title's cameras are widened to the screen's shape
     * (`PES17_ASPECT`, GameActivity's `screenAspect`). Only under [PRESERVE]:
     * [FIT] asks for the 16:9 picture on purpose, and a stretched frame is the
     * panel's shape already, so widening either would undo the choice.
     */
    fun widensCameras(value: String?): Boolean = normalize(value) == PRESERVE

    /** The index of [value] in [VALUES], for the radio group that shows it. */
    fun indexOf(value: String?): Int = VALUES.indexOf(normalize(value)).coerceAtLeast(0)
}

package com.pes2017.recomp

/**
 * How the finished frame is fitted to the screen: Settings > Display > Screen
 * scaling (docs/switches.md, `PES17_SCALING`).
 *
 * - [PRESERVE] keeps the picture's shape, which is what the app has always
 *   done. The game's 16:9 frame is shown as large as fits, centred, the rest of
 *   the panel black; where the screen is *wider* than 16:9 the title's cameras
 *   are widened to it instead (`PES17_ASPECT`), so a phone is filled and a 4:3
 *   tablet has bars above and below rather than a squashed pitch.
 * - [STRETCH] covers the whole panel whatever its shape, so a tablet has no
 *   black bars. The picture is stretched to the screen's aspect: nothing in the
 *   renderer changes resolution, only the destination rectangle of the blit
 *   that puts the finished frame on the screen
 *   (`runtime/gpu/vulkan/frame_geometry.h`).
 *
 * The touch pad does not move with either one: it is laid out in window space
 * ([TouchOverlayView]), never in the frame's, so every control stays under the
 * same thumb and the same finger position. There is no finger-to-picture
 * mapping to keep in step, because the pad sends a controller state, not a
 * screen position (`docs/touch-controls.md`).
 *
 * Kept free of Android types, like [TouchClaims], so the mapping to the
 * runtime's switch can be tested on the host ([ScreenScalingTest]).
 */
object ScreenScaling {

    /** Keep the picture's shape (the default). */
    const val PRESERVE = "preserve"

    /** Stretch the picture over the whole panel. */
    const val STRETCH = "stretch"

    /** The values, in the order Settings lists them. */
    val VALUES = listOf(PRESERVE, STRETCH)

    /** The stored value, or [PRESERVE] for an unset key or a value this build does not know. */
    fun normalize(value: String?): String = if (value == STRETCH) STRETCH else PRESERVE

    /**
     * What `PES17_SCALING` is given: `"stretch"` fills the screen; `""` (unset)
     * is the runtime's own default, which is to keep the picture's shape. The
     * switch is a string rather than a flag so a third policy can be added
     * without a second variable to keep in step.
     */
    fun option(value: String?): String = if (normalize(value) == STRETCH) STRETCH else ""

    /**
     * Whether the title's cameras are widened to the screen's shape
     * (`PES17_ASPECT`, GameActivity's `screenAspect`). Only under [PRESERVE]: a
     * stretched frame is the panel's shape already, and widening it as well
     * would stretch the pitch twice.
     *
     * `widescreenOff` is an install that had the old "Widescreen (fill the
     * screen)" switch turned off ([Prefs.widescreenOff]). That player's picture
     * was 16:9 with bars at the sides, and Preserve has to keep it that way: no
     * aspect is sent, so the presenter letterboxes instead of widening the
     * cameras. The old picture holds until the player chooses a scaling of
     * their own, which drops the old key.
     */
    fun widensCameras(value: String?, widescreenOff: Boolean = false): Boolean =
        normalize(value) == PRESERVE && !widescreenOff

    /** The index of [value] in [VALUES], for the radio group that shows it. */
    fun indexOf(value: String?): Int = VALUES.indexOf(normalize(value)).coerceAtLeast(0)
}

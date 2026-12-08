package com.pes2017.recomp

import android.content.Context

/**
 * The licences this build ships under (P7-T04).
 *
 * The text lives in `assets/licences.txt`, which is checked in beside the
 * components it names: it is the same list a reader of the repository can
 * check against `third_party/` and `LICENSE`. [read] only reads it; nothing is
 * built from a second copy in code.
 *
 * [REQUIRED] is what the page must name for the task to be done, and
 * [FORBIDDEN] is what must never appear in it — the competitor's name was never
 * a component of this app. `LicencesTest` checks both against the asset, so a
 * component added to the build cannot ship unnamed, and a copied list cannot
 * bring a foreign name in.
 */
object Licences {

    /** Where the list lives inside the APK. */
    const val ASSET = "licences.txt"

    /** Every component this build ships, as the page must spell it. */
    val REQUIRED = listOf(
        "PES 2017 ANDROID",
        "GPL-3.0-only",
        "XENONRECOMP",
        "MIT",
        "XENIA-DERIVED SHADER INTERPRETER",
        "BSD-3-Clause",
        "FFMPEG-XENIA",
        "BARLOW FONTS",
        "SIL Open Font License",
        "ANDROIDX",
        "Apache License",
    )

    /** The two things the page must say it does not carry. */
    val NOT_DISTRIBUTED = listOf("not distributed", "not distributed either")

    /** A name that must never be listed as a component of this app. */
    val FORBIDDEN = listOf("pes 2018", "efootball", "1.05")

    /** The list's text, or null when the asset is missing from the APK. */
    fun read(context: Context): String? = try {
        context.assets.open(ASSET).bufferedReader().use { it.readText() }
    } catch (_: Throwable) {
        null
    }
}

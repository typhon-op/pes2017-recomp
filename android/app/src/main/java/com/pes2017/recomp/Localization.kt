package com.pes2017.recomp

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Build
import android.os.LocaleList
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.RequiresApi
import java.util.Locale

/**
 * The eleven languages the app speaks, and the one place the choice is applied.
 *
 * Every screen reads its text through `getString`, so the language is an
 * Android resource qualifier (`values-ar`, `values-fr`, ...) rather than a
 * lookup table in code: the platform picks the right string, lays out Arabic
 * right to left, and shapes its letters.
 *
 * The saved tag in [Prefs] is the authority, and it is applied by wrapping each
 * screen's own context in [wrap] before the screen inflates anything. That is
 * deliberately not left to `AppCompatDelegate.setApplicationLocales`: on
 * Android 13+ that call only reaches the framework `LocaleManager` when an
 * AppCompat delegate is already alive, so the call made from
 * `Application.onCreate` -- before any activity exists -- silently did nothing,
 * and a fresh launch came up in the phone's language instead of the saved one.
 * Wrapping the context works the same way on every API level, in both
 * processes, for every activity and dialog built from it.
 *
 * Android 13+ still gets told the choice through [syncSystemLocale], so the
 * app's language appears (and can be changed) in the system's App languages
 * screen, and a process started without an activity (the game's) resolves its
 * resources the same way.
 *
 * English is the default for a new install, whatever the phone's own language
 * is: the launcher's first screen is in English until the player chooses
 * otherwise (LANGUAGE, under CHECK FOR UPDATES).
 */
object Localization {

    /** English, for an install that has never chosen. */
    const val DEFAULT = "en"

    /** The stored tags, in the order the selector lists them. */
    val TAGS = listOf("en", "ar", "fr", "es", "it", "de", "tr", "ru", "pt", "hi", "id")

    /**
     * A stored value as one of [TAGS], or null when it names no shipped
     * language.
     *
     * The aliases matter: Android's old Indonesian code is `in`, and a value
     * written by an older build or by the system can carry a region
     * (`id-ID`, `pt-BR`, `es-419`). All of them name a language this app has,
     * and matching only the exact tag would have thrown the preference away and
     * written English back on the next start.
     */
    fun normalizeTag(raw: String?): String? {
        val cleaned = raw?.trim()?.replace('_', '-')?.takeIf { it.isNotEmpty() } ?: return null
        TAGS.firstOrNull { it.equals(cleaned, ignoreCase = true) }?.let { return it }
        return when (cleaned.substringBefore('-').lowercase(Locale.ROOT)) {
            // `in` is the legacy ISO code for Indonesian, `id` the current one.
            "in", "id" -> "id"
            "pt" -> "pt"
            "en" -> "en"
            "ar" -> "ar"
            "fr" -> "fr"
            "es" -> "es"
            "it" -> "it"
            "de" -> "de"
            "tr" -> "tr"
            "ru" -> "ru"
            "hi" -> "hi"
            else -> null
        }
    }

    /** [raw] as a supported language, falling back to English. */
    fun tagFor(raw: String?): String = normalizeTag(raw) ?: DEFAULT

    /** The language this install uses; anything unknown falls back to English. */
    fun tagOf(prefs: Prefs): String = tagFor(prefs.language)

    /**
     * The name shown in the selector. Each language names itself, so a player
     * who cannot read the current one can still find their own.
     */
    fun label(tag: String): Int = when (tag) {
        "ar" -> R.string.language_name_ar
        "fr" -> R.string.language_name_fr
        "es" -> R.string.language_name_es
        "it" -> R.string.language_name_it
        "de" -> R.string.language_name_de
        "tr" -> R.string.language_name_tr
        "ru" -> R.string.language_name_ru
        "pt" -> R.string.language_name_pt
        "hi" -> R.string.language_name_hi
        "id" -> R.string.language_name_id
        else -> R.string.language_name_en
    }

    /**
     * European Portuguese is `pt-PT`: a bare `pt` would let Android take a
     * Brazilian values-pt translation from a library, and this app ships only
     * Portugal's.
     */
    fun localeTag(tag: String): String = if (tag == "pt") "pt-PT" else tag

    /**
     * The `values-*` folder qualifier a tag's strings live under, in the form
     * Android's resource table spells it: empty for English's base `values`,
     * `pt-rPT` (region qualifier, `r`) rather than the BCP-47 `pt-PT`.
     */
    fun resourceQualifier(tag: String): String {
        val canonical = normalizeTag(tag) ?: DEFAULT
        return when (canonical) {
            DEFAULT -> ""
            "pt" -> "pt-rPT"
            else -> canonical
        }
    }

    /** The [Locale] for a shipped tag. */
    fun locale(tag: String): Locale = Locale.forLanguageTag(localeTag(normalizeTag(tag) ?: DEFAULT))

    /**
     * [base] with its resource configuration set to the language saved in
     * [Prefs]. Called from an activity's or service's `attachBaseContext`, so
     * the first `getString`, the first inflated layout and every dialog opened
     * from it already resolve in the chosen language.
     */
    fun wrap(base: Context): Context = wrapped(base, tagOf(Prefs(base)))

    /** [base] with its resource configuration set to [tag]. */
    fun wrapped(base: Context, tag: String): Context {
        val locale = locale(tag)
        val configuration = Configuration(base.resources.configuration)
        configuration.setLocale(locale)
        configuration.setLocales(LocaleList.forLanguageTags(locale.toLanguageTag()))
        return base.createConfigurationContext(configuration)
    }

    /** Called once per process start, before any screen exists. */
    fun ensure(prefs: Prefs) {
        val tag = tagOf(prefs)
        if (prefs.language != tag) prefs.language = tag
        // Dates, numbers and any context this app does not wrap follow the
        // chosen language too, in both the launcher's and the game's process.
        Locale.setDefault(locale(tag))
    }

    /**
     * A choice from the selector: saved first, then applied to the screen the
     * player is looking at. The preference is the source of truth for every
     * later screen and every later launch.
     */
    fun select(activity: Activity, prefs: Prefs, tag: String) {
        val chosen = normalizeTag(tag) ?: return
        if (chosen !in TAGS) return
        prefs.language = chosen
        Locale.setDefault(locale(chosen))
        syncSystemLocale(activity, chosen)
        // Rebuild the caller in the new language. On Android 13+ setting the
        // framework locale may also rebuild it; a second rebuild resolves to
        // the same configuration, and doing it here guarantees the visible
        // screen changes even when the system handles the locale late.
        activity.recreate()
    }

    /**
     * Keep Android 13's per-app language in step with [Prefs], so the system
     * applies it to processes that have no activity of their own and shows the
     * same choice in Settings. Returns true when the framework was changed.
     */
    fun syncSystemLocale(activity: Activity, tag: String = tagOf(Prefs(activity))): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return syncFrameworkLocale(activity, tag)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun syncFrameworkLocale(activity: Activity, tag: String): Boolean {
        val manager = activity.getSystemService(android.app.LocaleManager::class.java) ?: return false
        val wanted = LocaleList.forLanguageTags(localeTag(tag))
        if (manager.applicationLocales.toLanguageTags() == wanted.toLanguageTags()) return false
        manager.applicationLocales = wanted
        return true
    }
}

/**
 * Takes the Latin-only type treatment off every label on [this] screen when the
 * layout runs right to left. Three things, all of them ways Arabic text gets
 * cut on screen rather than in the translation:
 *
 *  - **Tracking.** Android applies letter spacing after every glyph, the last
 *    one included, and measures the line with it. In a right-to-left run that
 *    trailing space lands at the head of the line, so a label that fills its
 *    container is clipped there and the first letter of the row is cut off.
 *    Tracking also pulls a joined script's strokes apart, which reads as
 *    disconnected letters rather than a word.
 *  - **All caps.** The capital transformation is meaningful only for the
 *    Latin alphabet, and the transformation method rewrites the string before
 *    shaping; on Arabic it can drop the last glyph of a run. There is nothing
 *    to capitalise in Arabic, so it is turned off rather than left to do
 *    something.
 *  - **Italic.** `sans-serif-condensed` has no Arabic glyphs, so the system
 *    falls back to a Naskh face and *synthesises* the italic by shearing the
 *    whole line. The shear pushes the outer glyphs of a run past the text's
 *    own advances, and the view clips them: the first and last letters lose
 *    their edges. The family and its weight stay; only the skew goes.
 *
 * [PesMenu] applies the same three rules as it builds its rows; this is how the
 * screens whose labels come from layouts (the Main Menu, Settings, the guide)
 * get them, whichever of the shipped languages is selected.
 */
fun Activity.relaxRtlText() {
    if (resources.configuration.layoutDirection != View.LAYOUT_DIRECTION_RTL) return
    val root = window?.decorView ?: return
    root.visitTextViews { view ->
        view.letterSpacing = 0f
        if (view.isAllCaps) view.isAllCaps = false
        val face = view.typeface ?: return@visitTextViews
        if (face.style and Typeface.ITALIC != 0) {
            val weight = if (face.style and Typeface.BOLD != 0) Typeface.BOLD else Typeface.NORMAL
            view.typeface = Typeface.create(face, weight)
        }
    }
}

private fun View.visitTextViews(action: (TextView) -> Unit) {
    if (this is TextView) action(this)
    if (this is ViewGroup) for (index in 0 until childCount) getChildAt(index).visitTextViews(action)
}

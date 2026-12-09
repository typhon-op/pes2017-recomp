package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every supported language carries every string the app asks for.
 *
 * A missing key is not a compile error: Android falls back to English, so a
 * settings page that was never translated looks translated in review and
 * English on the phone. This pins the count on the host, where a missing
 * translation is a failing test instead of a surprise in a menu.
 *
 * It also pins two things aapt2 will not: a format specifier that a translation
 * dropped (an `IllegalFormatConversionException` the moment the page opens) and
 * a key that was put in the wrong file, which is a duplicate-resource error at
 * build time and a silent overwrite at run time.
 *
 * The strings live in more than one file per folder -- `patch_import.xml` has
 * the patch and game-folder screens -- so a folder is read whole.
 */
class TranslationsTest {

    private val res: File = listOf(
        File("src/main/res"),
        File("android/app/src/main/res"),
    ).firstOrNull { it.isDirectory }
        ?: error("cannot find the app's res directory from ${File(".").absolutePath}")

    // Declared before anything that reads them: a field initialiser runs in
    // the order it is written, and the map below is built in one.
    private val entry = Regex("""<string ([^>]+)>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
    private val nameAttr = Regex("""name="([^"]+)""")
    private val placeholder = Regex("""%(\d+)\$([sd])""")

    private val base: Map<String, String> = strings(File(res, "values"))

    /** Every `values-xx` folder that carries translations. */
    private val locales: List<File> = res.listFiles()
        .orEmpty()
        .filter { it.isDirectory && it.name.startsWith("values-") }
        .sortedBy { it.name }

    /**
     * Every string in a `values...` folder, wherever it lives, with the names
     * asserted unique across the folder: one key in two files is the build
     * error this pass produced, and it must not reach a build again.
     */
    private fun strings(folder: File): Map<String, String> {
        val files = folder.listFiles { file -> file.isFile && file.name.endsWith(".xml") }
            .orEmpty()
            .sortedBy { it.name }
        val found = LinkedHashMap<String, String>()
        val names = ArrayList<String>()
        for (file in files) {
            val text = file.readText()
            for (match in entry.findAll(text)) {
                val attrs = match.groupValues[1]
                val name = nameAttr.find(attrs)?.groupValues?.get(1) ?: continue
                names += "${file.name}/$name"
                // `translatable="false"` marks a string that is English on
                // purpose (the debug investigation pages). It is not compared
                // against the translations, and never needs to be one.
                if (attrs.contains("translatable=\"false\"")) continue
                found[name] = match.groupValues[2]
            }
        }
        val duplicated = names.groupBy { it.substringAfter('/') }.filterValues { it.size > 1 }.keys
        assertTrue("the same string is defined twice in ${folder.name}: $duplicated", duplicated.isEmpty())
        return found
    }

    /** `%1$s` / `%2$d`, in order, ignoring the literal `%%`. */
    private fun specifiers(text: String): List<String> =
        placeholder.findAll(text).map { it.groupValues[0] }.sorted().toList()

    @Test
    fun everyLanguageHasEveryString() {
        val missing = HashMap<String, List<String>>()
        for (locale in locales) {
            val translated = strings(locale)
            val absent = base.keys.filterNot(translated::containsKey).sorted()
            if (absent.isNotEmpty()) missing[locale.name] = absent
        }
        assertTrue("untranslated strings by language: $missing", missing.isEmpty())
    }

    @Test
    fun everyLanguageIsSupported() {
        // The languages the settings page offers, in the folders that carry them.
        val offered = setOf("ar", "de", "es", "fr", "hi", "id", "it", "pt-rPT", "ru", "tr")
        assertEquals(offered, locales.map { it.name.removePrefix("values-") }.toSet())
    }

    @Test
    fun noLanguageInventsAStringTheAppNeverAsksFor() {
        for (locale in locales) {
            val extra = strings(locale).keys.filterNot(base::containsKey).sorted()
            assertTrue("unknown strings in ${locale.name}: $extra", extra.isEmpty())
        }
    }

    @Test
    fun aTranslationKeepsThePlaceholdersItFills() {
        val broken = ArrayList<String>()
        for (locale in locales) {
            val translated = strings(locale)
            for ((key, english) in base) {
                val other = translated[key] ?: continue
                if (specifiers(english) != specifiers(other)) {
                    broken += "${locale.name}/$key ${specifiers(english)} -> ${specifiers(other)}"
                }
            }
        }
        assertTrue("format specifiers changed: $broken", broken.isEmpty())
    }

    @Test
    fun theLanguagesTheSettingsPageOffersAreNamedInEveryLanguage() {
        for (key in listOf(
            "language_name_en", "language_name_ar", "language_name_fr",
            "language_name_es", "language_name_it", "language_name_de",
            "language_name_tr", "language_name_ru", "language_name_pt",
            "language_name_hi", "language_name_id",
        )) {
            assertTrue("$key is missing from the base strings", base.containsKey(key))
        }
    }

    // ---------------------------------------------------------------------
    // The language pipeline's resource side.
    // ---------------------------------------------------------------------

    /**
     * English on purpose, in an Indonesian build: every entry here is either a
     * format with nothing to translate, a proper noun or a technical token that
     * must survive as it is (a controller face, a filename, a Vulkan/Android
     * identifier). Anything NOT on this list that still equals its English text
     * is an untranslated interface string, and the test below fails on it.
     */
    private val technicalEnglish = setOf(
        // Formats and values: no words at all.
        "qg_scale_value", "qg_scale_value_applied", "qg_scene_value", "qg_fps_value",
        "aniso_value", "installing", "storage_line", "build_label", "preset_label",
        "left_stick_preset_row", "profile_slot", "profile_default_name", "skill_wheel_sector",
        "patches_patch_installed", "patches_backup_line", "patch_import_summary_source",
        "patch_import_peak_value", "patch_import_progress_unknown", "game_files_source",
        // Proper nouns, product names and file/field identifiers.
        "wordmark_year", "github_link", "button_style_xbox", "driver_section_adreno",
        "driver_section_mali", "source_kind_iso", "hud_cmd", "patches_edit_present",
        "patch_import_summary_patch", "patch_import_system_toggle",
        // Autonyms: each language is listed in its own spelling in every build.
        "language_name_en", "language_name_ar", "language_name_fr", "language_name_es",
        "language_name_it", "language_name_de", "language_name_tr", "language_name_ru",
        "language_name_pt", "language_name_hi", "language_name_id",
        // Loanwords Indonesian uses unchanged in this UI.
        "menu", "qg_preset", "section_rendering", "hud_minimal", "hud_normal",
        "stick_switch_manual", "source_kind_folder",
        // P7-T02: "video" is the Indonesian word itself, in either spelling.
        "background_video",
    )

    /**
     * The folder a tag's resources live in: `values` for English and the
     * qualifier [Localization.localeTag] names otherwise (Portuguese is
     * `pt-rPT`, not `pt`).
     */
    private fun folderFor(tag: String): File {
        val qualifier = Localization.resourceQualifier(tag)
        return if (qualifier.isEmpty()) File(res, "values") else File(res, "values-$qualifier")
    }

    @Test
    fun everyShippedLanguageHasAResourceFolderWithEveryString() {
        for (tag in Localization.TAGS) {
            val folder = folderFor(tag)
            assertTrue("$tag has no res/${folder.name}", folder.isDirectory)
            val translated = strings(folder)
            val absent = base.keys.filterNot(translated::containsKey).sorted()
            assertTrue(
                "$tag is missing ${absent.size} strings: ${absent.take(20)}",
                absent.isEmpty(),
            )
        }
    }

    @Test
    fun theLocaleConfigListsExactlyTheLanguagesTheSelectorOffers() {
        val config = File(res, "xml/locale_config.xml")
        assertTrue("res/xml/locale_config.xml is missing", config.isFile)
        val declared = Regex("""<locale[^>]*android:name="([^"]+)""")
            .findAll(config.readText())
            .map { it.groupValues[1] }
            .toSet()
        val expected = Localization.TAGS.map(Localization::localeTag).toSet()
        assertEquals(
            "locale_config must list the shipped languages or Android 13+ drops the choice",
            expected,
            declared,
        )
    }

    @Test
    fun indonesianHasNoUnexplainedEnglishLeft() {
        val indonesian = strings(File(res, "values-id"))
        val stillEnglish = indonesian
            .filter { (name, text) -> base[name] == text }
            .keys
            .filterNot(technicalEnglish::contains)
            .sorted()
        assertTrue("untranslated Indonesian strings: $stillEnglish", stillEnglish.isEmpty())
    }

    @Test
    fun theTechnicalAllowListOnlyNamesStringsThatStillExist() {
        val unknown = technicalEnglish.filterNot(base::containsKey).sorted()
        assertTrue("allow-list names strings the app no longer has: $unknown", unknown.isEmpty())
    }

    @Test
    fun theScreensThisPassTouchedAreTranslatedEverywhere() {
        // The preview, the sheet's switch, frame pacing and the labels that used
        // to be English in code: a review of them must not land on an English
        // page in a translated build.
        for (key in listOf(
            "left_stick_preview", "left_stick_preview_hint", "left_stick_preview_page_hint",
            "left_stick_preview_size", "left_stick_preview_back", "left_stick_menu",
            "left_stick_feel", "left_stick_curve", "left_stick_deadzone", "left_stick_sprint",
            "frame_pacing_mode", "frame_pacing_hint", "frame_pacing_refresh",
            "section_frame_pacing", "pacing_smooth", "pacing_compatibility",
            "hud_performance_title", "hud_close", "hud_cmd",
            "capture_button", "capture_stop_button",
            "macro_record_button", "macro_stop_button",
            "game_files_title", "game_files_warning", "patch_import_game_files",
            // The first-install page's language row and the install-complete
            // card: a fresh install reads these before anything else exists.
            "install_language_hint", "install_complete_title", "install_complete_hint",
        )) {
            assertTrue("$key is missing from the base strings", base.containsKey(key))
            for (locale in locales) {
                assertTrue(
                    "$key is missing from ${locale.name}",
                    strings(locale).containsKey(key),
                )
            }
        }
    }
}

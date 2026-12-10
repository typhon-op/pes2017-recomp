package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A16: Indonesian is no longer a language of the app.
 *
 * The selector, the alias table, the resource folder and the system locale list
 * must all agree; a saved `id` or `in` from an older install must become English
 * rather than resolve a folder that no longer exists. The title's own files are
 * not part of this: they are not the app's resources.
 */
class LanguageSupportTest {

    private val res: File = listOf(
        File("src/main/res"),
        File("android/app/src/main/res"),
    ).firstOrNull { it.isDirectory }
        ?: error("cannot find the app's res directory from ${File(".").absolutePath}")

    @Test
    fun tenLanguagesAreOfferedAndIndonesianIsNotOne() {
        assertEquals(10, Localization.TAGS.size)
        assertEquals(
            listOf("en", "ar", "fr", "es", "it", "de", "tr", "ru", "pt", "hi"),
            Localization.TAGS,
        )
        assertFalse("id" in Localization.TAGS)
        assertFalse("in" in Localization.TAGS)
    }

    @Test
    fun everyIndonesianCodeResolvesToEnglish() {
        for (raw in listOf("id", "in", "id-ID", "in-ID", "id_id", "ID", " in ")) {
            assertNull(raw, Localization.normalizeTag(raw))
            assertEquals(raw, "en", Localization.tagFor(raw))
        }
    }

    @Test
    fun theIndonesianResourceFolderAndTablesAreGone() {
        assertFalse(File(res, "values-id").exists())
        val tables = File("tools/i18n")
        if (tables.isDirectory) {
            assertFalse(File(tables, "id.tsv").exists())
            assertFalse(File(tables, "id-extra.tsv").exists())
        }
    }

    @Test
    fun theSystemLocaleListIsTheSelectorList() {
        val config = File(res, "xml/locale_config.xml")
        assertTrue("res/xml/locale_config.xml is missing", config.isFile)
        val declared = Regex("""<locale[^>]*android:name="([^"]+)"""")
            .findAll(config.readText())
            .map { it.groupValues[1] }
            .toSet()
        assertEquals(Localization.TAGS.map(Localization::localeTag).toSet(), declared)
        assertFalse("id" in declared)
    }

    @Test
    fun noRemainingLanguageShipsTheIndonesianAutonym() {
        for (folder in res.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("values") }) {
            val text = File(folder, "strings.xml").takeIf { it.isFile }?.readText() ?: continue
            assertFalse(
                "${folder.name} still names the Indonesian language",
                text.contains("language_name_id"),
            )
        }
    }
}

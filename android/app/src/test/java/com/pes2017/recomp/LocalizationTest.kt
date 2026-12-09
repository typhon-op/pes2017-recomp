package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The locale identifiers a saved language can arrive as, and the one canonical
 * tag each becomes.
 *
 * This is the half of the language pipeline that can be tested without a
 * device. It is the half that used to lose a choice: the stored tag was matched
 * exactly against `en, ar, fr, es, ru, pt, hi, id`, so a value like `in` (the
 * legacy ISO code Indonesian is still written with in places), `id-ID` or
 * `pt-BR` did not match, and [Localization.tagOf] answered English and wrote it
 * back. From then on the install was English whatever the selector said.
 */
class LocalizationTest {

    @Test
    fun indonesianIsRecognisedUnderEveryCodeItIsWrittenWith() {
        assertEquals("id", Localization.normalizeTag("id"))
        assertEquals("id", Localization.normalizeTag("in"))
        assertEquals("id", Localization.normalizeTag("id-ID"))
        assertEquals("id", Localization.normalizeTag("in-ID"))
        assertEquals("id", Localization.normalizeTag("ID"))
        assertEquals("id", Localization.normalizeTag(" id "))
        assertEquals("id", Localization.normalizeTag("id_id"))
    }

    @Test
    fun everyShippedLanguageAcceptsItsRegionVariants() {
        for (tag in Localization.TAGS) {
            assertEquals(tag, Localization.normalizeTag(tag))
            assertEquals(tag, Localization.normalizeTag(tag.uppercase()))
        }
        assertEquals("pt", Localization.normalizeTag("pt-BR"))
        assertEquals("pt", Localization.normalizeTag("pt-PT"))
        assertEquals("es", Localization.normalizeTag("es-419"))
        assertEquals("en", Localization.normalizeTag("en-GB"))
        assertEquals("ar", Localization.normalizeTag("ar-EG"))
    }

    @Test
    fun anUnknownValueFallsBackToEnglishWithoutBeingStoredAsItself() {
        assertEquals("en", Localization.tagFor(null))
        assertEquals("en", Localization.tagFor(""))
        assertEquals("en", Localization.tagFor("ja"))
        assertEquals("en", Localization.tagFor("klingon-1"))
        assertNull(Localization.normalizeTag("ja"))
    }

    @Test
    fun englishIsTheDefaultAndEveryTagIsOfferedOnce() {
        assertTrue(Localization.DEFAULT in Localization.TAGS)
        assertEquals(Localization.TAGS.size, Localization.TAGS.toSet().size)
        assertEquals("en", Localization.tagFor(null))
    }

    @Test
    fun portugueseKeepsItsEuropeanQualifierAndTheOthersKeepTheirTag() {
        assertEquals("pt-PT", Localization.localeTag("pt"))
        for (tag in Localization.TAGS.filterNot { it == "pt" }) {
            assertEquals(tag, Localization.localeTag(tag))
        }
    }

    @Test
    fun eachLanguageNamesItsResourceFolderTheWayAndroidSpellsIt() {
        assertEquals("", Localization.resourceQualifier("en"))
        assertEquals("pt-rPT", Localization.resourceQualifier("pt"))
        assertEquals("id", Localization.resourceQualifier("in"))
        assertEquals("ar", Localization.resourceQualifier("ar"))
        assertEquals("hi", Localization.resourceQualifier("hi"))
    }

    @Test
    fun theLocaleActuallyCarriesTheLanguage() {
        assertEquals("id", Localization.locale("id").language)
        // Java normalises the legacy code too: `in` is `id`, never a third locale.
        assertEquals("id", Localization.locale("in").language)
        assertEquals("pt", Localization.locale("pt").language)
        assertEquals("PT", Localization.locale("pt").country)
        assertEquals("ar", Localization.locale("ar").language)
    }

    @Test
    fun everyLanguageNamesItselfWithADistinctLabel() {
        val labels = Localization.TAGS.map { Localization.label(it) }
        assertEquals(Localization.TAGS.size, labels.toSet().size)
        assertTrue(labels.none { it == 0 })
    }
}

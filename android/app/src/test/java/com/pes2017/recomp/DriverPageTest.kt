package com.pes2017.recomp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * UD4/UD8: the Graphics Driver page has one list, one Import, one System row,
 * a family tag per package, and a reason for every refusal. It never shows an
 * imported package as active: "loaded" comes only from the run record (UD5).
 *
 * Robolectric is not a dependency of this project, so this test reads the
 * layout and the activity the way [MainMenuReachabilityTest] reads the menu:
 * every control that is drawn must be found and wired, and the page must not
 * grow a second section or a vendor-specific menu.
 */
class DriverPageTest {

    private val res: File = listOf(
        File("src/main/res"),
        File("android/app/src/main/res"),
    ).firstOrNull { it.isDirectory } ?: error("cannot find res")

    private val sources: File = listOf(
        File("src/main/java/com/pes2017/recomp"),
        File("android/app/src/main/java/com/pes2017/recomp"),
    ).firstOrNull { it.isDirectory } ?: error("cannot find sources")

    private val layout: String = File(res, "layout/activity_driver.xml").readText()
    private val page: String = File(sources, "DriverActivity.kt").readText()
    private val store: String = File(sources, "DriverStore.kt").readText()

    @Test
    fun oneSystemRowOneImportAndOneList() {
        assertTrue("no Import control", layout.contains("@+id/driver_import"))
        assertTrue("no package list", layout.contains("@+id/driver_list"))
        assertTrue("no System row", layout.contains("@+id/driver_current"))
        assertEqualsOnce("one Import control", "@+id/driver_import", layout)
        assertEqualsOnce("one package list", "@+id/driver_list", layout)
        assertFalse("a vendor section returned", page.contains("DriverSections.SECTIONS"))
        assertFalse("a family-specific menu returned", page.contains("TAB_ADRENO") || page.contains("TAB_MALI"))
    }

    @Test
    fun everyControlIsFoundAndWired() {
        val ids = Regex("""@\+id/([A-Za-z0-9_]+)""").findAll(layout).map { it.groupValues[1] }.toSet()
        assertTrue("the layout has no controls", ids.isNotEmpty())
        for (id in ids) {
            assertTrue("DriverActivity does not find $id", page.contains("R.id.$id"))
        }
    }

    @Test
    fun importIsNeverDisabledByFamilyAndDownloadHasAReason() {
        assertTrue("Import is gated by family", !page.contains("import.isEnabled = false"))
        assertTrue("the download hint is missing", layout.contains("@+id/driver_download_hint"))
        assertTrue("no disabled-download reason in code", page.contains("driver_download_hint"))
    }

    @Test
    fun loadedIsOnlyTheRunRecord() {
        // The page asks DriverRunState, which matches the stored `requested`
        // stamp and requires state=custom. An import must not write it.
        assertTrue("the page does not use the run record", page.contains("DriverRunState"))
        assertTrue("DriverStore writes the run record", !store.contains("PES17_DRIVER_STATUS"))
        assertTrue("the status file name is not in the page", page.contains("STATUS_FILE"))
    }

    private fun assertEqualsOnce(what: String, needle: String, text: String) {
        val count = Regex(Regex.escape(needle)).findAll(text).count()
        assertTrue("$what appears $count times", count == 1)
    }
}

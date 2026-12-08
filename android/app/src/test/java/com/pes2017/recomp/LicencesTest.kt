package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The licences page names what this build actually ships (P7-T04).
 *
 * `assets/licences.txt` is the page's only source, so these checks are about the
 * file the player reads: every component that goes into the APK must be named
 * there with its licence, the page must say that neither the game nor a
 * community driver is distributed, and no competitor's name may appear as a
 * component of this app.
 *
 * Pure file checks, so they run on the host with the rest of the suite.
 */
class LicencesTest {

    private val assets: File = listOf(
        File("src/main/assets"),
        File("android/app/src/main/assets"),
    ).firstOrNull { it.isDirectory }
        ?: error("cannot find the app's assets directory from ${File(".").absolutePath}")

    private val text: String = File(assets, Licences.ASSET)
        .also { assertTrue("assets/${Licences.ASSET} is missing", it.isFile) }
        .readText()

    @Test
    fun everyShippedComponentIsNamed() {
        val absent = Licences.REQUIRED.filterNot { text.contains(it, ignoreCase = true) }
        assertTrue("the licences page does not name: $absent", absent.isEmpty())
    }

    @Test
    fun thePageSaysWhatIsNotDistributed() {
        for (phrase in Licences.NOT_DISTRIBUTED) {
            assertTrue("the page does not say \"$phrase\"", text.contains(phrase, ignoreCase = true))
        }
    }

    @Test
    fun noCompetitorIsListedAsAComponent() {
        val found = Licences.FORBIDDEN.filter { text.contains(it, ignoreCase = true) }
        assertEquals("a competitor's name or version is in the licences page: $found", emptyList<String>(), found)
    }

    @Test
    fun theAssetIsNotBundledTwice() {
        // The page reads `assets/licences.txt`; a second copy under res/raw would
        // be a list that can drift from it.
        val raw = File(assets.parentFile, "res/raw/licences.txt")
        assertTrue("a second licences copy exists at ${raw.path}", !raw.exists())
    }
}

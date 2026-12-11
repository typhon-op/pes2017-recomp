package com.pes2017.recomp

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chosen install source across an exit, and what is said when it has gone.
 *
 * A source is written when it is chosen and cleared only by a finished
 * install. A stale or unreadable one is [InstallSource.Restore.GONE], which the
 * screen turns into a message and an open picker -- never into a silent
 * "nothing chosen yet" that leaves the player wondering what happened.
 */
class InstallSourceTest {

    private val folder: File = Files.createTempDirectory("pes-source").toFile()

    // ---- what was stored ---------------------------------------------------

    @Test
    fun aPathIsReadBackAsItWasWritten() {
        val saved = InstallSource.saved(InstallSource.PATH, "/storage/emulated/0/PES2017")
        assertEquals(InstallSource.PATH, saved.kind)
        assertEquals("/storage/emulated/0/PES2017", saved.value)
        assertTrue(saved.present)
    }

    @Test
    fun aDocumentUriIsReadBackWhole() {
        val uri = "content://com.android.externalstorage.documents/document/primary%3ADownload%2FPES.iso"
        val saved = InstallSource.saved(InstallSource.DOCUMENT, uri)
        assertEquals(uri, saved.value)
        assertTrue(saved.present)
    }

    @Test
    fun whitespaceAndAnUnknownKindAreNotASource() {
        assertFalse(InstallSource.saved(InstallSource.PATH, "   ").present)
        assertFalse(InstallSource.saved("something-else", "/games").present)
        assertFalse(InstallSource.saved(null, null).present)
    }

    // ---- restoring ---------------------------------------------------------

    @Test
    fun nothingStoredMeansNothingToRestore() {
        val empty = InstallSource.saved("", "")
        assertEquals(InstallSource.Restore.NOTHING, InstallSource.restore(empty, exists = true))
    }

    @Test
    fun aStoredSourceThatIsStillThereIsReady() {
        val saved = InstallSource.saved(InstallSource.PATH, folder.absolutePath)
        assertEquals(InstallSource.Restore.READY, InstallSource.restore(saved, exists = true))
    }

    @Test
    fun aStoredSourceThatHasGoneIsReportedNotDropped() {
        val saved = InstallSource.saved(InstallSource.PATH, "/storage/emulated/0/PES2017")
        assertEquals(InstallSource.Restore.GONE, InstallSource.restore(saved, exists = false))
    }

    @Test
    fun anExpiredUriIsReportedTheSameWayAsAMissingFolder() {
        val saved = InstallSource.saved(
            InstallSource.TREE,
            "content://com.android.externalstorage.documents/tree/primary%3APES2017",
        )
        assertEquals(InstallSource.Restore.GONE, InstallSource.restore(saved, exists = false))
    }

    // ---- the real filesystem ----------------------------------------------

    @Test
    fun aChosenFolderSurvivesAnExitAndIsStillReadable() {
        val game = File(folder, "PES2017").apply { mkdirs() }
        File(game, "default.xex").writeBytes(byteArrayOf(1, 2, 3))
        // What the screen writes when the folder is picked.
        val saved = InstallSource.saved(InstallSource.PATH, game.absolutePath)
        // What the next launch reads back.
        val read = InstallSource.saved(saved.kind, saved.value)
        assertEquals(
            InstallSource.Restore.READY,
            InstallSource.restore(read, InstallSource.pathExists(read.value)),
        )
        assertTrue(InstallSource.pathExists(game.absolutePath))
    }

    @Test
    fun aFolderDeletedBetweenLaunchesIsGone() {
        val game = File(folder, "gone").apply { mkdirs() }
        val saved = InstallSource.saved(InstallSource.PATH, game.absolutePath)
        game.delete()
        assertFalse(InstallSource.pathExists(saved.value))
        assertEquals(
            InstallSource.Restore.GONE,
            InstallSource.restore(saved, InstallSource.pathExists(saved.value)),
        )
    }
}

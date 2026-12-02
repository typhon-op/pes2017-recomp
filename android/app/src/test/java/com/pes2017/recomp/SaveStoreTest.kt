package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The Save Editor finds the game's saves in the shape the runtime writes them:
 * one content package folder per save (`saves/ML00000000/`) holding the container
 * (`data.bin`, with `data.inf`/`data.png` beside it). The editor used to match the
 * inner file name only, and since that is always `data.bin` it found nothing at
 * all. These checks pin the folder shape, the single-file shape a hand-imported
 * save has, and the files that must never be listed as saves.
 */
class SaveStoreTest {

    private fun folder(name: String = "saves"): File =
        Files.createTempDirectory("pes17-$name").toFile()

    private fun File.with(vararg files: String): File = apply {
        for (path in files) {
            File(this, path).apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(64))
            }
        }
    }

    private fun scan(root: File) = SaveStore.scan(root) { null }

    @Test
    fun optionFileIsItsOwnKind() {
        assertEquals(SaveStore.Kind.EDIT, SaveStore.kindOf("EDIT00000000"))
        assertEquals(SaveStore.Kind.EDIT, SaveStore.kindOf("edit00000000"))
    }

    @Test
    fun masterLeagueAndLegendAreSeparate() {
        assertEquals(SaveStore.Kind.ML, SaveStore.kindOf("ML00000000"))
        assertEquals(SaveStore.Kind.BAL, SaveStore.kindOf("BL00000000"))
        assertEquals(SaveStore.Kind.ML, SaveStore.kindOf("ML01"))
        assertEquals(SaveStore.Kind.BAL, SaveStore.kindOf("BL01"))
    }

    @Test
    fun systemAndUnrelatedFiles() {
        assertEquals(SaveStore.Kind.SYSTEM, SaveStore.kindOf("SYSTEM00000000"))
        assertNull(SaveStore.kindOf("DPFILELIST.BIN"))
        assertNull(SaveStore.kindOf("PES2017.exe"))
        assertNull(SaveStore.kindOf("EDIT00000000.bak"))
    }

    @Test
    fun aSaveIsItsPackageFolderNotTheDataBinInsideIt() {
        val root = folder()
        try {
            root.with(
                "EDIT00000000/data.bin",
                "EDIT00000000/data.inf",
                "EDIT00000000/data.png",
            )
            val found = scan(root)
            assertEquals(SaveStore.Scan.State.SAVES, found.state)
            assertEquals(1, found.entries.size)
            val entry = found.entries[0]
            assertEquals(SaveStore.Kind.EDIT, entry.kind)
            assertEquals("EDIT00000000", entry.displayName)
            assertEquals("data.bin", entry.file.name)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun everyPackageKindIsFound() {
        val root = folder()
        try {
            root.with(
                "ML00000000/data.bin",
                "BL00000000/data.bin",
                "SYSTEM00000000/data.bin",
            )
            val found = scan(root)
            assertEquals(SaveStore.Scan.State.SAVES, found.state)
            assertEquals(
                listOf(SaveStore.Kind.ML, SaveStore.Kind.BAL, SaveStore.Kind.SYSTEM),
                found.entries.map { it.kind },
            )
            assertEquals(
                listOf("ML00000000", "BL00000000", "SYSTEM00000000"),
                found.entries.map { it.displayName },
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aHandImportedSlotFileIsStillASave() {
        val root = folder()
        try {
            root.with("EDIT00000000")
            val found = scan(root)
            assertEquals(SaveStore.Scan.State.SAVES, found.state)
            assertEquals(1, found.entries.size)
            assertEquals(SaveStore.Kind.EDIT, found.entries[0].kind)
            assertEquals("EDIT00000000", found.entries[0].displayName)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun theEditorsCopiesAndTheHalfWrittenSaveAreNotListed() {
        val root = folder()
        try {
            root.with(
                "ML00000000/data.bin",
                "ML00000000/data.bin.before-edit-20260101-120000",
                "ML00000000/data.bin.before-restore-20260101-130000",
                "ML00000000/data.tmp",
            )
            val found = scan(root)
            assertEquals(SaveStore.Scan.State.SAVES, found.state)
            assertEquals(1, found.entries.size)
            assertEquals("data.bin", found.entries[0].file.name)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun theRotatedOutPackageIsNotListed() {
        val root = folder()
        try {
            root.with("ML00000000/data.bin", "ML00000000.bak/data.bin")
            val found = scan(root)
            assertEquals(SaveStore.Scan.State.SAVES, found.state)
            assertEquals(1, found.entries.size)
            assertEquals("ML00000000", found.entries[0].displayName)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun filesThatAreNotSavesAreReportedRatherThanListed() {
        val root = folder()
        try {
            root.with("DATA00000000/data.bin", "notes.txt")
            val found = scan(root)
            assertEquals(SaveStore.Scan.State.NO_SAVES, found.state)
            assertTrue(found.entries.isEmpty())
            assertTrue(found.unrecognised.contains("DATA00000000/data.bin"))
            assertTrue(found.unrecognised.contains("notes.txt"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun anEmptyFolderAndAMissingFolderReadDifferently() {
        val root = folder()
        try {
            assertEquals(SaveStore.Scan.State.EMPTY, scan(root).state)
            val missing = File(root, "not-created")
            assertEquals(SaveStore.Scan.State.MISSING, scan(missing).state)
        } finally {
            root.deleteRecursively()
        }
    }
}

package com.pes2017.recomp

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import java.io.File

/**
 * What the Save Editor lists for a saves folder laid out the way the runtime
 * writes it: one folder per package, the title's own data.bin inside it
 * (runtime/kernel/content.cpp, NtSetInformationFile's rename). The engine is
 * not loaded in a JVM test, so a file's own name has to be enough to place it.
 */
class SaveStoreListTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun packageSave(saves: File, slot: String): File {
        val folder = File(saves, slot).apply { mkdirs() }
        File(folder, "data.bin").writeBytes(ByteArray(16))
        File(folder, "data.inf").writeBytes(ByteArray(4))
        File(folder, "data.png").writeBytes(ByteArray(4))
        return folder
    }

    @Test
    fun theRuntimePackagesAreListed() {
        val files = temp.newFolder("files")
        val saves = File(files, "saves").apply { mkdirs() }
        for (slot in listOf("SYSTEM00000000", "EDIT00000000", "ML00000000", "BL00000000")) {
            packageSave(saves, slot)
        }
        // A save a newer one replaced, and the editor's own copy, are not saves
        // of their own.
        packageSave(saves, "EDIT00000000.bak")
        File(File(saves, "EDIT00000000"), "data.bin.before-edit-20260101-000000")
            .writeBytes(ByteArray(16))

        val context = mock(Context::class.java)
        `when`(context.getExternalFilesDir(null)).thenReturn(files)
        val prefs = mock(Prefs::class.java)
        `when`(prefs.gameDirectory).thenReturn("")

        val entries = SaveStore.list(context, prefs)
        assertEquals(
            setOf("SYSTEM00000000", "EDIT00000000", "ML00000000", "BL00000000"),
            entries.map { it.packageName }.toSet(),
        )
        assertTrue(entries.all { it.file.name == "data.bin" })
        val edit = entries.first { it.packageName == "EDIT00000000" }
        assertEquals(SaveStore.Kind.EDIT, edit.kind)
        assertEquals("EDIT00000000", edit.display)
        assertEquals(SaveStore.Kind.ML, entries.first { it.packageName == "ML00000000" }.kind)
        assertEquals(SaveStore.Kind.BAL, entries.first { it.packageName == "BL00000000" }.kind)
        assertEquals(SaveStore.Kind.SYSTEM, entries.first { it.packageName == "SYSTEM00000000" }.kind)
    }

    @Test
    fun aLooseSaveFileIsStillListed() {
        val files = temp.newFolder("files")
        val saves = File(files, "saves").apply { mkdirs() }
        File(saves, "EDIT00000000").writeBytes(ByteArray(16))

        val context = mock(Context::class.java)
        `when`(context.getExternalFilesDir(null)).thenReturn(files)
        val prefs = mock(Prefs::class.java)
        `when`(prefs.gameDirectory).thenReturn("")

        val entries = SaveStore.list(context, prefs)
        assertEquals(1, entries.size)
        assertEquals(SaveStore.Kind.EDIT, entries[0].kind)
        assertEquals("EDIT00000000", entries[0].display)
    }
}

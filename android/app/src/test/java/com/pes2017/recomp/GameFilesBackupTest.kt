package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Game Files Backup / Restore, on a plain directory.
 *
 * What is checked is the part that has to be safe on a phone: a complete
 * manifest, an interrupted backup that cannot be restored, a damaged or
 * missing file caught before anything is written, and a restore that never
 * deletes a game file the backup does not name.
 */
class GameFilesBackupTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun game(name: String = "game"): File {
        val root = temp.newFolder(name)
        File(root, "default.xex").writeText("xex-bytes")
        File(root, "dt00_x36.cpk").writeText("cpk-zero")
        File(root, "dt10_x36.cpk").writeText("cpk-ten")
        File(root, "nxeart").writeText("art")
        File(root, "data").mkdirs()
        File(root, "data/kit.bin").writeText("kit")
        // The app's own patch bookkeeping is not part of an install's backup.
        File(root, "patch-backups/game/old.bin").apply { parentFile!!.mkdirs() }.writeText("old")
        return root
    }

    private fun backupStore(): Pair<File, GameFilesBackup.FileStore> {
        val dir = temp.newFolder("backup")
        return dir to GameFilesBackup.FileStore(dir)
    }

    @Test
    fun aBackupCopiesEveryGameFileAndSkipsTheAppsOwnFolders() {
        val game = game()
        val (dir, store) = backupStore()
        val manifest = GameFilesBackup.backup(game, store)

        assertTrue(File(dir, "default.xex").isFile)
        assertTrue(File(dir, "data/kit.bin").isFile)
        assertFalse(File(dir, "patch-backups/game/old.bin").exists())
        assertEquals(5, manifest.files.size)
        assertEquals(manifest.files.sumOf { it.size }, manifest.totalBytes)
        assertEquals("xex-bytes", File(dir, "default.xex").readText())

        // The manifest is present, readable, and names the same files.
        val read = GameFilesBackup.readManifest(store)
        assertNotNull(read)
        assertEquals(GameFilesBackup.VERSION, read!!.version)
        assertEquals(manifest.files.map { it.path }, read.files.map { it.path })
        assertEquals(manifest.files.map { it.sha256 }, read.files.map { it.sha256 })
        assertTrue(read.files.any { it.path == "default.xex" })
    }

    @Test
    fun anInterruptedBackupCannotBeRestored() {
        val game = game()
        val dir = temp.newFolder("partial")
        val inner = GameFilesBackup.FileStore(dir)
        // Let the first file through, then fail: no manifest may be left.
        val failing = object : GameFilesBackup.Store by inner {
            var writes = 0
            override fun openWrite(path: String): OutputStream? {
                writes++
                return if (writes == 2) null else inner.openWrite(path)
            }
        }
        try {
            GameFilesBackup.backup(game, failing)
            fail("a write failure must fail the backup")
        } catch (_: IOException) {
        }
        assertNull(GameFilesBackup.readManifest(inner))
        assertNull(GameFilesBackup.readManifest(GameFilesBackup.FileStore(dir)))
    }

    @Test
    fun aFolderThatIsNotAnInstallIsRefusedBeforeAnythingIsWritten() {
        val empty = temp.newFolder("empty")
        val (_, store) = backupStore()
        try {
            GameFilesBackup.backup(empty, store)
            fail("a folder without default.xex must be refused")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("not an installed game folder"))
        }
        assertNull(GameFilesBackup.readManifest(store))
    }

    @Test
    fun validateCatchesAMissingWrongSizedOrDamagedFile() {
        val game = game()
        val (dir, store) = backupStore()
        val manifest = GameFilesBackup.backup(game, store)

        assertEquals(5, GameFilesBackup.validate(store, manifest))

        val missing = File(dir, "nxeart").apply { delete() }
        try {
            GameFilesBackup.validate(store, manifest)
            fail("a missing file must be reported")
        } catch (e: GameFilesBackup.BackupException) {
            assertTrue(e.message!!, e.message!!.contains("missing"))
        }
        missing.writeText("art")

        val cpk = File(dir, "dt00_x36.cpk")
        cpk.writeText("cpk-zero-but-longer")
        try {
            GameFilesBackup.validate(store, manifest)
            fail("a wrong size must be reported")
        } catch (e: GameFilesBackup.BackupException) {
            assertTrue(e.message!!, e.message!!.contains("wrong size"))
        }
        cpk.writeText("cpk-XXXX")      // same length as cpk-zero, different bytes
        try {
            GameFilesBackup.validate(store, manifest)
            fail("a damaged file must be reported")
        } catch (e: GameFilesBackup.BackupException) {
            assertTrue(e.message!!, e.message!!.contains("damaged"))
        }
    }

    @Test
    fun restorePutsTheBackupBackAndLeavesFilesItDoesNotNameAlone() {
        val game = game()
        val (_, store) = backupStore()
        val manifest = GameFilesBackup.backup(game, store)
        GameFilesBackup.validate(store, manifest)

        File(game, "default.xex").writeText("damaged")
        File(game, "dt00_x36.cpk").delete()
        File(game, "loose-after-backup.bin").writeText("keep me")

        assertEquals(5, GameFilesBackup.restore(game, store, manifest, validated = true))

        assertEquals("xex-bytes", File(game, "default.xex").readText())
        assertEquals("cpk-zero", File(game, "dt00_x36.cpk").readText())
        assertEquals("keep me", File(game, "loose-after-backup.bin").readText())
        // No temporary file is left behind.
        assertFalse(File(game, "default.xex.pes17-restore").exists())
    }

    @Test
    fun restoreRechecksTheBytesAndDoesNotReplaceATargetWithADamagedCopy() {
        val game = game()
        val (dir, store) = backupStore()
        val manifest = GameFilesBackup.backup(game, store)
        GameFilesBackup.validate(store, manifest)

        // The backup goes bad after the check, between confirmation and writing.
        File(dir, "default.xex").writeText("evil")
        File(game, "default.xex").writeText("the-game-on-the-phone")
        try {
            GameFilesBackup.restore(game, store, manifest, validated = true)
            fail("a changed backup must fail the copy")
        } catch (e: GameFilesBackup.BackupException) {
            assertTrue(e.message!!, e.message!!.contains("damaged"))
        }
        assertEquals("the-game-on-the-phone", File(game, "default.xex").readText())
        assertFalse(File(game, "default.xex.pes17-restore").exists())
    }

    @Test
    fun aManifestWithoutTheExecutableIsNotABackup() {
        val text = """
            {"version":1,"createdAt":1,"gameFolder":"/x","files":[
              {"path":"dt00_x36.cpk","size":1,"sha256":"${"0".repeat(64)}"}
            ]}
        """.trimIndent()
        assertNull(GameFilesBackup.parseManifest(text))
        val good = """
            {"version":1,"createdAt":1,"gameFolder":"/x","files":[
              {"path":"default.xex","size":1,"sha256":"${"0".repeat(64)}"}
            ]}
        """.trimIndent()
        assertNotNull(GameFilesBackup.parseManifest(good))
    }

    @Test
    fun pathsThatCouldLeaveTheFolderAreRefused() {
        for (bad in listOf("../evil", "/etc/passwd", "a/../../b", "C:/x", "..\\evil", "", ".")) {
            assertNull("'$bad' must be refused", GameFilesBackup.safePath(bad))
        }
        assertEquals("default.xex", GameFilesBackup.safePath("./default.xex"))
        assertEquals("data/kit.bin", GameFilesBackup.safePath("data\\kit.bin"))
        val traversal = """
            {"version":1,"createdAt":1,"gameFolder":"/x","files":[
              {"path":"../default.xex","size":1,"sha256":"${"0".repeat(64)}"}
            ]}
        """.trimIndent()
        assertNull(GameFilesBackup.parseManifest(traversal))
    }

    @Test
    fun anEmptyOrForeignManifestIsNotABackup() {
        val (_, store) = backupStore()
        assertNull(GameFilesBackup.readManifest(store))
        File((store as GameFilesBackup.FileStore).root, GameFilesBackup.MANIFEST).writeText("{}")
        assertNull(GameFilesBackup.readManifest(store))
        File(store.root, GameFilesBackup.MANIFEST).writeText("not json")
        assertNull(GameFilesBackup.readManifest(store))
    }

    @Test
    fun progressCountsEveryFileAndItsBytes() {
        val game = game()
        val (_, store) = backupStore()
        val seen = ArrayList<GameFilesBackup.Progress>()
        val manifest = GameFilesBackup.backup(game, store) { seen += it }
        assertEquals(5, seen.size)
        assertEquals(5, seen.last().done)
        assertEquals(5, seen.last().total)
        assertEquals(manifest.totalBytes, seen.last().bytes)
        assertTrue(seen.all { it.phase == GameFilesBackup.Phase.WRITING })

        val checked = ArrayList<GameFilesBackup.Progress>()
        GameFilesBackup.validate(store, manifest) { checked += it }
        assertEquals(5, checked.size)
        assertTrue(checked.all { it.phase == GameFilesBackup.Phase.CHECKING })
    }

    @Test
    fun theFileStoreItselfRoundTripsAndRefusesNothingItShouldNot() {
        val root = temp.newFolder("plain")
        val store = GameFilesBackup.FileStore(root)
        store.openWrite("a/b.txt")!!.use { it.write("hello".toByteArray()) }
        assertEquals(5L, store.size("a/b.txt"))
        assertTrue(store.list().contains("a/b.txt"))
        assertEquals("hello", store.openRead("a/b.txt")!!.bufferedReader().readText())
        assertTrue(store.delete("a/b.txt"))
        assertFalse(File(root, "a/b.txt").exists())
        assertEquals(-1L, store.size("a/b.txt"))
        assertNull(store.openRead("a/b.txt"))
    }

    /** A store that hands out a stream the test controls, for the failing-write case. */
    private class FailingStream : OutputStream() {
        override fun write(b: Int) = throw IOException("full")
    }
}

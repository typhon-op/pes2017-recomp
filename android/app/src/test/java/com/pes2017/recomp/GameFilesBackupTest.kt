package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest

/**
 * Settings > Game files > BACK UP GAME FILES…: what [GameFilesBackup] promises
 * before it is wired to Android's picker.
 *
 * The two rules a backup has to keep are that the game folder is only ever read
 * and that the copy is the folder, not a sample of it -- names, subfolders and
 * bytes. Cancellation and an unreadable file are checked here too, because on a
 * phone those are the paths that leave a half-written backup behind.
 *
 * A sink that writes to an ordinary folder stands in for the tree URI the page
 * uses, so none of this needs a device: the Storage Access Framework part is
 * [GameFilesTreeSink], which is a dozen lines of `DocumentsContract` calls.
 */
class GameFilesBackupTest {

    /** The destination as plain files: what [GameFilesTreeSink] does through SAF, without SAF. */
    private class FolderSink(private val root: File) : GameFilesBackup.Sink {
        val created = ArrayList<String>()

        override fun directory(path: String) {
            created += "d $path"
            File(root, path).mkdirs()
        }

        override fun write(path: String): OutputStream {
            created += "f $path"
            val file = File(root, path)
            file.parentFile?.mkdirs()
            return file.outputStream()
        }
    }

    private fun game(build: File.() -> Unit): File =
        Files.createTempDirectory("pes17-game").toFile().apply {
            build()
            deleteOnExit()
        }

    private fun text(file: File, content: String) {
        file.parentFile?.mkdirs()
        file.writeText(content)
    }

    @Test
    fun theFolderNameIsTheDateThePlayerReadsInAFileManager() {
        val name = GameFilesBackup.folderName(0L)
        assertTrue("name was $name", Regex("^PES2017_GameFiles_Backup_\\d{4}-\\d\\d-\\d\\d_\\d\\d-\\d\\d$").matches(name))
        // Two backups a minute apart are two folders, which is the point of the stamp.
        assertFalse(GameFilesBackup.folderName(0L) == GameFilesBackup.folderName(60_000L))
    }

    @Test
    fun thePlanWalksEverySubfolderAndCountsWhatWillBeCopied() {
        val game = game {
            text(File(this, "default.xex"), "xex")
            text(File(this, "data/pack.bin"), "12345")
            text(File(this, "data/deep/pack2.bin"), "1234567")
            File(this, "data/empty").mkdirs()
        }
        val plan = GameFilesBackup.plan(game)
        assertEquals(3, plan.files)
        assertEquals(3L + 5L + 7L, plan.bytes)
        val paths = plan.entries.map { it.path }.toSet()
        assertTrue("names are relative and use /: $paths", "data/pack.bin" in paths)
        assertTrue("$paths", "data/deep/pack2.bin" in paths)
        assertTrue("an empty folder is still a folder: $paths", "data/empty" in paths)
        assertFalse("the folder itself is not an entry", "" in paths)
        assertEquals("data, data/empty and data/deep", 3, plan.folders)
    }

    @Test
    fun anEmptyGameFolderPlansNothingSoThePageCanRefuseIt() {
        val game = game { }
        val plan = GameFilesBackup.plan(game)
        assertEquals(0, plan.files)
        assertEquals(0L, plan.bytes)
        assertTrue(plan.entries.isEmpty())
    }

    @Test
    fun theCopyIsTheFolderWithItsNamesAndItsBytes() {
        val game = game {
            text(File(this, "default.xex"), "the executable")
            text(File(this, "data/pack.bin"), "a pack")
            text(File(this, "data/deep/kit.dds"), "a texture")
            File(this, "saves").mkdirs()
        }
        val out = Files.createTempDirectory("pes17-backup").toFile().apply { deleteOnExit() }
        val plan = GameFilesBackup.plan(game)
        val copied = GameFilesBackup.copy(plan, FolderSink(out))

        assertEquals(3, copied)
        assertEquals(
            listOf("data/deep/kit.dds", "data/pack.bin", "default.xex"),
            out.walkTopDown().filter { it.isFile }.map { it.relativeTo(out).invariantSeparatorsPath }.sorted().toList(),
        )
        assertEquals("the executable", File(out, "default.xex").readText())
        assertEquals("a pack", File(out, "data/pack.bin").readText())
        assertEquals("a texture", File(out, "data/deep/kit.dds").readText())
        assertTrue("the empty folder is recreated", File(out, "saves").isDirectory)
    }

    @Test
    fun theBackupIsReadOnlyOnTheGameFolder() {
        val game = game {
            text(File(this, "a.bin"), "aaa")
            text(File(this, "sub/b.bin"), "bbb")
        }
        fun snapshot(): List<String> = game.walkTopDown().filter { it.isFile }
            .map { "${it.relativeTo(game).invariantSeparatorsPath}:${it.length()}:${it.lastModified()}" }
            .sorted().toList()
        val before = snapshot()
        val out = Files.createTempDirectory("pes17-backup").toFile().apply { deleteOnExit() }
        GameFilesBackup.copy(GameFilesBackup.plan(game), FolderSink(out))
        assertEquals(before, snapshot())
        assertTrue("nothing was moved out of the game folder", File(game, "sub/b.bin").isFile)
    }

    @Test
    fun cancellingStopsBetweenBuffersAndLeavesTheGameFolderAlone() {
        val game = game {
            text(File(this, "first.bin"), "1")
            text(File(this, "second.bin"), "2")
            text(File(this, "third.bin"), "3")
        }
        val out = Files.createTempDirectory("pes17-backup").toFile().apply { deleteOnExit() }
        var seen = 0
        val sink = FolderSink(out)
        val error = runCatching {
            GameFilesBackup.copy(
                GameFilesBackup.plan(game),
                sink,
                isCancelled = { seen >= 1 },
                onProgress = { _, _ -> seen++ },
            )
        }.exceptionOrNull()
        assertTrue("cancel is its own exception, not a failure: $error", error is GameFilesBackup.Cancelled)
        assertTrue("at most the first file was written", File(out, "first.bin").isFile)
        assertFalse("nothing after the cancel was written", File(out, "third.bin").exists())
        assertEquals("3", File(game, "third.bin").readText())
    }

    @Test
    fun foldersAreCreatedBeforeTheFilesThatGoInThem() {
        val game = game { text(File(this, "a/b/deep.bin"), "x") }
        val out = Files.createTempDirectory("pes17-backup").toFile().apply { deleteOnExit() }
        val sink = FolderSink(out)
        GameFilesBackup.copy(GameFilesBackup.plan(game), sink)
        val firstFile = sink.created.indexOfFirst { it.startsWith("f ") }
        val lastFolder = sink.created.indexOfLast { it.startsWith("d ") }
        assertTrue("folders first: ${sink.created}", lastFolder < firstFile)
        assertTrue("a folder per level: ${sink.created}", "d a/b" in sink.created)
    }

    @Test
    fun anUnreadableFolderStopsThePlanBeforeAnyFileIsCopied() {
        val game = game {
            text(File(this, "ok.bin"), "ok")
            File(this, "locked").mkdirs()
            text(File(this, "locked/inside.bin"), "hidden")
        }
        val locked = File(game, "locked")
        Files.setPosixFilePermissions(locked.toPath(), PosixFilePermissions.fromString("---------"))
        try {
            if (locked.canRead()) {
                // A privileged runner (root) reads it anyway: nothing to assert.
                return
            }
            val out = Files.createTempDirectory("pes17-backup").toFile().apply { deleteOnExit() }
            val sink = FolderSink(out)
            val error = runCatching { GameFilesBackup.plan(game) }.exceptionOrNull()
            assertTrue("the plan fails: $error", error is IOException)
            assertTrue(
                "and it names the file: ${error?.message}",
                error?.message?.contains("locked") == true,
            )
            assertTrue("nothing was written", sink.created.isEmpty())
            assertFalse(File(out, "ok.bin").exists())
        } finally {
            Files.setPosixFilePermissions(locked.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))
        }
    }

    @Test
    fun aLargeFileIsCopiedWholeAndInPieces() {
        // Bigger than the copy buffer, so the streaming path is the one used.
        val bytes = ByteArray(8 * 1024 * 1024) { (it % 251).toByte() }
        val game = game {
            File(this, "big.bin").outputStream().use { it.write(bytes) }
        }
        val out = Files.createTempDirectory("pes17-backup").toFile().apply { deleteOnExit() }
        var reports = 0
        GameFilesBackup.copy(GameFilesBackup.plan(game), FolderSink(out), onProgress = { _, _ -> reports++ })
        val digest = MessageDigest.getInstance("SHA-256")
        assertEquals(
            digest.digest(out.resolve("big.bin").readBytes()).joinToString("") { "%02x".format(it) },
            digest.digest(bytes).joinToString("") { "%02x".format(it) },
        )
        assertTrue("progress was reported while the file was written: $reports", reports >= 1)
    }
}

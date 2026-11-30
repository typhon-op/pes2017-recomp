package com.pes2017.recomp

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Settings > Game files > BACK UP GAME FILES…: a copy of the game folder the
 * player chose, written into a folder they pick through Android's own picker.
 *
 * It is a backup and nothing else: the game folder is only ever read, so a
 * failed, cancelled or full backup leaves the game exactly as it was. The
 * destination gets one folder named after [folderName] holding the game
 * folder's own files, names and subdirectories, so putting them back is a copy
 * the other way round.
 *
 * The work is split so most of it can be checked without a device: [plan] walks
 * the folder and reports every entry (so an unreadable file fails before
 * anything is written), and [copy] streams the files into a [Sink] the Android
 * side implements over a tree URI. A file is moved [BUFFER] bytes at a time, so
 * a multi-gigabyte pack costs no more memory than a small one, and the copy
 * stops at [copy]'s `isCancelled` between buffers rather than after a whole
 * file.
 */
object GameFilesBackup {

    /** The name every backup folder starts with. */
    const val PREFIX = "PES2017_GameFiles_Backup_"

    /** How much is moved at a time: cheap for the storage, harmless to the heap. */
    private const val BUFFER = 256 * 1024

    /** How often [copy] reports progress inside one large file. */
    private const val PROGRESS_MS = 100L

    /** One file or folder, by its path inside the game folder, with `/` between names. */
    data class Entry(val path: String, val size: Long, val directory: Boolean)

    /** What a backup would copy: [root], every entry in walk order, its bytes and its file count. */
    data class Plan(val root: File, val entries: List<Entry>, val bytes: Long, val files: Int) {
        val folders: Int get() = entries.size - files
    }

    /** The player stopped the copy ([copy] throws this so the caller can tell it from a failure). */
    class Cancelled : IOException("cancelled")

    /**
     * The backup folder's name, e.g. `PES2017_GameFiles_Backup_2026-11-30_16-05`.
     * Minutes rather than seconds because that is what a player reads in a file
     * manager; a second backup inside the same minute gets a suffix from the
     * system picker instead of overwriting the first.
     */
    fun folderName(now: Long = System.currentTimeMillis()): String =
        PREFIX + SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date(now))

    /**
     * Walks [game] without following links out of it, and fails with the file's
     * own path if one cannot be read: a backup that silently skipped a pack
     * would be worse than one that refused to start. The game folder itself is
     * not an entry -- the destination folder stands for it.
     */
    fun plan(game: File): Plan {
        if (!game.isDirectory) throw IOException("not a folder: ${game.absolutePath}")
        val base = game.toPath().toAbsolutePath().normalize()
        val entries = ArrayList<Entry>()
        var bytes = 0L
        var files = 0
        Files.walkFileTree(
            base,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (dir != base) entries += Entry(relative(base, dir), 0L, true)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    // A link is not the game's own file, and walking one can
                    // leave the folder or come back to it for ever.
                    if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                    entries += Entry(relative(base, file), attrs.size(), false)
                    bytes += attrs.size()
                    files++
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, error: IOException): FileVisitResult =
                    throw IOException("cannot read ${relative(base, file)}: ${error.message}")
            },
        )
        return Plan(game, entries, bytes, files)
    }

    /**
     * Writes every entry of [plan] into [sink], folders first so a file never
     * arrives before its folder. Returns the number of files written.
     *
     * [isCancelled] is asked between buffers and between files; when it answers
     * true this throws [Cancelled] and what was already written stays, which is
     * what the settings page tells the player.
     */
    fun copy(
        plan: Plan,
        sink: Sink,
        isCancelled: () -> Boolean = { false },
        onProgress: (bytes: Long, files: Int) -> Unit = { _, _ -> },
    ): Int {
        plan.entries.filter { it.directory }.forEach { sink.directory(it.path) }
        var done = 0L
        var files = 0
        var lastReport = 0L
        val buffer = ByteArray(BUFFER)
        for (entry in plan.entries) {
            if (entry.directory) continue
            if (isCancelled()) throw Cancelled()
            File(plan.root, entry.path).inputStream().use { source ->
                sink.write(entry.path).use { target ->
                    while (true) {
                        if (isCancelled()) throw Cancelled()
                        val read = source.read(buffer)
                        if (read <= 0) break
                        target.write(buffer, 0, read)
                        done += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= PROGRESS_MS) {
                            lastReport = now
                            onProgress(done, files)
                        }
                    }
                }
            }
            files++
            onProgress(done, files)
        }
        return files
    }

    /** Where a backup is written: the Android side wraps a picked folder in this. */
    interface Sink {
        /** Makes [path] (and its parents, in walk order) exist. */
        fun directory(path: String)

        /** Opens [path] for writing, replacing what a previous run of the same backup left. */
        fun write(path: String): OutputStream
    }

    private fun relative(base: Path, path: Path): String =
        base.relativize(path).toString().replace(File.separatorChar, '/')
}

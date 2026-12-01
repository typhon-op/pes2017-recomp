package com.pes2017.recomp

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Back up and restore the installed game files.
 *
 * A backup is a copy of the game folder plus a manifest that names every file
 * with its size and SHA-256. The manifest is written last, so an interrupted
 * backup is not restorable: there is no guess about a half-written .cpk.
 * Restore validates every entry against the manifest before it writes
 * anything, and each file goes to a temporary name beside its target and is
 * renamed over it only after its hash matches. The game folder's files that the
 * backup does not name are left alone.
 *
 * [Store] is a folder abstraction so the same logic runs on a plain directory
 * (the tests, and the app's own storage) and on a Storage Access Framework tree
 * (the player's chosen folder). The game folder itself is always a real path:
 * the runtime opens it by path.
 */
object GameFilesBackup {

    /** The subfolder created in the player's chosen folder. */
    const val FOLDER = "PES2017 Game Files"

    /** The manifest's name inside [FOLDER]. */
    const val MANIFEST = "pes17-game-backup.json"

    const val VERSION = 1

    /** Files the app itself keeps beside the game, never part of a game backup. */
    private val OWN_FOLDERS = setOf("patch-backups", "patch-staging")

    /** The executable the runtime checks; a folder without it is not an install. */
    const val XEX = "default.xex"

    /** One file in the manifest. */
    data class Entry(val path: String, val size: Long, val sha256: String)

    /** What a backup holds. */
    data class Manifest(
        val version: Int,
        val createdAt: Long,
        val gameFolder: String,
        val files: List<Entry>,
    ) {
        val totalBytes: Long get() = files.sumOf { it.size }
    }

    enum class Phase { CHECKING, WRITING }

    data class Progress(val phase: Phase, val done: Int, val total: Int, val bytes: Long)

    /** A folder a backup is read from or written to. */
    interface Store {
        /** Every file in the folder, as relative paths. */
        fun list(): List<String>

        /** The file's length, or -1 when it does not exist. */
        fun size(path: String): Long

        fun openRead(path: String): InputStream?

        /** Creates the folders needed for [path] and truncates or creates the file. */
        fun openWrite(path: String): OutputStream?

        fun delete(path: String): Boolean
    }

    /** One game file to back up. */
    data class Item(val file: File, val path: String, val size: Long)

    /**
     * The files an install is made of: everything under the game folder except
     * the app's own patch bookkeeping. Reads only, sorted so a manifest is
     * deterministic.
     */
    fun collect(game: File): List<Item> {
        val root = game.absoluteFile
        val items = ArrayList<Item>()
        root.walkTopDown()
            .maxDepth(12)
            .onEnter { dir -> dir == root || dir.name.lowercase(Locale.US) !in OWN_FOLDERS }
            .filter { it.isFile }
            .forEach { file ->
                val path = runCatching {
                    file.relativeTo(root).invariantSeparatorsPath
                }.getOrNull() ?: return@forEach
                if (safePath(path) != path) return@forEach
                items += Item(file, path, file.length())
            }
        return items.sortedBy { it.path.lowercase(Locale.US) }
    }

    /** Whether [game] looks like an installed game folder. */
    fun isInstall(game: File): Boolean = game.isDirectory && File(game, XEX).isFile

    /**
     * Copies every game file into [store] and writes the manifest last.
     *
     * The game folder is only read. [game] must be an install; an empty or
     * foreign folder is refused before anything is written.
     */
    fun backup(
        game: File,
        store: Store,
        progress: (Progress) -> Unit = {},
    ): Manifest {
        if (!isInstall(game)) throw IOException("not an installed game folder: $game")
        val items = collect(game)
        if (items.none { it.path.equals(XEX, ignoreCase = true) }) {
            throw IOException("$XEX is missing")
        }
        // No manifest means no restorable backup, even if the copy below fails.
        store.delete(MANIFEST)
        val entries = ArrayList<Entry>(items.size)
        var done = 0
        var bytes = 0L
        for (item in items) {
            val digest = MessageDigest.getInstance("SHA-256")
            val out = store.openWrite(item.path)
                ?: throw IOException("cannot write ${item.path} into the backup folder")
            out.buffered().use { output ->
                item.file.inputStream().buffered().use { input ->
                    val buffer = ByteArray(1 shl 20)
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                }
            }
            entries += Entry(item.path, item.size, hex(digest.digest()))
            done++
            bytes += item.size
            progress(Progress(Phase.WRITING, done, items.size, bytes))
        }
        val manifest = Manifest(VERSION, System.currentTimeMillis(), game.absolutePath, entries)
        val out = store.openWrite(MANIFEST)
            ?: throw IOException("cannot write the backup manifest")
        out.buffered().use { it.write(manifestText(manifest).toByteArray(Charsets.UTF_8)) }
        return manifest
    }

    /** The manifest in [store], or null when there is none or it is not one of ours. */
    fun readManifest(store: Store): Manifest? {
        val input = store.openRead(MANIFEST) ?: return null
        val text = input.buffered().use { it.readBytes().toString(Charsets.UTF_8) }
        return parseManifest(text)
    }

    fun parseManifest(text: String): Manifest? {
        return try {
            val root = JSONObject(text)
            if (root.optInt("version") != VERSION) return null
            val folder = root.optString("gameFolder", "")
            val array = root.optJSONArray("files") ?: return null
            val files = ArrayList<Entry>(array.length())
            for (i in 0 until array.length()) {
                val entry = array.optJSONObject(i) ?: return null
                val path = entry.optString("path", "")
                if (safePath(path) != path) return null
                val size = entry.optLong("size", -1L)
                val sha = entry.optString("sha256", "")
                if (size < 0L || sha.length != 64) return null
                files += Entry(path, size, sha.lowercase(Locale.US))
            }
            if (files.isEmpty()) return null
            if (files.none { it.path.equals(XEX, ignoreCase = true) }) return null
            Manifest(VERSION, root.optLong("createdAt", 0L), folder, files)
        } catch (_: Throwable) {
            null
        }
    }

    fun manifestText(manifest: Manifest): String {
        val files = JSONArray()
        for (entry in manifest.files) {
            files.put(
                JSONObject()
                    .put("path", entry.path)
                    .put("size", entry.size)
                    .put("sha256", entry.sha256),
            )
        }
        return JSONObject()
            .put("version", manifest.version)
            .put("createdAt", manifest.createdAt)
            .put("gameFolder", manifest.gameFolder)
            .put("files", files)
            .toString(2)
    }

    /**
     * Checks every entry before a restore writes anything: the file is there,
     * its size is the recorded one and its SHA-256 matches. Returns the number
     * of files checked; throws [BackupException] naming the first bad entry.
     */
    fun validate(
        store: Store,
        manifest: Manifest,
        progress: (Progress) -> Unit = {},
    ): Int {
        val missing = mutableListOf<String>()
        val wrongSize = mutableListOf<String>()
        val damaged = mutableListOf<String>()
        var done = 0
        var bytes = 0L
        for (entry in manifest.files) {
            val size = store.size(entry.path)
            when {
                size < 0L -> missing += entry.path
                size != entry.size -> wrongSize += entry.path
                else -> {
                    val actual = store.openRead(entry.path)?.let { input ->
                        sha256(input)
                    }
                    if (actual != entry.sha256) damaged += entry.path
                }
            }
            done++
            bytes += entry.size
            progress(Progress(Phase.CHECKING, done, manifest.files.size, bytes))
        }
        if (missing.isNotEmpty()) throw BackupException("missing from the backup: ${missing.joinToString(", ")}")
        if (wrongSize.isNotEmpty()) throw BackupException("wrong size in the backup: ${wrongSize.joinToString(", ")}")
        if (damaged.isNotEmpty()) throw BackupException("damaged file in the backup: ${damaged.joinToString(", ")}")
        return done
    }

    /**
     * Replaces the game files with the backup's, after [validate] has passed.
     *
     * Each file is written to `<name>.pes17-restore` in its target folder,
     * hashed as it is written, and renamed over the game's file only when the
     * hash matches the manifest. A file the backup does not name is untouched.
     * The caller confirms first; this method does not delete anything.
     */
    fun restore(
        game: File,
        store: Store,
        manifest: Manifest,
        validated: Boolean = false,
        progress: (Progress) -> Unit = {},
    ): Int {
        if (!game.isDirectory) throw IOException("the game folder is not there: $game")
        // The caller normally validated before asking the player to confirm;
        // skipping the second pass avoids reading every .cpk twice.
        if (!validated) validate(store, manifest)
        val root = game.canonicalFile
        var done = 0
        var bytes = 0L
        for (entry in manifest.files) {
            val target = File(root, entry.path).canonicalFile
            if (!target.path.startsWith(root.path + File.separator)) {
                throw BackupException("a path outside the game folder: ${entry.path}")
            }
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, target.name + ".pes17-restore")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                val input = store.openRead(entry.path) ?: throw BackupException("missing: ${entry.path}")
                input.buffered().use { source ->
                    temp.outputStream().buffered().use { output ->
                        val buffer = ByteArray(1 shl 20)
                        while (true) {
                            val n = source.read(buffer)
                            if (n <= 0) break
                            digest.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                        }
                    }
                }
                if (hex(digest.digest()) != entry.sha256) {
                    throw BackupException("damaged while restoring: ${entry.path}")
                }
                if (!temp.renameTo(target)) {
                    throw IOException("cannot replace ${entry.path}")
                }
            } finally {
                temp.delete()
            }
            done++
            bytes += entry.size
            progress(Progress(Phase.WRITING, done, manifest.files.size, bytes))
        }
        return done
    }

    /** A relative path inside a backup, or null for anything that could escape. */
    fun safePath(path: String): String? {
        val normal = path.replace('\\', '/')
        if (normal.isBlank() || normal.startsWith("/")) return null
        val parts = normal.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        if (parts.any { it.contains(':') }) return null
        return parts.joinToString("/")
    }

    fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 20)
        while (true) {
            val n = input.read(buffer)
            if (n <= 0) break
            digest.update(buffer, 0, n)
        }
        return hex(digest.digest())
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    /** A backup this app cannot use, with a reason safe to show the player. */
    class BackupException(message: String) : IOException(message)

    /** A [Store] over a real directory, for a game folder the app can reach by path. */
    class FileStore(val root: File) : Store {
        override fun list(): List<String> = root.walkTopDown()
            .filter { it.isFile }
            .mapNotNull { it.relativeTo(root).invariantSeparatorsPath.takeIf { p -> p.isNotEmpty() } }
            .toList()

        override fun size(path: String): Long {
            val file = File(root, path)
            return if (file.isFile) file.length() else -1L
        }

        override fun openRead(path: String): InputStream? =
            File(root, path).takeIf { it.isFile }?.inputStream()

        override fun openWrite(path: String): OutputStream? {
            val file = File(root, path)
            file.parentFile?.mkdirs()
            return try {
                file.outputStream()
            } catch (_: Throwable) {
                null
            }
        }

        override fun delete(path: String): Boolean = File(root, path).delete()
    }
}

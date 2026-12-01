package com.pes2017.recomp

import android.content.ContentResolver
import androidx.documentfile.provider.DocumentFile
import java.io.InputStream
import java.io.OutputStream

/**
 * A [GameFilesBackup.Store] over a folder the player picked with the system
 * picker, so the backup can live on an SD card, in Downloads or in a cloud
 * provider's folder without the all-files permission. The folder's tree is
 * indexed once; creating a file keeps the index current.
 *
 * Only the app's own subfolder is passed in, never the picked root: nothing
 * outside `PES2017 Game Files` is read, written or deleted.
 */
class DocumentBackupStore(
    private val root: DocumentFile,
    private val resolver: ContentResolver,
) : GameFilesBackup.Store {

    private val files = LinkedHashMap<String, DocumentFile>()

    init {
        index(root, "")
    }

    private fun index(directory: DocumentFile, prefix: String) {
        for (child in directory.listFiles()) {
            val name = child.name ?: continue
            val path = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) index(child, path) else files[path] = child
        }
    }

    override fun list(): List<String> =
        files.keys.filter { it != GameFilesBackup.MANIFEST }.sorted()

    override fun size(path: String): Long = files[path]?.length() ?: -1L

    override fun openRead(path: String): InputStream? {
        val file = files[path] ?: return null
        return try {
            resolver.openInputStream(file.uri)
        } catch (_: Throwable) {
            null
        }
    }

    override fun openWrite(path: String): OutputStream? {
        val safe = GameFilesBackup.safePath(path) ?: return null
        val parts = safe.split('/')
        var directory = root
        for (part in parts.dropLast(1)) {
            val existing = directory.findFile(part)
            directory = when {
                existing != null && existing.isDirectory -> existing
                else -> directory.createDirectory(part) ?: return null
            }
        }
        val name = parts.last()
        val file = files[safe]
            ?: directory.findFile(name)
            ?: directory.createFile("application/octet-stream", name)
            ?: return null
        files[safe] = file
        return try {
            resolver.openOutputStream(file.uri, "wt")
        } catch (_: Throwable) {
            null
        }
    }

    override fun delete(path: String): Boolean {
        val file = files.remove(path) ?: return false
        return try {
            file.delete()
        } catch (_: Throwable) {
            false
        }
    }
}

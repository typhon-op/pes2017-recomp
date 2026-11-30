package com.pes2017.recomp

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import java.io.OutputStream

/**
 * A [GameFilesBackup.Sink] over the folder the player picked with Android's own
 * picker (a Storage Access Framework tree).
 *
 * The picker hands back a tree URI, not a path: a folder on a memory card, in
 * another app's storage or on a USB stick has no path this app may write to, so
 * every folder and file of the backup is created through [DocumentsContract].
 * The backup's own folder is created here, named [folderName], so the page that
 * runs the copy does not have to know how the tree is addressed. Folders created
 * are remembered by their relative path: a backup visits a folder once and its
 * files straight after it.
 */
class GameFilesTreeSink(
    private val resolver: ContentResolver,
    tree: Uri,
    folderName: String,
) : GameFilesBackup.Sink {

    /** The backup's folder inside the picked one; every entry of the plan lives under it. */
    private val root: Uri = run {
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            tree,
            DocumentsContract.getTreeDocumentId(tree),
        )
        DocumentsContract.createDocument(
            resolver,
            parent,
            DocumentsContract.Document.MIME_TYPE_DIR,
            folderName,
        ) ?: throw IOException("cannot create the folder $folderName in the folder chosen")
    }

    private val folders = HashMap<String, Uri>(mapOf("" to root))

    override fun directory(path: String) {
        folder(path)
    }

    override fun write(path: String): OutputStream {
        val parent = folder(path.substringBeforeLast('/', ""))
        val name = path.substringAfterLast('/')
        // The backup's folder is new, so a name clash means the same file was
        // listed twice; the provider then picks a free name rather than
        // overwriting something already copied.
        val file = DocumentsContract.createDocument(resolver, parent, MIME_FILE, name)
            ?: throw IOException("cannot create $name in the folder chosen")
        return resolver.openOutputStream(file)
            ?: throw IOException("cannot write $name in the folder chosen")
    }

    /** The folder [path], created (with its parents) the first time it is asked for. */
    private fun folder(path: String): Uri {
        folders[path]?.let { return it }
        val parent = folder(path.substringBeforeLast('/', ""))
        val name = path.substringAfterLast('/')
        val created = DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: throw IOException("cannot create the folder $name in the folder chosen")
        folders[path] = created
        return created
    }

    private companion object {
        /** The game's own files are packs and images, not documents the system knows a type for. */
        const val MIME_FILE = "application/octet-stream"
    }
}

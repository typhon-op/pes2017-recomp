package com.pes2017.recomp

import java.io.File

/**
 * The source the player chose to install from, kept across exits.
 *
 * Two kinds of source exist and they are not interchangeable:
 *
 *   path      a real path: a folder picked in the file browser, or a document
 *             already copied into the app. The installer reads it as it stands.
 *   tree      a Storage Access Framework folder. Usable only through a URI and
 *             a persisted permission, and its files have to be copied in.
 *   document  a single picked file (a disc image). Also a URI, also copied in.
 *
 * The choice is written when it is made, and cleared only when the install has
 * finished. If the folder has gone, or the permission has been withdrawn, the
 * screen says so and asks for it again: a choice is never dropped in silence.
 */
object InstallSource {

    const val NONE = ""
    const val PATH = "path"
    const val TREE = "tree"
    const val DOCUMENT = "document"

    private val kinds = setOf(PATH, TREE, DOCUMENT)

    /** A source as it was stored. `present` is false for a missing or odd entry. */
    data class Saved(val kind: String, val value: String) {
        val present: Boolean get() = value.isNotEmpty() && kind in kinds
    }

    fun saved(kind: String?, value: String?): Saved {
        val k = kind.orEmpty().trim()
        val v = value.orEmpty().trim()
        return if (v.isEmpty() || k !in kinds) Saved(NONE, "") else Saved(k, v)
    }

    /** What to do with a stored source, once the device has said whether it is there. */
    enum class Restore { NOTHING, READY, GONE }

    /**
     * `exists` comes from the device: [pathExists] for a path, a read probe and
     * the persisted permission for a URI. A stored source that cannot be read
     * is [Restore.GONE]: the screen shows why and asks again.
     */
    fun restore(saved: Saved, exists: Boolean): Restore = when {
        !saved.present -> Restore.NOTHING
        exists -> Restore.READY
        else -> Restore.GONE
    }

    fun pathExists(path: String): Boolean = path.isNotEmpty() && File(path).exists()
}

/**
 * Leaving the installation screen, and what came back from an install.
 *
 * Kept apart from the activity so the two rules that decide whether a game
 * survives a tap can be checked without a phone:
 *
 *   * a finished install is never treated as cancelled, and a cancel request
 *     that arrives after it finished changes nothing;
 *   * leaving asks first only when something would be lost.
 */
object InstallExit {

    enum class Decision { LEAVE, CONFIRM }

    /**
     * A finished installation outranks everything: leaving after it is free.
     * Otherwise, a running install, a running copy, or a chosen source that has
     * not been installed is worth one question.
     */
    fun decide(
        running: Boolean,
        copying: Boolean,
        pendingSource: Boolean,
        installed: Boolean,
    ): Decision = when {
        installed -> Decision.LEAVE
        running || copying || pendingSource -> Decision.CONFIRM
        else -> Decision.LEAVE
    }

    enum class Outcome { FINISHED, CANCELLED, FAILED }

    /** The installer's own word for a stopped copy (runtime/install/install.cpp). */
    const val CANCELLED = "cancelled"

    fun outcome(error: String?, cancelledWord: String = CANCELLED): Outcome = when {
        error == null -> Outcome.FINISHED
        error.trim().equals(cancelledWord, ignoreCase = true) -> Outcome.CANCELLED
        else -> Outcome.FAILED
    }
}

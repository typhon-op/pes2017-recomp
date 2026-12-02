package com.pes2017.recomp

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The game's saves as the Save Editor sees them.
 *
 * The runtime keeps each content package in its own folder under `saves/`
 * beside the game (runtime/kernel/content.cpp), one directory per package, and
 * the title writes its container *inside* that folder: `saves/EDIT00000000/`
 * holds `data.bin` (with `data.inf` and `data.png` beside it), and
 * `saves/SYSTEM00000000/` is the same shape. So the package directory is what
 * names a save -- the file inside it is always called `data.bin`, and looking
 * only at that name found nothing at all. A save may also arrive as a single
 * file named after its slot (a hand-imported `EDIT00000000`), which is why both
 * shapes are read.
 *
 * This finds those files and asks the engine what each one actually is; the
 * name only decides which section offers it, never whether it is a valid save.
 * A package the title rotated aside (`<slot>.bak`, content.cpp's
 * RotatePackage), the editor's own copies and the title's half-written
 * `data.tmp` are never listed: they are not the save that is in use.
 *
 * Editing and backup are deliberately separate: [backup] is a per-file copy
 * taken before the editor writes, while [SaveBackup] is the whole-folder zip the
 * player exports and restores. A restore here keeps the file it replaces.
 */
object SaveStore {

    enum class Kind { EDIT, ML, BAL, SYSTEM, OTHER }

    /** What the runtime writes inside a content package (content.cpp, xam.cpp). */
    private val PAYLOAD_NAMES = setOf("data.bin", "data.dat")

    /** The title's own companions of a save; not saves themselves. */
    private val SIDECARS = setOf("data.inf", "data.png", "data.tmp")

    /** What the engine reported about one file. */
    data class Info(
        val open: Boolean,
        val kindId: String,
        val type: String,
        val description: String,
        val encrypted: Boolean,
        val dataSize: Long,
        val players: Int,
        val teams: Int,
        val error: String,
    )

    data class Entry(
        val file: File,
        val kind: Kind,
        val info: Info?,
        val packageName: String,
    ) {
        val editable: Boolean
            get() = info?.open == true && info.kindId == "edit"

        /** The save's own name: its package slot, not the data.bin inside it. */
        val displayName: String
            get() = if (kindOf(file.name) != null) file.name else packageName
    }

    /** A look at the saves folder: what was found, and why nothing was, if so. */
    data class Scan(
        val folder: File,
        val state: State,
        val entries: List<Entry>,
        val unrecognised: List<String>,
        val seen: Int,
    ) {
        enum class State {
            /** The folder is not there yet: the game has not saved at all. */
            MISSING,

            /** The folder exists, but Android will not let the app list it. */
            UNREADABLE,

            /** The folder exists and holds nothing. */
            EMPTY,

            /** Files are there, but none is a save this editor opens. */
            NO_SAVES,

            /** At least one PES save was found. */
            SAVES,
        }
    }

    /** The folder the runtime saves into for the chosen game folder. */
    fun savesDir(context: Context, prefs: Prefs): File = SaveBackup.savesDir(context, prefs)

    /** Every PES save in the folder, grouped by what its name says it is. */
    fun list(context: Context, prefs: Prefs): List<Entry> = scan(context, prefs).entries

    fun entries(context: Context, prefs: Prefs, kind: Kind): List<Entry> =
        list(context, prefs).filter { it.kind == kind }

    /**
     * Looks in every folder the saves can be in -- beside the chosen game
     * folder first, then the app's own saves folder -- and answers from the
     * first one that actually holds a save. That way an install that moved
     * (or a game folder forgotten after a reinstall) does not read as empty.
     */
    fun scan(context: Context, prefs: Prefs): Scan {
        val candidates = SaveBackup.savesCandidates(context, prefs)
        var best: Scan? = null
        for (folder in candidates) {
            val found = scan(folder)
            if (found.state == Scan.State.SAVES) return found
            if (best == null ||
                (best.state == Scan.State.MISSING && found.state != Scan.State.MISSING)
            ) {
                best = found
            }
        }
        return best ?: scan(candidates.first())
    }

    /**
     * One folder's saves. [inspect] is the engine's answer for a file; it is a
     * parameter so the layout can be checked without the native library (unit
     * tests), and it never decides whether a file is listed -- only what its
     * metadata reads.
     */
    fun scan(folder: File, inspect: (File) -> Info? = { info(it) }): Scan {
        if (!folder.exists()) {
            return Scan(folder, Scan.State.MISSING, emptyList(), emptyList(), 0)
        }
        if (!folder.isDirectory || !folder.canRead()) {
            return Scan(folder, Scan.State.UNREADABLE, emptyList(), emptyList(), 0)
        }

        val files = mutableListOf<File>()
        val unrecognised = mutableListOf<String>()
        var seen = 0
        try {
            for (node in folder.walkTopDown().maxDepth(3)) {
                if (!node.isFile) continue
                val name = node.name
                val parent = node.parentFile
                if (name.startsWith(".")) continue
                // A package the title rotated aside is the previous save, kept
                // only in case the new one is damaged (content.cpp).
                if (parent != null && parent.name.endsWith(".bak", ignoreCase = true)) continue
                if (isEditorCopy(name)) { seen++; continue }
                if (SIDECARS.contains(name.lowercase(Locale.US))) { seen++; continue }
                seen++
                if (kindOfFile(node) == null) {
                    unrecognised += relative(folder, node)
                } else {
                    files += node
                }
            }
        } catch (_: Throwable) {
            return Scan(folder, Scan.State.UNREADABLE, emptyList(), emptyList(), 0)
        }

        val entries = files.map { file ->
            Entry(
                file = file,
                kind = kindOfFile(file) ?: Kind.OTHER,
                info = inspect(file),
                packageName = file.parentFile?.name ?: folder.name,
            )
        }.sortedWith(
            compareBy(
                { it.kind.ordinal },
                { it.displayName.lowercase(Locale.US) },
                { it.file.name.lowercase(Locale.US) },
            ),
        )

        val state = when {
            entries.isNotEmpty() -> Scan.State.SAVES
            seen > 0 -> Scan.State.NO_SAVES
            else -> Scan.State.EMPTY
        }
        return Scan(folder, state, entries, unrecognised, seen)
    }

    /**
     * The kind a file is, from its own name or the package folder holding it:
     * `saves/ML00000000/data.bin` is a Master League save even though the file
     * itself is only ever called data.bin.
     */
    fun kindOfFile(file: File): Kind? {
        kindOf(file.name)?.let { return it }
        if (!PAYLOAD_NAMES.contains(file.name.lowercase(Locale.US))) return null
        return kindOf(file.parentFile?.name ?: "")
    }

    /** From the name only: the file's contents still decide what can be edited. */
    fun kindOf(name: String): Kind? {
        // The title names packages without a dot, and the runtime treats a
        // dotted name as a backup/companion rather than a save (content.cpp).
        if (name.isEmpty() || name.contains('.')) return null
        val upper = name.uppercase(Locale.US)
        return when {
            upper == "EDIT00000000" -> Kind.EDIT
            upper.startsWith("ML") -> Kind.ML
            upper.startsWith("BL") -> Kind.BAL
            upper.startsWith("SYSTEM") -> Kind.SYSTEM
            else -> null
        }
    }

    fun info(file: File): Info? = try {
        val json = JSONObject(NativeBridge.nativeSaveInspect(file.absolutePath))
        Info(
            open = json.optBoolean("open"),
            kindId = json.optString("kindId"),
            type = json.optString("type"),
            description = json.optString("description"),
            encrypted = json.optBoolean("encrypted"),
            dataSize = json.optLong("dataSize"),
            players = json.optInt("players"),
            teams = json.optInt("teams"),
            error = json.optString("error"),
        )
    } catch (_: Throwable) {
        null
    }

    /**
     * A copy of [file] before the editor writes it. Kept beside the save, and
     * only the last three per file are kept.
     */
    fun backup(file: File): File? = try {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val target = File(file.parentFile, "${file.name}.before-edit-$stamp")
        file.copyTo(target, overwrite = false)
        backups(file).drop(3).forEach { it.delete() }
        target
    } catch (_: Throwable) {
        null
    }

    /** The editor's own copies of [file], newest first. */
    fun backups(file: File): List<File> =
        file.parentFile?.listFiles { f ->
            f.isFile && f.name.startsWith("${file.name}.before-edit-")
        }?.sortedByDescending { it.name } ?: emptyList()

    /**
     * Puts [backup] back over [file], keeping the file it replaces as
     * `…before-restore-…`. Returns the reason it could not, or null.
     */
    fun restore(file: File, backup: File): String? {
        if (!file.isFile || !backup.isFile) return "the save or its copy is gone"
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val kept = File(file.parentFile, "${file.name}.before-restore-$stamp")
        if (!file.renameTo(kept)) return "the current save could not be moved aside"
        return try {
            backup.copyTo(file, overwrite = false)
            null
        } catch (_: Throwable) {
            // Put the untouched original back rather than leave a half copy.
            file.delete()
            kept.renameTo(file)
            "the copy could not be put back"
        }
    }

    /** Writes the whole saves folder to [uri] as the existing backup zip. */
    fun export(context: Context, prefs: Prefs, uri: Uri): Int {
        context.contentResolver.openOutputStream(uri)?.use { out ->
            return SaveBackup.write(savesDir(context, prefs), out)
        }
        return 0
    }

    /** Restores a whole saves backup, keeping the previous folder beside it. */
    fun import(context: Context, prefs: Prefs, uri: Uri): Int {
        context.contentResolver.openInputStream(uri)?.use { input ->
            return SaveBackup.restore(savesDir(context, prefs), input)
        }
        return 0
    }

    /** The game's own process must not have the saves open while they change. */
    fun gameRunning(context: Context): Boolean = SaveBackup.gameRunning(context)

    /** A copy the editor itself wrote (`data.bin.before-edit-…`), or a rotate-out. */
    private fun isEditorCopy(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower.endsWith(".bak") ||
            lower.contains(".before-edit-") ||
            lower.contains(".before-restore-") ||
            lower.endsWith(".installing")
    }

    private fun relative(root: File, file: File): String = try {
        file.relativeTo(root).invariantSeparatorsPath
    } catch (_: Throwable) {
        file.name
    }
}

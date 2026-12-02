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
 * beside the game (runtime/kernel/content.cpp), and PES writes its files inside
 * that folder: EDIT00000000, Master League (ML…) and Become a Legend (BL…).
 * This finds those files and asks the engine what each one actually is; the
 * filename only decides which section offers it, never whether it is editable.
 *
 * Editing and backup are deliberately separate: [backup] is a per-file copy
 * taken before the editor writes, while [SaveBackup] is the whole-folder zip the
 * player exports and restores. A restore here keeps the file it replaces.
 */
object SaveStore {

    enum class Kind { EDIT, ML, BAL, SYSTEM, OTHER }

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
    }

    /** The folder the runtime saves into for the chosen game folder. */
    fun savesDir(context: Context, prefs: Prefs): File = SaveBackup.savesDir(context, prefs)

    /** Every PES save in the folder, grouped by what its name says it is. */
    fun list(context: Context, prefs: Prefs): List<Entry> {
        val root = savesDir(context, prefs)
        if (!root.isDirectory) return emptyList()
        val found = mutableListOf<Entry>()
        root.walkTopDown().maxDepth(3).filter { it.isFile }.forEach { file ->
            val kind = kindOf(file.name) ?: return@forEach
            val info = info(file)
            val packageName = file.parentFile?.name ?: root.name
            found += Entry(file, kind, info, packageName)
        }
        return found.sortedWith(compareBy({ it.kind.ordinal }, { it.file.name.lowercase() }))
    }

    fun entries(context: Context, prefs: Prefs, kind: Kind): List<Entry> =
        list(context, prefs).filter { it.kind == kind }

    /** From the name only: the file's contents still decide what can be edited. */
    fun kindOf(name: String): Kind? {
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
}

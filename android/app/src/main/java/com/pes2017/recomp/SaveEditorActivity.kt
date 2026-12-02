package com.pes2017.recomp

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import java.io.File
import java.io.FileInputStream
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * SAVE EDITOR: the game's own save files, opened for editing.
 *
 * Master League, Become a Legend and EDIT00000000 are separate files and
 * separate formats. Only EDIT00000000's player/team layout has been verified;
 * career saves are offered as their decrypted bytes (value search and offset
 * patches) with their container metadata, and the screen says so rather than
 * pretending fields it does not know. Every write copies the file first, writes
 * through the engine (which reopens what it wrote before replacing anything),
 * and can be undone from the copies listed here.
 *
 * It never starts the game, and it refuses to write while the game's process is
 * up -- the title has the files open then.
 */
class SaveEditorActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var list: ListView
    private lateinit var backupActions: LinearLayout
    private lateinit var tabMl: Button
    private lateinit var tabBal: Button
    private lateinit var tabEdit: Button
    private lateinit var tabBackup: Button

    private var tab: SaveStore.Kind = SaveStore.Kind.ML
    private var entries: List<SaveStore.Entry> = emptyList()
    private val labels = mutableListOf<String>()
    private var pendingCareer: SaveStore.Entry? = null
    private var careerToken = 0L
    private var careerEntry: SaveStore.Entry? = null

    private val exportSave = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val entry = pendingCareer
        if (uri == null || entry == null) return@registerForActivityResult
        if (!gameClosed()) return@registerForActivityResult
        runExport(uri)
    }

    private val importSave = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        if (!gameClosed()) return@registerForActivityResult
        confirm(getString(R.string.save_editor_import_confirm)) { runImport(uri) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        setContentView(R.layout.activity_save_editor)
        prefs = Prefs(this)
        title = getString(R.string.save_editor)
        status = findViewById(R.id.save_status)
        list = findViewById(R.id.save_list)
        backupActions = findViewById(R.id.save_backup_actions)
        tabMl = findViewById(R.id.save_tab_ml)
        tabBal = findViewById(R.id.save_tab_bal)
        tabEdit = findViewById(R.id.save_tab_edit)
        tabBackup = findViewById(R.id.save_tab_backup)

        findViewById<android.view.View>(R.id.back_button).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        tabMl.setOnClickListener { show(SaveStore.Kind.ML) }
        tabBal.setOnClickListener { show(SaveStore.Kind.BAL) }
        tabEdit.setOnClickListener { show(SaveStore.Kind.EDIT) }
        tabBackup.setOnClickListener { showBackups() }
        findViewById<Button>(R.id.save_export).setOnClickListener {
            pendingCareer = null
            exportSave.launch(SaveBackup.suggestedName())
        }
        findViewById<Button>(R.id.save_import).setOnClickListener {
            importSave.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
        }
        list.setOnItemClickListener { _, _, position, _ ->
            if (tab == SaveStore.Kind.OTHER) restoreAutomatic(position)
            else openEntry(position)
        }
        show(SaveStore.Kind.ML)
    }

    override fun onResume() {
        super.onResume()
        if (tab != SaveStore.Kind.OTHER) refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        closeCareer()
    }

    private fun closeCareer() {
        if (careerToken != 0L) NativeBridge.nativeSaveClose(careerToken)
        careerToken = 0L
        careerEntry = null
    }

    // ---- what is here ---------------------------------------------------------

    private fun show(kind: SaveStore.Kind) {
        tab = kind
        backupActions.visibility = android.view.View.GONE
        refresh()
    }

    private fun refresh() {
        entries = SaveStore.entries(this, prefs, tab)
        labels.clear()
        for (entry in entries) {
            val info = entry.info
            val what = when {
                info == null -> getString(R.string.save_editor_unreadable)
                !info.open -> info.error.ifEmpty { getString(R.string.save_editor_unsupported) }
                info.kindId == "edit" -> getString(R.string.save_editor_edit_summary, info.players, info.teams)
                else -> getString(
                    R.string.save_editor_career_summary,
                    info.type.ifEmpty { "?" },
                    info.dataSize / 1024,
                )
            }
            labels.add("${entry.display}  ·  ${entry.packageName}\n$what")
        }
        list.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        val folder = SaveStore.savesDir(this, prefs)
        status.text = if (entries.isEmpty()) {
            getString(R.string.save_editor_none, folder.absolutePath)
        } else {
            getString(R.string.save_editor_found, entries.size, folder.absolutePath)
        }
    }

    private fun showBackups() {
        tab = SaveStore.Kind.OTHER
        backupActions.visibility = android.view.View.VISIBLE
        val auto = SaveBackup.automaticBackups(this)
        labels.clear()
        for (file in auto) {
            val when_ = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(file.lastModified()))
            labels.add(getString(R.string.save_editor_auto_backup, when_, file.length() / 1024))
        }
        list.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        status.text = if (auto.isEmpty()) getString(R.string.save_editor_no_backups)
        else getString(R.string.save_editor_backups_found, auto.size)
    }

    private fun openEntry(position: Int) {
        val entry = entries.getOrNull(position) ?: return
        when (entry.kind) {
            SaveStore.Kind.EDIT -> startActivity(
                Intent(this, EditDataActivity::class.java).putExtra(EditDataActivity.EXTRA_PATH, entry.file.absolutePath),
            )
            else -> careerMenu(entry)
        }
    }

    // ---- career saves: bytes, with their real format --------------------------

    private fun careerMenu(entry: SaveStore.Entry) {
        if (careerToken == 0L || careerEntry?.file != entry.file) {
            closeCareer()
            careerToken = NativeBridge.nativeSaveOpen(entry.file.absolutePath)
            careerEntry = entry
        }
        if (careerToken == 0L) {
            message(NativeBridge.nativeSaveLastError())
            return
        }
        val token = careerToken
        val info = entry.info
        val summary = buildString {
            info?.let {
                append(getString(R.string.save_editor_kind, it.type.ifEmpty { "?" }))
                append("\n")
                append(getString(R.string.save_editor_encrypted, if (it.encrypted) getString(R.string.save_editor_yes) else getString(R.string.save_editor_no)))
                append("\n")
                append(getString(R.string.save_editor_data_size, it.dataSize / 1024))
                if (it.description.isNotEmpty()) append("\n").append(it.description)
            }
            append("\n\n")
            append(getString(R.string.save_editor_career_unverified))
        }
        // The club table is the one career layout that has been verified, and it
        // is offered read-only. The bytes path below it is unchanged.
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (entry.kind == SaveStore.Kind.ML || entry.kind == SaveStore.Kind.BAL) {
            actions += getString(R.string.save_editor_clubs) to {
                closeCareer()
                startActivity(
                    Intent(this, CareerClubsActivity::class.java)
                        .putExtra(CareerClubsActivity.EXTRA_PATH, entry.file.absolutePath),
                )
            }
        }
        actions += getString(R.string.save_editor_find_value) to { findValue(token, entry) { careerMenu(entry) } }
        actions += getString(R.string.save_editor_patch_offset) to { patchOffset(token, null) { careerMenu(entry) } }
        actions += getString(R.string.save_editor_save_changes) to { commit(token, entry.file) { closeCareer() } }
        actions += getString(R.string.save_editor_restore_copy) to { restoreCopy(entry.file) { careerMenu(entry) } }
        actions += getString(R.string.close) to { closeCareer() }
        AlertDialog.Builder(this)
            .setTitle(entry.display)
            .setMessage(summary)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setOnCancelListener { closeCareer() }
            .show()
    }

    private fun findValue(token: Long, entry: SaveStore.Entry, after: () -> Unit) {
        val input = EditText(this).apply {
            hint = getString(R.string.save_editor_value_hint)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.save_editor_find_value)
            .setView(input)
            .setNegativeButton(R.string.cancel) { _, _ -> after() }
            .setPositiveButton(R.string.save_editor_find) { _, _ ->
                val value = parseNumber(input.text.toString())
                if (value == null) {
                    message(getString(R.string.save_editor_bad_value))
                    after()
                    return@setPositiveButton
                }
                val offsets = try {
                    JSONArray(NativeBridge.nativeSaveFind(token, value, 100))
                } catch (_: Throwable) {
                    JSONArray()
                }
                if (offsets.length() == 0) {
                    message(getString(R.string.save_editor_not_found))
                    after()
                    return@setPositiveButton
                }
                val shown = (0 until offsets.length()).map { "0x%X".format(Locale.US, offsets.getLong(it)) }
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.save_editor_matches, shown.size))
                    .setItems(shown.toTypedArray()) { _, index ->
                        patchOffset(token, offsets.getLong(index)) { careerMenu(entry) }
                    }
                    .setOnCancelListener { after() }
                    .show()
            }
            .show()
    }

    private fun patchOffset(token: Long, offset: Long?, after: (() -> Unit)?) {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 8, 32, 0)
        }
        val where = EditText(this).apply {
            hint = getString(R.string.save_editor_offset_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            offset?.let { setText("0x%X".format(Locale.US, it)) }
        }
        val bytes = EditText(this).apply {
            hint = getString(R.string.save_editor_bytes_hint)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        column.addView(where)
        column.addView(bytes)
        AlertDialog.Builder(this)
            .setTitle(R.string.save_editor_patch_offset)
            .setMessage(R.string.save_editor_patch_warning)
            .setView(column)
            .setNegativeButton(R.string.cancel) { _, _ -> after?.invoke() }
            .setPositiveButton(R.string.save_editor_apply) { _, _ ->
                val at = parseNumber(where.text.toString())
                if (at == null) {
                    message(getString(R.string.save_editor_bad_value))
                } else if (!NativeBridge.nativeSavePatch(token, at, bytes.text.toString())) {
                    message(NativeBridge.nativeSaveLastError())
                } else {
                    message(getString(R.string.save_editor_patched))
                }
                after?.invoke()
            }
            .show()
    }

    private fun commit(token: Long, file: File, close: () -> Unit) {
        if (!ready()) { close(); return }
        val backup = SaveStore.backup(file)
        if (backup == null) {
            message(getString(R.string.save_editor_backup_failed))
            close()
            return
        }
        val ok = NativeBridge.nativeSaveCommit(token, file.absolutePath)
        if (!ok) {
            message(NativeBridge.nativeSaveLastError())
        } else {
            message(getString(R.string.save_editor_saved, backup.name))
        }
        close()
        refresh()
    }

    private fun restoreCopy(file: File, after: () -> Unit) {
        val copies = SaveStore.backups(file)
        if (copies.isEmpty()) {
            message(getString(R.string.save_editor_no_copies))
            after()
            return
        }
        if (!ready()) { after(); return }
        AlertDialog.Builder(this)
            .setTitle(R.string.save_editor_restore_copy)
            .setItems(copies.map { it.name }.toTypedArray()) { _, index ->
                val why = SaveStore.restore(file, copies[index])
                message(why ?: getString(R.string.save_editor_restored))
                after()
            }
            .setOnCancelListener { after() }
            .show()
    }

    private fun restoreAutomatic(position: Int) {
        val file = SaveBackup.automaticBackups(this).getOrNull(position) ?: return
        if (!ready()) return
        confirm(getString(R.string.save_editor_restore_confirm)) {
            thread(name = "save-restore") {
                val message = try {
                    FileInputStream(file).use { SaveBackup.restore(SaveStore.savesDir(this, prefs), it) }
                    null
                } catch (error: Throwable) {
                    error.message ?: error.javaClass.simpleName
                }
                runOnUiThread {
                    if (message == null) Toast.makeText(this, R.string.save_editor_restored, Toast.LENGTH_LONG).show()
                    else message(message)
                    refresh()
                }
            }
        }
    }

    private fun runExport(uri: Uri) {
        thread(name = "save-export") {
            val count = try { SaveStore.export(this, prefs, uri) } catch (_: Throwable) { 0 }
            runOnUiThread {
                if (count > 0) Toast.makeText(this, getString(R.string.save_editor_exported, count), Toast.LENGTH_LONG).show()
                else message(getString(R.string.save_editor_export_failed))
            }
        }
    }

    private fun runImport(uri: Uri) {
        thread(name = "save-import") {
            val count = try { SaveStore.import(this, prefs, uri) } catch (_: Throwable) { 0 }
            runOnUiThread {
                if (count > 0) Toast.makeText(this, getString(R.string.save_editor_imported, count), Toast.LENGTH_LONG).show()
                else message(getString(R.string.save_editor_import_failed))
                refresh()
            }
        }
    }

    // ---- small helpers --------------------------------------------------------

    private fun parseNumber(text: String): Long? = try {
        val value = text.trim()
        if (value.startsWith("0x", true)) value.substring(2).toLong(16) else value.toLong()
    } catch (_: Throwable) {
        null
    }

    /** Whole-folder backup and restore do not need the engine, only a closed game. */
    private fun gameClosed(): Boolean {
        if (SaveStore.gameRunning(this)) {
            message(getString(R.string.save_editor_game_running))
            return false
        }
        return true
    }

    private fun ready(): Boolean {
        if (!NativeBridge.isLoaded()) {
            message(getString(R.string.save_editor_no_engine))
            return false
        }
        return gameClosed()
    }

    private fun confirm(text: String, action: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(text)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.yes) { _, _ -> action() }
            .show()
    }

    private fun message(text: String) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(R.string.close, null).show()
    }
}

package com.pes2017.recomp

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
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

    private lateinit var listCard: LinearLayout
    private lateinit var emptyState: LinearLayout
    private lateinit var emptyTitle: TextView
    private lateinit var emptyBody: TextView
    private val tabs = mutableListOf<Pair<SaveStore.Kind, Button>>()

    private var tab: SaveStore.Kind = SaveStore.Kind.ML
    private var entries: List<SaveStore.Entry> = emptyList()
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
        listCard = findViewById(R.id.save_list_card)
        emptyState = findViewById(R.id.save_empty)
        emptyTitle = findViewById(R.id.save_empty_title)
        emptyBody = findViewById(R.id.save_empty_body)

        tabs.clear()
        tabs += SaveStore.Kind.ML to tabMl
        tabs += SaveStore.Kind.BAL to tabBal
        tabs += SaveStore.Kind.EDIT to tabEdit

        for (refresh in listOf(findViewById<Button>(R.id.save_refresh), findViewById<Button>(R.id.save_empty_refresh))) {
            refresh.setOnClickListener { reload() }
        }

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
        openFirstTab()
    }

    override fun onResume() {
        super.onResume()
        reload()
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
        backupActions.visibility = View.GONE
        markTab()
        refresh()
    }

    /** The chosen section's tab is the only filled one, so it reads at a glance. */
    private fun markTab() {
        for ((kind, button) in tabs) button.isSelected = kind == tab
    }

    private fun reload() {
        if (tab == SaveStore.Kind.OTHER) showBackups() else refresh()
    }

    /**
     * Opens on a section that has something in it: the career saves first, then
     * the edit file. A folder with only SYSTEM00000000 still opens on a section
     * that says exactly that, instead of claiming there are no saves.
     */
    private fun openFirstTab() {
        val found = SaveStore.scan(this, prefs)
        val order = listOf(SaveStore.Kind.ML, SaveStore.Kind.BAL, SaveStore.Kind.EDIT)
        val first = order.firstOrNull { kind -> found.entries.any { it.kind == kind } } ?: SaveStore.Kind.ML
        show(first)
    }

    private fun refresh() {
        val found = SaveStore.scan(this, prefs)
        entries = found.entries.filter { it.kind == tab }
        val rows = entries.map { entry ->
            Row(
                title = entry.displayName,
                subtitle = entrySubtitle(entry),
                badge = badgeOf(entry.kind),
            )
        }
        showRows(rows)
        status.text = if (found.entries.isEmpty()) {
            found.folder.absolutePath
        } else {
            getString(
                R.string.save_editor_found_of,
                entries.size,
                found.entries.size,
                found.folder.absolutePath,
            )
        }
        if (rows.isNotEmpty()) {
            hideEmpty()
            return
        }
        val (title, body) = when {
            found.state == SaveStore.Scan.State.MISSING ->
                getString(R.string.save_editor_empty_title) to
                    getString(R.string.save_editor_folder_missing_body, found.folder.absolutePath)
            found.state == SaveStore.Scan.State.UNREADABLE ->
                getString(R.string.save_editor_folder_unreadable_title) to
                    getString(R.string.save_editor_folder_unreadable_body, found.folder.absolutePath)
            // Valid saves are here, just not in this section: name them rather
            // than report the folder as empty.
            found.entries.isNotEmpty() ->
                getString(R.string.save_editor_tab_empty_title) to
                    getString(
                        R.string.save_editor_tab_empty_body,
                        found.entries.size,
                        found.folder.absolutePath,
                    )
            found.state == SaveStore.Scan.State.NO_SAVES ->
                getString(R.string.save_editor_unrecognised_title) to
                    getString(
                        R.string.save_editor_unrecognised_body,
                        found.seen,
                        found.folder.absolutePath,
                        found.unrecognised.take(4).joinToString("\n").ifEmpty { "—" },
                    )
            else ->
                getString(R.string.save_editor_empty_title) to
                    getString(R.string.save_editor_empty_body, found.folder.absolutePath)
        }
        showEmpty(title, body)
    }

    private fun showBackups() {
        tab = SaveStore.Kind.OTHER
        markTab()
        backupActions.visibility = View.VISIBLE
        val auto = SaveBackup.automaticBackups(this)
        val rows = auto.map { file ->
            Row(
                title = file.name,
                subtitle = getString(
                    R.string.save_editor_auto_backup,
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                        .format(Date(file.lastModified())),
                    file.length() / 1024,
                ),
                badge = "ZIP",
            )
        }
        showRows(rows)
        status.text = if (auto.isEmpty()) {
            getString(R.string.save_editor_no_backups)
        } else {
            getString(R.string.save_editor_backups_found, auto.size)
        }
        if (rows.isEmpty()) {
            showEmpty(
                getString(R.string.save_editor_no_backups_title),
                getString(R.string.save_editor_no_backups),
            )
        } else {
            hideEmpty()
        }
    }

    /**
     * One row's second line: what the save is, when it was written and how big
     * it is, plus what the engine could read from it when the runtime is loaded.
     */
    private fun entrySubtitle(entry: SaveStore.Entry): String {
        val when_ = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(entry.file.lastModified()))
        val parts = mutableListOf(kindLabel(entry.kind), when_, "${entry.file.length() / 1024} KB")
        val info = entry.info
        if (info != null) {
            when {
                !info.open -> parts += info.error.ifEmpty { getString(R.string.save_editor_unsupported) }
                info.kindId == "edit" && (info.players > 0 || info.teams > 0) ->
                    parts += getString(R.string.save_editor_edit_summary, info.players, info.teams)
                info.type.isNotEmpty() -> parts += getString(R.string.save_editor_kind, info.type)
            }
        }
        return parts.joinToString("  ·  ")
    }

    private fun kindLabel(kind: SaveStore.Kind): String = when (kind) {
        SaveStore.Kind.ML -> getString(R.string.save_editor_ml)
        SaveStore.Kind.BAL -> getString(R.string.save_editor_bal)
        SaveStore.Kind.EDIT -> getString(R.string.save_editor_edit)
        else -> kind.name
    }

    private fun badgeOf(kind: SaveStore.Kind): String = when (kind) {
        SaveStore.Kind.ML -> "ML"
        SaveStore.Kind.BAL -> "BAL"
        SaveStore.Kind.EDIT -> "EDIT"
        SaveStore.Kind.SYSTEM -> "SYSTEM"
        SaveStore.Kind.OTHER -> "SAVE"
    }

    private fun showRows(rows: List<Row>) {
        list.adapter = RowAdapter(rows)
        val visible = if (rows.isEmpty()) View.GONE else View.VISIBLE
        list.visibility = visible
        listCard.visibility = visible
    }

    private fun showEmpty(title: String, body: String) {
        emptyTitle.text = title
        emptyBody.text = body
        list.visibility = View.GONE
        listCard.visibility = View.GONE
        emptyState.visibility = View.VISIBLE
    }

    private fun hideEmpty() {
        emptyState.visibility = View.GONE
    }

    private data class Row(val title: String, val subtitle: String, val badge: String)

    private class RowAdapter(private val rows: List<Row>) : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Row = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView
                ?: LayoutInflater.from(parent.context).inflate(R.layout.item_save, parent, false)
            val row = rows[position]
            view.findViewById<TextView>(R.id.save_row_title).text = row.title
            view.findViewById<TextView>(R.id.save_row_subtitle).text = row.subtitle
            view.findViewById<TextView>(R.id.save_row_badge).apply {
                text = row.badge
                visibility = if (row.badge.isEmpty()) View.GONE else View.VISIBLE
            }
            return view
        }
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
        AlertDialog.Builder(this)
            .setTitle(entry.file.name)
            .setMessage(summary)
            .setItems(arrayOf(
                getString(R.string.save_editor_find_value),
                getString(R.string.save_editor_patch_offset),
                getString(R.string.save_editor_save_changes),
                getString(R.string.save_editor_restore_copy),
                getString(R.string.close),
            )) { _, which ->
                when (which) {
                    0 -> findValue(token, entry) { careerMenu(entry) }
                    1 -> patchOffset(token, null) { careerMenu(entry) }
                    2 -> commit(token, entry.file) { closeCareer() }
                    3 -> restoreCopy(entry.file) { careerMenu(entry) }
                    else -> closeCareer()
                }
            }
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
                    showBackups()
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
                showBackups()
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

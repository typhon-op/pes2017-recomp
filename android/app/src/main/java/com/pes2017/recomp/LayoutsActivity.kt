package com.pes2017.recomp

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog

/**
 * LAYOUTS (P5-T04): every saved pad on one page.
 *
 * The editor's Layouts… dialog already saves, loads, renames, duplicates and
 * exports through [ControlLayout]'s slot helpers; this page is the same state
 * with a screen of its own, so a player can manage their pads without opening
 * the editor and the touch canvas. It reads and writes only through
 * [LayoutStore]/[ControlLayout] — there is no second storage scheme, no second
 * file format, and the five numbered places always appear even when empty.
 *
 * Export and import use the same [LayoutEnvelope] a share does, so a page's
 * export can be imported by the editor and vice versa, and a foreign file is
 * refused with the envelope's own reason rather than half-applied.
 */
class LayoutsActivity : LocalizedActivity() {

    private lateinit var list: ListView
    private lateinit var adapter: ArrayAdapter<String>

    /** One drawn row: a saved pad, or an empty numbered place and its id. */
    private data class Row(val id: String, val slot: LayoutSlot?)

    private var rows: List<Row> = emptyList()

    private val pickFile = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) importFrom(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        setContentView(R.layout.activity_layouts)
        title = getString(R.string.layout_title)

        findViewById<Button>(R.id.layouts_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.layouts_export).setOnClickListener { shareCurrent() }
        findViewById<Button>(R.id.layouts_import).setOnClickListener {
            // Some providers label a layout as octet-stream, so everything is
            // offered and the envelope decides what the file is.
            pickFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
        }

        list = findViewById(R.id.layouts_list)
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> onRow(position) }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    /** Five numbered places first, whether or not they hold a pad, then names. */
    private fun refresh() {
        val saved = ControlLayout.listSlots(this)
        val slots = ArrayList<Row>(saved.size + LayoutStore.MAX_NUMBERED)
        val labels = ArrayList<String>(saved.size + LayoutStore.MAX_NUMBERED)
        // The five numbered places always appear, in order, so an empty one is
        // somewhere to save to rather than a row that is simply absent.
        for (id in (1..LayoutStore.MAX_NUMBERED).map { it.toString() }) {
            val slot = saved.firstOrNull { it.id == id && it.numbered }
            slots += Row(id, slot)
            labels += if (slot == null) getString(R.string.profile_slot_empty, id)
            else getString(R.string.profile_slot, slot.id, slot.displayName)
        }
        for (slot in saved.filter { !it.numbered }.sortedBy { it.displayName.lowercase() }) {
            slots += Row(slot.id, slot)
            labels += slot.displayName
        }
        rows = slots

        adapter.clear()
        adapter.addAll(labels)
        adapter.notifyDataSetChanged()
        findViewById<View>(R.id.layouts_empty).visibility =
            if (slots.none { it.slot != null }) View.VISIBLE else View.GONE
    }

    private fun onRow(position: Int) {
        val row = rows.getOrNull(position) ?: return
        if (row.slot == null) {
            saveCurrentInto(row.id)
            return
        }
        val slot = row.slot
        val actions = listOf(
            getString(R.string.profile_load),
            getString(R.string.profile_rename),
            getString(R.string.profile_duplicate),
            getString(R.string.layout_export),
            getString(R.string.profile_delete),
        )
        AlertDialog.Builder(this)
            .setTitle(slot.displayName)
            .setItems(actions.toTypedArray()) { _, which ->
                when (which) {
                    0 -> load(slot)
                    1 -> rename(slot)
                    2 -> duplicate(slot)
                    3 -> share(slot)
                    else -> confirmDelete(slot)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun saveCurrentInto(id: String) {
        nameDialog(getString(R.string.layout_save), getString(R.string.profile_default_name, id)) { name ->
            val ok = ControlLayout.saveSlot(this, ControlLayout.load(this), id, name)
            toast(if (ok) R.string.profile_saved else R.string.profile_failed)
            refresh()
        }
    }

    private fun load(slot: LayoutSlot) {
        val loaded = ControlLayout.loadSlot(this, slot.id)
        if (loaded == null) {
            toast(R.string.profile_failed)
            return
        }
        // The match reads controls.json on its next frame, so loading is a
        // replace-and-save of the pad in use; the slot itself is untouched.
        val current = ControlLayout.load(this)
        current.replaceWith(loaded)
        current.save(this)
        toast(R.string.layout_switched)
    }

    private fun rename(slot: LayoutSlot) {
        nameDialog(getString(R.string.profile_rename), slot.displayName) { name ->
            val ok = ControlLayout.renameSlot(this, slot.id, name)
            toast(if (ok) R.string.profile_renamed else R.string.profile_failed)
            refresh()
        }
    }

    private fun duplicate(slot: LayoutSlot) {
        val free = ControlLayout.freeSlot(this)
        if (free == null) {
            toast(R.string.profile_failed)
            return
        }
        val name = getString(R.string.profile_default_name, free)
        val ok = ControlLayout.duplicateSlot(this, slot.id, free, name)
        toast(if (ok) R.string.profile_saved else R.string.profile_failed)
        refresh()
    }

    private fun share(slot: LayoutSlot) {
        val layout = ControlLayout.loadSlot(this, slot.id) ?: return
        val text = LayoutEnvelope.export(layout, slot.displayName, appVersion())
        val ok = LayoutTransfer.share(this, text, slot.displayName)
        toast(if (ok) R.string.layout_exported else R.string.layout_export_failed)
    }

    private fun shareCurrent() {
        val layout = ControlLayout.load(this)
        val name = getString(R.string.layout_current)
        val text = LayoutEnvelope.export(layout, name, appVersion())
        val ok = LayoutTransfer.share(this, text, name)
        toast(if (ok) R.string.layout_exported else R.string.layout_export_failed)
    }

    private fun confirmDelete(slot: LayoutSlot) {
        AlertDialog.Builder(this)
            .setTitle(slot.displayName)
            .setMessage(R.string.profile_delete_hint)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.profile_delete) { _, _ ->
                ControlLayout.deleteSlot(this, slot.id)
                refresh()
            }
            .show()
    }

    /**
     * An imported file goes into a slot of its own and is never applied over the
     * pad in use behind the player's back: the toast names it, and loading it is
     * the same tap it would be for any other slot.
     */
    private fun importFrom(uri: android.net.Uri) {
        val text = LayoutTransfer.read(this, uri)
        if (text == null) {
            toast(R.string.layout_import_failed)
            return
        }
        when (val result = LayoutEnvelope.import(text)) {
            is LayoutEnvelope.ImportResult.Rejected -> message(result.reason)
            is LayoutEnvelope.ImportResult.Ok -> {
                val id = ControlLayout.freeSlot(this)
                    ?: LayoutStore.sanitize(result.name).ifEmpty { "imported" }
                val name = result.name.ifBlank { getString(R.string.layout_imported) }
                val ok = ControlLayout.saveSlot(this, result.layout, id, name)
                toast(if (ok) R.string.layout_imported else R.string.profile_failed)
                refresh()
            }
        }
    }

    // ---- dialogs and small helpers --------------------------------------------

    private fun nameDialog(title: String, initial: String, onName: (String) -> Unit) {
        val field = EditText(this).apply {
            setText(initial)
            setSelection(initial.length)
            setSingleLine()
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(6), dp(18), 0)
            addView(field)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(container)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ -> onName(field.text.toString().trim()) }
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(resource: Int) = Toast.makeText(this, resource, Toast.LENGTH_SHORT).show()

    private fun message(text: String) {
        AlertDialog.Builder(this)
            .setMessage(text)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun appVersion(): String = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        info.versionName ?: ""
    } catch (_: Throwable) {
        ""
    }
}

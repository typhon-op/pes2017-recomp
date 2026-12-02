package com.pes2017.recomp

import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * EDIT00000000: the option file's players and teams.
 *
 * The engine owns the format (runtime/save/pes_save.cpp): it reads the
 * 21,000-player table and the team table from the decrypted data, and the app
 * only chooses values. Saving copies the file first, writes through the engine
 * and reopens what was written before replacing anything.
 *
 * The fields shown are the ones whose offsets are documented and were checked
 * against a real PES 2017 EDIT save; fields the format has but this editor does
 * not know are left exactly as they are, not zeroed.
 */
class EditDataActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PATH = "path"
        private const val PAGE = 500
    }

    private data class FieldDef(val key: String, val label: String, val min: Int, val max: Int)

    private lateinit var file: File
    private var token = 0L
    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var list: ListView
    private lateinit var search: EditText
    private lateinit var more: Button
    private lateinit var tabPlayers: Button
    private lateinit var tabTeams: Button

    private val fields = mutableListOf<FieldDef>()
    private val rows = mutableListOf<Int>()          // player indices, or team indices
    private val labels = mutableListOf<String>()
    private var players = true
    private var offset = 0
    private var dirty = false
    private var loading = false
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        setContentView(R.layout.activity_edit_data)
        prefs = Prefs(this)
        file = File(intent.getStringExtra(EXTRA_PATH) ?: "")
        title = file.name
        status = findViewById(R.id.edit_status)
        list = findViewById(R.id.edit_list)
        search = findViewById(R.id.edit_search)
        more = findViewById(R.id.edit_more)
        tabPlayers = findViewById(R.id.edit_tab_players)
        tabTeams = findViewById(R.id.edit_tab_teams)

        if (!NativeBridge.isLoaded() || !file.isFile) {
            finish()
            return
        }
        token = NativeBridge.nativeSaveOpen(file.absolutePath)
        if (token == 0L) {
            show(NativeBridge.nativeSaveLastError())
            finish()
            return
        }
        readFields()

        findViewById<android.view.View>(R.id.back_button).setOnClickListener { leave() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })
        tabPlayers.setOnClickListener { switchTo(true) }
        tabTeams.setOnClickListener { switchTo(false) }
        findViewById<Button>(R.id.edit_save).setOnClickListener { save() }
        more.setOnClickListener { loadMore() }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim().orEmpty()
                reload()
            }
        })
        list.setOnItemClickListener { _, _, position, _ ->
            val index = rows.getOrNull(position) ?: return@setOnItemClickListener
            if (players) editPlayer(index) else editTeam(index)
        }
        reload()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (token != 0L) NativeBridge.nativeSaveClose(token)
        token = 0L
    }

    private fun readFields() {
        try {
            val json = JSONArray(NativeBridge.nativeSaveFields())
            for (i in 0 until json.length()) {
                val field = json.getJSONObject(i)
                fields += FieldDef(
                    field.getString("key"),
                    field.getString("label"),
                    field.optInt("min", 0),
                    field.optInt("max", 127),
                )
            }
        } catch (_: Throwable) {
        }
    }

    // ---- the lists ------------------------------------------------------------

    private fun switchTo(playerList: Boolean) {
        players = playerList
        reload()
    }

    private fun reload() {
        rows.clear()
        labels.clear()
        offset = 0
        loadMore()
    }

    private fun loadMore() {
        if (loading) return
        loading = true
        try {
            if (players) {
                val array = JSONArray(NativeBridge.nativeSavePlayers(token, query, offset, PAGE))
                for (i in 0 until array.length()) {
                    val p = array.getJSONObject(i)
                    rows += p.getInt("i")
                    val position = positionName(p.optInt("position", 0))
                    labels += "${p.optString("name").ifEmpty { "(unnamed)" }}  ·  ${position}, ${p.optInt("age")}\n" +
                        "ID ${p.optLong("id")}  ·  ${p.optString("shirt")}"
                }
                offset += array.length()
                more.visibility = if (array.length() == PAGE) android.view.View.VISIBLE else android.view.View.GONE
            } else {
                val array = JSONArray(NativeBridge.nativeSaveTeams(token, query))
                for (i in 0 until array.length()) {
                    val t = array.getJSONObject(i)
                    rows += t.getInt("i")
                    labels += "${t.optString("name").ifEmpty { "(unnamed)" }}  ·  ${t.optString("short")}\n" +
                        "Team ID ${t.optLong("id")}"
                }
                more.visibility = android.view.View.GONE
            }
            list.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
            status.text = if (players) {
                getString(R.string.save_editor_player_status, rows.size, if (query.isEmpty()) 21000 else rows.size)
            } else {
                getString(R.string.save_editor_team_status, rows.size)
            }
            if (dirty) status.text = getString(R.string.save_editor_unsaved) + "  " + status.text
        } finally {
            loading = false
        }
    }

    private fun positionName(value: Int): String = when (value) {
        0 -> getString(R.string.save_pos_gk)
        1 -> getString(R.string.save_pos_cb)
        2 -> getString(R.string.save_pos_lb)
        3 -> getString(R.string.save_pos_rb)
        4 -> getString(R.string.save_pos_dmf)
        5 -> getString(R.string.save_pos_cmf)
        6 -> getString(R.string.save_pos_lmf)
        7 -> getString(R.string.save_pos_rmf)
        8 -> getString(R.string.save_pos_amf)
        9 -> getString(R.string.save_pos_lwf)
        10 -> getString(R.string.save_pos_rwf)
        11 -> getString(R.string.save_pos_ss)
        12 -> getString(R.string.save_pos_cf)
        else -> "#$value"
    }

    // ---- editing one record ---------------------------------------------------

    private fun editPlayer(index: Int) {
        val json = try { JSONObject(NativeBridge.nativeSavePlayer(token, index)) } catch (_: Throwable) { JSONObject() }
        if (json.length() == 0) {
            show(getString(R.string.save_editor_unreadable))
            return
        }
        val values = json.optJSONObject("values") ?: JSONObject()
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 8, 32, 0) }
        val name = field(column, getString(R.string.save_editor_name), json.optString("name"), numeric = false)
        val shirt = field(column, getString(R.string.save_editor_shirt), json.optString("shirtName"), numeric = false)
        val inputs = mutableMapOf<String, EditText>()
        for (definition in fields) {
            val value = values.optInt(definition.key, 0)
            inputs[definition.key] = field(
                column,
                "${definition.label}  (${definition.min}–${definition.max})",
                value.toString(),
                numeric = true,
            )
        }
        val scroll = ScrollView(this).apply { addView(column) }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.save_editor_edit_player, json.optLong("id")))
            .setView(scroll)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save_editor_apply) { _, _ ->
                if (!NativeBridge.nativeSaveSet(token, index, "name", name.text.toString())) {
                    show(NativeBridge.nativeSaveLastError()); return@setPositiveButton
                }
                dirty = true
                if (!NativeBridge.nativeSaveSet(token, index, "shirtName", shirt.text.toString())) {
                    show(NativeBridge.nativeSaveLastError()); return@setPositiveButton
                }
                for ((key, input) in inputs) {
                    if (!NativeBridge.nativeSaveSet(token, index, key, input.text.toString())) {
                        show(NativeBridge.nativeSaveLastError()); return@setPositiveButton
                    }
                }
                reload()
            }
            .show()
    }

    private fun editTeam(index: Int) {
        val json = try { JSONObject(NativeBridge.nativeSaveTeam(token, index)) } catch (_: Throwable) { JSONObject() }
        if (json.length() == 0) {
            show(getString(R.string.save_editor_unreadable))
            return
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 8, 32, 0) }
        val name = field(column, getString(R.string.save_editor_team_name), json.optString("name"), numeric = false)
        val short = field(column, getString(R.string.save_editor_team_short), json.optString("shortName"), numeric = false)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.save_editor_edit_team))
            .setView(column)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save_editor_apply) { _, _ ->
                if (!NativeBridge.nativeSaveSetTeam(token, index, "name", name.text.toString()) ||
                    !NativeBridge.nativeSaveSetTeam(token, index, "shortName", short.text.toString())
                ) {
                    show(NativeBridge.nativeSaveLastError())
                    return@setPositiveButton
                }
                dirty = true
                reload()
            }
            .show()
    }

    private fun field(column: LinearLayout, label: String, value: String, numeric: Boolean): EditText {
        column.addView(TextView(this).apply {
            text = label
            textSize = 12f
        })
        return EditText(this).apply {
            setText(value)
            inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
            maxLines = 1
            column.addView(this)
        }
    }

    // ---- saving ---------------------------------------------------------------

    private fun save() {
        if (!dirty) {
            show(getString(R.string.save_editor_nothing_changed))
            return
        }
        if (SaveStore.gameRunning(this)) {
            show(getString(R.string.save_editor_game_running))
            return
        }
        val backup = SaveStore.backup(file)
        if (backup == null) {
            show(getString(R.string.save_editor_backup_failed))
            return
        }
        if (!NativeBridge.nativeSaveCommit(token, file.absolutePath)) {
            show(NativeBridge.nativeSaveLastError())
            return
        }
        dirty = false
        show(getString(R.string.save_editor_saved, backup.name))
        reload()
    }

    private fun leave() {
        if (!dirty) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setMessage(R.string.save_editor_unsaved)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.save_editor_discard) { _, _ -> finish() }
            .setPositiveButton(R.string.save_editor_save_changes) { _, _ ->
                save()
                if (!dirty) finish()
            }
            .show()
    }

    private fun show(text: String) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(R.string.close, null).show()
    }
}

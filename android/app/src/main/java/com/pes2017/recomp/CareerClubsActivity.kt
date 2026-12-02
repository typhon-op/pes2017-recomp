package com.pes2017.recomp

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

/**
 * The club table a Master League or Become a Legend save carries, read-only.
 *
 * A career save is a port save (runtime/save/pes_save.cpp): its data starts
 * with 600 slots of 1,312 bytes, and each slot is one club — id, PES name,
 * short name and 32 squad entries. The engine reads that table; this screen
 * shows it and has nothing that writes, so the Save Editor's value search and
 * offset patch remain the only way to change a career save.
 *
 * Only what the layout proves is shown: the club's id, its name and short name,
 * and the player ids the squad slots hold. No player names are in a career save
 * (the EDIT file has those), so a squad is listed as ids.
 */
class CareerClubsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PATH = "path"
    }

    private data class Club(val slot: Int, val id: Int, val name: String, val short: String)

    // The stored player ID and the block it belongs to.
    private data class Player(val id: Long, val set: String)

    private var token = 0L
    private val clubs = mutableListOf<Club>()
    private val shown = mutableListOf<Club>()
    private val labels = mutableListOf<String>()
    private lateinit var list: ListView
    private lateinit var status: TextView
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        setContentView(R.layout.activity_career_clubs)
        title = getString(R.string.save_editor_clubs)

        status = findViewById(R.id.clubs_status)
        list = findViewById(R.id.clubs_list)
        findViewById<android.view.View>(R.id.back_button).setOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        val path = intent.getStringExtra(EXTRA_PATH)
        if (path == null) {
            finish()
            return
        }
        token = NativeBridge.nativeSaveOpen(path)
        if (token == 0L) {
            status.text = NativeBridge.nativeSaveLastError()
            return
        }
        load()

        val search = findViewById<EditText>(R.id.clubs_search)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                refresh()
            }
        })
        list.setOnItemClickListener { _, _, position, _ -> shown.getOrNull(position)?.let { showSquad(it) } }
    }

    private fun load() {
        clubs.clear()
        try {
            val json = JSONObject(NativeBridge.nativeSaveCareerClubs(token))
            val array = json.optJSONArray("clubs")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val club = array.optJSONObject(i) ?: continue
                    clubs += Club(
                        club.optInt("slot"),
                        club.optInt("id"),
                        club.optString("name"),
                        club.optString("short"),
                    )
                }
            }
        } catch (_: Throwable) {
            // An unreadable answer leaves the list empty; the status says so.
        }
        refresh()
    }

    private fun refresh() {
        shown.clear()
        labels.clear()
        val needle = query.trim().lowercase()
        for (club in clubs) {
            if (needle.isNotEmpty() &&
                !club.name.lowercase().contains(needle) &&
                !club.short.lowercase().contains(needle) &&
                club.id.toString() != needle
            ) continue
            shown += club
            labels += getString(R.string.save_editor_club_row, club.name, club.short, club.id)
        }
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        status.text = if (clubs.isEmpty()) {
            getString(R.string.save_editor_clubs_none)
        } else {
            getString(R.string.save_editor_clubs_status, shown.size)
        }
    }

    private fun showSquad(club: Club) {
        val players = mutableListOf<Player>()
        try {
            val json = JSONObject(NativeBridge.nativeSaveCareerSquad(token, club.slot))
            val array = json.optJSONArray("players")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val player = array.optJSONObject(i) ?: continue
                    players += Player(player.optLong("id"), player.optString("set").ifEmpty { "base" })
                }
            }
        } catch (_: Throwable) {
            // Shown as an empty squad rather than a wrong one.
        }
        val text = if (players.isEmpty()) {
            getString(R.string.save_editor_squad_empty)
        } else {
            // Grouped by the ID block the save uses, in the order the blocks
            // are documented, so a big ID is never read as a base-range one.
            val groups = listOf(
                "base" to R.string.save_editor_squad_group_base,
                "generic" to R.string.save_editor_squad_group_generic,
                "created" to R.string.save_editor_squad_group_created,
                "acl" to R.string.save_editor_squad_group_acl,
            )
            buildString {
                for ((key, title) in groups) {
                    val ids = players.filter { it.set == key }.map { it.id }
                    if (ids.isEmpty()) continue
                    if (isNotEmpty()) append("\n\n")
                    append(getString(title)).append('\n')
                    append(ids.chunked(2).joinToString("\n") { row -> row.joinToString("      ") })
                }
                append("\n\n").append(getString(R.string.save_editor_squad_note))
            }
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.save_editor_squad_title, club.name, club.id))
            .setMessage(text)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (token != 0L) NativeBridge.nativeSaveClose(token)
        token = 0L
    }
}

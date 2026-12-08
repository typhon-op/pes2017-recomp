package com.pes2017.recomp

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback

/**
 * The card/tab shell (P1-T02).
 *
 * It is not the launcher yet: `MainActivity` still holds the LAUNCHER intent
 * filter until P1-T04, and JOGAR opens it so nothing a player can do today is
 * out of reach from here. What exists now is the structure the later phases fill
 * in -- a header that names the build and the GPU, the JOGAR card, and seven
 * tabs whose sections are the screens P2, P3, P4, P5, P6 and P7 add.
 *
 * It must not crash on a phone with no game, no probed GPU or no loaded runtime:
 * each of those is a line of text here, not an exception.
 */
class HomeActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs
    private lateinit var sectionTitle: TextView
    private lateinit var sectionBody: TextView
    private lateinit var status: TextView
    private lateinit var tabs: List<Button>

    private var selected = TAB_GAME

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        prefs = Prefs(this)
        setContentView(R.layout.activity_home)

        sectionTitle = findViewById(R.id.section_title)
        sectionBody = findViewById(R.id.section_body)
        status = findViewById(R.id.home_status)

        tabs = listOf(
            R.id.tab_game,
            R.id.tab_image,
            R.id.tab_gpu,
            R.id.tab_controls,
            R.id.tab_hud,
            R.id.tab_background,
            R.id.tab_extras,
        ).map { findViewById(it) }

        tabs.forEachIndexed { index, button ->
            button.setOnClickListener { showTab(index) }
        }

        // JOGAR: until P1-T03 wires the real start, the old launcher is one tap
        // away rather than a dead card. The label is the same one it uses.
        findViewById<Button>(R.id.kick_off).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
        }

        showHeader()
        showTab(savedInstanceState?.getInt(KEY_TAB) ?: TAB_GAME)

        // Back from a section returns to GAME; back from GAME leaves the shell.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (selected != TAB_GAME) {
                    showTab(TAB_GAME)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, selected)
    }

    override fun onResume() {
        super.onResume()
        // The hardware line and the status can change while a section or the
        // old launcher was open (a game folder picked, a driver imported).
        showHeader()
    }

    /** This build, this GPU, this driver -- read defensively, never assumed. */
    private fun showHeader() {
        val version = findViewById<TextView>(R.id.home_version)
        val name = try {
            val info = packageManager.getPackageInfo(packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION") info.versionCode
            }
            getString(R.string.version_tag, info.versionName ?: "", code)
        } catch (_: Throwable) {
            ""
        }
        version.text = name

        val gpu = runCatching { prefs.gpuInfo() }.getOrNull()
        val gpuName = gpu?.name?.takeIf { it.isNotEmpty() } ?: getString(R.string.unknown_reason)
        val driver = DriverApplier.label(prefs.driverDirectory, getString(R.string.driver_system))
        findViewById<TextView>(R.id.home_hardware).text = "$gpuName · $driver"

        val directory = prefs.gameDirectory
        val loaded = runCatching { NativeBridge.isLoaded() }.getOrDefault(false)
        status.text = when {
            !loaded -> getString(R.string.status_library_missing, getString(R.string.unknown_reason))
            directory.isEmpty() -> getString(R.string.status_not_installed)
            runCatching { NativeBridge.nativeGameInstalled(directory) }.getOrDefault(false) ->
                getString(R.string.status_ready, directory)
            else -> getString(R.string.status_not_installed)
        }
    }

    private fun showTab(index: Int) {
        selected = index.coerceIn(0, tabs.size - 1)
        tabs.forEachIndexed { at, button ->
            // The selected tab carries the accent band the old menu's cursor used.
            button.isSelected = at == selected
            button.setBackgroundResource(
                if (at == selected) R.drawable.bg_entry_selected else android.graphics.Color.TRANSPARENT,
            )
        }
        sectionTitle.setText(TAB_TITLES[selected])
        sectionBody.text = getString(R.string.home_section_body)
    }

    private companion object {
        const val KEY_TAB = "homeTab"

        const val TAB_GAME = 0

        /** The tab names, in strip order. */
        val TAB_TITLES = intArrayOf(
            R.string.home_tab_game,
            R.string.home_tab_image,
            R.string.home_tab_gpu,
            R.string.home_tab_controls,
            R.string.home_tab_hud,
            R.string.home_tab_background,
            R.string.home_tab_extras,
        )
    }
}

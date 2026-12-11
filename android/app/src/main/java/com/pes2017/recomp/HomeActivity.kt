package com.pes2017.recomp

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import kotlin.concurrent.thread

/**
 * The card/tab shell.
 *
 * P1-T02 built the structure; P1-T03 is this file doing everything the old
 * launcher did from the shell: JOGAR verifies the installation and starts the
 * match, SELECT FOLDER takes a tree through the same access and disc-hash
 * checks, the status line is the engine's own answer, a run that asked to be
 * restarted is honoured, and a match the player quit does not auto-start on the
 * way back. The rules themselves are in [GameLocator], [DriverApplier],
 * [PreRunActions] and [UpdateUi], so the two screens share them rather than
 * re-deriving them.
 *
 * `MainActivity` still carries the LAUNCHER filter until P1-T04 moves it here,
 * which is also why the shell's EXTRAS tab can point at the existing pages
 * instead of holding copies of them.
 */
class HomeActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs
    private lateinit var sectionTitle: TextView
    private lateinit var sectionBody: TextView
    private lateinit var extras: View
    private lateinit var status: TextView
    private lateinit var tabs: List<Button>

    private var selected = TAB_GAME
    private var nativeReady = false
    private var detectedSource: GameSource? = null
    private var detectedSources: List<GameSource> = emptyList()
    private var hasAutoLaunched = false
    private var coldStart = false
    private var quitReturnedAt = 0L
    private var relaunchRequested = false
    private var pendingTree: Uri? = null
    private var background: LauncherBackground? = null

    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onFolderPicked(uri)
    }

    private val legacyPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { resumePendingFolder() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        coldStart = savedInstanceState == null
        prefs = Prefs(this)

        // A fresh install opens on setup: there is no game to play and every
        // row here is about one. The old launcher stays the one the icon opens
        // until P1-T04, but a player who reaches the shell first gets the same
        // rule -- the installation decides, not a stored flag.
        val installed = Startup.isInstalled(
            prefs.gameDirectory,
            java.io.File(prefs.gameDirectory, GameFolder.XEX).isFile,
        )
        if (coldStart && Startup.destination(coldStart, installed, NativeBridge.isInitialized()) ==
            Startup.Destination.SETUP_REQUIRED
        ) {
            startActivity(
                Intent(this, InstallActivity::class.java)
                    .putExtra(InstallActivity.EXTRA_REQUIRED, true)
            )
            finish()
            return
        }

        setContentView(R.layout.activity_home)
        // P7-T02: the background behind the cards. The gradient is already on
        // screen when this returns; a clip the player picked starts decoding
        // from here and is stopped again in onPause.
        background = LauncherBackground(this, prefs).also {
            it.attach(findViewById(R.id.home_backdrop))
        }
        // P6-T01: seed the shell's own state from the keys this build already
        // had, once. It never overwrites a value the player chose, and it never
        // touches the old keys.
        try {
            val info = runCatching { prefs.gpuInfo() }.getOrNull()
            val profiles = runCatching { GpuProfiles.load(assets) }.getOrNull()
            val matched = if (info == null) null
            else GpuProfiles.match(
                profiles,
                GpuProfiles.Identity(info.vendorId, info.deviceId, info.name),
            )?.id
            ShellMigration.run(prefs, matched)
        } catch (_: Throwable) {
        }
        relaunchRequested = QuickGraphics.takeRelaunch(intent, prefs)
        try { DeviceProfile.ensurePreset(this, prefs) } catch (_: Throwable) {}
        try { DeviceProfile.ensureAniso(prefs) } catch (_: Throwable) {}

        sectionTitle = findViewById(R.id.section_title)
        sectionBody = findViewById(R.id.section_body)
        extras = findViewById(R.id.extras_panel)
        status = findViewById(R.id.home_status)

        tabs = listOf(
            R.id.tab_game,
            R.id.tab_image,
            R.id.tab_gpu,
            R.id.tab_controls,
            R.id.tab_hud,
            R.id.tab_extras,
        ).map { findViewById(it) }

        tabs.forEachIndexed { index, button ->
            button.setOnClickListener {
                // IMAGE is a page of its own from P2-T01 on and GPU / DRIVER
                // from P4-T02; the rest are sections until their phase gives
                // them one.
                when (index) {
                    TAB_IMAGE -> startActivity(Intent(this, ImageSettingsActivity::class.java))
                    TAB_GPU -> startActivity(Intent(this, GpuSettingsActivity::class.java))
                    TAB_CONTROLS -> startActivity(Intent(this, ControlsHubActivity::class.java))
                    TAB_HUD -> startActivity(Intent(this, HudSettingsActivity::class.java))
                    else -> showTab(index)
                }
            }
        }

        findViewById<Button>(R.id.kick_off).setOnClickListener { kickOff() }
        wireExtras()
        showTab(savedInstanceState?.getInt(KEY_TAB) ?: TAB_GAME)

        // A shelf that never had its library loaded still opens, and says why.
        nativeReady = NativeBridge.ensureInitialized(this)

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

        UpdateUi.check(this, manual = false) { }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, selected)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (QuickGraphics.takeRelaunch(intent, prefs)) relaunchRequested = true
    }

    override fun onResume() {
        super.onResume()
        // Back from the all-files permission screen with a folder waiting.
        resumePendingFolder()
        refresh()
        UpdateUi.resume(this)
        // Back from the background page: the choice may have changed.
        background?.refresh()
    }

    override fun onPause() {
        // No clip is decoded behind the match or behind another screen.
        background?.release()
        super.onPause()
    }

    override fun onDestroy() {
        UpdateUi.release(this)
        super.onDestroy()
    }

    // ---- the tab strip -------------------------------------------------------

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
        // EXTRAS is the one section that already has somewhere to go: the
        // pages the old launcher opened. The rest are P2, P3, P4, P5 and P7.
        extras.visibility = if (selected == TAB_EXTRAS) View.VISIBLE else View.GONE
        sectionBody.visibility = if (selected == TAB_EXTRAS) View.GONE else View.VISIBLE
        if (selected != TAB_EXTRAS) sectionBody.text = getString(R.string.home_section_body)
    }

    private fun wireExtras() {
        findViewById<Button>(R.id.extras_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<Button>(R.id.extras_install).setOnClickListener {
            startActivity(Intent(this, InstallActivity::class.java))
        }
        findViewById<Button>(R.id.extras_driver).setOnClickListener {
            startActivity(Intent(this, DriverActivity::class.java))
        }
        findViewById<Button>(R.id.extras_patches).setOnClickListener {
            startActivity(Intent(this, PatchesActivity::class.java))
        }
        findViewById<Button>(R.id.extras_language).setOnClickListener {
            LanguagePicker.show(this, prefs)
        }
        findViewById<Button>(R.id.extras_updates).setOnClickListener {
            UpdateUi.check(this, manual = true) { text -> message(text) }
        }
        findViewById<Button>(R.id.extras_folder).setOnClickListener {
            selectGameFolder()
        }
        findViewById<Button>(R.id.extras_log).setOnClickListener {
            LogUi.show(this, nativeReady)
        }
        findViewById<Button>(R.id.extras_licences).setOnClickListener {
            startActivity(Intent(this, LicencesActivity::class.java))
        }
        // The old launcher, kept one tap away for this release (P1-T04).
        findViewById<Button>(R.id.extras_launcher).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java))
        }
    }

    // ---- the header ----------------------------------------------------------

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
    }

    // ---- JOGAR and the installation -----------------------------------------

    /**
     * KICK OFF, from the shell: a fresh quit-return may still carry the finger
     * that confirmed Exit, so the card is inert for that instant.
     */
    private fun kickOff() {
        if (SystemClock.uptimeMillis() - quitReturnedAt < QUIT_INPUT_GUARD_MS) return
        val directory = prefs.gameDirectory
        val installed = directory.isNotEmpty() && safely(false) {
            NativeBridge.nativeGameInstalled(directory)
        }
        if (installed) {
            startGame()
        } else if (detectedSource?.isFolder == true) {
            // Already extracted: played where it is, nothing copied.
            useFolder(detectedSource!!.file, null)
        } else if (detectedSource != null) {
            startActivity(
                Intent(this, InstallActivity::class.java).apply {
                    putExtra(InstallActivity.EXTRA_INITIAL_PATH, detectedSource!!.file.absolutePath)
                    putExtra(InstallActivity.EXTRA_AUTO_START, true)
                },
            )
        } else {
            selectGameFolder()
        }
    }

    private fun selectGameFolder() {
        try {
            pickTree.launch(null)
        } catch (_: Throwable) {
            message(getString(R.string.folder_unreadable_path))
        }
    }

    private fun onFolderPicked(tree: Uri) {
        val picked = GameFolder.pathOf(tree)
        if (picked == null) {
            offerCopy(tree)
            return
        }
        if (!GameFolder.hasAccess(this)) {
            pendingTree = tree
            prefs.pendingFolder = picked.absolutePath
            askForAccess(tree)
            return
        }
        useFolder(picked, tree)
    }

    private fun askForAccess(tree: Uri) {
        AlertDialog.Builder(this)
            .setTitle(R.string.access_title)
            .setMessage(R.string.access_explained)
            .setNegativeButton(R.string.cancel) { _, _ ->
                pendingTree = null
                prefs.pendingFolder = ""
            }
            .setNeutralButton(R.string.copy_instead) { _, _ ->
                pendingTree = null
                prefs.pendingFolder = ""
                offerCopy(tree)
            }
            .setPositiveButton(R.string.allow_storage) { _, _ -> requestAccess() }
            .show()
    }

    private fun requestAccess() {
        val intent = GameFolder.accessIntent(this)
        if (intent == null) {
            legacyPermission.launch(GameFolder.legacyPermissions)
            return
        }
        try {
            startActivity(intent)
        } catch (_: Throwable) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (_: Throwable) {
            }
        }
    }

    /** Back from the permission screen: carry on with the folder that was waiting. */
    private fun resumePendingFolder() {
        val path = prefs.pendingFolder
        if (path.isEmpty() || !GameFolder.hasAccess(this)) return
        val tree = pendingTree
        prefs.pendingFolder = ""
        pendingTree = null
        useFolder(java.io.File(path), tree)
    }

    /** Looks for default.xex in the folder (or one level down) and offers to use it. */
    private fun useFolder(picked: java.io.File, tree: Uri?) {
        thread(name = "folder-check") {
            val game = try {
                GameFolder.locate(picked)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                when {
                    game == null && picked.listFiles() == null && tree != null -> offerCopy(tree)
                    game == null -> message(getString(R.string.folder_no_xex))
                    else -> verifyAndSet(game, picked)
                }
            }
        }
    }

    private fun verifyAndSet(game: java.io.File, picked: java.io.File) {
        thread(name = "folder-hash") {
            val matches = GameLocator.verify(
                java.io.File(game, GameFolder.XEX),
                BuildConfig.PES_XEX_SHA256,
                GameFolder::sha256,
            )
            runOnUiThread {
                if (matches) {
                    setGameFolder(game, picked)
                } else {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.folder_title)
                        .setMessage(getString(R.string.folder_wrong_game) + "\n\n" + game.absolutePath)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.folder_use_anyway) { _, _ -> setGameFolder(game, picked) }
                        .show()
                }
            }
        }
    }

    private fun setGameFolder(game: java.io.File, picked: java.io.File) {
        prefs.gameDirectory = game.absolutePath
        refresh()
    }

    private fun offerCopy(tree: Uri) {
        AlertDialog.Builder(this)
            .setTitle(R.string.folder_title)
            .setMessage(R.string.folder_unreadable_path)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.copy_instead) { _, _ ->
                startActivity(
                    Intent(this, InstallActivity::class.java).apply {
                        data = tree
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                )
            }
            .show()
    }

    // ---- what the status line says, and when a match starts by itself -------

    private fun refresh() {
        showHeader()

        if (!nativeReady) {
            status.text = getString(
                R.string.status_library_missing,
                NativeBridge.loadError() ?: getString(R.string.unknown_reason),
            )
            return
        }

        val resolution = GameLocator.resolve(
            stored = prefs.gameDirectory,
            installed = { safely(false) { NativeBridge.nativeGameInstalled(it) } },
            autoDetect = { GameFolder.autoDetect(this)?.absolutePath },
        )
        if (resolution.autoFound) prefs.gameDirectory = resolution.directory

        if (resolution.installed) {
            status.text = getString(
                if (resolution.autoFound) R.string.status_ready_auto else R.string.status_ready,
                resolution.directory,
            )
            if (relaunchRequested) {
                // An explicit "apply & restart" is a new match, so it wins over
                // the quit latch: QuickGraphics starts this screen and ends the
                // run in the same breath.
                relaunchRequested = false
                hasAutoLaunched = true
                prefs.clearMatchQuit()
                startGameWhenPreviousRunIsGone()
                return
            }
            // Back from a match the player quit: the Main Menu is where Quit
            // Game asked to be. Only this screen being rebuilt or resumed is
            // held back -- opening the app again is "opening the app".
            if (!coldStart && prefs.matchQuitRecently()) {
                hasAutoLaunched = true
                if (quitReturnedAt == 0L) quitReturnedAt = SystemClock.uptimeMillis()
                return
            }
            if (prefs.autoLaunch && !hasAutoLaunched && coldStart) {
                hasAutoLaunched = true
                prefs.clearMatchQuit()
                startGame()
                return
            }
            return
        }

        // Nothing installed: whatever disc images and extracted folders can be
        // seen, the one the player last picked first.
        detectedSources = GameSources.find(this, java.io.File(resolution.directory.ifEmpty { "/nonexistent" }))
        detectedSource = detectedSources.firstOrNull { it.file.absolutePath == prefs.lastSource }
            ?: detectedSources.firstOrNull()
        status.text = when {
            resolution.directory.isNotEmpty() -> getString(
                if (!GameFolder.hasAccess(this) && !resolution.directory.startsWith(filesDirParent()))
                    R.string.status_needs_access else R.string.status_folder_missing,
                resolution.directory,
            )
            detectedSource != null -> getString(
                R.string.source_found,
                getString(if (detectedSource!!.isFolder) R.string.source_kind_folder else R.string.source_kind_iso),
                detectedSource!!.file.name,
                getString(
                    if (detectedSource!!.isFolder) R.string.source_plays_here else R.string.source_ready_setup,
                ),
            )
            else -> getString(R.string.status_not_installed)
        }
        applyDriverChoice()
    }

    private fun filesDirParent(): String = (getExternalFilesDir(null) ?: filesDir).absolutePath

    private fun applyDriverChoice() {
        val directory = prefs.driverDirectory
        val library = prefs.driverLibrary
        val decision = DriverApplier.decide(
            directory = directory,
            library = library,
            expectedVendor = prefs.gpuInfo()?.vendor,
            storedVendor = DriverVendor.ofStorePath(directory),
            libraryExists = directory.isNotEmpty() && java.io.File(directory, library).exists(),
        )
        when (decision) {
            DriverDecision.CLEAR_FOREIGN, DriverDecision.CLEAR_MISSING -> {
                prefs.driverDirectory = ""
                prefs.driverLibrary = ""
                safely(Unit) { NativeBridge.nativeSelectDriver("", "") }
            }
            // A family whose activation is blocked (Mali, PowerVR, Xclipse) never
            // reaches the runtime as the selected custom driver.
            DriverDecision.APPLY -> safely(Unit) {
                if (DriverActivation.permits(DriverVendor.ofStorePath(directory))) {
                    NativeBridge.nativeSelectDriver(directory, library)
                } else {
                    NativeBridge.nativeSelectDriver("", "")
                }
            }
            DriverDecision.NOTHING -> safely(Unit) { NativeBridge.nativeSelectDriver("", "") }
        }
    }

    /**
     * The run that asked to be restarted is being killed as this is called: a
     * start now would find its activity still there and lose it a moment later.
     */
    private fun startGameWhenPreviousRunIsGone(attempt: Int = 0) {
        val manager = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val alive = manager.runningAppProcesses?.any { it.processName == "$packageName:game" } == true
        if (PreRunActions.keepWaiting(attempt, alive)) {
            window.decorView.postDelayed(
                { startGameWhenPreviousRunIsGone(attempt + 1) },
                PreRunActions.RESTART_WAIT_MS,
            )
        } else {
            startGame()
        }
    }

    private fun startGame() {
        if (!nativeReady) return
        prefs.clearMatchQuit()
        val context = applicationContext
        PreRunActions.backupThenStart(
            backup = { SaveBackup.automatic(context, prefs) },
            start = { GameActivity.start(this) },
        )
    }

    private fun message(text: String) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(R.string.close, null).show()
    }

    private fun <T> safely(fallback: T, call: () -> T): T = try {
        call()
    } catch (_: Throwable) {
        fallback
    }

    private companion object {
        const val KEY_TAB = "homeTab"

        const val TAB_GAME = 0
        const val TAB_IMAGE = 1
        const val TAB_GPU = 2
        const val TAB_CONTROLS = 3
        const val TAB_HUD = 4
        const val TAB_EXTRAS = 5

        /** The tab names, in strip order. */
        val TAB_TITLES = intArrayOf(
            R.string.home_tab_game,
            R.string.home_tab_image,
            R.string.home_tab_gpu,
            R.string.home_tab_controls,
            R.string.home_tab_hud,
            R.string.home_tab_extras,
        )
    }
}

/**
 * How long KICK OFF ignores its first press after a match was quit, as the old
 * launcher has it: the confirmation that left the match can arrive as a click on
 * the screen that appears.
 */
private const val QUIT_INPUT_GUARD_MS = 700L

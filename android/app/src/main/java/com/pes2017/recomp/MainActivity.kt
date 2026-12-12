package com.pes2017.recomp

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import java.io.File
import kotlin.concurrent.thread

/**
 * The launcher: is the game installed, which driver will be used, and the
 * button that starts it. It runs in its own process, separate from the game
 * (see the manifest), so that ending a run -- which means killing the
 * game's process -- leaves this one standing.
 *
 * It is written so that it cannot fail to appear. The native library is not
 * needed to draw this screen and is loaded in a guarded step afterwards: a
 * library that will not load leaves a launcher that says so, with the log
 * and the last crash still reachable, rather than an app that vanishes.
 */
class MainActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var activeRun: TextView
    private lateinit var footer: TextView
    private lateinit var play: Button
    private lateinit var installButton: Button
    private lateinit var selectFolderButton: Button
    private lateinit var updatesButton: Button
    private lateinit var languageButton: Button
    private lateinit var darkModeButton: Button
    private lateinit var quitButton: Button
    private lateinit var detailTitle: TextView
    private lateinit var detailText: TextView
    private lateinit var versionTag: TextView
    private lateinit var directLaunchSwitch: androidx.appcompat.widget.SwitchCompat
    private var detectedSource: GameSource? = null
    private var detectedSources: List<GameSource> = emptyList()
    private var nativeReady = false
    private var hasAutoLaunched = false

    /**
     * True only when this instance is the first screen of a fresh launch.
     * A recreated launcher (a rotation, a low-memory restart) restores its
     * saved state, and "kick off straight away" is about opening the app, not
     * about a screen being rebuilt -- so only this starts a match on its own.
     */
    private var coldStart = false

    /**
     * When the launcher came back from a match the player quit. A confirm that
     * dismissed the match's own menu must not land on KICK OFF as the launcher
     * appears, so the first moments after the return ignore that button.
     */
    private var quitReturnedAt = 0L

    /** The match asked to be started again with new settings (QuickGraphics). */
    private var relaunchRequested = false
    private var installRequired = false

    /** The tree the player picked while the app still lacked storage access. */
    private var pendingTree: Uri? = null

    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onFolderPicked(uri)
    }

    private val legacyPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { resumePendingFolder() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The player's Light or Dark Mode, before any view resolves a colour.
        WrapperTheme.apply(this)
        coldStart = savedInstanceState == null
        prefs = Prefs(this)
        // No installation means setup, every time, whatever any old flag says.
        // The rule lives in Startup so a test can read it: a phone without a
        // game has nothing the launcher can do, and the setup page is the only
        // screen that can put one there. Nothing of the launcher is inflated
        // and the runtime is not loaded first -- that was the white screen in
        // front of setup, and setup starts the runtime behind itself.
        val installed = Startup.isInstalled(
            prefs.gameDirectory,
            File(prefs.gameDirectory, GameFolder.XEX).isFile,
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
        setContentView(R.layout.activity_main)
        WrapperTheme.dimArtwork(this)
        relaunchRequested = QuickGraphics.takeRelaunch(intent, prefs)
        // The performance preset this phone starts from, once (DeviceProfile).
        try { DeviceProfile.ensurePreset(this, prefs) } catch (_: Throwable) {}
        try { DeviceProfile.ensureAniso(prefs) } catch (_: Throwable) {}

        status = findViewById(R.id.status)
        activeRun = findViewById(R.id.active_run)
        footer = findViewById(R.id.footer)
        play = findViewById(R.id.play)
        installButton = findViewById(R.id.install)
        selectFolderButton = findViewById(R.id.select_folder)
        updatesButton = findViewById(R.id.entry_updates)
        languageButton = findViewById(R.id.entry_language)
        darkModeButton = findViewById(R.id.entry_dark_mode)
        quitButton = findViewById(R.id.entry_quit)
        detailTitle = findViewById(R.id.detail_title)
        detailText = findViewById(R.id.detail_text)
        versionTag = findViewById(R.id.version_tag)
        directLaunchSwitch = findViewById(R.id.direct_launch_switch)
        try {
            val info = packageManager.getPackageInfo(packageName, 0)
            val name = info.versionName ?: ""
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode.toInt()
            else info.versionCode
            versionTag.text = getString(R.string.version_tag, name, code)
        } catch (_: Throwable) {
        }

        // The switch is the player's, always: it says what opening the app
        // does, which is as true before the game is installed as after. It used
        // to be hidden whenever no installation was found, so on a phone that
        // still had to pick its game folder -- the usual first run, and the
        // state the Arabic screenshot was taken in -- the feature looked gone.
        // Registered after the state is written, and guarded against the
        // no-op changes a rebuild can replay: a listener that fires on its own
        // initial state used to overwrite the saved choice with whatever the
        // freshly inflated switch happened to hold.
        directLaunchSwitch.setOnCheckedChangeListener(null)
        directLaunchSwitch.isChecked = prefs.autoLaunch
        directLaunchSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (prefs.autoLaunch != isChecked) prefs.autoLaunch = isChecked
            // The choice applies the next time the app opens, as the label says.
            // Taking the auto-start latch here keeps a resume (a dialog, Home)
            // from starting a match this session the instant it is switched on.
            hasAutoLaunched = true
            showDetail(
                getString(R.string.direct_launch),
                getString(if (isChecked) R.string.direct_launch_on else R.string.direct_launch_off),
            )
        }
        // The whole row is the target, not just the switch's thumb: the label
        // and the switch sit inline in one band under the list.
        findViewById<View>(R.id.direct_launch_row).setOnClickListener {
            directLaunchSwitch.toggle()
        }
        // The project's repository, under that row. The URL is the one in the
        // Git remote, not a related-looking guess; a device with no browser
        // gets a toast rather than a crash.
        findViewById<View>(R.id.github_link_row).setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)))
            } catch (_: Throwable) {
                Toast.makeText(this, R.string.github_link_failed, Toast.LENGTH_SHORT).show()
            }
        }

        play.setOnClickListener {
            // A fresh quit-return may still carry the finger or key that
            // confirmed Exit in the match's menu. KICK OFF is deliberately
            // inert for that instant; the next tap is the player's.
            if (android.os.SystemClock.uptimeMillis() - quitReturnedAt < QUIT_INPUT_GUARD_MS) return@setOnClickListener
            Diagnostics.event("kickoff", "KICK OFF pressed from the launcher")
            select(play)
            showDetail(getString(R.string.play), status.text.toString())
            val gameDirectory = prefs.gameDirectory
            val installed = gameDirectory.isNotEmpty() && safely(false) {
                NativeBridge.nativeGameInstalled(gameDirectory)
            }
            if (installed) {
                startGame()
            } else if (detectedSource?.isFolder == true) {
                // Already extracted: played where it is, nothing copied.
                useFolder(detectedSource!!.file, null)
            } else if (detectedSource != null) {
                val intent = Intent(this, InstallActivity::class.java).apply {
                    putExtra(InstallActivity.EXTRA_INITIAL_PATH, detectedSource!!.file.absolutePath)
                    putExtra(InstallActivity.EXTRA_AUTO_START, true)
                }
                startActivity(intent)
            } else {
                // Nothing to play yet: the natural next step is choosing the folder.
                selectGameFolder()
            }
        }
        selectFolderButton.setOnClickListener {
            select(selectFolderButton)
            selectGameFolder()
        }
        installButton.setOnClickListener {
            select(installButton)
            showDetail(getString(R.string.install_game), getString(R.string.install_hint))
            if (detectedSources.size > 1) chooseSource()
            else startActivity(Intent(this, InstallActivity::class.java))
        }
        findViewById<Button>(R.id.driver).setOnClickListener {
            select(it as Button)
            showDetail(getString(R.string.graphics_driver), getString(R.string.driver_hint))
            startActivity(Intent(this, DriverActivity::class.java))
        }
        findViewById<Button>(R.id.settings).setOnClickListener {
            select(it as Button)
            showDetail(getString(R.string.entry_settings), getString(R.string.settings_hint))
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<Button>(R.id.log).setOnClickListener {
            select(it as Button)
            showDetail(getString(R.string.view_log), "")
            showLog()
        }
        findViewById<Button>(R.id.diagnostics).setOnClickListener {
            select(it as Button)
            showDetail(getString(R.string.diagnostics_title), getString(R.string.diagnostics_hint))
            exportDiagnostics()
        }
        updatesButton.setOnClickListener {
            select(updatesButton)
            showDetail(getString(R.string.check_updates), "")
            checkForUpdates(manual = true)
        }
        languageButton.setOnClickListener {
            select(languageButton)
            showDetail(getString(R.string.language), getString(R.string.language_hint))
            LanguagePicker.show(this, prefs)
        }
        findViewById<Button>(R.id.patches).setOnClickListener {
            select(it as Button)
            showDetail(getString(R.string.patches_menu), getString(R.string.patches_hint))
            startActivity(Intent(this, PatchesActivity::class.java))
        }
        // Dark Mode, directly under PATCHES: its label carries the state and
        // the whole launcher is rebuilt in the chosen palette, which is also
        // what every page and dialog opened from here will use.
        darkModeButton.text = getString(
            if (prefs.darkMode) R.string.dark_mode_on else R.string.dark_mode_off,
        )
        darkModeButton.setOnClickListener {
            select(darkModeButton)
            prefs.darkMode = !prefs.darkMode
            recreate()
        }
        quitButton.setOnClickListener {
            select(quitButton)
            finishAndRemoveTask()
        }
        // The cursor starts on KICK OFF, and the strip at the foot scrolls
        // (a marquee runs only on a selected view).
        select(play)
        footer.isSelected = true

        // Whatever killed the app last time, shown before anything else is
        // attempted -- it may well be about to happen again.
        val crash = Trail.lastCrash(this)
        if (crash.isNotEmpty()) showLastCrash(crash)

        // The library is loaded after the screen exists, so a failure here
        // is reported rather than fatal. The breadcrumb is what identifies a
        // native crash inside the load itself, which no handler can catch.
        Trail.note(this, "launcher: loading the runtime library")
        nativeReady = NativeBridge.ensureInitialized(this)
        Trail.clear(this)
        checkForUpdates()
        predownloadDriver()
        seedBundledDrivers()
    }

    /**
     * The GPU as Android's own Vulkan reports it, cached across launches and
     * re-read when the app is updated. Never derived from the device name: the
     * driver sections, package checks and the cache keys all key off this.
     */
    private fun probedGpu(): GpuInfo? {
        val build = android.os.Build.FINGERPRINT ?: ""
        val cached = prefs.gpuInfo()
        if (cached != null && prefs.gpuProbedBuild == build) return cached
        if (!nativeReady && !NativeBridge.isLoaded()) return cached
        val text = try { NativeBridge.nativeProbeGpu() } catch (_: Throwable) { null }
        val info = GpuProbe.parse(text) ?: return cached
        prefs.saveGpuInfo(info, build)
        return info
    }

    /**
     * A Mali package bundled in the APK is stored once, on a Mali phone, and
     * never selected. It does not replace an imported driver; see BundledDriver.
     */
    private fun seedBundledDrivers() {
        if (prefs.maliBundledSeeded) return
        thread(name = "driver-seed", isDaemon = true) {
            val info = probedGpu()
            if (info?.vendor != DriverVendor.MALI) {
                prefs.maliBundledSeeded = true
                return@thread
            }
            BundledDriver.seed(this, prefs)
        }
    }

    /**
     * First run on an Adreno phone: fetch the matching Turnip build in the
     * background so it is in the driver list. It is only stored; choosing it
     * is the player's call (Graphics driver).
     */
    private fun predownloadDriver() {
        if (prefs.driverAutoTried) return
        thread(name = "driver-predownload", isDaemon = true) {
            // Turnip is an Adreno driver. On a Mali phone the first-run fetch
            // would only fail, and its list belongs to the other section now.
            if (probedGpu()?.vendor != DriverVendor.ADRENO) {
                prefs.driverAutoTried = true
                return@thread
            }
            val renderer = try { DeviceProfile.detect(this, prefs).specs.gpu } catch (_: Throwable) { "" }
            if (!DriverDownloader.suitable(renderer)) {
                prefs.driverAutoTried = true
                return@thread
            }
            val store = DriverStore(this, DriverVendor.ADRENO)
            if (store.list().isNotEmpty()) {
                prefs.driverAutoTried = true
                return@thread
            }
            // Offline now is not a verdict: try again next launch.
            val result = DriverDownloader.download(this, renderer, store)
            if (result is DriverDownloader.Result.Done) prefs.driverAutoTried = true
        }
    }

    override fun onDestroy() {
        UpdateUi.release(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (QuickGraphics.takeRelaunch(intent, prefs)) relaunchRequested = true
    }

    override fun onResume() {
        super.onResume()
        // Back from the all-files permission screen with a folder waiting.
        // This comes first so a freshly chosen folder is what refresh() shows
        // (and what direct launch would start).
        resumePendingFolder()
        refresh()
        UpdateUi.resume(this)
        // A launcher that comes back from a run says whether that run's
        // process is still alive. Alive after the screen went away means the
        // app left on purpose; gone means the process died, which is the one
        // thing the game's own log cannot write down.
        Diagnostics.event("launcher", "resumed, game process alive=" + gameProcessAlive())
    }

    /** Whether the run's process exists right now. */
    private fun gameProcessAlive(): Boolean = try {
        val manager = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        manager.runningAppProcesses?.any { it.processName == "$packageName:game" } == true
    } catch (_: Throwable) {
        false
    }

    // ---- choosing the game folder ------------------------------------------------

    /**
     * Select Game Folder: the system folder picker, then -- only if the folder
     * is outside the app's own storage and Android has not yet allowed the app
     * to read it -- the permission prompt. The game runs from the chosen folder
     * as it lies; nothing is copied unless the player prefers that.
     */
    private fun selectGameFolder() {
        showDetail(getString(R.string.entry_select_folder), getString(R.string.select_folder_hint))
        try {
            pickTree.launch(null)
        } catch (_: Throwable) {
            message(getString(R.string.folder_unreadable_path))
        }
    }

    private fun onFolderPicked(tree: Uri) {
        val picked = GameFolder.pathOf(tree)
        if (picked == null) {
            // A provider with no path behind it: the only way in is a copy.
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
        useFolder(File(path), tree)
    }

    /** Looks for default.xex in the folder (or one level down) and offers to use it. */
    private fun useFolder(picked: File, tree: Uri?) {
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

    private fun verifyAndSet(game: File, picked: File) {
        thread(name = "folder-hash") {
            val matches = GameLocator.verify(
                File(game, GameFolder.XEX),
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

    private fun setGameFolder(game: File, picked: File) {
        prefs.gameDirectory = game.absolutePath
        val inside = if (game != picked) getString(R.string.folder_found_inside, game.absolutePath) + "\n\n" else ""
        showDetail(getString(R.string.folder_title), inside + getString(R.string.folder_set, game.absolutePath))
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

    private fun message(text: String) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(R.string.close, null).show()
    }

    // ---- the menu's state ------------------------------------------------------------

    /**
     * A15: the second panel. It reports what the next run will use, resolved by
     * the same layers and the same function `GameActivity.applyOptions()` uses,
     * so the panel cannot describe a run that will not happen. The engine's own
     * scale report is not available from the launcher process, so the internal
     * resolution shown is the request; the engine confirms or steps it down at
     * start and the IMAGE page's panel reports that answer during a run.
     */
    private fun showActiveRun() {
        // GPU profiles no longer route a run, so the panel is the player's own
        // settings plus the two rules that remain: 30 under frame generation,
        // and the phone's RAM rule.
        val panel120 = panelSupports120()
        val active = ActiveSettings.active(
            profile = null,
            stored = storedValues(),
            internalScalePercent = prefs.renderScale,
            stretchToScreen = prefs.stretchToScreen,
            sceneScaleExplicit = prefs.sceneScaleExplicit,
            frameGeneration = prefs.frameGeneration || (prefs.fpsLimit >= 120 && panel120),
            overrides = GpuProfiles.Overrides(),
            economy = economy(),
        )
        // 120 is a configured 2x target, not a rate the panel is guaranteed to
        // show: say which one this phone can do, and never report 120 on a
        // panel that has no 118-121 Hz mode.
        val rate = if (prefs.fpsLimit >= 120 && !panel120) 60 else active.frameLimit
        val suffix = when {
            prefs.fpsLimit >= 120 && panel120 -> " · " + getString(R.string.active_frame_generation)
            prefs.fpsLimit >= 120 -> " · " + getString(R.string.active_no_120)
            else -> ""
        }
        activeRun.text = getString(
            R.string.active_summary,
            rate,
            active.internalScalePercent,
            getString(ActiveSettings.crowdLabel(active.crowdLevel)),
            active.scenePercent,
        ) + suffix
    }

    /** The options a run starts from, exactly as `GameActivity.applyOptions()` reads them. */
    private fun storedValues(): GpuRouter.Values = GpuRouter.Values(
        sceneScalePercent = prefs.sceneScalePercent,
        multisampling = prefs.multisampling,
        fsr = prefs.fsr,
        fpsLimit = prefs.fpsLimit,
        lowMemory = prefs.lowMemory,
        heatScale = prefs.heatScale,
        loadScale = prefs.loadScale,
        maxAniso = prefs.maxAniso,
        crowdLevel = prefs.crowdLevel,
        shadows = prefs.shadows,
    )

    /** The player's pick, else the match of the cached probe; null routes nothing. */
    private fun activeProfile(): GpuProfiles.Profile? = try {
        val profiles = GpuProfiles.load(assets)
        val chosen = prefs.shellProfileId
        if (chosen.isNotEmpty()) profiles?.firstOrNull { it.id == chosen }
        else prefs.gpuInfo()?.let { info ->
            GpuProfiles.match(profiles, GpuProfiles.Identity(info.vendorId, info.deviceId, info.name))
        }
    } catch (_: Throwable) {
        null
    }

    private fun economy(): Boolean = GpuRouter.economy(totalMemoryMB())

    /** Whether a display mode sits in the 118-121 Hz window the native guard accepts. */
    private fun panelSupports120(): Boolean = try {
        val shown = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display
        else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }
        shown?.supportedModes?.any { it.refreshRate >= 118f && it.refreshRate <= 121f } == true
    } catch (_: Throwable) {
        false
    }

    /** The phone's RAM in MB, for economy mode; 0 when it cannot be read. */
    private fun totalMemoryMB(): Long = try {
        val manager = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val info = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        info.totalMem / (1024L * 1024L)
    } catch (_: Throwable) {
        0L
    }

    private fun refresh() {
        showActiveRun()
        if (!nativeReady) {
            status.text = getString(
                R.string.status_library_missing,
                NativeBridge.loadError() ?: getString(R.string.unknown_reason),
            )
            play.isEnabled = false
            setTicker(getString(
                R.string.footer, device(), getString(R.string.driver_system),
                BuildConfig.BUILD_SHA, BuildConfig.BUILD_STAMP,
            ))
            return
        }

        // The chosen folder first; when there is none, or it has gone, look for
        // the game ourselves. Only when that finds nothing does the player
        // have to point at it. The rule itself lives in GameLocator so it can
        // be tested without a screen (P1-T01).
        val resolution = GameLocator.resolve(
            stored = prefs.gameDirectory,
            installed = { safely(false) { NativeBridge.nativeGameInstalled(it) } },
            autoDetect = { GameFolder.autoDetect(this)?.absolutePath },
        )
        if (resolution.autoFound) prefs.gameDirectory = resolution.directory
        val gameDirectory = resolution.directory
        val autoFound = resolution.autoFound
        val installed = resolution.installed

        if (installed) {
            play.isEnabled = true
            play.text = getString(R.string.play)
            status.text = getString(if (autoFound) R.string.status_ready_auto else R.string.status_ready, gameDirectory)
            installButton.visibility = android.view.View.GONE

            if (relaunchRequested) {
                // An explicit "apply & restart" is a new match, so it wins
                // over the quit latch: QuickGraphics starts this activity and
                // ends the run in the same breath, and the latch exists to
                // stop an *unasked-for* start, not that one.
                relaunchRequested = false
                hasAutoLaunched = true
                prefs.clearMatchQuit()
                startGameWhenPreviousRunIsGone()
                return
            }
            // Back from a match the player quit: the Main Menu is where Quit
            // Game asked to be. "Kick off straight away" is about opening the
            // app, not about answering that question. The latch is checked on
            // every resume and is not consumed, so a launcher rebuilt on the
            // way back (rotation, low memory) or resumed again still stays on
            // the menu instead of starting another match.
            //
            // A fresh launch is not that return, though: the player may have
            // gone In-App Menu > Exit > Main Menu > Quit and opened the app
            // again, which is "opening the app" in the switch's own words.
            // `coldStart` tells the two apart, so the latch only holds a
            // rebuilt or resumed launcher -- never a new one.
            if (!coldStart && prefs.matchQuitRecently()) {
                hasAutoLaunched = true
                if (quitReturnedAt == 0L) quitReturnedAt = android.os.SystemClock.uptimeMillis()
                return
            }
            // A match starts by itself on a fresh launch only. `coldStart`
            // keeps a rebuilt screen (a rotation, a restart underneath the
            // player) from counting as "the app was opened", and the latch
            // keeps every later resume of the same instance on the menu.
            if (prefs.autoLaunch && !hasAutoLaunched && coldStart) {
                hasAutoLaunched = true
                // The latch has done its job for the return that set it; a
                // match started by opening the app must not leave it behind
                // for the next resume of this launcher.
                prefs.clearMatchQuit()
                startGame()
                return
            }
        } else {
            // Whatever disc images and extracted folders can be seen. The one the
            // player last picked wins; otherwise the likeliest (GameSources.find).
            detectedSources = GameSources.find(this, File(gameDirectory.ifEmpty { "/nonexistent" }))
            val chosen = detectedSources.firstOrNull { it.file.absolutePath == prefs.lastSource }
                ?: detectedSources.firstOrNull()
            detectedSource = chosen
            installButton.visibility = android.view.View.VISIBLE

            if (gameDirectory.isNotEmpty()) {
                // A folder was chosen but is no longer usable: say why.
                play.isEnabled = false
                play.text = getString(R.string.play)
                status.text = getString(
                    if (!GameFolder.hasAccess(this) && !gameDirectory.startsWith(filesDirParent()))
                        R.string.status_needs_access else R.string.status_folder_missing,
                    gameDirectory,
                )
            } else if (chosen != null) {
                play.isEnabled = true
                play.text = getString(if (chosen.isFolder) R.string.play else R.string.install_and_play)
                val more = if (detectedSources.size > 1) "\n" + getString(R.string.source_more, detectedSources.size - 1) else ""
                val ready = getString(
                    if (chosen.isFolder) R.string.source_plays_here else R.string.source_ready_setup,
                )
                status.text = getString(R.string.source_found, kindName(chosen), chosen.file.name, ready) + more
                installButton.text = if (detectedSources.size > 1) {
                    getString(R.string.choose_game_source, detectedSources.size)
                } else {
                    getString(R.string.choose_another_source)
                }
            } else {
                play.isEnabled = true
                play.text = getString(R.string.play)
                status.text = getString(R.string.status_not_installed)
                installButton.text = getString(R.string.entry_install)
                // Nothing installed and nothing to install from in sight: installing is the only way on.
                if (!installRequired) {
                    installRequired = true
                    startActivity(Intent(this, InstallActivity::class.java).putExtra(InstallActivity.EXTRA_REQUIRED, true))
                }
            }
        }

        applyDriverChoice()
        setTicker(getString(
            R.string.footer, device(), currentDriverName(),
            BuildConfig.BUILD_SHA, BuildConfig.BUILD_STAMP,
        ))
    }

    /**
     * Replacing the text stops a TextView's marquee: the run was started when
     * the strip was selected, and new text leaves that animation at a standstill
     * (the strip looked frozen). Selecting it again restarts the run from the
     * new text; the posted pass catches the case where the text has not been
     * laid out yet on the first frame.
     */
    private fun setTicker(text: CharSequence) {
        footer.text = text
        restartTicker()
        footer.post { restartTicker() }
    }

    private fun restartTicker() {
        footer.isSelected = false
        footer.isSelected = true
    }

    private fun filesDirParent(): String = (getExternalFilesDir(null) ?: filesDir).absolutePath

    /** Pick which disc image or folder to install from, or go and look for another. */
    private fun chooseSource() {
        val names = detectedSources.map {
            "${it.file.name}  (${kindName(it)}, ${android.text.format.Formatter.formatFileSize(this, it.bytes)})"
        } + getString(R.string.choose_source)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.install_game)
            .setItems(names.toTypedArray()) { _, which ->
                if (which < detectedSources.size) {
                    prefs.lastSource = detectedSources[which].file.absolutePath
                    refresh()
                } else {
                    startActivity(Intent(this, InstallActivity::class.java))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** "folder" or "ISO" in the player's language, for the status line. */
    private fun kindName(source: GameSource): String =
        getString(if (source.isFolder) R.string.source_kind_folder else R.string.source_kind_iso)

    private fun device(): String {
        val vkVersion = packageManager.systemAvailableFeatures
            .firstOrNull { it.name == "android.hardware.vulkan.version" }?.version ?: 0
        val vkMajor = vkVersion shr 22
        val vkMinor = (vkVersion shr 12) and 0x3ff
        val vkStr = if (vkVersion > 0) "Vulkan $vkMajor.$vkMinor" else "No Vulkan"
        return "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} ($vkStr), " +
            "Android ${android.os.Build.VERSION.RELEASE}"
    }

    /** A native call that must not take the launcher with it if it fails. */
    private fun <T> safely(fallback: T, call: () -> T): T = try {
        call()
    } catch (_: Throwable) {
        fallback
    }

    private fun applyDriverChoice() {
        val directory = prefs.driverDirectory
        val library = prefs.driverLibrary
        val decision = DriverApplier.decide(
            directory = directory,
            library = library,
            expectedVendor = prefs.gpuInfo()?.vendor,
            storedVendor = DriverVendor.ofStorePath(directory),
            libraryExists = directory.isNotEmpty() && File(directory, library).exists(),
        )
        when (decision) {
            // The other family's package can never be the active driver, even if
            // a preference came from an older build or a restored backup.
            DriverDecision.CLEAR_FOREIGN -> {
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
            DriverDecision.CLEAR_MISSING -> {
                // A driver that was deleted from underneath the setting.
                prefs.driverDirectory = ""
                prefs.driverLibrary = ""
                safely(Unit) { NativeBridge.nativeSelectDriver("", "") }
            }
            DriverDecision.NOTHING -> safely(Unit) { NativeBridge.nativeSelectDriver("", "") }
        }
    }

    private fun currentDriverName(): String =
        DriverApplier.label(prefs.driverDirectory, getString(R.string.driver_system))

    /**
     * The run that asked to be restarted is being killed as this is called: a
     * start now would find its activity still there (it is single task), bring
     * it forward and lose it a moment later. Wait for its process to be gone.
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
        // A match is being asked for on purpose: the quit latch has done its job.
        prefs.clearMatchQuit()
        // A copy of the saves before every run (SaveBackup), taken before the
        // game's process exists, so nothing is writing them while they are read.
        val context = applicationContext
        PreRunActions.backupThenStart(
            backup = { SaveBackup.automatic(context, prefs) },
            start = { GameActivity.start(this) },
        )
    }

    private fun showDetail(title: String, text: String) {
        detailTitle.text = title
        detailText.text = text
    }

    private var selectedEntry: Button? = null
    private var selectedColors: android.content.res.ColorStateList? = null

    /**
     * PES 6's cursor on the chosen entry: the ring beside it, the band under it,
     * its text in gold. The one before gets its own colour back.
     */
    private fun select(entry: Button) {
        selectedEntry?.let { previous ->
            previous.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            previous.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_menu_cursor_space, 0, 0, 0)
            selectedColors?.let { previous.setTextColor(it) }
        }
        selectedEntry = entry
        selectedColors = entry.textColors
        entry.setBackgroundResource(R.drawable.bg_entry_selected)
        entry.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_menu_cursor, 0, 0, 0)
        entry.setTextColor(getColor(R.color.pes_gold))
    }

    /**
     * Asks the release feed what the newest published release is.
     *
     * The check on start-up only speaks when there is something newer than this
     * install and it is not a version the player has skipped. The one the player
     * asks for always answers: the newer release, the newest version, or what
     * stopped the check -- never "up to date" because a request failed.
     */
    private fun checkForUpdates(manual: Boolean = false) {
        // The screens and the download live in UpdateUi now (P1-T03), so the
        // shell and this launcher ask the feed the same way.
        UpdateUi.check(this, manual) { text -> message(text) }
    }

    private fun showLastCrash(crash: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.last_crash)
            .setMessage(crash.take(4000))
            .setPositiveButton(R.string.close) { _, _ -> Trail.forgetCrash(this) }
            .setNeutralButton(R.string.share) { _, _ -> share(crash) }
            .show()
    }

    /**
     * The log screen: a summary of it, with the whole thing one button away
     * (LogSummary says what is kept and what is only counted). Share sends the
     * whole log, because that is what a bug report needs.
     */
    private fun showLog() {
        // The log screens moved into LogUi (P1-T04) so the shell shows the same
        // summary, the same whole log and the same EXPORT REPORT.
        LogUi.show(this, nativeReady)
    }

    /**
     * EXPORT DIAGNOSTICS: gathers this launch's events, the runtime's log and
     * the crash trail into one text file, and offers it to share. The export
     * runs off the main thread (it hashes the engine and reads up to 2 MB of
     * logs), so a slow disk does not freeze the menu.
     */
    private fun exportDiagnostics() {
        if (Diagnostics.sessions(this).isEmpty()) {
            message(getString(R.string.diagnostics_empty))
            return
        }
        val progress = android.app.ProgressDialog.show(
            this, "", getString(R.string.diagnostics_title), true, false,
        )
        thread(name = "diagnostics-export", isDaemon = true) {
            val result = runCatching { Diagnostics.export(this, prefs) }
            runOnUiThread {
                progress.dismiss()
                result.onSuccess { file ->
                    AlertDialog.Builder(this)
                        .setTitle(R.string.diagnostics_title)
                        .setMessage(getString(R.string.diagnostics_exported, file.absolutePath))
                        .setPositiveButton(R.string.close, null)
                        .setNeutralButton(R.string.diagnostics_share) { _, _ ->
                            shareDiagnostics(Diagnostics.shareable(this, file))
                        }
                        .show()
                }.onFailure {
                    message(getString(R.string.diagnostics_export_failed, it.message ?: "?"))
                }
            }
        }
    }

    /** One file, through the same FileProvider the captures use. */
    private fun shareDiagnostics(file: File) {
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.captures", file,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "PES 2017 Kick Off diagnostics")
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.diagnostics_share)))
        } catch (error: Throwable) {
            message(getString(R.string.diagnostics_export_failed, error.message ?: "?"))
        }
    }

    /** Everything, as it was, for when the summary is not enough. */
    private fun showWholeLog() {
        LogUi.showWhole(this, nativeReady)
    }

    private fun share(text: String) {
        val intent = Intent(Intent.ACTION_SEND)
        intent.type = "text/plain"
        intent.putExtra(Intent.EXTRA_SUBJECT, "PES 2017 log")
        intent.putExtra(Intent.EXTRA_TEXT, text.takeLast(200_000))
        startActivity(Intent.createChooser(intent, getString(R.string.share)))
    }
}

/**
 * How long KICK OFF ignores its first press after a match was quit. The
 * confirmation that left the match can arrive as a click or a key on the
 * launcher's window as it appears; this is shorter than a deliberate tap, and
 * long enough to swallow that one event.
 */
private const val QUIT_INPUT_GUARD_MS = 700L

/** The repository this build comes from, as `git remote -v` names it. */
private const val GITHUB_URL = "https://github.com/typhon-op/pes2017-recomp"

/** The end of a file, which is the part of a log anyone wants. */
fun File.readTextTail(bytes: Int): String = try {
    val length = length()
    if (length <= bytes) readText()
    else inputStream().use { stream ->
        stream.skip(length - bytes)
        stream.readBytes().toString(Charsets.UTF_8)
    }
} catch (_: Throwable) {
    ""
}

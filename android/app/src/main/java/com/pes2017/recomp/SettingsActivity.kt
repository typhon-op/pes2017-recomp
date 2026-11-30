package com.pes2017.recomp

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import kotlin.math.roundToInt

/**
 * Everything the player can change outside a match. Each setting is written
 * the moment it is touched: there is no "apply", because there is nothing
 * to apply to -- the values are read when a match starts (GameActivity).
 */
class SettingsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TAB = "pes17.tab"
        const val TAB_GRAPHICS = 0
        const val TAB_CONTROLS = 1
        const val TAB_ADVANCED = 2
        const val TAB_FILES = 3
    }

    private lateinit var prefs: Prefs
    private val tabButtons = mutableListOf<Button>()
    private val tabPages = mutableListOf<android.view.View>()
    private lateinit var storageAccess: TextView
    private lateinit var grantStorage: Button
    private lateinit var savesSummary: TextView

    // Save backups (SaveBackup): written where the player picks, read from a file they pick.
    private val createBackup = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> if (uri != null) backupTo(uri) }
    private val openBackup = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) confirmRestore { contentResolver.openInputStream(uri) } }

    /** BACK UP GAME FILES…: a destination picked with Android's own folder picker. */
    private val backupGameFiles = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { uri -> if (uri != null) startGameBackup(uri) }

    /** Set while a backup is running: the copy stops at the next buffer. */
    private var backupCancelled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The player's Light or Dark Mode, before any view resolves a colour.
        WrapperTheme.apply(this)
        setContentView(R.layout.activity_settings)
        WrapperTheme.dimArtwork(this)
        // BACK on the strip along the top; through the dispatcher, so a screen's own back handling (the install's
        // "stop copying?") applies to it too.
        findViewById<android.view.View>(R.id.back_button).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        prefs = Prefs(this)
        title = getString(R.string.entry_settings)

        // ---- tab bar (plain views, no new deps): one page visible at a time ----
        listOf(R.id.tab_graphics, R.id.tab_controls, R.id.tab_advanced, R.id.tab_files)
            .forEach { tabButtons.add(findViewById(it)) }
        listOf(R.id.page_graphics, R.id.page_controls, R.id.page_advanced, R.id.page_files)
            .forEach { tabPages.add(findViewById(it)) }
        // Performance is part of the graphics tab: shown and hidden with it (selectTab).
        tabButtons.forEachIndexed { index, button -> button.setOnClickListener { selectTab(index) } }
        selectTab(intent.getIntExtra(EXTRA_TAB, TAB_GRAPHICS).coerceIn(0, tabPages.size - 1))

        // ---- graphics: preset, display, image quality ----
        presets()
        bar(R.id.resolution, R.id.resolution_label, 65, ((prefs.resolutionScale * 100f) - 35f).roundToInt(),
            { getString(R.string.resolution, it + 35) }) { prefs.resolutionScale = (it + 35) / 100f }
        // Screen scaling (ScreenScaling): Preserve aspect ratio, Keep 16:9 or
        // Stretch to fill screen. Stretch is what gives a 4:3 or 16:10 tablet
        // the whole screen with no black bars (issue #8); Keep 16:9 is the
        // picture an install whose old Widescreen switch was off already had,
        // and it is one of the options now rather than a state this page could
        // not select. PES17_SCALING and PES17_ASPECT, at the next start; the pad
        // is laid out in window space and does not move.
        //
        // A plain group listener: every value the radio can show is a value the
        // store can hold (ScreenScaling.migrated), so the checked button always
        // names the current picture and a tap on another one is a real change.
        //
        // Only the selected option's paragraph is shown: three explanations at
        // once turned a one-line choice into a wall of text, and the two that
        // do not describe the picture on screen are the ones a player has to
        // read past to find the one that does.
        val scalingIds = intArrayOf(R.id.scaling_preserve, R.id.scaling_fit, R.id.scaling_stretch)
        val scalingHintIds = intArrayOf(
            R.id.scaling_preserve_hint,
            R.id.scaling_fit_hint,
            R.id.scaling_stretch_hint,
        )
        val scaling: android.widget.RadioGroup = findViewById(R.id.screen_scaling)
        fun showScalingHint(index: Int) {
            scalingHintIds.forEachIndexed { hint, id ->
                findViewById<TextView>(id).visibility =
                    if (hint == index) android.view.View.VISIBLE else android.view.View.GONE
            }
        }
        scaling.check(scalingIds[ScreenScaling.indexOf(prefs.screenScaling)])
        showScalingHint(ScreenScaling.indexOf(prefs.screenScaling))
        scaling.setOnCheckedChangeListener { _, id ->
            val index = scalingIds.indexOf(id)
            if (index >= 0) {
                prefs.screenScaling = ScreenScaling.VALUES[index]
                showScalingHint(index)
            }
        }
        bar(R.id.ball_scale, R.id.ball_scale_label, 20, (prefs.ballScalePercent - 100) / 10,
            { getString(R.string.ball_scale, 100 + it * 10) }) { prefs.ballScalePercent = 100 + it * 10 }
        bar(R.id.scene_scale, R.id.scene_scale_label, GraphicsOptions.SCENE_PERCENT.size - 1,
            GraphicsOptions.SCENE_PERCENT.indexOf(prefs.sceneScalePercent),
            { getString(R.string.scene_scale, GraphicsOptions.SCENE_PERCENT[it]) }) {
            prefs.sceneScalePercent = GraphicsOptions.SCENE_PERCENT[it]; presetTouched()
        }
        switch(R.id.msaa, prefs.multisampling) { prefs.multisampling = it; presetTouched() }
        switch(R.id.fsr, prefs.fsr) { prefs.fsr = it; presetTouched() }
        switch(R.id.frame_gen, prefs.frameGeneration) { prefs.frameGeneration = it; showRefreshChoice(!it) }
        bar(R.id.aniso, R.id.aniso_label, GraphicsOptions.MAX_ANISO.size - 1,
            GraphicsOptions.MAX_ANISO.indexOf(prefs.maxAniso),
            { getString(R.string.aniso, GraphicsOptions.MAX_ANISO[it]) }) {
            prefs.maxAniso = GraphicsOptions.MAX_ANISO[it]; presetTouched()
        }
        switch(R.id.black_guard, prefs.blackGuard) { prefs.blackGuard = it }
        // Experiments: arena size (Auto, 128, 192, 256, 320 MB) and four switches the runtime already has.
        val arenaIds = intArrayOf(R.id.arena_auto, R.id.arena_128, R.id.arena_192, R.id.arena_256, R.id.arena_320)
        val arenaSizes = intArrayOf(0, 128, 192, 256, 320)
        val arena: android.widget.RadioGroup = findViewById(R.id.arena_size)
        arena.check(arenaIds[arenaSizes.indexOf(prefs.arenaMB).coerceAtLeast(0)])
        arena.setOnCheckedChangeListener { _, id -> prefs.arenaMB = arenaSizes[arenaIds.indexOf(id).coerceAtLeast(0)] }
        switch(R.id.exp_legacy, prefs.expLegacy) { prefs.expLegacy = it }
        switch(R.id.exp_no_table, prefs.expNoTable) { prefs.expNoTable = it }
        switch(R.id.exp_bc_hw, prefs.expBcHw) { prefs.expBcHw = it }
        switch(R.id.exp_dynamic_depth, prefs.expDynamicDepth) { prefs.expDynamicDepth = it }
        bar(R.id.fsr_sharp, R.id.fsr_sharp_label, 20, (prefs.fsrSharpness * 10f).roundToInt(),
            { getString(R.string.fsr_sharp, it / 10f) }) { prefs.fsrSharpness = it / 10f }

        // ---- performance: frame rate, heat and battery ----
        bar(R.id.fps_limit, R.id.fps_limit_label, GraphicsOptions.FPS_LIMIT.size - 1,
            GraphicsOptions.FPS_LIMIT.indexOf(prefs.fpsLimit),
            { getString(R.string.fps_limit, GraphicsOptions.FPS_LIMIT[it]) }) {
            prefs.fpsLimit = GraphicsOptions.FPS_LIMIT[it]; presetTouched()
        }
        switch(R.id.prefer60, prefs.prefer60Hz) { prefs.prefer60Hz = it }
        switch(R.id.match_refresh, prefs.matchRefresh) { prefs.matchRefresh = it }
        // Frame pacing: its own keys, shared with the in-match page
        // (QuickGraphics). It is not a quality-preset setting, so these
        // listeners never call presetTouched() and never mark the preset Custom.
        val pacingIds = intArrayOf(R.id.pacing_auto, R.id.pacing_smooth, R.id.pacing_compat)
        val pacing: android.widget.RadioGroup = findViewById(R.id.frame_pacing)
        pacing.check(pacingIds[FramePacingOptions.MODES.indexOf(prefs.framePacing)])
        pacing.setOnCheckedChangeListener { _, id ->
            val index = pacingIds.indexOf(id)
            if (index >= 0) prefs.framePacing = FramePacingOptions.MODES[index]
        }
        val refreshIds = intArrayOf(R.id.pacing_refresh_system, R.id.pacing_refresh_prefer60)
        val pacingRefresh: android.widget.RadioGroup = findViewById(R.id.frame_pacing_refresh)
        pacingRefresh.check(refreshIds[FramePacingOptions.REFRESHES.indexOf(prefs.framePacingRefresh)])
        pacingRefresh.setOnCheckedChangeListener { _, id ->
            val index = refreshIds.indexOf(id)
            if (index >= 0) prefs.framePacingRefresh = FramePacingOptions.REFRESHES[index]
        }
        // CPU Pinning: one of the engine's own modes for where the title's
        // threads run, sent as PES17_PINNING before the game starts. Not a
        // quality preset setting either: it changes no pixel.
        val pinningIds = intArrayOf(R.id.cpu_pinning_auto, R.id.cpu_pinning_wide)
        val pinning: android.widget.RadioGroup = findViewById(R.id.cpu_pinning)
        pinning.check(pinningIds[CpuPinning.VALUES.indexOf(prefs.cpuPinning).coerceAtLeast(0)])
        pinning.setOnCheckedChangeListener { _, id ->
            val index = pinningIds.indexOf(id)
            if (index >= 0) prefs.cpuPinning = CpuPinning.VALUES[index]
        }
        // Frame generation owns 60 Hz, so the 30 FPS refresh preference has
        // nothing to choose while it is on (the hint says so as well).
        showRefreshChoice(!prefs.frameGeneration)
        // Off / Minimal / Normal / Complete, in Prefs.HUD_* order.
        val hudChoices = intArrayOf(R.id.hud_off, R.id.hud_minimal, R.id.hud_normal, R.id.hud_complete)
        val hudLevel: android.widget.RadioGroup = findViewById(R.id.hud_level)
        hudLevel.check(hudChoices[prefs.hudLevel])
        hudLevel.setOnCheckedChangeListener { _, id -> prefs.hudLevel = hudChoices.indexOf(id).coerceAtLeast(0) }
        switch(R.id.heat_scale, prefs.heatScale) { prefs.heatScale = it; presetTouched() }
        showSceneScaleOptions()
        switch(R.id.perf_hint, prefs.perfHint) { prefs.perfHint = it }
        switch(R.id.crowd, prefs.crowd) { prefs.crowd = it }

        // ---- controls and sound ----
        switch(R.id.touch, prefs.touchControls) { prefs.touchControls = it }
        switch(R.id.gamepad, prefs.gamepadEnabled) { prefs.gamepadEnabled = it }
        // One haptics switch for the pad and the match alike (Haptics).
        switch(R.id.vibration, prefs.haptics) { prefs.haptics = it }
        switch(R.id.control_fx, prefs.controlFx != ControlTheme.FX_OFF) {
            prefs.controlFx = if (it) ControlTheme.FX_SUBTLE else ControlTheme.FX_OFF
        }
        switch(R.id.flick_skill_stick, prefs.flickSkillStick) { prefs.flickSkillStick = it }
        val stickMode: android.widget.RadioGroup = findViewById(R.id.stick_mode)
        stickMode.check(if (prefs.stickMode == Prefs.STICK_FIXED) R.id.stick_mode_fixed else R.id.stick_mode_move)
        stickMode.setOnCheckedChangeListener { _, id ->
            prefs.stickMode = if (id == R.id.stick_mode_fixed) Prefs.STICK_FIXED else Prefs.STICK_MOVE
        }
        val buttonStyle: android.widget.RadioGroup = findViewById(R.id.button_style)
        buttonStyle.check(if (prefs.playStationButtons) R.id.button_style_playstation else R.id.button_style_xbox)
        buttonStyle.setOnCheckedChangeListener { _, id -> prefs.playStationButtons = id == R.id.button_style_playstation }
        findViewById<Button>(R.id.arrange_controls).setOnClickListener {
            startActivity(Intent(this, ControlsEditorActivity::class.java))
        }
        findViewById<Button>(R.id.restore_defaults).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.restore_controls_confirm_title)
                .setMessage(R.string.restore_confirm_text)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.restore_defaults) { _, _ ->
                    val layout = ControlLayout.load(this)
                    // Saving first turns the pad being replaced into the backup,
                    // so the reset is always reversible once.
                    layout.save(this)
                    layout.resetAll()
                    layout.save(this)
                    Toast.makeText(this, R.string.restore_defaults_done, Toast.LENGTH_SHORT).show()
                }
                .show()
        }
        findViewById<Button>(R.id.restore_backup).setOnClickListener {
            val layout = ControlLayout.load(this)
            if (layout.restoreBackup(this)) {
                Toast.makeText(this, R.string.restore_backup_done, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, R.string.backup_missing, Toast.LENGTH_SHORT).show()
            }
        }
        switch(R.id.audio, prefs.audioEnabled) { prefs.audioEnabled = it }

        // ---- advanced: rendering, memory, testing ----
        // The three lists are Build 24's own options (GraphicsOptions): a slider
        // stops on exactly those values, and the value it prints is the one saved.
        bar(R.id.render_scale, R.id.render_scale_label, GraphicsOptions.INTERNAL_SCALE.size - 1,
            GraphicsOptions.INTERNAL_SCALE.indexOf(prefs.renderScale),
            { getString(R.string.render_scale, GraphicsOptions.INTERNAL_SCALE[it]) }) {
            prefs.renderScale = GraphicsOptions.INTERNAL_SCALE[it]
            // 2x and 3x set the scene's size themselves, so the two controls that
            // move it follow the multiplier rather than look live while ignored.
            showSceneScaleOptions()
        }
        switch(R.id.load_scale, prefs.loadScale) { prefs.loadScale = it; presetTouched() }
        switch(R.id.low_memory, prefs.lowMemory) { prefs.lowMemory = it; presetTouched() }
        // 0 means "let the runtime decide"; then 128 MB steps to 2 GB.
        bar(R.id.texture_budget, R.id.texture_label, 15,
            if (prefs.textureBudgetMB <= 0) 0 else (prefs.textureBudgetMB / 128).coerceIn(1, 15),
            { textureText(it) }) { prefs.textureBudgetMB = if (it == 0) 0 else it * 128 }
        switch(R.id.prewarm_all, prefs.prewarmAllShaders) { prefs.prewarmAllShaders = it }
        switch(R.id.gamepad_p2, prefs.padAsPlayer2) { prefs.padAsPlayer2 = it }
        // The test options only exist for someone who turned the developer tools on.
        // The bug-hunting experiments (arena size, render path, the black-frame guard) are the same: hidden
        // until then, and all off by default.
        val testing = listOf<android.view.View>(
            findViewById(R.id.testing_heading), findViewById(R.id.testing_group),
            findViewById(R.id.experiments_heading), findViewById(R.id.experiments_group),
            findViewById(R.id.black_guard), findViewById(R.id.black_guard_hint),
        )
        fun showTesting(on: Boolean) = testing.forEach { it.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE }
        showTesting(prefs.developerTools)
        switch(R.id.developer_tools, prefs.developerTools) { prefs.developerTools = it; showTesting(it) }

        // ---- the game files ----
        val paths: TextView = findViewById(R.id.paths)
        storageAccess = findViewById(R.id.storage_access)
        grantStorage = findViewById(R.id.grant_storage)
        grantStorage.setOnClickListener {
            val intent = GameFolder.accessIntent(this)
            if (intent != null) {
                try {
                    startActivity(intent)
                } catch (_: Throwable) {
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    } catch (_: Throwable) {
                    }
                }
            } else {
                requestPermissions(GameFolder.legacyPermissions, 1)
            }
        }
        findViewById<Button>(R.id.change_folder).setOnClickListener {
            // The folder picker lives in the main menu, where the permission
            // flow and the check of default.xex are.
            finish()
        }
        findViewById<Button>(R.id.forget).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.forget_install)
                .setMessage(R.string.forget_explained)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.reset) { _, _ ->
                    prefs.gameDirectory = ""
                    paths.text = getString(R.string.paths_none)
                }
                .show()
        }
        // BACK UP GAME FILES…: a copy of the game folder into a folder the
        // player picks (GameFilesBackup). It never moves or deletes anything --
        // the game folder is only read -- so it sits below FORGET, which is the
        // button that does change what the app uses.
        findViewById<Button>(R.id.backup_game_files).setOnClickListener {
            val game = prefs.gameDirectory.ifEmpty { null }?.let { java.io.File(it) }
            if (game == null || !game.isDirectory) {
                AlertDialog.Builder(this)
                    .setTitle(R.string.game_files_no_game)
                    .setMessage(R.string.game_files_no_game_body)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                return@setOnClickListener
            }
            backupGameFiles.launch(null)
        }
        paths.text = pathsText()

        // ---- save data ----
        savesSummary = findViewById(R.id.saves_summary)
        refreshSaves()
        findViewById<Button>(R.id.backup_saves).setOnClickListener {
            createBackup.launch(SaveBackup.suggestedName())
        }
        findViewById<Button>(R.id.restore_saves).setOnClickListener { chooseRestore() }

        // ---- storage ----
        val storage: TextView = findViewById(R.id.storage)
        refreshStorage(storage)
        findViewById<Button>(R.id.clear_shaders).setOnClickListener {
            shaderCacheFiles().forEach { try { it.delete() } catch (_: Throwable) {} }
            storage.text = getString(R.string.shaders_cleared)
            refreshStorage(storage)
        }
        findViewById<Button>(R.id.manage_captures).setOnClickListener {
            startActivity(Intent(this, CapturesActivity::class.java))
        }
        findViewById<Button>(R.id.clear_logs).setOnClickListener {
            listOf("game.log", "launcher.log", "last-crash-game.txt", "last-crash-launcher.txt").forEach {
                try {
                    java.io.File(filesDir, it).delete()
                } catch (_: Throwable) {
                }
            }
            storage.text = getString(R.string.logs_cleared)
            refreshStorage(storage)
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from the permission screen.
        val granted = GameFolder.hasAccess(this)
        storageAccess.setText(if (granted) R.string.storage_granted else R.string.storage_not_granted)
        grantStorage.visibility = if (granted) android.view.View.GONE else android.view.View.VISIBLE
    }

    /**
     * Low / Medium / High (DeviceProfile): a button writes its tier's settings and
     * the page is built again, so every slider and switch shows what it set.
     */
    private fun presets() {
        DeviceProfile.ensurePreset(this, prefs)
        DeviceProfile.ensureAniso(prefs)
        val detected = DeviceProfile.detect(this, prefs)
        val specs = detected.specs
        findViewById<TextView>(R.id.preset_detected).text = getString(
            R.string.preset_detected,
            tierName(detected.tier.name), detected.reason,
            specs.gpu.ifEmpty { getString(R.string.preset_gpu_unknown) },
            specs.fastCores, specs.fastestMHz, specs.totalMemoryMB / 1024.0,
        )
        presetLabel = findViewById(R.id.preset_label)
        presetLabel.text = getString(R.string.preset_label, tierName(prefs.preset))
        listOf(
            R.id.preset_lowest to DeviceProfile.Tier.LOWEST,
            R.id.preset_low to DeviceProfile.Tier.LOW,
            R.id.preset_medium to DeviceProfile.Tier.MEDIUM,
            R.id.preset_high to DeviceProfile.Tier.HIGH,
        ).forEach { (id, tier) ->
            findViewById<Button>(id).setOnClickListener {
                DeviceProfile.apply(prefs, tier)
                intent.putExtra(EXTRA_TAB, TAB_GRAPHICS)
                recreate()
            }
        }
    }

    private lateinit var presetLabel: TextView


    /** One of a preset's settings moved by hand: it is the player's own now. */
    private fun presetTouched() {
        if (prefs.preset == DeviceProfile.PRESET_CUSTOM) return
        prefs.preset = DeviceProfile.PRESET_CUSTOM
        presetLabel.text = getString(R.string.preset_label, tierName(prefs.preset))
    }

    private fun tierName(name: String): String = getString(
        when (name) {
            DeviceProfile.Tier.LOWEST.name -> R.string.preset_lowest
            DeviceProfile.Tier.LOW.name -> R.string.preset_low
            DeviceProfile.Tier.MEDIUM.name -> R.string.preset_medium
            DeviceProfile.Tier.HIGH.name -> R.string.preset_high
            else -> R.string.preset_custom
        },
    )

    private fun refreshSaves() {
        val saves = SaveBackup.savesDir(this, prefs)
        val packages = SaveBackup.packages(saves)
        savesSummary.text =
            if (packages.isEmpty()) getString(R.string.saves_none, saves.absolutePath)
            else getString(R.string.saves_summary, packages.size, saves.absolutePath, packages.joinToString(", "))
    }

    private fun backupTo(uri: android.net.Uri) {
        val saves = SaveBackup.savesDir(this, prefs)
        Thread {
            val message = try {
                val count = contentResolver.openOutputStream(uri)?.use { SaveBackup.write(saves, it) }
                    ?: throw IllegalStateException("cannot write there")
                getString(R.string.backup_done, count)
            } catch (t: Throwable) {
                getString(R.string.backup_failed, t.message ?: t.javaClass.simpleName)
            }
            runOnUiThread { android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show() }
        }.start()
    }

    /**
     * Copies the game folder into `<picked>/PES2017_GameFiles_Backup_<date>`
     * ([GameFilesBackup]): planned first, so an unreadable file stops the
     * backup before anything is written; streamed, so a pack larger than the
     * phone's memory copies like a small one; cancellable between buffers; and
     * read-only on the game folder whatever happens, which is what the page
     * says it does.
     */
    private fun startGameBackup(tree: android.net.Uri) {
        val game = prefs.gameDirectory.ifEmpty { null }?.let { java.io.File(it) } ?: return
        val progress = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            this.progress = 0
        }
        val label = TextView(this).apply { textSize = 13f }
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            addView(label)
            addView(progress)
        }
        backupCancelled = false
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.backup_game_files)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ -> backupCancelled = true }
            .create()
        dialog.show()
        val name = GameFilesBackup.folderName()
        Thread {
            val message = try {
                val planned = GameFilesBackup.plan(game)
                if (planned.files == 0) throw java.io.IOException(getString(R.string.backup_game_files_empty))
                val copied = GameFilesBackup.copy(
                    planned,
                    GameFilesTreeSink(contentResolver, tree, name),
                    isCancelled = { backupCancelled || isFinishing },
                    onProgress = { bytes, files ->
                        val thousandths =
                            if (planned.bytes <= 0L) 0 else (bytes * 1000 / planned.bytes).toInt()
                        runOnUiThread {
                            if (isFinishing) return@runOnUiThread
                            progress.progress = thousandths.coerceIn(0, 1000)
                            label.text = getString(
                                R.string.backup_game_files_progress,
                                PatchFormat.bytes(bytes), PatchFormat.bytes(planned.bytes), files,
                            )
                        }
                    },
                )
                getString(R.string.backup_game_files_done, copied, PatchFormat.bytes(planned.bytes), name)
            } catch (_: GameFilesBackup.Cancelled) {
                getString(R.string.backup_game_files_cancelled)
            } catch (t: Throwable) {
                getString(R.string.backup_game_files_failed, t.message ?: t.javaClass.simpleName)
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                dialog.dismiss()
                android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** A file the player picks, or one of the automatic backups, newest first. */
    private fun chooseRestore() {
        val automatic = SaveBackup.automaticBackups(this)
        val names = listOf(getString(R.string.restore_from_file)) +
            automatic.map { getString(R.string.restore_auto_entry, it.name.removePrefix("auto-").removeSuffix(".zip")) }
        AlertDialog.Builder(this)
            .setTitle(R.string.restore_saves)
            .setItems(names.toTypedArray()) { _, which ->
                if (which == 0) openBackup.launch(arrayOf("application/zip", "application/octet-stream"))
                else confirmRestore { automatic[which - 1].inputStream() }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmRestore(open: () -> java.io.InputStream?) {
        if (SaveBackup.gameRunning(this)) {
            AlertDialog.Builder(this).setMessage(R.string.restore_game_running).setPositiveButton(android.R.string.ok, null).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.restore_confirm_title)
            .setMessage(R.string.restore_confirm)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.restore) { _, _ ->
                val saves = SaveBackup.savesDir(this, prefs)
                Thread {
                    val message = try {
                        val count = open()?.use { SaveBackup.restore(saves, it) }
                            ?: throw IllegalStateException("cannot read the backup")
                        getString(R.string.restore_done, count)
                    } catch (t: Throwable) {
                        getString(R.string.restore_failed, t.message ?: t.javaClass.simpleName)
                    }
                    runOnUiThread {
                        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
                        refreshSaves()
                    }
                }.start()
            }
            .show()
    }

    private fun pathsText(): String =
        if (prefs.gameDirectory.isEmpty()) getString(R.string.paths_none)
        else getString(R.string.paths_line, prefs.gameDirectory)

    /** Custom tab bar: highlight bar on the chosen tab, one page shown. */
    private fun selectTab(index: Int) {
        tabPages.forEachIndexed { i, page ->
            page.visibility = if (i == index) android.view.View.VISIBLE else android.view.View.GONE
        }
        findViewById<android.view.View>(R.id.page_performance).visibility =
            if (index == TAB_GRAPHICS) android.view.View.VISIBLE else android.view.View.GONE
        tabButtons.forEachIndexed { i, button ->
            if (i == index) {
                button.setBackgroundResource(R.drawable.bg_tab_selected)
                button.setTextColor(getColor(R.color.pes_gold))
            } else {
                button.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                button.setTextColor(getColor(R.color.pes_on_dark))
            }
        }
    }

    /** A slider whose label follows it; `onChange` only for the player's own touches. */
    private fun bar(
        barId: Int, labelId: Int, max: Int, initial: Int,
        label: (Int) -> String, onChange: (Int) -> Unit,
    ) {
        val text: TextView = findViewById(labelId)
        val seek: SeekBar = findViewById(barId)
        // The bar does not keep its own state across a recreate. The preset buttons
        // recreate the page after writing the settings, and the framework restores the
        // old view state *after* onCreate -- which would snap this bar back to the
        // replaced value under a setting that now says otherwise. The prefs are the
        // only source of truth here.
        seek.isSaveEnabled = false
        seek.max = max
        seek.progress = initial.coerceIn(0, max)
        text.text = label(seek.progress)
        seek.setOnSeekBarChangeListener(object : Simple() {
            override fun onProgressChanged(view: SeekBar, value: Int, fromUser: Boolean) {
                text.text = label(value)
                if (fromUser) onChange(value)
            }
        })
    }

    private fun gameBase(): java.io.File = getExternalFilesDir(null) ?: filesDir

    private fun shaderCacheFiles(): List<java.io.File> {
        val base = gameBase()
        return listOf(
            java.io.File(base, "shader_cache.bin"),
            java.io.File(filesDir, "shader_cache.bin"),
            java.io.File(filesDir, "pipeline.cache"),
        )
    }

    private fun refreshStorage(view: TextView) {
        view.text = getString(R.string.storage_computing)
        Thread {
            fun sizeOf(dir: java.io.File): Long = try {
                if (dir.isFile) dir.length()
                else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            } catch (_: Throwable) {
                0L
            }
            val gameDir = prefs.gameDirectory.ifEmpty { null }?.let { java.io.File(it) }
            val base = gameBase()
            val saves = java.io.File(
                (gameDir?.parent ?: base.absolutePath) + "/saves",
            )
            val rows = listOf(
                getString(R.string.section_files) to (gameDir?.let { sizeOf(it) } ?: 0L),
                getString(R.string.saves_files) to sizeOf(saves),
                getString(R.string.clear_shaders) to shaderCacheFiles().sumOf {
                    try {
                        it.length()
                    } catch (_: Throwable) {
                        0L
                    }
                },
                getString(R.string.view_log) to listOf(
                    "game.log", "launcher.log", "last-crash-game.txt", "last-crash-launcher.txt",
                ).sumOf {
                    try {
                        java.io.File(filesDir, it).length()
                    } catch (_: Throwable) {
                        0L
                    }
                },
            )
            val text = rows.joinToString("\n") { (label, bytes) ->
                getString(R.string.storage_line, label, formatSize(bytes))
            }
            runOnUiThread { view.text = text }
        }.start()
    }

    private fun formatSize(bytes: Long): String =
        android.text.format.Formatter.formatFileSize(this, bytes)

    private fun textureText(step: Int): String =
        if (step == 0) getString(R.string.texture_budget_auto)
        else getString(R.string.texture_budget, step * 128)

    /**
     * Match render quality and Lower quality when hot both move the scene's drawn size
     * (PES17_SCENE_SCALE, PES17_HEAT_SCALE), which the runtime reads only at 1x internal
     * resolution: at 2x and 3x the multiplier sets that size itself. They stay on the page
     * -- dimmed, with the reason under them -- rather than vanish or look live while ignored,
     * as the 30 FPS refresh choice does while frame generation owns 60 Hz.
     */
    private fun showSceneScaleOptions() {
        val applies = GraphicsOptions.sceneScaleApplies(prefs.renderScale)
        for (id in intArrayOf(R.id.scene_scale_label, R.id.scene_scale, R.id.scene_scale_hint)) {
            val view = findViewById<android.view.View>(id)
            view.alpha = if (applies) 1f else 0.45f
            view.isEnabled = applies
        }
        findViewById<android.view.View>(R.id.scene_scale_off).visibility =
            if (applies) android.view.View.GONE else android.view.View.VISIBLE
        for (id in intArrayOf(R.id.heat_scale, R.id.heat_scale_hint)) {
            val view = findViewById<android.view.View>(id)
            view.alpha = if (applies) 1f else 0.45f
            view.isEnabled = applies
        }
        findViewById<android.view.View>(R.id.heat_scale_off).visibility =
            if (applies) android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun switch(id: Int, initial: Boolean, onChange: (Boolean) -> Unit) {
        val view: SwitchCompat = findViewById(id)
        // Not restored across a recreate (see bar): a restored SwitchCompat fires its
        // checked listener, which is how pressing Low or Medium once marked the preset
        // Custom -- the old, now-replaced state came back and the listener read it as a
        // hand edit.
        view.isSaveEnabled = false
        view.isChecked = initial
        view.setOnCheckedChangeListener { _, checked -> onChange(checked) }
    }

    /**
     * The 30 FPS refresh choice is disabled, not hidden, while frame generation
     * owns 60 Hz: it stays visible so the setting is still discoverable, but it
     * cannot look live when it is ignored.
     */
    private fun showRefreshChoice(enabled: Boolean) {
        val group = findViewById<android.view.View>(R.id.frame_pacing_refresh)
        group.alpha = if (enabled) 1f else 0.45f
        val choices = group as? android.view.ViewGroup ?: return
        for (i in 0 until choices.childCount) choices.getChildAt(i).isEnabled = enabled
    }

    /** The two methods nobody ever needs, out of the way. */
    private abstract class Simple : SeekBar.OnSeekBarChangeListener {
        override fun onStartTrackingTouch(bar: SeekBar) = Unit
        override fun onStopTrackingTouch(bar: SeekBar) = Unit
    }
}

package com.pes2017.recomp

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import kotlin.math.roundToInt

/**
 * Everything the player can change outside a match. Each setting is written
 * the moment it is touched: there is no "apply", because there is nothing
 * to apply to -- the values are read when a match starts (GameActivity).
 */
class SettingsActivity : LocalizedActivity() {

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
    private lateinit var gameBackupSummary: TextView
    private lateinit var maliStatus: TextView

    /** Which action opened the folder picker: a backup, or a restore from a new folder. */
    private var pendingBackupAction = true

    /** The picker was opened by "choose folder" alone, so it should not start anything. */
    private var pendingFolderOnly = false

    /** The custom folder for game-file backups (Settings > Game files). */
    private val chooseGameBackupFolder = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val folderOnly = pendingFolderOnly
        pendingFolderOnly = false
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: Throwable) {
        }
        prefs.gameBackupTree = uri.toString()
        prefs.gameBackupName = try {
            androidx.documentfile.provider.DocumentFile.fromTreeUri(this, uri)?.name
        } catch (_: Throwable) {
            null
        } ?: uri.lastPathSegment ?: ""
        refreshGameBackup()
        if (folderOnly) return@registerForActivityResult
        if (pendingBackupAction) startGameBackup() else startGameRestore()
    }

    // Save backups (SaveBackup): written where the player picks, read from a file they pick.
    private val createBackup = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> if (uri != null) backupTo(uri) }
    private val openBackup = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) confirmRestore { contentResolver.openInputStream(uri) } }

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
        switch(R.id.widescreen, prefs.widescreen) { prefs.widescreen = it }
        switch(R.id.stretch_to_screen, prefs.stretchToScreen) { prefs.stretchToScreen = it }
        // A4: the title's vertex shadow buffer, the same key and the same words
        // the IMAGE page uses. Not the sun shadow map.
        switch(R.id.shadow_buffer, prefs.shadows) { prefs.shadows = it; presetTouched() }
        bar(R.id.ball_scale, R.id.ball_scale_label, 20, (prefs.ballScalePercent - 100) / 10,
            { getString(R.string.ball_scale, 100 + it * 10) }) { prefs.ballScalePercent = 100 + it * 10 }
        bar(R.id.scene_scale, R.id.scene_scale_label, GraphicsOptions.SCENE_PERCENT.size - 1,
            GraphicsOptions.SCENE_PERCENT.indexOf(prefs.sceneScalePercent),
            { getString(R.string.scene_scale, GraphicsOptions.SCENE_PERCENT[it]) }) {
            prefs.sceneScalePercent = GraphicsOptions.SCENE_PERCENT[it]
            prefs.sceneScaleExplicit = true
            presetTouched()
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
        // Mali compatibility: three saved words, sent as PES17_MALI_COMPAT before
        // the game starts. The runtime decides what Auto means from the GPU's own
        // capabilities, so this page never guesses at the device.
        val maliIds = intArrayOf(R.id.mali_compat_auto, R.id.mali_compat_off, R.id.mali_compat_on)
        val mali: android.widget.RadioGroup = findViewById(R.id.mali_compat)
        mali.check(maliIds[MaliCompat.VALUES.indexOf(prefs.maliCompat).coerceAtLeast(0)])
        mali.setOnCheckedChangeListener { _, id ->
            val index = maliIds.indexOf(id)
            if (index >= 0) prefs.maliCompat = MaliCompat.VALUES[index]
            showMaliStatus()
        }
        maliStatus = findViewById(R.id.mali_compat_status)
        showMaliStatus()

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
        // Crowd quality (A4): the three levels, the same key and the same three
        // buttons the IMAGE page has, so the two pages cannot disagree.
        // Crowd quality is a radio group, like Performance HUD: one choice in
        // force, and the choice is the saved key.
        val crowdIds = intArrayOf(R.id.crowd_full, R.id.crowd_half, R.id.crowd_none)
        val crowdLevels = intArrayOf(Prefs.ALL_CROWD, Prefs.HALF_CROWD, Prefs.NO_CROWD)
        val crowdGroup: android.widget.RadioGroup = findViewById(R.id.crowd_level)
        crowdGroup.check(crowdIds[crowdLevels.indexOf(prefs.crowdLevel).coerceAtLeast(0)])
        crowdGroup.setOnCheckedChangeListener { _, id ->
            val index = crowdIds.indexOf(id)
            if (index >= 0) {
                prefs.crowdLevel = crowdLevels[index]
                presetTouched()
            }
        }
        // Temperature limit (A4): PES17_TEMP_LIMIT, in the four steps Prefs
        // declares, as radio buttons like Performance HUD.
        val tempIds = intArrayOf(R.id.temp_off, R.id.temp_42, R.id.temp_40, R.id.temp_38)
        val tempGroup: android.widget.RadioGroup = findViewById(R.id.temperature_limit)
        tempGroup.check(
            tempIds[Prefs.TEMPERATURE_LIMITS.indexOf(prefs.temperatureLimit).coerceAtLeast(0)],
        )
        tempGroup.setOnCheckedChangeListener { _, id ->
            val index = tempIds.indexOf(id)
            if (index >= 0) prefs.temperatureLimit = Prefs.TEMPERATURE_LIMITS[index]
        }

        // ---- controls and sound ----
        switch(R.id.touch, prefs.touchControls) { prefs.touchControls = it }
        switch(R.id.gamepad, prefs.gamepadEnabled) { prefs.gamepadEnabled = it }
        // One haptics switch for the pad and the match alike (Haptics).
        switch(R.id.vibration, prefs.haptics) { prefs.haptics = it }
        switch(R.id.control_fx, prefs.controlFx != ControlTheme.FX_OFF) {
            prefs.controlFx = if (it) ControlTheme.FX_SUBTLE else ControlTheme.FX_OFF
        }
        // Sprint glow (A13): ten swatches in the Controls tab. A swatch is the
        // preview -- it is filled with the colour StickArt draws the run's halo
        // in -- and the choice is one stored word, so the halo's rings, the
        // sprint latch and RB are exactly what they were.
        val glowRow: android.widget.LinearLayout = findViewById(R.id.sprint_glow_row)
        val swatches = ArrayList<android.view.View>()
        val swatchSize = (28 * resources.displayMetrics.density).toInt()
        val swatchGap = (4 * resources.displayMetrics.density).toInt()
        fun paintSwatches() {
            val chosen = prefs.sprintGlow
            SprintGlow.OPTIONS.forEachIndexed { index, option ->
                val swatch = swatches[index]
                val selected = option.id == chosen
                swatch.background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(option.color)
                    setStroke(
                        kotlin.math.max(1, (2 * resources.displayMetrics.density).toInt()),
                        if (selected) android.graphics.Color.WHITE else android.graphics.Color.TRANSPARENT,
                    )
                }
                // The chosen colour is the only one at full strength, so the row
                // reads at a glance without a legend.
                swatch.alpha = if (selected) 1f else 0.72f
            }
        }
        SprintGlow.OPTIONS.forEach { option ->
            val swatch = android.view.View(this)
            val params = android.widget.LinearLayout.LayoutParams(swatchSize, swatchSize)
            params.setMargins(swatchGap, swatchGap, swatchGap, swatchGap)
            swatch.layoutParams = params
            swatch.contentDescription = getString(option.labelRes)
            swatch.setOnClickListener {
                prefs.sprintGlow = option.id
                paintSwatches()
            }
            glowRow.addView(swatch)
            swatches.add(swatch)
        }
        paintSwatches()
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
            { scaleLabel(GraphicsOptions.INTERNAL_SCALE[it]) }) {
            prefs.renderScale = GraphicsOptions.INTERNAL_SCALE[it]
            // The scene size is read at every scale now, but the hint under the
            // rows still names the default, so keep the page in step with the
            // saved value.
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
        paths.text = pathsText()

        // Game files: a copy the player keeps in a folder of their own, and a
        // restore from it. The folder is a SAF tree, so no all-files access is
        // needed for the backup itself; the installed game files are read by
        // path, which is the folder the installer already uses.
        gameBackupSummary = findViewById(R.id.game_backup_summary)
        refreshGameBackup()
        findViewById<Button>(R.id.backup_game_files).setOnClickListener {
            if (prefs.gameDirectory.isEmpty()) {
                Toast.makeText(this, R.string.game_backup_no_game, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (backupTree() == null) {
                pendingBackupAction = true
                chooseGameBackupFolder.launch(null)
            } else {
                startGameBackup()
            }
        }
        findViewById<Button>(R.id.restore_game_files).setOnClickListener {
            if (backupTree() == null) {
                pendingBackupAction = false
                chooseGameBackupFolder.launch(null)
            } else {
                startGameRestore()
            }
        }
        findViewById<Button>(R.id.choose_game_backup_folder).setOnClickListener {
            pendingFolderOnly = true
            chooseGameBackupFolder.launch(null)
        }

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
            shaderCacheFiles().forEach {
                try {
                    if (it.isDirectory) it.deleteRecursively() else it.delete()
                } catch (_: Throwable) {
                }
            }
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
        // The Mali record is written by the game process at start-up, so the note
        // under the menu can change while this page is not in front.
        if (::maliStatus.isInitialized) showMaliStatus()
        // Back from the permission screen.
        val granted = GameFolder.hasAccess(this)
        storageAccess.setText(if (granted) R.string.storage_granted else R.string.storage_not_granted)
        grantStorage.visibility = if (granted) android.view.View.GONE else android.view.View.VISIBLE
    }

    /**
     * What the runtime actually did at the last start, under the menu -- the
     * saved word alone cannot answer the question this setting raises, because On
     * changes nothing on a GPU that samples BC or cannot sample ASTC 4x4. The
     * record is MaliCompat.STATUS_FILE, written by vk::mali::Configure with the
     * same reason the game logs; the two agree because they are one string.
     */
    private fun showMaliStatus() {
        val seen = MaliCompat.lastRun(this)
        val saved = prefs.maliCompat
        val label = getString(
            when (saved) {
                "off" -> R.string.mali_compat_off
                "on" -> R.string.mali_compat_on
                else -> R.string.mali_compat_auto
            },
        )
        maliStatus.text = when (seen) {
            null -> getString(R.string.mali_compat_status_unknown)
            else -> buildString {
                append(
                    getString(
                        if (seen.active) R.string.mali_compat_status_active
                        else R.string.mali_compat_status_inactive,
                        seen.reason,
                    ),
                )
                if (seen.mode != saved)
                    append(' ').append(getString(R.string.mali_compat_status_pending, label))
            }
        }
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

    // ---- game-file backup and restore --------------------------------------

    /** The chosen tree, only while the app may still write it. */
    private fun backupTree(): androidx.documentfile.provider.DocumentFile? {
        val raw = prefs.gameBackupTree
        if (raw.isEmpty()) return null
        return try {
            val tree = androidx.documentfile.provider.DocumentFile.fromTreeUri(this, android.net.Uri.parse(raw))
            if (tree != null && tree.exists() && tree.canWrite()) tree else null
        } catch (_: Throwable) {
            null
        }
    }

    /** The backup folder inside the player's tree, created on first use. */
    private fun backupStore(): GameFilesBackup.Store? {
        val tree = backupTree() ?: return null
        val folder = try {
            tree.findFile(GameFilesBackup.FOLDER) ?: tree.createDirectory(GameFilesBackup.FOLDER)
        } catch (_: Throwable) {
            null
        } ?: return null
        return DocumentBackupStore(folder, contentResolver)
    }

    private fun refreshGameBackup() {
        gameBackupSummary.text = if (prefs.gameBackupTree.isEmpty()) {
            getString(R.string.game_backup_folder_none)
        } else {
            getString(R.string.game_backup_folder, prefs.gameBackupName.ifEmpty { "—" })
        }
    }

    private fun startGameBackup() {
        val game = java.io.File(prefs.gameDirectory)
        if (!GameFilesBackup.isInstall(game)) {
            Toast.makeText(this, R.string.game_backup_no_game, Toast.LENGTH_LONG).show()
            return
        }
        if (SaveBackup.gameRunning(this)) {
            Toast.makeText(this, R.string.game_backup_running, Toast.LENGTH_LONG).show()
            return
        }
        if (!game.canRead()) {
            Toast.makeText(this, R.string.game_backup_no_access, Toast.LENGTH_LONG).show()
            return
        }
        val store = backupStore()
        if (store == null) {
            Toast.makeText(this, getString(R.string.game_backup_failed, getString(R.string.game_backup_no_folder)), Toast.LENGTH_LONG).show()
            return
        }
        val busy = busyDialog(getString(R.string.backup_game_files), getString(R.string.game_backup_checking))
        Thread {
            try {
                val items = GameFilesBackup.collect(game)
                val bytes = items.sumOf { it.size }
                runOnUiThread {
                    busy.close()
                    AlertDialog.Builder(this)
                        .setTitle(getString(R.string.game_backup_confirm_title, items.size))
                        .setMessage(getString(R.string.game_backup_confirm_body, formatSize(bytes), prefs.gameBackupName))
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.game_backup_start) { _, _ -> runGameBackup(game, store) }
                        .show()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    busy.close()
                    Toast.makeText(this, getString(R.string.game_backup_failed, detail(t)), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun runGameBackup(game: java.io.File, store: GameFilesBackup.Store) {
        val busy = busyDialog(getString(R.string.backup_game_files), getString(R.string.game_backup_progress, 0, 0))
        Thread {
            try {
                val manifest = GameFilesBackup.backup(game, store) { p ->
                    runOnUiThread {
                        busy.update(getString(R.string.game_backup_progress, p.done, p.total), p.done, p.total)
                    }
                }
                runOnUiThread {
                    busy.close()
                    Toast.makeText(
                        this,
                        getString(R.string.game_backup_done, manifest.files.size, formatSize(manifest.totalBytes)),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    busy.close()
                    Toast.makeText(this, getString(R.string.game_backup_failed, detail(t)), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun startGameRestore() {
        val game = java.io.File(prefs.gameDirectory)
        if (!GameFilesBackup.isInstall(game)) {
            Toast.makeText(this, R.string.game_backup_no_game, Toast.LENGTH_LONG).show()
            return
        }
        if (SaveBackup.gameRunning(this)) {
            Toast.makeText(this, R.string.game_backup_running, Toast.LENGTH_LONG).show()
            return
        }
        val store = backupStore()
        if (store == null) {
            Toast.makeText(this, getString(R.string.game_restore_failed, getString(R.string.game_backup_no_folder)), Toast.LENGTH_LONG).show()
            return
        }
        val busy = busyDialog(getString(R.string.restore_game_files), getString(R.string.game_backup_checking))
        Thread {
            try {
                val manifest = GameFilesBackup.readManifest(store)
                if (manifest == null) {
                    runOnUiThread {
                        busy.close()
                        Toast.makeText(this, R.string.game_backup_missing, Toast.LENGTH_LONG).show()
                    }
                    return@Thread
                }
                GameFilesBackup.validate(store, manifest) { p ->
                    runOnUiThread {
                        busy.update(getString(R.string.game_backup_progress, p.done, p.total), p.done, p.total)
                    }
                }
                runOnUiThread {
                    busy.close()
                    confirmGameRestore(game, store, manifest)
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    busy.close()
                    Toast.makeText(this, getString(R.string.game_restore_failed, detail(t)), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun confirmGameRestore(
        game: java.io.File,
        store: GameFilesBackup.Store,
        manifest: GameFilesBackup.Manifest,
    ) {
        val date = try {
            java.text.DateFormat.getDateTimeInstance().format(java.util.Date(manifest.createdAt))
        } catch (_: Throwable) {
            manifest.createdAt.toString()
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.game_restore_confirm_title, manifest.files.size))
            .setMessage(getString(R.string.game_restore_confirm_body, game.absolutePath, date))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.restore) { _, _ -> runGameRestore(game, store, manifest) }
            .show()
    }

    private fun runGameRestore(
        game: java.io.File,
        store: GameFilesBackup.Store,
        manifest: GameFilesBackup.Manifest,
    ) {
        val busy = busyDialog(getString(R.string.restore_game_files), getString(R.string.game_backup_checking))
        Thread {
            try {
                GameFilesBackup.restore(game, store, manifest, validated = true) { p ->
                    runOnUiThread {
                        busy.update(getString(R.string.game_backup_progress, p.done, p.total), p.done, p.total)
                    }
                }
                runOnUiThread {
                    busy.close()
                    Toast.makeText(
                        this,
                        getString(R.string.game_restore_done, manifest.files.size, formatSize(manifest.totalBytes)),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    busy.close()
                    Toast.makeText(this, getString(R.string.game_restore_failed, detail(t)), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun detail(t: Throwable): String = t.message ?: t.javaClass.simpleName

    /** A modal progress card: the title says what is happening, the line and bar how far. */
    private class Busy(
        val dialog: AlertDialog,
        val text: TextView,
        val bar: android.widget.ProgressBar,
    ) {
        fun update(message: String, done: Int, total: Int) {
            text.text = message
            if (total > 0) {
                bar.isIndeterminate = false
                bar.max = total
                bar.progress = done.coerceIn(0, total)
            }
        }

        fun close() {
            if (dialog.isShowing) dialog.dismiss()
        }
    }

    private fun busyDialog(title: String, message: String): Busy {
        val d = resources.displayMetrics.density
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (16 * d).toInt(), (20 * d).toInt(), (8 * d).toInt())
        }
        val text = TextView(this).apply { this.text = message }
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 1
        }
        layout.addView(text)
        layout.addView(
            bar,
            android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = (10 * d).toInt() },
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(layout)
            .setCancelable(false)
            .create()
        dialog.show()
        return Busy(dialog, text, bar)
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

    /**
     * "Internal render scale: 1.75x — Applied" when the engine says it draws the
     * request, both numbers when the device's image limit stepped it down, and
     * "1.75x requested — Applied scale unavailable" when the packaged engine has
     * no scale report to give. The saved preference is untouched either way, so a
     * device that holds 1.75x gets it again.
     */
    private fun scaleLabel(percent: Int): String {
        // The engine answers for the run it was started with, and only for that
        // one: NativeBridge.scaleReading decides which of the four answers this is.
        val requested = GraphicsOptions.scaleLabel(percent)
        return when (val reading = NativeBridge.scaleReading(percent)) {
            is NativeBridge.ScaleReading.Confirmed ->
                getString(R.string.render_scale_confirmed, requested)
            is NativeBridge.ScaleReading.SteppedDown ->
                getString(
                    R.string.render_scale_applied,
                    requested, GraphicsOptions.scaleLabel(reading.applied),
                )
            NativeBridge.ScaleReading.Unsupported ->
                getString(R.string.render_scale_unavailable, requested)
            NativeBridge.ScaleReading.Unreported -> getString(R.string.render_scale, requested)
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
            // The driver-aware caches (gpu/vulkan/cache_key.h): one directory
            // per GPU/driver build, so a switch keeps them apart and clearing
            // has to remove the whole tree.
            java.io.File(filesDir, "shaders"),
            java.io.File(base, "shaders"),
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
                        if (it.isDirectory) it.walkTopDown().filter { file -> file.isFile }
                            .sumOf { file -> file.length() }
                        else it.length()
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
     * (PES17_SCENE_SCALE, PES17_HEAT_SCALE). The runtime reads both at every internal scale
     * now: above 1x the scene size is applied on top of the multiplier. They stay live on the
     * page; at the default 100% the scene scale changes nothing.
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

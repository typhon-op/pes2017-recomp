package com.pes2017.recomp

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * Everything the player can change, in one place, with the defaults a weak
 * phone wants. Most of these end up as one of the runtime's PES17_* switches
 * (docs/switches.md) the moment a run starts.
 */
class Prefs(context: Context) {

    /**
     * The app context. The null case matters at `attachBaseContext`, where a
     * screen asks for its language before the context around it is finished;
     * there the base context itself is the only one there is.
     */
    private val app = context.applicationContext ?: context

    /** For the marker files the two processes hand each other ([markMatchQuit]). */
    private val files = app.filesDir

    private val store: SharedPreferences =
        app.getSharedPreferences("pes17", Context.MODE_PRIVATE)

    // ---- language ---------------------------------------------------------

    /**
     * The language every screen is drawn in, one of [Localization.TAGS]. Empty
     * only before the first start, which chooses English; from then on it is
     * written here so the choice survives a restart and an update.
     */
    var language: String
        get() = store.getString(KEY_LANGUAGE, "") ?: ""
        set(value) = store.edit().putString(KEY_LANGUAGE, value).apply()

    // ---- the wrapper's look ------------------------------------------------

    /**
     * Dark Mode for this app's own screens: the launcher, Settings and every
     * page opened from them. Saved here so it survives a restart and an update;
     * [WrapperTheme] is the one place that turns it into a theme. The in-game
     * pause menu and the pad editor keep their own dark match surfaces and are
     * not affected by it.
     */
    var darkMode: Boolean
        get() = store.getBoolean(KEY_DARK_MODE, false)
        set(value) = store.edit().putBoolean(KEY_DARK_MODE, value).apply()

    // ---- graphics ---------------------------------------------------------

    /**
     * The fraction of the screen the game actually renders at. The surface is
     * told to be that many pixels (SurfaceHolder.setFixedSize) and the
     * compositor scales it up, which costs nothing: the phone's display
     * pipeline does that anyway. At 0.7 a 1080p phone renders 756p, close to
     * the console's own, and it is the single biggest thing a weak device can
     * be given.
     *
     * Not for this port: PES renders at a fixed 1280x720 whatever the surface is, so a smaller
     * surface only shrank the finished frame (an HD+ phone showed 896x504, and thin pitch lines
     * broke up) before the compositor stretched it back. Full size by default; the window's FSR
     * upscaler (runtime/gpu/vulkan/upscaler.cpp) does the stretch instead.
     */
    var resolutionScale: Float
        get() = store.getFloat(KEY_RESOLUTION, 0f).let { if (it <= 0f) 1.0f else it }
        set(value) = store.edit().putFloat(KEY_RESOLUTION, value.coerceIn(0.35f, 1.0f)).apply()

    /**
     * Internal Vulkan render scale (PES17_SCALE), in percent: 50 is half the console's
     * frame each way, 100 native, 300 three times it (GraphicsOptions.INTERNAL_SCALE).
     * One of the eight options, so what the page shows is what the runtime is given.
     */
    var renderScale: Int
        get() {
            // An older build stored a whole multiplier (1-3); a stored one reads as that
            // many hundredths, and none stored is native.
            val stored = store.getInt(KEY_RENDER_SCALE, 0)
            val percent = if (stored in 1..3) stored * 100 else stored
            return GraphicsOptions.normalize(
                GraphicsOptions.INTERNAL_SCALE,
                if (percent <= 0) 100 else percent,
            )
        }
        set(value) = store.edit()
            .putInt(KEY_RENDER_SCALE, GraphicsOptions.normalize(GraphicsOptions.INTERNAL_SCALE, value))
            .apply()

    /**
     * How large the 3D scene is drawn, in percent of 1280x720 (PES17_SCENE_SCALE,
     * 50 to 100). 75 matches the runtime's own default for a phone.
     */
    var sceneScalePercent: Int
        get() = GraphicsOptions.normalize(
            GraphicsOptions.SCENE_PERCENT,
            store.getInt(KEY_SCENE_SCALE, 75).coerceIn(50, 100),
        )
        set(value) = store.edit()
            .putInt(KEY_SCENE_SCALE, GraphicsOptions.normalize(GraphicsOptions.SCENE_PERCENT, value))
            .apply()

    /**
     * How much larger the match ball is drawn, in percent (PES17_BALL_SCALE, 100 to 300): the ball
     * is a few pixels on a phone's screen, so it defaults to 150.
     */
    var ballScalePercent: Int
        get() = store.getInt(KEY_BALL_SCALE, 150).coerceIn(100, 300)
        set(value) = store.edit().putInt(KEY_BALL_SCALE, value.coerceIn(100, 300)).apply()

    /**
     * Lower the picture when the phone gets hot (PES17_HEAT_SCALE): the match's render quality
     * above is the most it will be, and the runtime takes it down as the phone's thermal status
     * rises (a quarter of the way to 50% at MODERATE, half at SEVERE, all of it from CRITICAL),
     * before the GPU is throttled, and back up as it falls. Read from the same key the first
     * adaptive switch used, so a phone that had it on keeps it.
     */
    var heatScale: Boolean
        get() = store.getBoolean(KEY_HEAT_SCALE, store.getBoolean(KEY_DYNAMIC_SCALE, false))
        set(value) = store.edit().putBoolean(KEY_HEAT_SCALE, value).apply()

    /**
     * Whether the player has moved Match render quality themselves, rather than
     * taken it from a preset or never touched it. Above 1x the scene size is
     * applied on top of the multiplier, and a preset's percentage is calibrated
     * at 1x; so that a default 2x keeps rendering exactly the 2x it always did,
     * the app only sends a scene scale above 1x once this is true. The heat rule
     * is independent: it may always lower the scene, including above 1x.
     */
    var sceneScaleExplicit: Boolean
        get() = store.getBoolean(KEY_SCENE_SCALE_EXPLICIT, false)
        set(value) = store.edit().putBoolean(KEY_SCENE_SCALE_EXPLICIT, value).apply()

    /**
     * Lower the picture when the GPU runs over the frame (PES17_LOAD_SCALE): the render passes'
     * GPU time is held under a share of the frame by stepping the scale down, and raised again
     * when there is room. It reacts to GPU pass time only, which on the Snapdragon 865 was not what made
     * a slow match slow, so it is a separate choice from the heat one. Experimental.
     */
    var loadScale: Boolean
        get() = store.getBoolean(KEY_LOAD_SCALE, store.getBoolean(KEY_DYNAMIC_SCALE, false))
        set(value) = store.edit().putBoolean(KEY_LOAD_SCALE, value).apply()

    /**
     * The system's performance hint (PES17_HINT): the frame threads report how long each frame
     * took so Android can raise or lower the CPU and GPU clock to suit. Does nothing on a phone
     * that refuses it (a Snapdragon 865 phone on Android 13 does). On by default.
     */
    var perfHint: Boolean
        get() = store.getBoolean(KEY_PERF_HINT, true)
        set(value) = store.edit().putBoolean(KEY_PERF_HINT, value).apply()

    /**
     * The stadium crowd (PES17_CROWD_LEVEL): 0 draws none of it, 1 draws half, 2 draws
     * all of it. Dropping its draws saves the renderer and the GPU their work; half of
     * them is the stand-by for a phone that cannot afford the whole crowd and should
     * not have to lose every spectator.
     *
     * A value stored by a build that only had the on/off switch is read from that
     * switch's key rather than defaulted, so an upgrade keeps the player's answer.
     */
    var crowdLevel: Int
        get() = store.getInt(KEY_CROWD_LEVEL, if (store.getBoolean(KEY_CROWD, true)) ALL_CROWD else NO_CROWD)
            .coerceIn(NO_CROWD, ALL_CROWD)
        set(value) = store.edit()
            // The old key is written too: an older build reads it, so a downgrade still
            // finds a crowd state instead of its default.
            .putBoolean(KEY_CROWD, value > NO_CROWD)
            .putInt(KEY_CROWD_LEVEL, value.coerceIn(NO_CROWD, ALL_CROWD))
            .apply()

    /** Whether any of the crowd is drawn: the on/off view of [crowdLevel]. */
    var crowd: Boolean
        get() = crowdLevel > NO_CROWD
        set(value) { crowdLevel = if (value) ALL_CROWD else NO_CROWD }

    /**
     * The title's vertex shadow buffer (PES17_NO_SHADOW, sent when this is off). It is
     * its own switch now: low-memory mode still turns the buffer off, but turning
     * low-memory off no longer decides shadows for the player, which is what happened
     * while the only writer of PES17_NO_SHADOW was the low-memory mode.
     */
    var shadows: Boolean
        get() = store.getBoolean(KEY_SHADOWS, true)
        set(value) = store.edit().putBoolean(KEY_SHADOWS, value).apply()

    /**
     * Cooler mode for the heat rule (PES17_COOLER_BIAS): the rule reads its thermal
     * table one Android status earlier, so a phone that is only warm already gives up a
     * quarter of the room and a hot one all of it. A property of the heat rule, so it
     * does nothing while [heatScale] is off. Off by default.
     */
    var coolerBias: Boolean
        get() = store.getBoolean(KEY_COOLER_BIAS, false)
        set(value) = store.edit().putBoolean(KEY_COOLER_BIAS, value).apply()

    /**
     * The SoC temperature target in whole degrees Celsius (PES17_TEMP_LIMIT), or 0 for off.
     * The sampler ([TempSampler]) reads a thermal zone and hands the reading to the runtime,
     * which caps the scene scale with the same quarter table the thermal status uses. The
     * player's internal resolution (PES17_SCALE) is never changed by it.
     */
    var temperatureLimit: Int
        get() = store.getInt(KEY_TEMP_LIMIT, 0).let { if (it in TEMPERATURE_LIMITS) it else 0 }
        set(value) = store.edit().putInt(KEY_TEMP_LIMIT, if (value in TEMPERATURE_LIMITS) value else 0).apply()

    /**
     * The internal scale in percent the player had before a preset pinned one (0 when
     * no preset is pinning it). DeviceProfile.Tier.LOWEST pins 100%; this is what
     * the next preset that does not pin one puts back, so a switch away from Lowest
     * restores the player's own value instead of leaving the lowest one behind.
     */
    var renderScaleBeforePin: Int
        get() {
            // A value stored by an older build is a whole multiplier (1-3), not a percent.
            val stored = store.getInt(KEY_RENDER_SCALE_BEFORE, 0)
            val percent = if (stored in 1..3) stored * 100 else stored
            return if (percent <= 0) 0
                   else GraphicsOptions.normalize(GraphicsOptions.INTERNAL_SCALE, percent)
        }
        set(value) = store.edit()
            .putInt(KEY_RENDER_SCALE_BEFORE,
                if (value <= 0) 0 else GraphicsOptions.normalize(GraphicsOptions.INTERNAL_SCALE, value))
            .apply()

    /** Bug-hunting experiments (Settings > Experiments); each is sent to the runtime at the next start. */
    var arenaMB: Int   // 0 = automatic
        get() = store.getInt(KEY_ARENA_MB, 0)
        set(value) = store.edit().putInt(KEY_ARENA_MB, value).apply()
    var expLegacy: Boolean
        get() = store.getBoolean(KEY_EXP_LEGACY, false)
        set(value) = store.edit().putBoolean(KEY_EXP_LEGACY, value).apply()
    var expNoTable: Boolean
        get() = store.getBoolean(KEY_EXP_NO_TABLE, false)
        set(value) = store.edit().putBoolean(KEY_EXP_NO_TABLE, value).apply()
    var expBcHw: Boolean
        get() = store.getBoolean(KEY_EXP_BC_HW, false)
        set(value) = store.edit().putBoolean(KEY_EXP_BC_HW, value).apply()
    var expDynamicDepth: Boolean
        get() = store.getBoolean(KEY_EXP_DYNAMIC_DEPTH, false)
        set(value) = store.edit().putBoolean(KEY_EXP_DYNAMIC_DEPTH, value).apply()

    /** Show the frame before a lone black frame instead of it (PES17_BLACK_GUARD); reads every frame back, so it costs speed. */
    var blackGuard: Boolean
        get() = store.getBoolean(KEY_BLACK_GUARD, false)
        set(value) = store.edit().putBoolean(KEY_BLACK_GUARD, value).apply()

    /** FSR upscale and sharpen instead of a plain stretch (PES17_UPSCALER=fsr). */
    var fsr: Boolean
        get() = store.getBoolean(KEY_FSR, false)
        set(value) = store.edit().putBoolean(KEY_FSR, value).apply()

    /**
     * Frame generation (PES17_FRAMEGEN): the game draws 30 frames a second and a frame made
     * between each two real ones fills the other blanks of the 60 Hz screen, for half the work
     * and heat. Sets the 30 fps limit and the 60 Hz screen itself while it is on.
     */
    var frameGeneration: Boolean
        get() = store.getBoolean(KEY_FRAMEGEN, false)
        set(value) = store.edit().putBoolean(KEY_FRAMEGEN, value).apply()

    /**
     * Mali compatibility (PES17_MALI_COMPAT), for ARM Mali / MediaTek Helio GPUs that cannot sample
     * BC textures: Auto lets the runtime decide from the device's own Vulkan format support, Off
     * keeps the original path, On applies the workaround wherever it is technically possible. Auto
     * by default, and an unreadable saved value falls back to Auto rather than to a workaround.
     */
    var maliCompat: String
        get() = MaliCompat.normalize(store.getString(KEY_MALI_COMPAT, MaliCompat.DEFAULT))
        set(value) = store.edit().putString(KEY_MALI_COMPAT, MaliCompat.normalize(value)).apply()

    /** RCAS sharpness in stops (PES17_FSR_SHARPNESS): 0 is sharpest, 2 is softest. */
    var fsrSharpness: Float
        get() = store.getFloat(KEY_FSR_SHARP, 0.2f).coerceIn(0f, 2f)
        set(value) = store.edit().putFloat(KEY_FSR_SHARP, value.coerceIn(0f, 2f)).apply()

    /**
     * Fill a screen wider than 16:9 (PES17_ASPECT): the game's cameras are widened to the
     * screen's shape and the frame is stretched to it, instead of black bars at the sides.
     */
    var widescreen: Boolean
        get() = store.getBoolean(KEY_WIDESCREEN, true)
        set(value) = store.edit().putBoolean(KEY_WIDESCREEN, value).apply()

    /**
     * Stretch to Screen: fills a tablet's or an unusual phone's screen with the
     * finished picture instead of keeping its 16:9 shape and showing bars.
     *
     * This is presentation only. The buffer the SurfaceView is given is a 16:9
     * rectangle (SurfaceSizing) and the compositor scales it to the view, so
     * PES17_SCALE, the title's cameras and every gameplay calculation are the
     * ones they always were. Off is the layout's own black bars, which is what
     * every build before this one did.
     */
    var stretchToScreen: Boolean
        get() = store.getBoolean(KEY_STRETCH_TO_SCREEN, false)
        set(value) = store.edit().putBoolean(KEY_STRETCH_TO_SCREEN, value).apply()

    /**
     * Frames a second the match is limited to (PES17_FPS_LIMIT), for heat and battery: 30 to 60
     * in steps of 5 (GraphicsOptions.FPS_LIMIT), where 60 is the console's own pacing and no
     * limit. Before this was a setting of its own, the old 30 FPS switch (cap30) stood for 30.
     */
    var fpsLimit: Int
        get() {
            // 120 is on the ladder now (A11): above the title's 60 the run leaves the
            // display's blank and is paced by the title's own limiter, which counts whole
            // milliseconds -- 120 asks for a 8 ms frame, so it keeps 125 (runtime/frame_rate.h).
            val stored = if (store.contains(KEY_FPS_LIMIT)) store.getInt(KEY_FPS_LIMIT, 60).coerceIn(30, 120)
                         else if (store.getBoolean(KEY_CAP30, false)) 30 else 60
            return GraphicsOptions.normalize(GraphicsOptions.FPS_LIMIT, stored)
        }
        set(value) = store.edit()
            .putInt(KEY_FPS_LIMIT, GraphicsOptions.normalize(GraphicsOptions.FPS_LIMIT, value))
            .apply()

    /** Skip the large vertex shadow buffer (PES17_NO_SHADOW), for phones with little memory. */
    var lowMemory: Boolean
        get() = store.getBoolean(KEY_LOW_MEMORY, false)
        set(value) = store.edit().putBoolean(KEY_LOW_MEMORY, value).apply()

    /**
     * The performance preset last applied (DeviceProfile.Tier's name), CUSTOM once
     * the player moves one of its settings, or "" before presets were ever chosen.
     */
    var preset: String
        get() = store.getString(KEY_PRESET, "") ?: ""
        set(value) = store.edit().putString(KEY_PRESET, value).apply()

    /** Whether the player set any of the settings a preset sets, before presets existed. */
    fun hasTunedPerformance(): Boolean =
        listOf(KEY_SCENE_SCALE, KEY_MSAA, KEY_FSR, KEY_CAP30, KEY_FPS_LIMIT, KEY_LOW_MEMORY).any { store.contains(it) }

    /** Whether the player set the aniso cap themselves ([maxAniso]). */
    fun hasChosenAniso(): Boolean = store.contains(KEY_MAX_ANISO)

    /** The GPU's GL renderer name, as read on the build `key` (DeviceProfile). */
    fun cachedGpu(key: String): String? =
        if (store.getString(KEY_GPU_BUILD, null) == key) store.getString(KEY_GPU_NAME, null) else null

    fun cacheGpu(key: String, name: String) =
        store.edit().putString(KEY_GPU_BUILD, key).putString(KEY_GPU_NAME, name).apply()

    /** A game folder the player chose that still waits for the storage permission. */
    var pendingFolder: String
        get() = store.getString(KEY_PENDING_FOLDER, "") ?: ""
        set(value) = store.edit().putString(KEY_PENDING_FOLDER, value).apply()

    /**
     * Multisampling: the title's own 2x/4x world pass. On by default for PES: without it the thin pitch
     * lines break into dashes at the 0.75 scene scale, and on the Snapdragon 865's Adreno 650 it measured no cost
     * (50 fps with it, about 44 without, Battery Saver on).
     */
    var multisampling: Boolean
        get() = store.getBoolean(KEY_MSAA, true)
        set(value) = store.edit().putBoolean(KEY_MSAA, value).apply()

    /**
     * How much of the phone's memory the texture cache may hold. Zero means
     * "let the runtime decide from the device"
     * (runtime/gpu/vulkan/texture_cache.cpp).
     */
    var textureBudgetMB: Int
        // 0 is "automatic": the runtime sizes it from the device's memory
        // (android/perf.cpp, a sixth of it: 1 GB on an 8 GB phone). A fixed 128
        // was far too little once DXT textures are decoded to RGBA on a GPU
        // without BC support -- PES 2017's pitch alone is 2048x2048 -- and the
        // match evicted and re-uploaded its textures every few frames.
        get() = store.getInt(KEY_TEXTURE_MB, 0)
        set(value) = store.edit().putInt(KEY_TEXTURE_MB, value).apply()

    /**
     * How much the performance HUD shows: HUD_OFF, HUD_MINIMAL (frame rate),
     * HUD_NORMAL (adds frame time and temperature) or HUD_COMPLETE (adds CPU,
     * memory and textures on a second line). Before there were levels it was
     * on or off, so an old "on" reads as Normal.
     */
    var hudLevel: Int
        get() = store.getInt(KEY_HUD_LEVEL, if (store.getBoolean(KEY_SHOW_STATS, true)) HUD_NORMAL else HUD_OFF)
            .coerceIn(HUD_OFF, HUD_COMPLETE)
        set(value) = store.edit().putInt(KEY_HUD_LEVEL, value.coerceIn(HUD_OFF, HUD_COMPLETE)).apply()

    /** The HUD on or off; turning it on from off brings back Normal. */
    var showStats: Boolean
        get() = hudLevel != HUD_OFF
        set(value) {
            if (value == showStats) return
            hudLevel = if (value) HUD_NORMAL else HUD_OFF
        }

    /**
     * Debug-only tools in the match: the CAPTURE button, macro record and play
     * in the pause menu, the HUD's detail card and console, and the controller
     * as player 2. Off for players; the adb macro control works either way.
     */
    var developerTools: Boolean
        get() = store.getBoolean(KEY_DEV_TOOLS, false)
        set(value) = store.edit().putBoolean(KEY_DEV_TOOLS, value).apply()

    /**
     * Lock the display and presentation pipeline to 60 FPS.
     * The console's frame is a 60 Hz frame; locking to 60 avoids erratic
     * frame pacing, thermal throttling, and excessive battery drain.
     */
    var prefer60Hz: Boolean
        get() = store.getBoolean(KEY_60HZ, true)
        set(value) = store.edit().putBoolean(KEY_60HZ, value).apply()

    /**
     * Ask the display for the rate the match is paced at instead of a flat 60 Hz.
     * A 30 fps limit on a 30 Hz mode is one screen tick per frame, so the phone
     * stops showing every frame twice and each frame reaches the eye a refresh
     * sooner. Only 30 is paced this way: the other limits match no mode, and asking
     * for one promotes the panel to the next rate up. A panel with no mode that
     * divides the limit keeps the 60 Hz lock, and frame generation ignores this:
     * it fills the blanks of a 60 Hz screen.
     */
    var matchRefresh: Boolean
        get() = store.getBoolean(KEY_MATCH_REFRESH, true)
        set(value) = store.edit().putBoolean(KEY_MATCH_REFRESH, value).apply()

    /**
     * Frame pacing for the 30 FPS limit (PES17_PACING): Auto, Smooth 30 FPS or
     * Compatibility, from FramePacingOptions. Both Graphics & performance pages
     * read and write this one value. It is not a preset setting -- presets never
     * read or write these keys -- so changing it cannot flip the selected preset
     * or rewrite a setting a preset owns.
     */
    var framePacing: String
        get() = FramePacingOptions.normalizeMode(
            store.getString(FramePacingOptions.KEY_MODE, FramePacingOptions.MODE_AUTO),
        )
        set(value) = store.edit()
            .putString(FramePacingOptions.KEY_MODE, FramePacingOptions.normalizeMode(value))
            .apply()

    /**
     * The panel rate a 30 FPS match prefers (FramePacingOptions.REFRESH_*).
     * System default keeps the existing 60 Hz lock / match-the-screen choices;
     * Prefer 60 Hz keeps 30 FPS on every second refresh of a 60 Hz screen. Read
     * at the next match start, like the frame limit it belongs to.
     */
    var framePacingRefresh: String
        get() = FramePacingOptions.normalizeRefresh(
            store.getString(FramePacingOptions.KEY_REFRESH, FramePacingOptions.REFRESH_SYSTEM),
        )
        set(value) = store.edit()
            .putString(FramePacingOptions.KEY_REFRESH, FramePacingOptions.normalizeRefresh(value))
            .apply()

    /** Both pacing values as one, so a reader cannot see half a change. */
    fun framePacingValues(): FramePacingOptions.Values = FramePacingOptions.read(
        store.getString(FramePacingOptions.KEY_MODE, null),
        store.getString(FramePacingOptions.KEY_REFRESH, null),
    )

    /**
     * The cap on the title's anisotropic filtering (PES17_MAX_ANISO, one of
     * GraphicsOptions.MAX_ANISO). 4 is Android's own default (perf.cpp); lower is
     * cheaper where the pitch runs to the horizon, higher is sharper.
     */
    var maxAniso: Int
        get() = GraphicsOptions.normalize(GraphicsOptions.MAX_ANISO, store.getInt(KEY_MAX_ANISO, 4))
        set(value) = store.edit()
            .putInt(KEY_MAX_ANISO, GraphicsOptions.normalize(GraphicsOptions.MAX_ANISO, value))
            .apply()

    /**
     * Which of the engine's pinning modes the title's own threads run under
     * (CpuPinning): the engine's own arrangement, or its wide mode. Not a
     * quality preset setting: it changes no pixel, only where the game's threads
     * run, and it is read when the game starts.
     *
     * The obsolete `cpuThreadLimit` key a 0.2.7 test build wrote is removed the
     * first time this is read, so a stored core count (0/2/3/4/-1) can never be
     * taken for a pinning mode.
     */
    var cpuPinning: Int
        get() {
            if (store.contains(KEY_OBSOLETE_THREAD_LIMIT)) {
                store.edit().remove(KEY_OBSOLETE_THREAD_LIMIT).apply()
            }
            return CpuPinning.normalize(store.getInt(KEY_CPU_PINNING, CpuPinning.AUTO))
        }
        set(value) = store.edit()
            .putInt(KEY_CPU_PINNING, CpuPinning.normalize(value))
            .apply()

    // ---- sound ------------------------------------------------------------

    var audioEnabled: Boolean
        get() = store.getBoolean(KEY_AUDIO, true)
        set(value) = store.edit().putBoolean(KEY_AUDIO, value).apply()

    // ---- controls ---------------------------------------------------------

    /** The on-screen pad. Off is for playing with a physical controller. */
    var touchControls: Boolean
        get() = store.getBoolean(KEY_TOUCH, true)
        set(value) = store.edit().putBoolean(KEY_TOUCH, value).apply()

    /**
     * Whether a physical controller is listened to at all. Off is not a
     * nicety: a phone that reports an accessory, or its own sensors, as a
     * gamepad pushes a stick nobody is touching, and the character walks into
     * a wall for the whole match with nothing on screen to explain it.
     */
    var gamepadEnabled: Boolean
        get() = store.getBoolean(KEY_GAMEPAD, true)
        set(value) = store.edit().putBoolean(KEY_GAMEPAD, value).apply()

    /**
     * Test aid: physical pads start at player 2, so the touch controls keep
     * player 1 and one phone can drive both sides of a scenario.
     */
    var padAsPlayer2: Boolean
        get() = store.getBoolean(KEY_PAD_P2, false)
        set(value) = store.edit().putBoolean(KEY_PAD_P2, value).apply()

    /**
     * Every buzz the app makes: the pad's ticks, the compound commands and the
     * match's own feedback. One switch, and one place that reads it
     * (Haptics/HapticsPolicy) -- there used to be two paths both reading this
     * value, which is how a setting can look off while something still buzzes.
     *
     * The old key is read until the player touches the new one, so an update
     * never turns vibration back on behind their back.
     */
    var haptics: Boolean
        get() = if (store.contains(KEY_HAPTICS)) store.getBoolean(KEY_HAPTICS, true)
                else store.getBoolean(KEY_VIBRATION, true)
        set(value) = store.edit().putBoolean(KEY_HAPTICS, value).apply()

    /** The old name for [haptics], kept for callers written before the switch was unified. */
    var vibration: Boolean
        get() = haptics
        set(value) { haptics = value }

    /**
     * How much light and motion the touch pad draws: [ControlTheme.FX_OFF],
     * [ControlTheme.FX_SUBTLE] (the default) or [ControlTheme.FX_FULL].
     */
    /**
     * Whether the d-pad fades out after [DpadAutoHide.IDLE_MS] without a touch
     * in a match. On by default; off keeps it on screen permanently.
     */
    var dpadAutoHide: Boolean
        get() = store.getBoolean(KEY_DPAD_AUTO_HIDE, true)
        set(value) = store.edit().putBoolean(KEY_DPAD_AUTO_HIDE, value).apply()

    /**
     * The colour of the run's light on the movement stick ([SprintGlow]), one of
     * its option names. Additive: a phone that never opens the row has no value
     * here and reads the blue every earlier build drew, so the halo, and the
     * sprint itself, are unchanged for it.
     */
    var sprintGlow: String
        get() = SprintGlow.normalize(store.getString(KEY_SPRINT_GLOW, SprintGlow.DEFAULT))
        set(value) = store.edit().putString(KEY_SPRINT_GLOW, SprintGlow.normalize(value)).apply()

    var controlFx: String
        get() = store.getString(KEY_CONTROL_FX, ControlTheme.FX_SUBTLE) ?: ControlTheme.FX_SUBTLE
        set(value) = store.edit()
            .putString(
                KEY_CONTROL_FX,
                if (value == ControlTheme.FX_OFF) ControlTheme.FX_OFF else ControlTheme.FX_SUBTLE,
            )
            .apply()

    /** On-screen button names: PlayStation (Cross, Circle, L1) by default, or Xbox (A, B, LB). */
    var playStationButtons: Boolean
        get() = store.getString(KEY_BUTTON_STYLE, STYLE_PLAYSTATION) != STYLE_XBOX
        set(value) = store.edit().putString(KEY_BUTTON_STYLE, if (value) STYLE_PLAYSTATION else STYLE_XBOX).apply()

    var lookSensitivityX: Float
        get() = store.getFloat(KEY_LOOK_X, 1.0f)
        set(value) = store.edit().putFloat(KEY_LOOK_X, value.coerceIn(0.2f, 4.0f)).apply()

    var lookSensitivityY: Float
        get() = store.getFloat(KEY_LOOK_Y, 1.0f)
        set(value) = store.edit().putFloat(KEY_LOOK_Y, value.coerceIn(0.2f, 4.0f)).apply()

    /** 0 is raw, 1 is very smooth. A little hides the touchscreen's jitter. */
    var lookSmoothing: Float
        get() = store.getFloat(KEY_LOOK_SMOOTH, 0.35f)
        set(value) = store.edit().putFloat(KEY_LOOK_SMOOTH, value.coerceIn(0f, 0.9f)).apply()

    var invertLook: Boolean
        get() = store.getBoolean(KEY_LOOK_INVERT, false)
        set(value) = store.edit().putBoolean(KEY_LOOK_INVERT, value).apply()

    /** How far a fast flick pushes the stick: 1.0 reaches the edge readily. */
    var lookSaturation: Float
        get() = store.getFloat(KEY_LOOK_SATURATION, 1.0f)
        set(value) = store.edit().putFloat(KEY_LOOK_SATURATION, value.coerceIn(0.3f, 3.0f)).apply()

    // ---- the touch sticks ---------------------------------------------------

    /**
     * The share of the movement stick's throw that sends nothing. Zero by
     * default: the title has a deadzone of its own (~14%), and a host deadzone
     * stacked on top of it is dead travel the thumb can feel -- it reads as a
     * stick that does nothing until it is pushed halfway. Raise it only for a
     * thumb that rests on glass and drifts.
     */
    var stickDeadzone: Float
        get() = store.getFloat(KEY_STICK_DEADZONE, DEFAULT_STICK_DEADZONE)
        set(value) = store.edit().putFloat(KEY_STICK_DEADZONE, value.coerceIn(0f, 0.20f)).apply()

    /**
     * The curve on the rest of the throw: below 1 reaches the edge sooner, above
     * 1 is finer around the middle, where a walking pace lives. 1.0 by default,
     * which is the console's own mapping: the thumb's throw is the deflection.
     * Above 1 opens the walking band but buys it with the first part of the
     * throw, so the stick stops answering a small push.
     */
    var stickCurve: Float
        get() = store.getFloat(KEY_STICK_CURVE, DEFAULT_STICK_CURVE)
        set(value) = store.edit().putFloat(KEY_STICK_CURVE, value.coerceIn(0.7f, 2.5f)).apply()

    /**
     * The skill stick's deadzone. 0.05 rather than none: a resting thumb on a
     * small socket otherwise leaves a direction held, and every skill move is
     * read as the tail of the last one.
     */
    var rightStickDeadzone: Float
        get() = store.getFloat(KEY_RIGHT_STICK_DEADZONE, DEFAULT_RIGHT_STICK_DEADZONE)
        set(value) = store.edit().putFloat(KEY_RIGHT_STICK_DEADZONE, value.coerceIn(0f, 0.20f)).apply()

    /**
     * The skill stick's curve. 0.85 reaches the edge slightly sooner than linear:
     * skill moves are short flicks to a sector, not a pace to be modulated, and
     * the runtime has to see the direction before the thumb leaves.
     */
    var rightStickCurve: Float
        get() = store.getFloat(KEY_RIGHT_STICK_CURVE, DEFAULT_RIGHT_STICK_CURVE)
        set(value) = store.edit().putFloat(KEY_RIGHT_STICK_CURVE, value.coerceIn(0.7f, 2.5f)).apply()

    // ---- the left stick's feel (LeftStickFeel) ------------------------------

    /**
     * The profile the movement stick is on, one of LeftStickFeel's PRESET_
     * names. [LeftStickFeel.PRESET_DEFAULT] is the stick this build shipped
     * with; the other presets are new numbers, and Reset always returns here.
     */
    var leftStickPreset: String
        get() = LeftStickFeel.presetName(
            store.getString(KEY_LEFT_STICK_PRESET, LeftStickFeel.PRESET_DEFAULT),
        )
        set(value) = store.edit()
            .putString(KEY_LEFT_STICK_PRESET, LeftStickFeel.presetName(value))
            .apply()

    /** 0-25% of the throw sends nothing. 0 is the shipped stick. */
    var leftStickDeadzone: Float
        get() = store.getFloat(KEY_LEFT_STICK_DEADZONE, 0f)
            .coerceIn(0f, LeftStickFeel.DEADZONE_MAX)
        set(value) = store.edit()
            .putFloat(KEY_LEFT_STICK_DEADZONE, value.coerceIn(0f, LeftStickFeel.DEADZONE_MAX))
            .apply()

    /** 70-140%: how much of the throw reaches full pace. 1 is the shipped stick. */
    var leftStickSensitivity: Float
        get() = store.getFloat(KEY_LEFT_STICK_SENSITIVITY, 1f)
            .coerceIn(LeftStickFeel.SENSITIVITY_MIN, LeftStickFeel.SENSITIVITY_MAX)
        set(value) = store.edit().putFloat(
            KEY_LEFT_STICK_SENSITIVITY,
            value.coerceIn(LeftStickFeel.SENSITIVITY_MIN, LeftStickFeel.SENSITIVITY_MAX),
        ).apply()

    /** Linear, Soft Dribble or Snappy (LeftStickFeel); Linear is the shipped stick. */
    var leftStickCurve: String
        get() = LeftStickFeel.curveName(store.getString(KEY_LEFT_STICK_CURVE, LeftStickFeel.CURVE_LINEAR))
        set(value) = store.edit()
            .putString(KEY_LEFT_STICK_CURVE, LeftStickFeel.curveName(value))
            .apply()

    /** Off, Low or Medium (LeftStickFeel); Off is the shipped stick. */
    var leftStickSmoothing: String
        get() = LeftStickFeel.smoothingName(
            store.getString(KEY_LEFT_STICK_SMOOTHING, LeftStickFeel.SMOOTHING_OFF),
        )
        set(value) = store.edit()
            .putString(KEY_LEFT_STICK_SMOOTHING, LeftStickFeel.smoothingName(value))
            .apply()

    /** 70-95% of the throw: where the MATCH stick starts a run. 0.92 is shipped. */
    var leftStickSprint: Float
        get() = store.getFloat(KEY_LEFT_STICK_SPRINT, LeftStickFeel.SHIPPED_SPRINT)
            .coerceIn(LeftStickFeel.SPRINT_MIN, LeftStickFeel.SPRINT_MAX)
        set(value) = store.edit()
            .putFloat(KEY_LEFT_STICK_SPRINT, value.coerceIn(LeftStickFeel.SPRINT_MIN, LeftStickFeel.SPRINT_MAX))
            .apply()

    /** The five settings as one validated value, with the stored preset name. */
    fun leftStickFeel(): LeftStickFeel.Settings = LeftStickFeel.sanitize(
        LeftStickFeel.Settings(
            preset = leftStickPreset,
            deadzone = leftStickDeadzone,
            sensitivity = leftStickSensitivity,
            curve = leftStickCurve,
            smoothing = leftStickSmoothing,
            sprint = leftStickSprint,
        ),
    )

    /** Writes a whole profile at once, so a preset can never be half applied. */
    fun setLeftStickFeel(settings: LeftStickFeel.Settings) {
        val clean = LeftStickFeel.sanitize(settings)
        store.edit()
            .putString(KEY_LEFT_STICK_PRESET, clean.preset)
            .putFloat(KEY_LEFT_STICK_DEADZONE, clean.deadzone)
            .putFloat(KEY_LEFT_STICK_SENSITIVITY, clean.sensitivity)
            .putString(KEY_LEFT_STICK_CURVE, clean.curve)
            .putString(KEY_LEFT_STICK_SMOOTHING, clean.smoothing)
            .putFloat(KEY_LEFT_STICK_SPRINT, clean.sprint)
            .apply()
    }

    /**
     * Read the skill stick as a flick: the direction is the thumb's travel from
     * where it landed, quantised to eight, with a real neutral between flicks
     * (runtime/skill_stick.h). A finger is not a stick, so the alternative -- the
     * older absolute reading, where the finger's position in the socket is the
     * deflection -- is the one that turns "left, then right" into a circle.
     */
    var flickSkillStick: Boolean
        get() = store.getBoolean(KEY_FLICK_SKILL_STICK, true)
        set(value) = store.edit().putBoolean(KEY_FLICK_SKILL_STICK, value).apply()

    /**
     * Pushing the knob to the rim of its socket is full deflection, which is the
     * throw the hand can judge from the drawing. Off keeps the older, longer
     * throw, where the rim was only about two thirds of the stick's range.
     */
    var travelMatchesKnob: Boolean
        get() = store.getBoolean(KEY_STICK_TRAVEL_KNOB, true)
        set(value) = store.edit().putBoolean(KEY_STICK_TRAVEL_KNOB, value).apply()

    /**
     * Where the movement stick lives. [STICK_MOVE] is the eFootball-style
     * floating stick: the socket appears under the thumb anywhere in the left
     * half of the screen and follows a thumb that drags past its rim, so the
     * player never has to find a fixed circle. [STICK_FIXED] keeps the socket
     * where the layout put it, which is what players who rest their thumb on a
     * known spot ask for.
     */
    var stickMode: String
        get() {
            // Fixed is the default now: a thumb that rests on a known spot is
            // what most players expect, and the floating socket is the choice.
            // The setter has always been the only writer, so a stored value is
            // a choice already made -- a phone that never touched the setting
            // has no value here and gets the fixed socket.
            if (!stickModeChosen) return STICK_FIXED
            return store.getString(KEY_STICK_MODE, STICK_FIXED) ?: STICK_FIXED
        }
        set(value) = store.edit()
            .putString(KEY_STICK_MODE, if (value == STICK_FIXED) STICK_FIXED else STICK_MOVE)
            .apply()

    /**
     * Whether the player has ever chosen a stick mode. Written the moment the
     * setting is touched, which is what lets the default change without
     * overwriting a manual choice made on the build that defaulted to floating.
     */
    val stickModeChosen: Boolean
        get() = store.contains(KEY_STICK_MODE)

    /**
     * Whether the MATCH/MENU switch follows the game by itself rather than
     * waiting for a tap. On, a running match gets the MATCH half (the sprint at
     * the rim), the title's menus and a pause get the MENU half (no RB at all);
     * a tap on the pill is then a one-off override (StickSwitch). Off is what
     * the pad ships with -- [DEFAULT_STICK_AUTO] -- so a fresh install starts on
     * Manual and an update does not move anyone's switch.
     *
     * Hiding the Stick Switch row from the pause menu did not change this: the
     * choice is gone from the menu, not from the pad, and auto is still there to
     * be turned on by whoever restores the setting.
     */
    var stickAuto: Boolean
        // Manual unless this player has stored a choice: a value written by an
        // earlier build wins, so nobody's Auto or Manual is overwritten here.
        get() = store.getBoolean(KEY_STICK_AUTO, DEFAULT_STICK_AUTO)
        set(value) = store.edit().putBoolean(KEY_STICK_AUTO, value).apply()

    /**
     * Which throw the movement stick reads with, picked by the switch above its
     * socket: [STAGE_ONE] is the normal stick, [STAGE_TWO] is the two-stage one
     * (TouchMath.StickStage). Global rather than per layout -- it changes how the
     * stick reads, not where the pad puts things -- and it outlives a restart so
     * a player does not re-pick it every launch.
     */
    var stickStage: Int
        get() = store.getInt(KEY_STICK_STAGE, STAGE_ONE)
        set(value) = store.edit()
            .putInt(KEY_STICK_STAGE, if (value == STAGE_TWO) STAGE_TWO else STAGE_ONE)
            .apply()

    /**
     * Which of the two match pads is out: the attacking layout or the defending
     * one. The title does not report possession, so this is the player's own
     * switch (Settings > Controls, and the pause menu).
     */
    var defendingPad: Boolean
        get() = store.getBoolean(KEY_DEFENDING_PAD, false)
        set(value) = store.edit().putBoolean(KEY_DEFENDING_PAD, value).apply()

    /**
     * Which way this team attacks, for the two things that need a side rather
     * than a heading: the goalward inputs ([SkillCatalog.Frame.PITCH], the
     * sombrero's left stick) and the fallback the wheel uses when the title has
     * no body heading to give.
     *
     * The heading itself is not this: it is read from the engine at every press
     * ([PlayerOrientation], `nativePitchSignals()[7]`) and this value never
     * stands in for it while one is available. Today none is -- the client-state
     * chain is underived (docs/game-state-signals.md) -- so the pause menu's row
     * (labelled "fallback") is what the wheel falls back to, and the log says so.
     *
     * False is the shipped value, because right is how every move in
     * [SkillCatalog] is written (docs/skill-moves.md).
     */
    var attackingLeft: Boolean
        get() = store.getBoolean(KEY_ATTACKING_LEFT, false)
        set(value) = store.edit().putBoolean(KEY_ATTACKING_LEFT, value).apply()

    /**
     * Whether the skill debug overlay is drawn over the pad: the live attacking
     * side, the player's facing, and the last (RS, LS) the macro emitted.
     *
     * Off by default, and offered in the pause menu beside the side row: it is
     * a diagnostic, not a control, and a player who has not asked for it never
     * sees it. What it shows is read from the same places the wheel reads
     * ([PlayerPitchSignals], [SkillPlayback]), so the HUD cannot disagree
     * with the move being played.
     */
    var skillDebugHud: Boolean
        get() = store.getBoolean(KEY_SKILL_DEBUG_HUD, false)
        set(value) = store.edit().putBoolean(KEY_SKILL_DEBUG_HUD, value).apply()

    // ---- the graphics driver ------------------------------------------------

    /** The folder of the driver the player picked, or "" for the system's. */
    var driverDirectory: String
        get() = store.getString(KEY_DRIVER_DIR, "") ?: ""
        set(value) = store.edit().putString(KEY_DRIVER_DIR, value).apply()

    var driverLibrary: String
        get() = store.getString(KEY_DRIVER_LIB, "") ?: ""
        set(value) = store.edit().putString(KEY_DRIVER_LIB, value).apply()

    /**
     * The GPU Android's own Vulkan described, cached so the Drivers page can
     * draw its two sections before the probe finishes -- and so the game process
     * can set the vendor it expects an imported driver to enumerate. Written
     * only by the probe (GpuProbe/nativeProbeGpu); a vendor id of 0 means "not
     * read yet", never a guess from the device's name.
     */
    var gpuVendorId: Int
        get() = store.getInt(KEY_GPU_VENDOR, 0)
        set(value) = store.edit().putInt(KEY_GPU_VENDOR, value).apply()

    var gpuDeviceId: Int
        get() = store.getInt(KEY_GPU_DEVICE, 0)
        set(value) = store.edit().putInt(KEY_GPU_DEVICE, value).apply()

    var gpuDriverId: Int
        get() = store.getInt(KEY_GPU_DRIVER, 0)
        set(value) = store.edit().putInt(KEY_GPU_DRIVER, value).apply()

    var gpuDriverVersion: Int
        get() = store.getInt(KEY_GPU_VERSION, 0)
        set(value) = store.edit().putInt(KEY_GPU_VERSION, value).apply()

    var gpuProbeApi: Int
        get() = store.getInt(KEY_GPU_API, 0)
        set(value) = store.edit().putInt(KEY_GPU_API, value).apply()

    var gpuProbeName: String
        get() = store.getString(KEY_GPU_NAME_PROBE, "") ?: ""
        set(value) = store.edit().putString(KEY_GPU_NAME_PROBE, value).apply()

    /**
     * The profile the player chose by hand (P3-T05), or "" for automatic — which is
     * the matched profile, and on a phone with 4 GB or less, economy mode under it.
     * An id that is no longer in the database is ignored, so a removed profile cannot
     * leave a phone with nothing.
     */
    var shellProfileId: String
        get() = store.getString(KEY_SHELL_PROFILE, "") ?: ""
        set(value) = store.edit().putString(KEY_SHELL_PROFILE, value).apply()

    /**
     * The player's per-field answers on top of the profile, as `GpuProfiles.Overrides`
     * encodes them (P3-T05). Empty is "the profile decides every field", which is also
     * what "reset to automatic" writes — there is no second copy of a value to undo.
     */
    var shellProfileOverrides: String
        get() = store.getString(KEY_SHELL_OVERRIDES, "") ?: ""
        set(value) = store.edit().putString(KEY_SHELL_OVERRIDES, value).apply()

    /**
     * The shell migration's own version (P6-T01): 0 until [ShellMigration] has
     * run, and the class's VERSION afterwards. Nothing else reads it.
     */
    var shellVersion: Int
        get() = store.getInt(KEY_SHELL_VERSION, 0)
        set(value) = store.edit().putInt(KEY_SHELL_VERSION, value).apply()

    /** Whether the shell has ever written its own HUD copy, seeded or by hand. */
    var shellHudSeeded: Boolean
        get() = store.contains(KEY_SHELL_HUD_SEEDED)
        set(value) = store.edit().putBoolean(KEY_SHELL_HUD_SEEDED, value).apply()

    /**
     * The shell's own HUD state (P7-T01). Seeded once from [showStats]/[hudLevel]
     * by [ShellMigration] and owned by the HUD page afterwards; the old keys stay
     * as they were, so the in-match HUD keeps reading them until P8-T02.
     */
    var shellHudVisible: Boolean
        get() = store.getBoolean(KEY_SHELL_HUD_VISIBLE, true)
        set(value) {
            store.edit().putBoolean(KEY_SHELL_HUD_VISIBLE, value)
                .putBoolean(KEY_SHELL_HUD_SEEDED, true).apply()
        }

    var shellHudLevel: Int
        get() = store.getInt(KEY_SHELL_HUD_LEVEL, HUD_NORMAL).coerceIn(HUD_OFF, HUD_COMPLETE)
        set(value) {
            store.edit().putInt(KEY_SHELL_HUD_LEVEL, value.coerceIn(HUD_OFF, HUD_COMPLETE))
                .putBoolean(KEY_SHELL_HUD_SEEDED, true).apply()
        }

    /**
     * Where the HUD sits and how it looks (P7-T01): a corner, a size and a
     * solidity. The APK's own seed of each is the top-start corner, the normal
     * size and full solidity, so a phone that never opens the page draws the HUD
     * exactly as it always did.
     */
    var shellHudPosition: Int
        get() = store.getInt(KEY_SHELL_HUD_POSITION, HudGeometry.TOP_START)
            .coerceIn(HudGeometry.TOP_START, HudGeometry.BOTTOM_END)
        set(value) = store.edit()
            .putInt(KEY_SHELL_HUD_POSITION, value.coerceIn(HudGeometry.TOP_START, HudGeometry.BOTTOM_END))
            .apply()

    var shellHudSize: Int
        get() = store.getInt(KEY_SHELL_HUD_SIZE, HudGeometry.SIZE_NORMAL)
            .coerceIn(HudGeometry.SIZE_SMALL, HudGeometry.SIZE_LARGE)
        set(value) = store.edit()
            .putInt(KEY_SHELL_HUD_SIZE, value.coerceIn(HudGeometry.SIZE_SMALL, HudGeometry.SIZE_LARGE))
            .apply()

    var shellHudOpacity: Int
        get() = store.getInt(KEY_SHELL_HUD_OPACITY, 100).coerceIn(HudGeometry.MIN_OPACITY, 100)
        set(value) = store.edit()
            .putInt(KEY_SHELL_HUD_OPACITY, value.coerceIn(HudGeometry.MIN_OPACITY, 100))
            .apply()

    /**
     * The home screen's background (P7-T02): the plain gradient, or a clip the
     * player picked with the system's file picker, kept by the read grant the
     * picker gave. Additive: a phone that never opens the page keeps the
     * gradient, and no key that existed before this one is read or written.
     */
    var shellBackgroundMode: Int
        get() = store.getInt(KEY_SHELL_BACKGROUND_MODE, LauncherBackground.MODE_GRADIENT)
            .coerceIn(LauncherBackground.MODE_GRADIENT, LauncherBackground.MODE_VIDEO)
        set(value) = store.edit()
            .putInt(
                KEY_SHELL_BACKGROUND_MODE,
                value.coerceIn(LauncherBackground.MODE_GRADIENT, LauncherBackground.MODE_VIDEO),
            )
            .apply()

    /** The picked clip's URI, or "" when none was ever picked. */
    var shellBackgroundUri: String
        get() = store.getString(KEY_SHELL_BACKGROUND_URI, "") ?: ""
        set(value) = store.edit().putString(KEY_SHELL_BACKGROUND_URI, value).apply()

    /** Whether the clip plays its own sound; off unless the player turns it on. */
    var shellBackgroundSound: Boolean
        get() = store.getBoolean(KEY_SHELL_BACKGROUND_SOUND, false)
        set(value) = store.edit().putBoolean(KEY_SHELL_BACKGROUND_SOUND, value).apply()

    /** The build the probe was taken on, so an app update asks again. */
    var gpuProbedBuild: String
        get() = store.getString(KEY_GPU_BUILD_PROBE, "") ?: ""
        set(value) = store.edit().putString(KEY_GPU_BUILD_PROBE, value).apply()

    /** Set once the bundled Mali driver has been looked for, found or not. */
    var maliBundledSeeded: Boolean
        get() = store.getBoolean(KEY_MALI_BUNDLED, false)
        set(value) = store.edit().putBoolean(KEY_MALI_BUNDLED, value).apply()

    /** The GPU the last probe found, or null when it has not answered. */
    fun gpuInfo(): GpuInfo? {
        val vendor = gpuVendorId
        if (vendor == 0) return null
        return GpuInfo(
            vendorId = vendor,
            deviceId = gpuDeviceId,
            driverId = gpuDriverId,
            driverVersion = gpuDriverVersion,
            apiVersion = gpuProbeApi,
            name = gpuProbeName,
        )
    }

    fun saveGpuInfo(info: GpuInfo, build: String) {
        store.edit()
            .putInt(KEY_GPU_VENDOR, info.vendorId)
            .putInt(KEY_GPU_DEVICE, info.deviceId)
            .putInt(KEY_GPU_DRIVER, info.driverId)
            .putInt(KEY_GPU_VERSION, info.driverVersion)
            .putInt(KEY_GPU_API, info.apiVersion)
            .putString(KEY_GPU_NAME_PROBE, info.name)
            .putString(KEY_GPU_BUILD_PROBE, build)
            .apply()
    }

    // ---- where the game lives ------------------------------------------------

    /** Set once the files are in place; empty means "not installed yet". */
    var gameDirectory: String
        get() = store.getString(KEY_GAME_DIR, "") ?: ""
        set(value) = store.edit().putString(KEY_GAME_DIR, value).apply()

    /** The folder the file browser last showed, so it opens where it left off. */
    var lastBrowsed: String
        get() = store.getString(KEY_LAST_BROWSED, "") ?: ""
        set(value) = store.edit().putString(KEY_LAST_BROWSED, value).apply()

    /** The disc image or folder the player last picked to install from. */
    var lastSource: String
        get() = store.getString(KEY_LAST_SOURCE, "") ?: ""
        set(value) = store.edit().putString(KEY_LAST_SOURCE, value).apply()

    /**
     * The install source still waiting to be installed: its kind (`path`,
     * `tree` or `document`) and its value, a real path or a URI.
     *
     * Written as soon as the player chooses it and cleared only when the game
     * is installed, so leaving setup, a language change or the process being
     * killed does not lose the choice. A URI is kept only with the permission
     * Android gave for it (see InstallActivity.takePersistable).
     */
    var installSourceKind: String
        get() = store.getString(KEY_INSTALL_SOURCE_KIND, "") ?: ""
        set(value) = store.edit().putString(KEY_INSTALL_SOURCE_KIND, value).apply()

    var installSourceValue: String
        get() = store.getString(KEY_INSTALL_SOURCE_VALUE, "") ?: ""
        set(value) = store.edit().putString(KEY_INSTALL_SOURCE_VALUE, value).apply()

    /**
     * The Storage Access Framework tree the player chose for game-file
     * backups, as a persisted URI string. It survives a restart and an update;
     * empty means no folder has been picked yet.
     */
    var gameBackupTree: String
        get() = store.getString(KEY_GAME_BACKUP_TREE, "") ?: ""
        set(value) = store.edit().putString(KEY_GAME_BACKUP_TREE, value).apply()

    /** The chosen folder's display name, for the settings summary. */
    var gameBackupName: String
        get() = store.getString(KEY_GAME_BACKUP_NAME, "") ?: ""
        set(value) = store.edit().putString(KEY_GAME_BACKUP_NAME, value).apply()

    /** Set once the first-run driver download has been tried, hit or miss. */
    var driverAutoTried: Boolean
        get() = store.getBoolean(KEY_DRIVER_AUTO, false)
        set(value) = store.edit().putBoolean(KEY_DRIVER_AUTO, value).apply()

    /** The update this phone was told about and skipped, by tag. */
    var seenUpdateTag: String
        get() = store.getString(KEY_UPDATE_TAG, "") ?: ""
        set(value) = store.edit().putString(KEY_UPDATE_TAG, value).apply()

    /** Shown once, the first time the player opens the app. */
    var seenWelcome: Boolean
        get() = store.getBoolean(KEY_WELCOME, false)
        set(value) = store.edit().putBoolean(KEY_WELCOME, value).apply()

    /**
     * "Kick off straight away when the app opens": read by the launcher on
     * every resume, so the saved value must be on disk before the screen goes
     * away. Committed rather than applied because it is the one setting whose
     * loss changes what opening the app does.
     */
    var autoLaunch: Boolean
        get() = store.getBoolean(KEY_AUTO_LAUNCH, true)
        set(value) {
            @Suppress("ApplySharedPref")
            store.edit().putBoolean(KEY_AUTO_LAUNCH, value).commit()
        }

    /**
     * Quit Game: a marker file, not a preference.
     *
     * The run and the launcher are separate processes, and SharedPreferences
     * caches its values per process. The launcher has already read its copy by
     * the time the run writes the quit, so it kept seeing `false` -- which is
     * why the launcher rebuilt itself and kicked off another match one second
     * after the player quit. A file in the app's own storage is read from disk
     * by whoever asks next, so the launcher sees the quit however the two
     * processes came to be, and however many times either was restarted.
     *
     * The marker holds the time it was written. The launcher keeps its menu
     * for [QUIT_GRACE_MS] after that, not merely for the next refresh: the
     * activity can be rebuilt on the way back (a rotation, or a low-memory
     * restart) or resumed more than once, and every one of those must stay on
     * the menu instead of falling through to "kick off straight away". It is
     * still not a preference -- [clearMatchQuit] is called when the player
     * asks for a match, and an expired marker is ignored, so the saved choice
     * works normally on a later start.
     */
    fun markMatchQuit() {
        try {
            File(files, QUIT_MARKER).writeText(System.currentTimeMillis().toString())
        } catch (_: Throwable) {
        }
    }

    /** True while a quit is still fresh; an old marker is thrown away. */
    fun matchQuitRecently(): Boolean {
        val marker = File(files, QUIT_MARKER)
        if (!marker.exists()) return false
        val age = try {
            System.currentTimeMillis() - marker.readText().trim().toLong()
        } catch (_: Throwable) {
            // The first marker format was a bare "1": treat it as just written.
            0L
        }
        if (age <= QUIT_GRACE_MS) return true
        clearMatchQuit()
        return false
    }

    /** The player asked for a match (or the marker expired): let it go. */
    fun clearMatchQuit() {
        try {
            File(files, QUIT_MARKER).delete()
        } catch (_: Throwable) {
        }
    }

    /**
     * Compile every recorded pipeline synchronously at boot instead of the
     * small instant-boot budget (PES17_SHADER_PREWARM_ALL). Boot takes minutes
     * on a cold cache but there is no warmup debt left afterwards.
     */
    var prewarmAllShaders: Boolean
        get() = store.getBoolean(KEY_PREWARM_ALL, false)
        set(value) = store.edit().putBoolean(KEY_PREWARM_ALL, value).apply()

    companion object {
        private const val KEY_RESOLUTION = "resolutionScale"
        private const val KEY_SCENE_SCALE = "sceneScale"
        private const val KEY_SCENE_SCALE_EXPLICIT = "sceneScaleExplicit"
        private const val KEY_BALL_SCALE = "ballScale"
        private const val KEY_FSR = "fsr"
        private const val KEY_FRAMEGEN = "frameGeneration"
        private const val KEY_BLACK_GUARD = "blackGuard"
        private const val KEY_ARENA_MB = "arenaMB"
        private const val KEY_EXP_LEGACY = "expLegacy"
        private const val KEY_EXP_NO_TABLE = "expNoTable"
        private const val KEY_EXP_BC_HW = "expBcHw"
        private const val KEY_EXP_DYNAMIC_DEPTH = "expDynamicDepth"
        private const val KEY_DYNAMIC_SCALE = "dynamicScale"   // the first, single adaptive switch
        private const val KEY_HEAT_SCALE = "heatScale"
        private const val KEY_LOAD_SCALE = "loadScale"
        private const val KEY_PERF_HINT = "perfHint"
        private const val KEY_CROWD = "crowd"
        private const val KEY_CROWD_LEVEL = "crowdLevel"
        /** PES17_CROWD_LEVEL's three values. */
        const val NO_CROWD = 0
        const val HALF_CROWD = 1
        const val ALL_CROWD = 2
        private const val KEY_SHADOWS = "shadows"
        private const val KEY_COOLER_BIAS = "coolerBias"
        private const val KEY_TEMP_LIMIT = "temperatureLimit"
        /** The SoC targets the Image page offers, in degrees C (0 is off). */
        val TEMPERATURE_LIMITS = intArrayOf(0, 42, 40, 38)
        private const val KEY_FSR_SHARP = "fsrSharpness"
        private const val KEY_MALI_COMPAT = "mali_compat_mode"
        private const val KEY_CAP30 = "cap30"
        private const val KEY_FPS_LIMIT = "fpsLimit"
        private const val KEY_WIDESCREEN = "widescreen"
        private const val KEY_STRETCH_TO_SCREEN = "stretchToScreen"
        private const val KEY_LOW_MEMORY = "lowMemory"
        private const val KEY_PENDING_FOLDER = "pendingFolder"
        const val HUD_OFF = 0
        const val HUD_MINIMAL = 1
        const val HUD_NORMAL = 2
        const val HUD_COMPLETE = 3

        private const val KEY_RENDER_SCALE = "renderScale"
        private const val KEY_MSAA = "multisampling"
        private const val KEY_TEXTURE_MB = "textureBudgetMB"
        private const val KEY_RENDER_SCALE_BEFORE = "renderScaleBeforePin"
        private const val KEY_SHOW_STATS = "showStats"
        private const val KEY_HUD_LEVEL = "hudLevel"
        private const val KEY_DEV_TOOLS = "developerTools"
        private const val KEY_60HZ = "prefer60Hz"
        private const val KEY_MATCH_REFRESH = "matchRefresh"
        private const val KEY_MAX_ANISO = "maxAniso"
        private const val KEY_AUDIO = "audio"
        private const val KEY_TOUCH = "touchControls"
        private const val KEY_GAMEPAD = "gamepad"
        private const val KEY_PAD_P2 = "padAsPlayer2"
        private const val KEY_VIBRATION = "vibration"
        private const val KEY_CONTROL_FX = "controlFx"
        private const val KEY_SPRINT_GLOW = "sprintGlow"
        private const val KEY_DPAD_AUTO_HIDE = "dpadAutoHide"
        private const val KEY_BUTTON_STYLE = "buttonStyle"
        private const val STYLE_PLAYSTATION = "playstation"
        private const val STYLE_XBOX = "xbox"
        private const val KEY_LOOK_X = "lookX"
        private const val KEY_LOOK_Y = "lookY"
        private const val KEY_LOOK_SMOOTH = "lookSmoothing"
        private const val KEY_LOOK_INVERT = "lookInvert"
        private const val KEY_LOOK_SATURATION = "lookSaturation"
        private const val KEY_STICK_DEADZONE = "stickDeadzone"
        private const val KEY_STICK_CURVE = "stickCurve"
        private const val KEY_RIGHT_STICK_DEADZONE = "rightStickDeadzone"
        private const val KEY_RIGHT_STICK_CURVE = "rightStickCurve"
        private const val KEY_FLICK_SKILL_STICK = "flickSkillStick"
        // The left stick's customizations. New keys: an install from before
        // them reads the shipped values and behaves exactly as it did.
        private const val KEY_LEFT_STICK_PRESET = "leftStickPreset"
        private const val KEY_LEFT_STICK_DEADZONE = "leftStickDeadzone"
        private const val KEY_LEFT_STICK_SENSITIVITY = "leftStickSensitivity"
        private const val KEY_LEFT_STICK_CURVE = "leftStickCurve"
        private const val KEY_LEFT_STICK_SMOOTHING = "leftStickSmoothing"
        private const val KEY_LEFT_STICK_SPRINT = "leftStickSprint"
        private const val KEY_STICK_TRAVEL_KNOB = "stickTravelMatchesKnob"
        private const val KEY_HAPTICS = "haptics"
        private const val KEY_STICK_MODE = "stickMode"
        private const val KEY_CPU_PINNING = "cpuPinning"
        private const val KEY_OBSOLETE_THREAD_LIMIT = "cpuThreadLimit"
        private const val KEY_STICK_STAGE = "stickStage"
        private const val KEY_STICK_AUTO = "stickAuto"

        /**
         * What a fresh installation gets for [stickAuto]: Manual.
         *
         * Public and constant so the default can be checked without a device --
         * [StickSwitch] starts from the same value, and `StickSwitchTest` pins
         * both, together with Auto still working when it is switched on.
         */
        const val DEFAULT_STICK_AUTO = false
        private const val KEY_DEFENDING_PAD = "defendingPad"
        private const val KEY_ATTACKING_LEFT = "attackingLeft"
        private const val KEY_SKILL_DEBUG_HUD = "skillDebugHud"

        /** The movement stick under the thumb, anywhere in its half of the screen. */
        const val STICK_MOVE = "move"

        /** The movement stick where the layout put it. */
        const val STICK_FIXED = "fixed"

        /**
         * The stick defaults, named because the stick's arithmetic is tested
         * without a Context: [StickAxesTest] reads these so a change to the
         * shipped default cannot pass a test that was written against the old
         * one. None for the movement stick -- the title's own 14% floor is the
         * deadzone, and a second one under it is dead travel.
         */
        const val DEFAULT_STICK_DEADZONE = 0f
        const val DEFAULT_STICK_CURVE = 1f
        const val DEFAULT_RIGHT_STICK_DEADZONE = 0.05f
        const val DEFAULT_RIGHT_STICK_CURVE = 0.85f

        /** The normal movement stick: one circle, its rim is full pace. */
        const val STAGE_ONE = 1

        /**
         * The two-stage stick: a movement circle and a longer outer throw.
         * It no longer sprints -- the rim is gone -- so it is safe at the
         * title's menus, where the normal stick's rim would press R1.
         */
        const val STAGE_TWO = 2
        private const val KEY_DRIVER_DIR = "driverDirectory"
        private const val KEY_DRIVER_LIB = "driverLibrary"
        private const val KEY_SHELL_PROFILE = "shellProfileId"
        private const val KEY_SHELL_OVERRIDES = "shellProfileOverrides"
        private const val KEY_SHELL_VERSION = "shellVersion"
        private const val KEY_SHELL_HUD_SEEDED = "shellHudSeeded"
        private const val KEY_SHELL_HUD_VISIBLE = "shellHudVisible"
        private const val KEY_SHELL_HUD_LEVEL = "shellHudLevel"
        private const val KEY_SHELL_HUD_POSITION = "shellHudPosition"
        private const val KEY_SHELL_HUD_SIZE = "shellHudSize"
        private const val KEY_SHELL_HUD_OPACITY = "shellHudOpacity"
        private const val KEY_SHELL_BACKGROUND_MODE = "shellBackgroundMode"
        private const val KEY_SHELL_BACKGROUND_URI = "shellBackgroundUri"
        private const val KEY_SHELL_BACKGROUND_SOUND = "shellBackgroundSound"
        private const val KEY_GPU_VENDOR = "gpuVendorId"
        private const val KEY_GPU_DEVICE = "gpuDeviceId"
        private const val KEY_GPU_DRIVER = "gpuDriverId"
        private const val KEY_GPU_VERSION = "gpuDriverVersion"
        private const val KEY_GPU_API = "gpuVulkanApi"
        private const val KEY_GPU_NAME_PROBE = "gpuProbeName"
        private const val KEY_GPU_BUILD_PROBE = "gpuProbedBuild"
        private const val KEY_MALI_BUNDLED = "maliBundledSeeded"
        private const val KEY_GAME_DIR = "gameDirectory"
        private const val KEY_LAST_BROWSED = "lastBrowsed"
        private const val KEY_LAST_SOURCE = "lastSource"
        private const val KEY_INSTALL_SOURCE_KIND = "installSourceKind"
        private const val KEY_INSTALL_SOURCE_VALUE = "installSourceValue"
        private const val KEY_GAME_BACKUP_TREE = "gameBackupTree"
        private const val KEY_GAME_BACKUP_NAME = "gameBackupName"
        private const val KEY_WELCOME = "seenWelcome"
        private const val KEY_AUTO_LAUNCH = "autoLaunch"
        /** The run-to-launcher "a match was just quit" latch ([markMatchQuit]). */
        private const val QUIT_MARKER = "match-quit"

        /**
         * How long after a quit the launcher keeps its menu whatever
         * "kick off straight away" says. Long enough to cover the trip back
         * (including an activity rebuild), short enough that opening the app
         * later still starts a match as the player chose.
         */
        private const val QUIT_GRACE_MS = 30_000L
        private const val KEY_DRIVER_AUTO = "driverAutoTried"
        private const val KEY_UPDATE_TAG = "seenUpdateTag"
        private const val KEY_PREWARM_ALL = "prewarmAllShaders"
        private const val KEY_PRESET = "performancePreset"
        private const val KEY_GPU_BUILD = "gpuNameBuild"
        private const val KEY_GPU_NAME = "gpuName"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_DARK_MODE = "darkMode"
    }
}

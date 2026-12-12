package com.pes2017.recomp

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.os.SystemClock
import java.io.File
import java.util.Locale
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The run itself: a surface for the renderer, the pad drawn over it, and the
 * few decisions only the app can make -- when to pause, when to let go of
 * the surface, and when the whole thing ends.
 *
 * It lives in its own process (":game" in the manifest). Ending a run means
 * killing that process: the guest is inside recompiled code that cannot be
 * unwound and a driver mid-frame does not survive its device disappearing,
 * so there is nothing to tidy up and everything to lose by trying. Killing
 * the process is instant, cannot fail, and cannot crash -- and the launcher,
 * in the other process, is still there afterwards.
 */
class GameActivity : LocalizedActivity(), NativeListener {

    private lateinit var prefs: Prefs
    private lateinit var surfaceView: SurfaceView
    private lateinit var overlay: TouchOverlayView
    private lateinit var root: FrameLayout
    private lateinit var hudContainer: FrameLayout
    private lateinit var statsText: TextView
    private lateinit var hudExpandedCard: LinearLayout
    private lateinit var hudExpandedText: TextView
    private var hudIsExpanded = false
    private lateinit var menuButton: View
    private lateinit var captureButton: Button

    /** The mode picked on the New profile page; survives that page's re-renders. */
    private var pendingMode = WatchReport.Mode.GENERIC
    private lateinit var macroButton: Button
    private var editPanel: ControlEditPanel? = null

    private val pads = GamepadInput()
    private val handler = Handler(Looper.getMainLooper())

    /** A11: set once the run is up; removed with the screen. */
    private var displayListener: DisplayManager.DisplayListener? = null

    /**
     * A gamepad button held for [PAD_MENU_HOLD_MS] opens the pause menu, the
     * same menu the hamburger button opens. Only one button at a time is
     * timed: a second button, or a stick pushed past [PAD_STICK_CANCEL],
     * cancels the hold, so a combination or a dribble cannot open it. A tap is
     * long over before the timer fires, which is what keeps ordinary presses
     * and gameplay inputs out of the menu.
     */
    private val padHolds = HashMap<Int, Long>()
    private var padHoldPolling = false
    private val padHoldPoll = Runnable { pollPadMenuHold() }

    /**
     * The menu chord: D-Pad up and RB held together open the pause menu at
     * once, without waiting for the three-second single-button hold. Both have
     * to stay down for [CHORD_HOLD_MS], so a sprint that rolls onto the d-pad
     * for a frame does not open it, and the chord is disarmed when it fires so
     * the menu cannot be toggled twice by one press.
     */
    /** The engine's last answer (runtime/match_state.h); read here and pushed below. */
    private var matchState = MatchState.UNKNOWN

    private val chordKeys = HashSet<Int>()
    private var chordArmed = true
    private var chordPolling = false
    private var chordSince = 0L
    private val chordPoll = Runnable { pollMenuChord() }

    /**
     * Auto mode's second source: the engine's own answer, read twice a second.
     * [NativeListener.onGamePhase] is only called when the answer changes, so a
     * flow named while the app was not listening -- or before this activity was
     * the listener -- would otherwise be lost for the rest of the session. This
     * asks for the same state, which the runtime keeps until the next flow, and
     * it also covers an activity that was rebuilt under a running game.
     */
    private val phasePoll = object : Runnable {
        override fun run() {
            if (started && NativeBridge.isLoaded()) {
                val phase = GamePhase.entries.getOrNull(NativeBridge.nativeGamePhase())
                    ?: GamePhase.UNKNOWN
                if (overlay.gamePhase != phase) {
                    Log.i("PES17Stick", "stick: phase read as $phase")
                    overlay.gamePhase = phase
                }
                val matchNow = MatchState.entries.getOrNull(NativeBridge.nativeMatchState())
                    ?: MatchState.UNKNOWN
                if (matchState != matchNow) {
                    Log.i("PES17Stick", "stick: match read as $matchNow")
                    matchState = matchNow
                }
                // The pad reads the same answer: its match controls follow the
                // engine's match flow, not only the sampled phase.
                if (overlay.matchState != matchNow) overlay.matchState = matchNow
            }
            handler.postDelayed(this, PHASE_POLL_MS)
        }
    }

    private var vibrator: Vibrator? = null

    /** The shared haptics policy: the pad and this activity ask the same switch. */
    private val haptics by lazy { Haptics(this, prefs) }
    private var lastRumble = 0

    private val statsValues = FloatArray(9)
    private var started = false

    /** When this screen was created, for the heartbeat's seconds. */
    private val aliveSince = SystemClock.elapsedRealtime()

    /**
     * One line a second while the run is up.
     *
     * A run that stops with no word from Java and no error from the engine is
     * the failure this build exists to explain, and the report could only say
     * "it paused". The heartbeat says how long the run lived and what the
     * engine answered in its last seconds, so the end of the file is the state
     * at the moment the screen went away. One line a second costs nothing next
     * to a frame.
     */
    private val aliveTick = object : Runnable {
        override fun run() {
            if (!started) return
            val seconds = (SystemClock.elapsedRealtime() - aliveSince) / 1000
            val phase = if (NativeBridge.isLoaded()) {
                runCatching { NativeBridge.nativeGamePhase().toString() }.getOrDefault("?")
            } else {
                "not loaded"
            }
            val match = if (NativeBridge.isLoaded()) {
                runCatching { NativeBridge.nativeMatchState().toString() }.getOrDefault("?")
            } else {
                "not loaded"
            }
            Diagnostics.event("alive", "${seconds}s phase=$phase match=$match")
            // One snapshot while the run is up, so a process that dies without
            // a pause still leaves the system's account of its last seconds.
            if (seconds == 3L) Diagnostics.snapshotLogcat(this@GameActivity, "run")
            handler.postDelayed(this, 1000)
        }
    }

    /**
     * Set while the pause dialog is open. The dialog is the pause: the guest is
     * stopped behind it, and its dismissal is what starts it again -- unless the
     * player went from it into the editor, which pauses for itself.
     */
    private var menuOpen = false

    /**
     * Set by [quit] before anything is dismissed. From that moment the run is
     * over: the menu's dismissal must not resume the guest, and no touch or
     * key may be forwarded while the launcher comes back -- a confirmation
     * that ended the match must not be replayed at the menu underneath.
     */
    private var quitting = false

    /**
     * Set while the quick graphics dialog is open. It is a pause of its own: the
     * pause menu is already gone by the time it opens, so this is what keeps the
     * match from starting behind a settings dialog, and its close is what
     * resumes exactly once.
     */
    private var cachedRendererInfo = ""

    private var cpuUsagePercent = -1f
    private var lastCpuTotal = 0L
    private var lastCpuIdle = 0L
    private var lastProcTime = 0L
    private var lastProcSampleTime = 0L
    @Volatile private var monitoringActive = true
    private var monitorThread: Thread? = null

    private fun startHardwareMonitor() {
        monitoringActive = true
        monitorThread = Thread {
            while (monitoringActive) {
                sampleCpu()
                try {
                    Thread.sleep(1000)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }.apply {
            isDaemon = true
            name = "pes17-hw-monitor"
            start()
        }
    }

    private fun sampleCpu() {
        try {
            val statFile = File("/proc/stat")
            if (statFile.exists()) {
                val line = statFile.bufferedReader().use { it.readLine() }
                if (line != null && line.startsWith("cpu ")) {
                    val parts = line.split("\\s+".toRegex())
                    if (parts.size >= 5) {
                        val user = parts[1].toLong()
                        val nice = parts[2].toLong()
                        val sys = parts[3].toLong()
                        val idle = parts[4].toLong()
                        val iowait = if (parts.size > 5) parts[5].toLong() else 0L
                        val total = user + nice + sys + idle + iowait
                        val idleTotal = idle + iowait
                        if (lastCpuTotal > 0 && total > lastCpuTotal) {
                            val dTotal = total - lastCpuTotal
                            val dIdle = idleTotal - lastCpuIdle
                            cpuUsagePercent = ((dTotal - dIdle).toFloat() / dTotal.toFloat()) * 100f
                        }
                        lastCpuTotal = total
                        lastCpuIdle = idleTotal
                        return
                    }
                }
            }
        } catch (_: Exception) {}

        try {
            val statFile = File("/proc/self/stat")
            if (statFile.exists()) {
                val line = statFile.readText().trim()
                val rParen = line.lastIndexOf(')')
                if (rParen > 0) {
                    val rest = line.substring(rParen + 2).split(" ")
                    val utime = rest[11].toLong()
                    val stime = rest[12].toLong()
                    val procTime = utime + stime
                    val now = SystemClock.elapsedRealtime()
                    if (lastProcSampleTime > 0 && now > lastProcSampleTime) {
                        val dTimeMs = now - lastProcSampleTime
                        val dTicks = procTime - lastProcTime
                        val dProcMs = dTicks * 10L
                        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                        val pct = (dProcMs.toFloat() / (dTimeMs * cores).toFloat()) * 100f
                        cpuUsagePercent = pct.coerceIn(0f, 100f)
                    }
                    lastProcTime = procTime
                    lastProcSampleTime = now
                    return
                }
            }
        } catch (_: Exception) {}

        cpuUsagePercent = -1f
    }

    private fun getDeviceTemp(): Float {
        var fallbackTemp = 0f
        for (i in 0..19) {
            val typeFile = File("/sys/class/thermal/thermal_zone$i/type")
            val tempFile = File("/sys/class/thermal/thermal_zone$i/temp")
            if (tempFile.exists()) {
                try {
                    val raw = tempFile.readText().trim().toLongOrNull() ?: continue
                    val c = if (raw > 1000) raw / 1000f else raw.toFloat()
                    if (c in 20.0f..105.0f) {
                        val typeName = if (typeFile.exists()) typeFile.readText().trim().lowercase() else ""
                        if (typeName.contains("cpu") || typeName.contains("soc") ||
                            typeName.contains("ap") || typeName.contains("tsens") ||
                            typeName.contains("mtktscpu")) {
                            return c
                        }
                        if (fallbackTemp == 0f) fallbackTemp = c
                    }
                } catch (_: Exception) {}
            }
        }
        if (fallbackTemp > 0f) return fallbackTemp

        try {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryIntent = registerReceiver(null, filter)
            val temp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            if (temp > 0) return temp / 10.0f
        } catch (_: Exception) {}
        return 0f
    }

    private fun getMemoryStats(): Pair<Int, Int> {
        return try {
            val actManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            actManager?.getMemoryInfo(memInfo)
            val totalMb = (memInfo.totalMem / (1024 * 1024)).toInt()
            val jvm = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
            val nativeMem = android.os.Debug.getNativeHeapAllocatedSize()
            val appMb = ((jvm + nativeMem) / (1024 * 1024)).toInt()
            Pair(appMb, totalMb)
        } catch (_: Exception) {
            Pair(0, 0)
        }
    }

    private fun getBatteryStats(): Triple<Float, Boolean, Int> {
        return try {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val intent = registerReceiver(null, filter)
            val raw = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            val tempC = if (raw > 0) raw / 10.0f else 0.0f
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                             status == BatteryManager.BATTERY_STATUS_FULL
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            Triple(tempC, isCharging, level)
        } catch (_: Exception) {
            Triple(0f, false, -1)
        }
    }

    private val statsTick = object : Runnable {
        override fun run() {
            if (prefs.shellHudVisible && NativeBridge.isLoaded()) {
                NativeBridge.nativeStats(statsValues)
                if (cachedRendererInfo.isEmpty()) {
                    try {
                        cachedRendererInfo = NativeBridge.nativeRendererInfo()
                    } catch (_: Throwable) {
                        cachedRendererInfo = "Vulkan | Mali Fallback | Native"
                    }
                }

                val fps = statsValues[0].roundToInt()
                val texMb = statsValues[1].roundToInt()
                val resW = statsValues[2].roundToInt()
                val resH = statsValues[3].roundToInt()
                val frameTimeMs = if (statsValues[4] > 0.01f) statsValues[4] else if (fps > 0) 1000f / fps else 0f
                val framesPresented = statsValues[5].toLong()

                val temp = getDeviceTemp()
                val (appMb, totalMb) = getMemoryStats()
                val (battTemp, isCharging, battPct) = getBatteryStats()
                val cpuStr = if (cpuUsagePercent >= 0f) String.format(Locale.US, "%.0f%%", cpuUsagePercent) else "N/A"

                val warmupQueued = if (statsValues.size >= 7) statsValues[6].toInt() else 0
                val warmupCompleted = if (statsValues.size >= 8) statsValues[7].toInt() else 0
                val warmupLastMs = if (statsValues.size >= 9) statsValues[8].toInt() else 0

                // What the engine is actually drawing (renderer.cpp's scale
                // selection): a request the device's image limit stepped down is
                // named by the scale in use, never by the one asked for.
                val scaleReport = NativeBridge.scaleReport()
                val scaleDownPart = if (scaleReport != null && !scaleReport.supported)
                    "  ·  " + GraphicsOptions.scaleLabel(scaleReport.applied) else ""

                val tempPart = if (temp > 0f) String.format(Locale.US, " · %.0f°C", temp) else ""
                val ramPart = if (appMb > 0) String.format(Locale.US, " · RAM %dM", appMb) else ""
                val ftPart = if (frameTimeMs > 0f) String.format(Locale.US, " · %.1fms", frameTimeMs) else ""
                val warmupPart = if (warmupQueued > 0 && warmupCompleted < warmupQueued) {
                    val pct = (warmupCompleted * 100) / warmupQueued
                    String.format(Locale.US, "  •  ⚡ Shaders %d%% (%d/%d)", pct, warmupCompleted, warmupQueued)
                } else ""

                // As much as the player asked for (Prefs.hudLevel), kept to two short
                // lines so it stays clear of the shoulder buttons beneath it.
                val level = prefs.shellHudLevel
                val expand = if (prefs.developerTools) "  [▼]" else ""
                statsText.text = when (level) {
                    Prefs.HUD_MINIMAL -> String.format(Locale.US, "%d FPS%s", fps, expand)
                    Prefs.HUD_NORMAL -> String.format(Locale.US, "%d FPS%s%s%s%s", fps, ftPart, tempPart, expand, scaleDownPart)
                    else -> String.format(
                        Locale.US, "%d FPS%s%s%s\nCPU %s%s · Tex %dMB%s%s",
                        fps, ftPart, tempPart, expand, cpuStr, ramPart, texMb, scaleDownPart, warmupPart,
                    )
                }

                if (hudIsExpanded) {
                    val parts = cachedRendererInfo.split("|")
                    val devName = if (parts.isNotEmpty() && parts[0].isNotEmpty()) parts[0] else "Vulkan Device"
                    val renderMode = if (parts.size > 1) parts[1] else "Vulkan 1.1 Legacy RenderPass"
                    val tcMode = if (parts.size > 2) parts[2] else "CPU Decompress Fallback"

                    val battStr = if (battTemp > 0f) {
                        val chg = if (isCharging) " (Chg $battPct%)" else if (battPct >= 0) " ($battPct%)" else ""
                        String.format(Locale.US, "%.1f°C%s", battTemp, chg)
                    } else "N/A"

                    val ramStr = if (totalMb > 0) String.format(Locale.US, "%d MB (App) / %d MB (Total)", appMb, totalMb)
                                 else if (appMb > 0) "$appMb MB" else "N/A"
                    val cpuTempStr = if (temp > 0f) String.format(Locale.US, "%.0f°C", temp) else "N/A"

                    hudExpandedText.text = buildString {
                        append("FPS / FRAME TIME\n")
                        append(String.format(Locale.US, "  ▶ %d FPS   (%.1f ms)\n", fps, frameTimeMs))
                        append(String.format(Locale.US, "  Presented: %,d frames\n\n", framesPresented))

                        append("CPU & SYSTEM\n")
                        append("  Utilization: $cpuStr (${Runtime.getRuntime().availableProcessors()} Cores)\n")
                        append("  SoC/Thermal: $cpuTempStr  ·  Battery: $battStr\n\n")

                        append("GPU & VULKAN\n")
                        append("  Device: $devName\n")
                        append("  Backend: $renderMode\n")
                        if (scaleReport != null) {
                            append("  Frame: ${scaleReport.width}×${scaleReport.height} at " +
                                GraphicsOptions.scaleLabel(scaleReport.applied))
                            if (!scaleReport.supported)
                                append(" (asked ${GraphicsOptions.scaleLabel(scaleReport.requested)})")
                            append("\n")
                        }
                        append("  Textures: $texMb MB  ·  $tcMode\n")
                        if (warmupQueued > 0) {
                            val pct = (warmupCompleted * 100) / warmupQueued
                            append("  Prewarm: $warmupCompleted / $warmupQueued ($pct%)  ·  Last: ${warmupLastMs}ms\n\n")
                        } else {
                            append("\n")
                        }

                        append("MEMORY & VIEWPORT\n")
                        append("  App / System Total RAM: $ramStr\n")
                        append("  Internal Render: ${resW}×${resH}  •  Refresh: ${refreshHz().roundToInt()} Hz\n")
                    }
                }
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        registerMacroControl()
        Trail.note(this, "game: starting")
        if (!NativeBridge.load(this)) {
            fail(getString(R.string.error_library, NativeBridge.loadError() ?: "?"))
            return
        }

        buildUi()
        goFullscreen()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Sustained performance mode locks CPU/GPU governors to steady frequencies
        // to prevent erratic thermal throttling mid-gameplay. On some phones that
        // steady level is a low ceiling, so files/no_sustained turns it off for A/B runs.
        val noSustained = getExternalFilesDir(null)?.let { File(it, "no_sustained") }?.isFile == true
        window.setSustainedPerformanceMode(!noSustained)
        Trail.note(this, "game: sustained performance mode ${if (noSustained) "off" else "on"}")
        watchThermalStatus()
        // The panel is asked for the rate the match is paced at (Prefs.matchRefresh):
        // a 30 fps match on a 30 Hz mode is one screen tick a frame, so the phone stops
        // showing every frame twice. Frame generation is the exception -- it fills the
        // blanks of a 60 Hz screen (PES17_FRAMEGEN).
        val refresh = requestedRefresh()
        if (refresh > 0f) {
            val attributes = window.attributes
            val displayObj = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display
            else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }
            val mode = if ((refresh < 60f || refresh >= 118f) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                displayModeFor(displayObj, refresh) else null
            when {
                // A real mode at the pacing rate: ask for it by id, and for its rate,
                // so the system cannot land on a neighbour that happens to be close.
                mode != null -> {
                    attributes.preferredDisplayModeId = mode.modeId
                    attributes.preferredRefreshRate = mode.refreshRate
                }
                // Everything else gets the 60 Hz lock it had before: every other
                // limit, frame generation, and a 30 fps match on a panel with no
                // mode that divides it (which is most phones, at 60/90/120 Hz).
                refresh >= 60f || prefs.prefer60Hz -> {
                    attributes.preferredRefreshRate = 60f
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        displayObj?.supportedModes
                            ?.firstOrNull { kotlin.math.abs(it.refreshRate - 60f) < 1f }
                            ?.let { attributes.preferredDisplayModeId = it.modeId }
                    }
                }
                else -> Unit
            }
            window.attributes = attributes
        }

        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

        NativeBridge.listener = this
        Diagnostics.event("game", "nativeInit start")
        NativeBridge.nativeInit(
            filesDir.absolutePath,
            (getExternalFilesDir(null) ?: filesDir).absolutePath,
            cacheDir.absolutePath,
            applicationInfo.nativeLibraryDir,
            this,
        )

        applyOptions()
        applyDriver()
        // A11: a 120 Hz run has to know when the panel settles on its rate.
        watchDisplayRate()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (overlay.editing) endEditing(save = true) else showMenu()
            }
        })

        val gameDirectory = prefs.gameDirectory
        if (gameDirectory.isEmpty() || !NativeBridge.nativeGameInstalled(gameDirectory)) {
            fail(getString(R.string.error_not_installed))
            return
        }
        Trail.note(this, "game: handing over to the runtime")
        Diagnostics.event("game", "nativeStart $gameDirectory")
        if (!NativeBridge.nativeStart(gameDirectory)) {
            Diagnostics.event("game", "nativeStart refused: " + NativeBridge.nativeStatus())
            fail(NativeBridge.nativeStatus().ifEmpty { getString(R.string.error_start) })
            return
        }
        started = true
        Diagnostics.event("game", "nativeStart accepted")
        // The run is up, so ask the system to treat its process as one still
        // wanted: stepping out to a message then costs a pause, not the whole
        // load again (GameService.kt).
        GameService.start(this)
        Trail.clear(this)
        pads.firstSlot = if (prefs.padAsPlayer2 && prefs.developerTools) 1 else 0
        pads.setEnabled(prefs.gamepadEnabled)
        pads.refreshDevices()
        startHardwareMonitor()
        handler.post(statsTick)
        handler.post(phasePoll)
        handler.post(aliveTick)
    }

    // ---- the screen ---------------------------------------------------------

    @SuppressLint("SetTextI18n")
    private fun buildUi() {
        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                Diagnostics.event("surface", "created ${holder.surface?.isValid == true}")
                // API 30+: declare the match's fixed rate to the compositor.
                applySurfaceFrameRate(matchFrameRateHint())
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                // The renderer draws at a fraction of the screen and the
                // display scales it up for free -- the single biggest thing
                // a weak phone can be given. setFixedSize comes back here
                // with the new size, which is when the runtime is told.
                //
                // Stretch to Screen gives that buffer the picture's own 16:9
                // shape instead of the window's. The presenter then has no
                // bars to draw, and the compositor scales the whole buffer to
                // the view -- a tablet's 4:3 or a 20:9 phone's park of the
                // pitch included. Nothing about the run changes: this is the
                // window SurfaceView shows, not PES17_SCALE (SurfaceSizing).
                val viewWidth = if (surfaceView.width > 0) surfaceView.width else width
                val viewHeight = if (surfaceView.height > 0) surfaceView.height else height
                val wanted = SurfaceSizing.presentationSize(
                    viewWidth, viewHeight, prefs.resolutionScale, prefs.stretchToScreen,
                    SurfaceSizing.contentAspect(prefs.widescreen, screenAspect()),
                )
                if (width != wanted[0] || height != wanted[1]) {
                    holder.setFixedSize(wanted[0], wanted[1])
                    return
                }
                Diagnostics.event("surface", "changed ${width}x${height} ${refreshHz()}Hz")
                NativeBridge.nativeSurfaceChanged(holder.surface, width, height, refreshHz())
                // The hint belongs to this surface; set it again after the
                // renderer has taken the new size.
                applySurfaceFrameRate(matchFrameRateHint())
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                Diagnostics.event("surface", "destroyed")
                // Blocking on purpose: the presenter has to let go of this
                // window before Android takes it away, and the runtime waits
                // for the acknowledgement (runtime/android/window.cpp).
                NativeBridge.nativeSurfaceDestroyed()
            }
        })
        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            )
        )

        overlay = TouchOverlayView(this)
        overlay.layout = ControlLayout.load(this)
        overlay.stance = if (prefs.defendingPad) PadStance.DEFEND else PadStance.ATTACK
        overlay.visibility = if (prefs.touchControls) View.VISIBLE else View.GONE
        overlay.onLayoutEdited = { overlay.layout.save(this) }
        overlay.onSelectionChanged = { editPanel?.show(it) }
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            )
        )

        hudContainer = FrameLayout(this)
        hudContainer.visibility = if (prefs.shellHudVisible) View.VISIBLE else View.GONE
        overlay.playStation = prefs.playStationButtons

        statsText = TextView(this)
        statsText.setTextColor(Color.argb(245, 224, 242, 254))
        statsText.textSize = 10f
        statsText.typeface = Typeface.MONOSPACE
        statsText.setPadding(pad(10), pad(4), pad(10), pad(4))
        val pillBg = GradientDrawable().apply {
            setColor(Color.argb(215, 15, 23, 42))
            cornerRadius = pad(10).toFloat()
            setStroke(pad(1), Color.argb(80, 56, 189, 248))
        }
        statsText.background = pillBg
        statsText.setOnClickListener {
            // The detail card and its console are developer tools.
            if (!prefs.developerTools) return@setOnClickListener
            hudIsExpanded = true
            statsText.visibility = View.GONE
            hudExpandedCard.visibility = View.VISIBLE
        }
        hudContainer.addView(
            statsText,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            )
        )

        hudExpandedCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val cardBg = GradientDrawable().apply {
                setColor(Color.argb(235, 15, 23, 42))
                cornerRadius = pad(12).toFloat()
                setStroke(pad(1), Color.argb(120, 56, 189, 248))
            }
            background = cardBg
            setPadding(pad(14), pad(10), pad(14), pad(10))
            visibility = View.GONE
            setOnClickListener {
                hudIsExpanded = false
                hudExpandedCard.visibility = View.GONE
                statsText.visibility = View.VISIBLE
            }
        }

        val hudHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val hudTitle = TextView(this).apply {
            text = getString(R.string.hud_performance_title)
            setTextColor(Color.argb(255, 56, 189, 248))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
        }
        val hudCollapseBtn = TextView(this).apply {
            text = "  " + getString(R.string.hud_close)
            setTextColor(Color.argb(200, 148, 163, 184))
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setOnClickListener {
                hudIsExpanded = false
                hudExpandedCard.visibility = View.GONE
                statsText.visibility = View.VISIBLE
            }
        }
        val hudConsoleBtn = TextView(this).apply {
            text = " " + getString(R.string.hud_cmd)
            setTextColor(Color.argb(230, 245, 158, 11))
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setOnClickListener { showConsoleDialog() }
        }
        hudHeader.addView(hudTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        hudHeader.addView(hudConsoleBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        hudHeader.addView(hudCollapseBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        hudExpandedCard.addView(hudHeader)

        hudExpandedText = TextView(this).apply {
            setTextColor(Color.argb(240, 226, 232, 240))
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, pad(6), 0, 0)
        }
        hudExpandedCard.addView(hudExpandedText)

        hudContainer.addView(
            hudExpandedCard,
            FrameLayout.LayoutParams(
                pad(320), ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            )
        )

        root.addView(
            hudContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            ).apply { topMargin = pad(6); marginStart = pad(8) }
        )
        applyHudPlacement()

        // Icon only, a square of its own: a text Button keeps its minimum width.
        menuButton = android.widget.ImageButton(this).apply {
            setImageResource(R.drawable.ic_menu_hamburger)
            setBackgroundColor(Color.argb(140, 60, 60, 60))
            scaleType = android.widget.ImageView.ScaleType.CENTER
            alpha = 0.55f
            contentDescription = getString(R.string.menu)
            setOnClickListener { showMenu() }
        }
        root.addView(
            menuButton,
            FrameLayout.LayoutParams(pad(38), pad(34), Gravity.TOP or Gravity.END)
                .apply { topMargin = pad(6); marginEnd = pad(6) }
        )

        // Debug: one press starts a capture, the next stops it and saves a folder with
        // everything needed to look at what went wrong (CaptureSession).
        captureButton = smallButton("CAPTURE") { toggleCapture() }
        root.addView(
            captureButton,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END,
            ).apply { topMargin = pad(6); marginEnd = pad(50) }
        )
        // Debug: record a controller macro without opening the menu; the next press stops it.
        macroButton = smallButton("REC MACRO") { toggleRecording() }
        root.addView(
            macroButton,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END,
            ).apply { topMargin = pad(6); marginEnd = pad(130) }
        )
        applyDeveloperTools()

        setContentView(root)
    }

    private fun smallButton(label: String, onClick: () -> Unit): Button {
        val button = Button(this)
        button.text = label
        button.textSize = 11f
        button.alpha = 0.55f
        button.setPadding(pad(12), pad(4), pad(12), pad(4))
        button.minHeight = pad(34)
        button.minWidth = pad(64)
        button.setOnClickListener { onClick() }
        return button
    }

    private fun showConsoleDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad(16), pad(12), pad(16), pad(8))
        }

        val input = EditText(this).apply {
            hint = "e.g. god, give all, cg_fov 85, cg_drawFPS 1..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(pad(12), pad(10), pad(12), pad(10))
        }
        container.addView(input)

        val scroll = HorizontalScrollView(this).apply {
            isFillViewport = true
            setPadding(0, pad(8), 0, 0)
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val presets = listOf(
            "cg_fov 85" to "Ultrawide (85°)",
            "cg_fov 65" to "Default (65°)",
            "cg_drawFPS 1" to "Show FPS",
            "god" to "God Mode",
            "give all" to "All Weapons",
            "ufo" to "UFO / Fly",
            "r_fullbright 1" to "Full Bright",
            "cg_drawGun 0" to "Hide Gun",
        )

        for ((cmd, label) in presets) {
            val chip = Button(this).apply {
                text = label
                textSize = 9.5f
                alpha = 0.85f
                setPadding(pad(8), pad(2), pad(8), pad(2))
                minHeight = pad(28)
                minWidth = pad(48)
                setOnClickListener {
                    input.setText(cmd)
                    input.setSelection(cmd.length)
                }
            }
            chipRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = pad(6)
            })
        }
        scroll.addView(chipRow)
        container.addView(scroll)

        AlertDialog.Builder(this)
            .setTitle("IW4 Console Command")
            .setView(container)
            .setPositiveButton("Run") { _, _ ->
                val cmd = input.text.toString().trim()
                if (cmd.isNotEmpty()) {
                    NativeBridge.nativeRunConsoleCommand(cmd)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * The shell's HUD geometry (P7-T01) on the container the match already
     * draws: a corner, a size and a solidity. It moves the readout, never what
     * it says, and it touches no touch path — the HUD is not clickable except
     * for the developer card it has always opened.
     */
    private fun applyHudPlacement() {
        val placement = HudGeometry.placement(prefs.shellHudPosition, prefs.shellHudSize)
        (hudContainer.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            params.gravity = (if (placement.top) Gravity.TOP else Gravity.BOTTOM) or
                (if (placement.start) Gravity.START else Gravity.END)
            params.topMargin = pad(placement.marginDp)
            params.bottomMargin = pad(placement.marginDp)
            params.marginStart = pad(placement.marginDp)
            params.marginEnd = pad(placement.marginDp)
            hudContainer.layoutParams = params
        }
        hudContainer.alpha = HudGeometry.alpha(prefs.shellHudOpacity)
        statsText.textSize = placement.textSize
    }

    private fun pad(dp: Int): Int = (dp * resources.displayMetrics.density).roundToInt()

    /**
     * A11: does the panel have a mode in the 118-121 Hz window the native guard
     * accepts? The 120 row is offered only when it does (and frame generation
     * can run, which this build's engine always can).
     */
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

    /**
     * A11/E7: the engine re-reads the rate only when the surface changes, so a
     * panel that moves after the run starts (a user mode switch, a vendor
     * boost) must be pushed. Only the 118-121 Hz window is sent: any other rate
     * is not the intended 2x case and the native side refuses it anyway.
     */
    private fun watchDisplayRate() {
        if (displayListener != null) return
        val manager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != (display?.displayId ?: 0)) return
                val hz = refreshHz()
                if (hz >= 118f && hz <= 121f) {
                    NativeBridge.nativeSetRefreshRate(hz)
                    applySurfaceFrameRate(matchFrameRateHint())
                }
            }
        }
        manager.registerDisplayListener(listener, handler)
        displayListener = listener
    }

    private fun refreshHz(): Float {
        val shown = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display
        else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }
        val hz = shown?.refreshRate ?: 60f
        return if (hz < 20f) 60f else hz
    }

    /** The whole screen's long side over its short side, cutout included (the game is laid out into it). */
    private fun screenAspect(): Float {
        val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
        val long = maxOf(w, h).toFloat()
        val short = minOf(w, h).toFloat()
        return if (short > 0f) long / short else 16f / 9f
    }

    private fun goFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // The attributes have to be handed back for a change to take.
            val attributes = window.attributes
            if (attributes.layoutInDisplayCutoutMode !=
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            ) {
                attributes.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                window.attributes = attributes
            }
        }
    }

    /**
     * The refresh rate to ask the display for, or 0 to leave the panel alone.
     *
     * Only a 30 fps match asks for anything but the 60 Hz lock. 30 is the one limit
     * a phone panel's rates divide: asking for 45 (or 40, or 35) matches no mode, and
     * the system then settles on the next one up -- 90 Hz on a 60/90/120 screen -- so
     * the picture would be shown on a faster panel at exactly the power cost this is
     * meant to avoid. Frame generation fills the blanks of a 60 Hz screen, so it
     * always asks for 60.
     */
    private fun requestedRefresh(): Float {
        // A11: 120 is a 2x output, so the panel must really be its 120 Hz mode
        // and frame generation supplies the made frames between the 60 real
        // ones. 118-121 is the window the native guard accepts (E7).
        if (prefs.fpsLimit >= 120 && panelSupports120()) return 120f
        if (prefs.frameGeneration) return 60f
        if (prefs.fpsLimit == 30) {
            // The frame-pacing option's refresh preference. Prefer 60 Hz keeps
            // 30 FPS on every second refresh, which is what display-timing
            // pacing schedules on; System default leaves the two existing
            // choices (match the screen, or the 60 Hz lock) exactly as they were.
            if (FramePacingOptions.requests60For30(
                    prefs.framePacingRefresh, prefs.matchRefresh, prefs.prefer60Hz,
                )) return 60f
            if (prefs.matchRefresh) return 30f
            return if (prefs.prefer60Hz) 60f else 0f
        }
        return if (prefs.prefer60Hz) 60f else 0f
    }

    /**
     * The mode to ask for [target] at, or null when the panel has none that divides
     * evenly: the lowest rate that is a whole number of [target] ticks. For 30 on a
     * 60/90/120 screen that is the 60 Hz it was already on, which is the point -- a
     * 30 Hz mode is the only thing this changes, and only where the panel has one.
     */
    private fun displayModeFor(displayObj: android.view.Display?, target: Float): android.view.Display.Mode? =
        displayObj?.supportedModes
            ?.filter { it.refreshRate >= target && kotlin.math.abs(it.refreshRate % target) < 1f }
            ?.minByOrNull { it.refreshRate }

    /**
     * The compositor's frame-rate hint (API 30+, Surface.setFrameRate). A 30 FPS
     * match is declared FIXED_SOURCE so the panel/compositor keep it on a steady
     * doubled refresh. Every other limit -- and a window on its way out -- clears
     * the hint with 0, so the launcher is never left locked to 30.
     *
     * This is only a hint; the guest's own pacing is runtime/pacing.h. It is
     * re-applied on resume and after a surface change, and reset in onPause.
     */
    private fun applySurfaceFrameRate(rate: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (!::surfaceView.isInitialized) return
        val surface = surfaceView.holder.surface ?: return
        if (!surface.isValid) return
        try {
            surface.setFrameRate(
                rate,
                if (rate > 0f) Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
                else Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
            )
        } catch (_: Throwable) {
            // A driver or panel that refuses the hint is not a failed run; the
            // guest pacer below it is still in charge.
        }
    }

    /**
     * The rate the window actually presents at, for [applySurfaceFrameRate].
     * Frame generation turns a 30 FPS source into two presents a refresh, so
     * the compositor must be told 60, not the source rate; a plain 30 FPS match
     * is the fixed 30 the hint exists for.
     */
    private fun matchFrameRateHint(): Float = when {
        prefs.fpsLimit >= 120 && panelSupports120() -> 120f
        prefs.frameGeneration -> 60f
        prefs.fpsLimit == 30 -> 30f
        else -> 0f
    }

    // ---- what the runtime is told before it starts -----------------------------

    private fun applyOptions() {
        // Everything here is one of the runtime's own switches
        // (docs/switches.md); the app just fills them in.
        //
        // The capability router (P3-T03) resolves first: a matched GPU profile may
        // state some of these options, and what it states replaces the stored value
        // for this run only -- nothing is written back, so an override is never
        // mistaken for the player's own choice and removing it restores the stored
        // one. No profile, no database or no probe leaves every value as it was.
        // GPU profiles no longer decide anything: the player's own settings are
        // the run's settings. The profile layer and its per-field overrides are
        // left out on purpose (the phone's RAM rule below still applies).
        val profile: GpuProfiles.Profile? = null
        // Economy mode (P3-T05) is automatic on a 4 GB phone.
        val economy = GpuRouter.economy(totalMemoryMB())
        val routed = GpuRouter.resolve(
            profile,
            GpuRouter.Values(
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
            ),
            overrides = GpuProfiles.Overrides(),
            economy = economy,
        )
        Log.i("PES17", GpuRouter.log(profile, routed, economy))
        NativeBridge.nativeSetOption("PES17_FULLSCREEN", "1")
        NativeBridge.nativeSetOption("PES17_NO_AUDIO", if (prefs.audioEnabled) "" else "1")
        NativeBridge.nativeSetOption("PES17_NO_MSAA", if (routed.multisampling) "0" else "1")   // "0", not unset: perf.cpp defaults an unset one to 1
        NativeBridge.nativeSetOption(
            "PES17_SCALE", String.format(Locale.US, "%.2f", prefs.renderScale / 100.0))
        NativeBridge.nativeSetOption("PES17_STUTTERS", "1")
        NativeBridge.nativeSetOption("PES17_BLACK_GUARD", if (prefs.blackGuard) "1" else "")
        // Settings > Experiments. Unset when off, so the runtime's own default for the phone applies.
        NativeBridge.nativeSetOption("PES17_ARENA_MB", if (prefs.arenaMB > 0) prefs.arenaMB.toString() else "")
        NativeBridge.nativeSetOption("PES17_FORCE_LEGACY_RENDERING", if (prefs.expLegacy) "1" else "")
        NativeBridge.nativeSetOption("PES17_NO_DISPLAY_TABLE", if (prefs.expNoTable) "1" else "")
        NativeBridge.nativeSetOption("PES17_FORCE_BC_HW", if (prefs.expBcHw) "1" else "")
        NativeBridge.nativeSetOption("PES17_DYNAMIC_DEPTH_STATE", if (prefs.expDynamicDepth) "1" else "")
        // The port's own switches, from Settings > Performance. Always given,
        // so a player's choice wins over the runtime's per-device defaults.
        // Above 1x the scene size is applied on top of the multiplier. A preset's
        // percentage is calibrated at 1x and the default 2x must keep rendering
        // the same picture it always did, so only an explicit choice is sent
        // there; the heat rule is still free to lower it.
        val scenePercent = ActiveSettings.scenePercent(
            routed.sceneScalePercent, prefs.renderScale, prefs.sceneScaleExplicit,
        )
        NativeBridge.nativeSetOption("PES17_SCENE_SCALE", String.format(Locale.US, "%.4f", scenePercent / 100.0))
        NativeBridge.nativeSetOption("PES17_BALL_SCALE", String.format(Locale.US, "%.2f", prefs.ballScalePercent / 100.0))
        NativeBridge.nativeSetOption("PES17_HEAT_SCALE", if (routed.heatScale) "1" else "")
        // The heat rule one thermal status earlier (dynamic_scale.h SetCooler); inert on its own.
        NativeBridge.nativeSetOption("PES17_COOLER_BIAS", if (prefs.coolerBias) "1" else "")
        // PES17_TEMP_LIMIT: the SoC target in whole degrees C, 0 for off. The reading comes from
        // TempSampler on its own thread (nativeSetDeviceTemperature); the runtime caps the scene
        // scale with it and never touches PES17_SCALE.
        NativeBridge.nativeSetOption("PES17_TEMP_LIMIT", if (prefs.temperatureLimit > 0) prefs.temperatureLimit.toString() else "")
        startTempSampler()
        NativeBridge.nativeSetOption("PES17_LOAD_SCALE", if (routed.loadScale) "1" else "")
        NativeBridge.nativeSetOption("PES17_HINT", if (prefs.perfHint) "" else "0")
        // PES17_CROWD_LEVEL (P3-T04): 0 none, 1 half, 2 all. PES17_NO_CROWD is still set for
        // level 0, so the stands are empty whichever of the two a reader looks at.
        NativeBridge.nativeSetOption("PES17_CROWD_LEVEL", routed.crowdLevel.toString())
        NativeBridge.nativeSetOption("PES17_NO_CROWD", if (routed.crowdLevel <= Prefs.NO_CROWD) "1" else "")
        NativeBridge.nativeSetOption("PES17_UPSCALER", if (routed.fsr) "fsr" else "")
        // Mali compatibility (runtime/gpu/vulkan/mali_compat.h): the runtime reads
        // the device's BC and ASTC support once and decides; Off and Auto-on-Adreno
        // leave the original upload path untouched.
        NativeBridge.nativeSetOption("PES17_MALI_COMPAT", prefs.maliCompat)
        // Where the runtime records what it actually did with that word, and why
        // (vk::mali::Configure writes it, MaliCompat.lastRun reads it): Settings >
        // Graphics shows the outcome, so an On this GPU cannot use reads as inert.
        NativeBridge.nativeSetOption("PES17_MALI_STATUS", "${filesDir.absolutePath}/${MaliCompat.STATUS_FILE}")
        // Where the runtime records whether the selected driver was the one
        // that actually came up. Read back by the Drivers page, so a package
        // that failed and fell back to the system driver is visible there
        // instead of being a silent change of behaviour.
        NativeBridge.nativeSetOption("PES17_DRIVER_STATUS", "${filesDir.absolutePath}/${DriverActivity.STATUS_FILE}")
        // T-DRV6: the launch marker the runtime removes after the first frame
        // it really presented. A marker still here at the next launch means the
        // previous attempt did not reach a rendered frame.
        NativeBridge.nativeSetOption("PES17_DRIVER_LAUNCH", "${filesDir.absolutePath}/${DriverRecovery.FILE}")
        NativeBridge.nativeSetOption("PES17_FSR_SHARPNESS", String.format(Locale.US, "%.1f", prefs.fsrSharpness))
        // For trying other caps without a rebuild: a number in files/fps_limit
        // (adb shell "echo 40 > /sdcard/Android/data/com.pes2017.recomp/files/fps_limit") wins over the switch.
        val fpsOverride = try {
            getExternalFilesDir(null)?.let { File(it, "fps_limit") }?.takeIf { it.isFile }?.readText()?.trim()
        } catch (_: Exception) { null }
        // A11: the 120 row is frame generation at 2x. It turns FRAMEGEN on and
        // leaves PES17_FPS_LIMIT unset, so the title keeps its own 60 and the
        // presenter makes the frame between each two (E7's guard checks both).
        // 120 is a 2x output that needs the panel's own 120 Hz mode; a phone
        // without one falls back to the 60 the title already paces.
        val highRate = routed.fpsLimit >= 120 && panelSupports120()
        Diagnostics.event(
            "frames",
            "limit=${routed.fpsLimit} highRate=$highRate framegen=${prefs.frameGeneration} " +
                "panel120=${panelSupports120()} refresh=${requestedRefresh()}",
        )
        NativeBridge.nativeSetOption(
            "PES17_FRAMEGEN", if (prefs.frameGeneration || highRate) "1" else "",
        )
        // Below 60 the switch caps the title; 60 is the console's own pacing; above it
        // the same switch takes the run off the display's blank (runtime/frame_rate.h).
        val fpsLimit = ActiveSettings.fpsSwitch(prefs.frameGeneration || highRate, routed.fpsLimit)
        NativeBridge.nativeSetOption("PES17_FPS_LIMIT", fpsOverride?.takeIf { it.isNotEmpty() } ?: fpsLimit)
        NativeBridge.nativeSetOption(
            "PES17_ASPECT",
            if (prefs.widescreen) String.format(Locale.US, "%.4f", screenAspect()) else "",
        )
        // Two writers, one switch: low-memory mode takes the title's vertex shadow buffer
        // away, and so does the shadow switch on its own (ImageOptions.shadowsOff).
        NativeBridge.nativeSetOption(
            "PES17_NO_SHADOW",
            if (ImageOptions.shadowsOff(routed.lowMemory, routed.shadows)) "1" else "",
        )
        // The sun shadow pass (E5), a different switch from PES17_NO_SHADOW above:
        // only a profile that states sunShadow turns it off, so an old profile or a
        // profile without the field keeps the engine's default of drawing shadows.
        NativeBridge.nativeSetOption(
            "PES17_SUN_SHADOW_OFF",
            ImageOptions.sunShadowSwitch(routed.sunShadow),
        )
        // Full synchronous precompile at boot when the player asked for it in
        // Settings; otherwise the tiered instant-boot budget + background warmup.
        NativeBridge.nativeSetOption("PES17_SHADER_PREWARM_ALL", if (prefs.prewarmAllShaders) "1" else "")
        NativeBridge.nativeSetOption(
            "PES17_TEXTURE_BUDGET_MB",
            if (prefs.textureBudgetMB > 0) prefs.textureBudgetMB.toString() else "",
        )
        // The title's own anisotropic request, capped (PES17_MAX_ANISO). Android's
        // default is 4x; a phone that cannot hold the frame can go lower.
        NativeBridge.nativeSetOption("PES17_MAX_ANISO", routed.maxAniso.toString())
        // Presentation pacing for the 30 FPS limit (runtime/pacing.h). It is
        // read once as the run starts, like every other PES17_* switch; both
        // Settings pages say the change takes effect at the next match.
        NativeBridge.nativeSetOption("PES17_PACING", prefs.framePacing)
        // CPU Pinning: one of the engine's own modes for where the title's
        // threads run (PES17_PINNING). Empty leaves the role pinning the engine
        // does anyway -- the arrangement its measurements were taken with -- and
        // "wide" is its own mode for phones where those threads queue up on the
        // performance cores. Read once when the runtime starts.
        NativeBridge.nativeSetOption("PES17_PINNING", CpuPinning.option(prefs.cpuPinning))
        // Both caches live in the app's own folder and make the second start
        // of a level far quicker than the first.
        val extDir = getExternalFilesDir(null)
        val shaderCacheFile = if (extDir != null) File(extDir, "shader_cache.bin") else File(filesDir, "shader_cache.bin")
        if (!shaderCacheFile.exists()) {
            val internalCache = File(filesDir, "shader_cache.bin")
            val legacyShaders = File(filesDir, "shaders")
            if (internalCache.exists() && internalCache.length() > 0) {
                internalCache.copyTo(shaderCacheFile, overwrite = true)
            } else if (legacyShaders.exists() && legacyShaders.length() > 0) {
                legacyShaders.copyTo(shaderCacheFile, overwrite = true)
            } else {
                adoptRicherSeed(shaderCacheFile)
            }
        } else {
            // A fuller bundled seed replaces a thinner installed cache, so a
            // recorded playthrough shipped in the APK actually reaches play.
            adoptRicherSeed(shaderCacheFile)
        }
        NativeBridge.nativeSetOption("PES17_PIPELINE_CACHE", "${filesDir.absolutePath}/pipeline.cache")
        NativeBridge.nativeSetOption("PES17_SHADER_CACHE", shaderCacheFile.absolutePath)
        // Textures converted for the GPU (BC to ASTC) in earlier sessions,
        // read back instead of converted again (runtime/gpu/vulkan/texture_store.h).
        // The internal folder: reads through the external one's sdcardfs ran at
        // under 500 MB/s, which made a texture as slow to read as to convert.
        NativeBridge.nativeSetOption("PES17_TEXTURE_STORE", "${filesDir.absolutePath}/texture_store.bin")

        applyInputSettings()
    }

    /**
     * The GPU profile for this device (P3), or null when there is nothing to match:
     * no database in the apk, a probe that never answered, or an asset that will not
     * parse. All three are the same answer -- the stored options stand -- so a broken
     * or missing file can never be the reason a match will not start.
     */
    private fun gpuProfile(): GpuProfiles.Profile? = try {
        val profiles = GpuProfiles.load(assets)
        // A profile chosen by hand wins over the match; an id that is no longer in the
        // database is ignored rather than leaving the phone with nothing (P3-T05).
        val chosen = prefs.shellProfileId
        if (chosen.isNotEmpty()) profiles?.firstOrNull { it.id == chosen }?.let { return it }
        val info = prefs.gpuInfo()
        if (info == null) null
        else GpuProfiles.match(profiles, GpuProfiles.Identity(info.vendorId, info.deviceId, info.name))
    } catch (_: Throwable) {
        null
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

    /**
     * The feel settings, sent at start-up and again on resume: a player can
     * change them in Settings and come back to a run that is already going, and
     * a value read only at start-up would need a new process to be believed.
     */
    private fun applyInputSettings() {
        // lookSaturation is a feel multiplier, not a pixel speed: 1.0 is the
        // default, and runtime/look_scale.h does the conversion.
        NativeBridge.nativeLookSettings(
            prefs.lookSensitivityX, prefs.lookSensitivityY,
            prefs.lookSmoothing, prefs.invertLook, prefs.lookSaturation,
        )
        // runtime/stick_curve.h shapes the whole vector, so the deadzone is the
        // circle the socket is drawn as and a diagonal stays a diagonal. The
        // defaults are the console's own mapping -- no deadzone, no curve -- and
        // the left stick is lifted to the title's own 14% floor, so a shaped
        // throw never stacks a second deadzone under it.
        if (NativeBridge.stickSettings) {
            // The movement stick's shape is the left-stick profile's (the
            // Default profile is the shipped 0/1), so a runtime that shapes
            // for itself and the app's own path agree. Sensitivity and angle
            // smoothing are not part of the engine's shape and stay app-side.
            val feel = prefs.leftStickFeel()
            NativeBridge.nativeStickSettings(
                feel.deadzone, LeftStickFeel.exponent(feel.curve),
                prefs.rightStickDeadzone, prefs.rightStickCurve,
            )
        }
        // The skill stick's flick reading (runtime/skill_stick.h): on glass the
        // finger is not a stick, so its directions come from travel from where
        // it landed rather than from its position in the socket.
        //
        // The runtime already defaults to it, so there is nothing to say on the
        // usual path and start-up never touches the new entry points at all:
        // only a player who turned the reading off has a setting to send. The
        // flick is what the app chooses to send, not what the runtime is told,
        // so a runtime that never hears this is still driven correctly.
        if (!prefs.flickSkillStick && NativeBridge.skillStick) {
            NativeBridge.nativeSkillStick(false)
        }
        NativeBridge.nativePadEnabled(prefs.gamepadEnabled)
    }

    private data class SeedCounts(val magic: Int, val version: Int, val shaders: Int, val pipelines: Int)

    private fun readSeedCounts(stream: java.io.InputStream): SeedCounts? = try {
        stream.use {
            val head = ByteArray(16)
            var read = 0
            while (read < 16) {
                val n = it.read(head, read, 16 - read)
                if (n <= 0) break
                read += n
            }
            if (read < 16) null
            else {
                val words = java.nio.ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer()
                SeedCounts(words[0], words[1], words[2], words[3])
            }
        }
    } catch (_: Exception) {
        null
    }

    // The APK ships a recorded seed; a fuller one wins over a thinner
    // installed cache, whichever side it came from. Headers compared, never
    // trusted blindly; a foreign or corrupt file is left alone.
    private fun adoptRicherSeed(target: File) {
        val seed = try {
            readSeedCounts(assets.open("shader_cache.bin"))
        } catch (_: Exception) {
            null
        } ?: return
        val have = if (target.exists() && target.length() >= 16) {
            try {
                readSeedCounts(target.inputStream())
            } catch (_: Exception) {
                null
            }
        } else null
        val take = have == null ||
            (seed.magic == have.magic && seed.version == have.version && seed.pipelines > have.pipelines)
        if (!take) return
        try {
            assets.open("shader_cache.bin").use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            android.util.Log.i("PES17", "Shader seed: bundled ${seed.pipelines} pipelines replaces ${have?.pipelines ?: 0}")
        } catch (_: Exception) {
        }
    }

    private fun applyDriver() {
        val directory = prefs.driverDirectory
        val library = prefs.driverLibrary
        val expected = prefs.gpuInfo()?.vendor
        val markerFile = File(filesDir, DriverRecovery.FILE)
        val marker = try {
            if (markerFile.isFile) DriverRecovery.parse(markerFile.readText()) else null
        } catch (_: Exception) {
            null
        }
        // A stored selection from the other family (an older build, a restored
        // settings file) is not a driver this GPU can run. Clear it rather than
        // handing the loader a package it must fail on: the system driver is
        // the fallback, and the Drivers page still shows the choice was reset.
        val storedVendor = DriverVendor.ofStorePath(directory)
        if (directory.isNotEmpty() && library.isNotEmpty() &&
            expected != null && storedVendor != null && storedVendor != expected
        ) {
            clearDriverSelection("Driver: the stored selection is a ${storedVendor.key} package on a ${expected.key} GPU; using the system driver")
            return
        }
        // T-DRV6: a marker for this package means the previous launch did not
        // present a rendered frame. The runtime holds the package back even if
        // this check is missed; the count stops a crash loop.
        val pending = DriverRecovery.pending(marker, directory, library)
        if (pending != null && DriverRecovery.resetsToSystem(marker, directory, library)) {
            clearDriverSelection(
                "Driver: ${pending.failures + 1} failed launches for ${pending.packageName.ifEmpty { "this package" }}; " +
                    "reset to the system driver",
            )
            return
        }
        if (pending != null) {
            // Do not load it again this run. The Drivers page prompts with the
            // system driver as the default recovery action.
            writeLaunchMarker(
                DriverRecovery.attempt(marker, directory, library, pending.packageName),
                markerFile,
            )
            selectSystemDriver(
                "Driver: the previous launch did not reach a rendered frame; using the system driver",
            )
            return
        }
        if (directory.isNotEmpty() && library.isNotEmpty()) {
            // Native code refuses anything but Adreno before it calls a loader,
            // so a hand-written preference cannot bypass this policy.
            val family = storedVendor ?: expected
            if (!DriverActivation.permits(family)) {
                selectSystemDriver(
                    "Driver: activation is not permitted for ${family?.key ?: "this GPU"}; using the system driver",
                )
                return
            }
            // The GPU this package must enumerate. The runtime checks it after
            // vkCreateInstance and falls back to the system driver if it does
            // not match (presenter.cpp, VerifyCustomDriver).
            if (expected != null) {
                NativeBridge.nativeSetOption(
                    "PES17_DRIVER_EXPECT_VENDOR", String.format(java.util.Locale.US, "%04X", expected.vendorId),
                )
            } else {
                NativeBridge.nativeSetOption("PES17_DRIVER_EXPECT_VENDOR", "")
            }
            // The device ids the package declares, when it declares any. The
            // runtime rejects a matching vendor on the wrong device and falls
            // back to the system driver (driver_policy.h).
            val meta: DriverMeta? = try {
                val file = File(directory, "meta.json")
                if (file.isFile) DriverPackage.parse(file.readText()) else null
            } catch (_: Exception) {
                null
            }
            val declaredIds: List<Int> = meta?.gpuIds.orEmpty()
            // The name the run record carries (E8), so the Drivers page can say
            // which package a fallback was about.
            val packageName = meta?.name.orEmpty()
            NativeBridge.nativeSetOption("PES17_DRIVER_PACKAGE", packageName)
            NativeBridge.nativeSetOption(
                "PES17_DRIVER_EXPECT_DEVICE",
                if (declaredIds.isEmpty()) ""
                else declaredIds.joinToString(",") { String.format(java.util.Locale.US, "%04X", it) },
            )
            // The marker goes down BEFORE the loader is handed the package, and
            // only the runtime's first real present removes it.
            writeLaunchMarker(
                DriverRecovery.attempt(marker, directory, library, packageName),
                markerFile,
            )
            NativeBridge.nativeSetOption("PES17_DRIVER_ACTIVATION", family?.key ?: "")
            NativeBridge.nativeSelectDriver(directory, library)
        } else {
            NativeBridge.nativeSetOption("PES17_DRIVER_ACTIVATION", "")
            NativeBridge.nativeSetOption("PES17_DRIVER_EXPECT_VENDOR", "")
            NativeBridge.nativeSetOption("PES17_DRIVER_EXPECT_DEVICE", "")
            NativeBridge.nativeSetOption("PES17_DRIVER_PACKAGE", "")
            try {
                markerFile.delete()
            } catch (_: Exception) {
            }
            NativeBridge.nativeSelectDriver("", "")
        }
    }

    private fun writeLaunchMarker(marker: DriverLaunchMarker, file: File) {
        try {
            file.writeText(DriverRecovery.format(marker))
        } catch (_: Exception) {
        }
    }

    private fun selectSystemDriver(log: String) {
        NativeBridge.nativeSetOption("PES17_DRIVER_ACTIVATION", "")
        NativeBridge.nativeSetOption("PES17_DRIVER_EXPECT_VENDOR", "")
        NativeBridge.nativeSetOption("PES17_DRIVER_EXPECT_DEVICE", "")
        NativeBridge.nativeSetOption("PES17_DRIVER_PACKAGE", "")
        NativeBridge.nativeSelectDriver("", "")
        android.util.Log.w("PES17", log)
    }

    /** Clears the stored choice, the marker and the native selection. */
    private fun clearDriverSelection(log: String) {
        prefs.driverDirectory = ""
        prefs.driverLibrary = ""
        try {
            File(filesDir, DriverRecovery.FILE).delete()
        } catch (_: Exception) {
        }
        selectSystemDriver(log)
    }

    // ---- the pause menu ----------------------------------------------------------

    /** The menu dialog, while one is open. */
    private var menu: PesMenu? = null

    /** Set when Edit Controls is chosen, so closing the menu does not resume first. */
    private var editingFromMenu = false

    /**
     * The one answer to "should the guest be running", from what the screen is
     * in: the menu, the pad editor and the way out are each a pause, and
     * nothing else is. Always sent, because a resume the runtime ignores is
     * harmless while a pause it never hears is a match still playing behind a
     * menu -- which is exactly how the clock kept running.
     */
    private fun syncPause() {
        if (!started || !NativeBridge.isLoaded()) return
        val paused = quitting || menuOpen || overlay.editing
        // The pad hears the same answer the guest does: with the switch on auto,
        // a pause is one of the two things that can move it (the phase is the
        // other), and the title keeps its match flow while this menu is up.
        overlay.paused = paused
        NativeBridge.nativeSetPaused(paused)
        setGameState(playing = !paused)
    }

    private fun showMenu() {
        // However the menu was asked for -- the button, a pad held for three
        // seconds -- the hold that opened it is done with.
        clearPadHolds()
        // Opening the menu is pausing, as the title's own Start does: the match
        // must not keep running (and keep taking damage) behind a menu, and a
        // thumb resting on the pad must not fire through it.
        if (!quitting) {
            menuOpen = true
            overlay.releaseEverything()
            syncPause()
        }
        menu?.dismiss()
        val opened = PesMenu(this) {
            menu = null
            menuOpen = false
            // The dialog had the pad's keys while it was open, so the chord's
            // own key-up events never reached this activity; arm it again here.
            clearMenuChord()
            // The editor pauses for itself and starts its own resume on the way
            // out, and quitting leaves nothing to resume; everything else
            // resumes here, once, when the menu closes. A menu that closed to
            // open the editor must not resume for the frame in between.
            val intoEditor = editingFromMenu
            editingFromMenu = false
            if (!intoEditor) syncPause()
            goFullscreen()
        }
        menu = opened
        opened.open { pauseScreen() }
    }

    /**
     * The pause menu's rows, rebuilt from the settings each time it is shown:
     * the macro entry appears only in the builds that have it, and the two
     * toggles name what tapping them will do.
     */
    private fun pauseScreen(): PesMenu.Screen {
        val rows = ArrayList<PesMenu.Row>()
        rows += PesMenu.Row(getString(R.string.resume)) { it.closeMenu() }
        rows += PesMenu.Row(getString(R.string.edit_controls)) { editControls() }
        // The developer rows that used to sit here -- the guest-memory dump,
        // the game-state capture page, the skill facing fallback and the skill
        // debug HUD -- are gone from the player's menu. The tooling behind them
        // stays in the runtime and in the host tests; nothing on screen offers
        // it.
        // Below Edit controls, and its own screen for the same reason: the
        // match stays paused under it and closing it returns here.
        rows += PesMenu.Row(getString(R.string.left_stick_menu)) {
            editingFromMenu = true
            menu?.dismissNow()
            menu = null
            startActivity(Intent(this, LeftStickActivity::class.java))
        }
        // The Stick Switch row is deliberately not offered here any more: the
        // switch follows the title on its own (Prefs.stickAuto defaults to on,
        // and the tap override on the MODE pill still works), so the manual /
        // auto choice has nothing left to ask the player for.
        // Macros are a test tool: only with developer tools on (Settings > Advanced).
        // Recording has its own button beside Menu; playing is picked here.
        if (prefs.developerTools || Macro.recording || Macro.playing) {
            rows += if (Macro.playing) {
                PesMenu.Row(getString(R.string.macro_stop_play), toggle = true) { paused ->
                    Macro.stopPlayback()
                    paused.refresh()
                }
            } else {
                PesMenu.Row(getString(R.string.macro_play)) { paused -> paused.push { macroScreen() } }
            }
        }
        rows += PesMenu.Row(
            getString(if (prefs.touchControls) R.string.hide_touch_controls else R.string.show_touch_controls),
            toggle = true,
        ) { paused ->
            setTouchControls(!prefs.touchControls)
            paused.refresh()
        }
        rows += PesMenu.Row(
            getString(if (prefs.gamepadEnabled) R.string.disable_gamepad else R.string.enable_gamepad),
            toggle = true,
        ) { paused ->
            setGamepad(!prefs.gamepadEnabled)
            paused.refresh()
        }
        rows += PesMenu.Row(getString(R.string.qg_menu)) { paused ->
            // One session per visit: the values it holds outlive each render.
            // Apply & restart ends this run the way the old dialog did.
            val graphics = QuickGraphics.session(this, prefs) { quit() }
            paused.push { graphics.screen(it) }
        }
        rows += PesMenu.Row(getString(R.string.hud_menu)) { paused -> paused.push { hudScreen() } }
        rows += PesMenu.Row(getString(R.string.quit)) { paused -> paused.push { quitScreen() } }
        return PesMenu.Screen(getString(R.string.paused), rows = rows)
    }

    /** The editor takes the screen: close the menu without resuming under it. */
    private fun editControls() {
        editingFromMenu = true
        menu?.dismissNow()
        menu = null
        beginEditing()
    }

    /**
     * Asks the runtime for a copy of the guest's own memory: the whole bank,
     * the image and the heap both, in one file.
     *
     * The request is the file the runtime's debug watcher polls for
     * `dump_guest` (runtime/gpu/debug_watch.cpp): two hexadecimal numbers, a
     * guest address and a length, and it writes those bytes to
     * `guest_dump.bin` beside the request -- the app's external files folder,
     * beside the macros and the camera captures. Two dumps of the same player
     * facing different ways then differ in the one float that is the body angle
     * (docs/game-state-signals.md), so a structure is found by subtraction
     * (`tools/guest_dump_scan.py --raw`).
     *
     * This is the watcher every engine build has. The timed
     * `PES17_DUMP_GUEST` snapshots are not: they exist only in a build with
     * diagnostics (runtime/guest_dump.cpp), and the engine this apk packages
     * is a release one, so the row does not pretend to start them.
     */
    private fun dumpGuestMemory() {
        if (!NativeBridge.isLoaded()) {
            toast(getString(R.string.dump_guest_absent))
            return
        }
        val folder = getExternalFilesDir(null) ?: filesDir
        val request = File(folder, "dump_guest")
        try {
            // The whole bank: the image starts at 0x82000000 and the heap ends
            // at 0xA0000000 (runtime/guest_memory.h), which is every place a
            // structure can sit. One line, so a leftover request cannot be
            // read as two.
            request.writeText(String.format(Locale.US, "%08X %08X\n", 0x82000000, 0x1E000000))
            toast(getString(R.string.dump_guest_done, File(folder, "guest_dump.bin").absolutePath))
        } catch (_: Exception) {
            toast(getString(R.string.dump_guest_failed, request.absolutePath))
        }
    }

    /**
     * The state-capture tool: which range to watch, arm, resume, and the report.
     *
     * One page rather than three dialogs: a preset (or the custom page) arms the
     * runtime's write watch (`files/watch_guest`, `runtime/gpu/debug_watch.cpp`)
     * and closes the menu, because the watch only sees a match that is running.
     * Opening the menu again shows how long it has been armed and how many
     * writes it has caught, and stopping it is what writes the report.
     */
    private fun captureScreen(): PesMenu.Screen {
        StateCapture.refreshProfiles(this)
        val rows = ArrayList<PesMenu.Row>()
        when (StateCapture.phase) {
            StateCapture.Phase.ARMED -> {
                rows += PesMenu.Row(
                    getString(R.string.capture_stop),
                    detail = getString(R.string.capture_writes, StateCapture.progressWrites(this)),
                    toggle = true,
                ) { stopCapture() }
                rows += PesMenu.Row(
                    getString(
                        R.string.capture_watching,
                        String.format(Locale.US, "0x%08X", StateCapture.armedAddress),
                    ),
                    detail = getString(R.string.capture_seconds, StateCapture.secondsArmed()),
                    enabled = false,
                )
                // Optional, and the only thing the player may want to add: what
                // was done while the watch ran. It is written into the report
                // and the history; left alone, the capture is still complete.
                rows += PesMenu.Row(
                    getString(
                        R.string.capture_action,
                        StateCapture.action.ifBlank { getString(R.string.capture_action_none) },
                    ),
                ) { paused -> paused.push { captureActionScreen() } }
            }
            StateCapture.Phase.ARMING, StateCapture.Phase.ANALYSING ->
                rows += PesMenu.Row(getString(R.string.capture_busy), enabled = false)
            StateCapture.Phase.IDLE -> {
                // The one tap a beginner needs: one range, and a watchdog that
                // moves on to the next preset if that range stays silent.
                rows += PesMenu.Row(
                    getString(R.string.capture_auto),
                    detail = getString(R.string.capture_auto_detail, StateCapture.profile.ranges.first().detail()),
                ) { startCapture(StateCapture.profile, automatic = true) }
                rows += PesMenu.Row(
                    getString(R.string.capture_profile, StateCapture.profile.name),
                    detail = StateCapture.profile.summary(),
                ) { paused -> paused.push { captureProfilesScreen() } }
                for (preset in StateCapture.PRESETS) {
                    rows += PesMenu.Row(getString(preset.nameRes), detail = preset.detail()) {
                        startCapture(preset)
                    }
                }
                rows += PesMenu.Row(getString(R.string.capture_custom)) { paused ->
                    paused.push { captureCustomScreen() }
                }
                if (StateCapture.lastText.isNotEmpty()) {
                    rows += PesMenu.Row(getString(R.string.capture_show_last)) { paused ->
                        paused.push { captureResultsScreen() }
                    }
                }
            }
        }
        val message = when (StateCapture.phase) {
            StateCapture.Phase.ARMED -> getString(R.string.capture_armed_help)
            StateCapture.Phase.ARMING -> getString(R.string.capture_preparing)
            StateCapture.Phase.ANALYSING -> getString(R.string.capture_analysing)
            StateCapture.Phase.IDLE -> getString(
                when (StateCapture.profile.mode) {
                    WatchReport.Mode.POSSESSION -> R.string.capture_help_possession
                    WatchReport.Mode.GENERIC -> R.string.capture_help_generic
                    else -> R.string.capture_help_orientation
                },
            )
        }
        return PesMenu.Screen(getString(R.string.capture_title), message = message, rows = rows)
    }

    /** A range the presets do not offer: a start address and a size in KB. */
    private fun captureCustomScreen(): PesMenu.Screen = PesMenu.Screen(
        getString(R.string.capture_custom_title),
        message = getString(R.string.capture_custom_help),
        fields = listOf(
            PesMenu.Field(
                getString(R.string.capture_custom_address),
                initial = "0x91BC0000",
                hint = "0x80000000 .. 0x9FFFF000",
            ),
            PesMenu.Field(getString(R.string.capture_custom_size), initial = "256", hint = "4 .. 65536"),
        ),
        submit = getString(R.string.capture_start),
        onSubmit = { values ->
            val preset = StateCapture.custom(values.getOrNull(0).orEmpty(), values.getOrNull(1).orEmpty())
            if (preset == null) {
                toast(getString(R.string.capture_custom_invalid))
            } else {
                menu?.back()
                startCapture(preset)
            }
        },
    )

    /**
     * Arms [preset] off the main thread (the previous capture's bytes are read
     * back first), then closes the menu: closing it is what resumes the match,
     * and a paused guest writes nothing for the watch to catch.
     */
    private fun startCapture(preset: StateCapture.Preset, automatic: Boolean = false) {
        startCapture(
            Investigation.Profile(
                id = "manual",
                name = getString(preset.nameRes),
                mode = StateCapture.profile.mode,
                ranges = listOf(Investigation.Range(preset.address, preset.pages)),
            ),
            automatic,
        )
    }

    /** Arms [profile] and closes the menu so the match runs under the watch. */
    private fun startCapture(profile: Investigation.Profile, automatic: Boolean = false) {
        if (!NativeBridge.isLoaded()) {
            toast(getString(R.string.dump_guest_absent))
            return
        }
        // One capture at a time: a second tap while the first is arming would
        // write a second request and lose the first capture's log offset.
        if (StateCapture.phase != StateCapture.Phase.IDLE) return
        toast(getString(R.string.capture_preparing))
        menu?.refresh()
        Thread {
            val error = StateCapture.armProfile(this, profile, automatic)
            runOnUiThread {
                if (error.isNotEmpty()) {
                    toast(error)
                    menu?.refresh()
                    return@runOnUiThread
                }
                toast(
                    getString(
                        if (automatic) R.string.capture_armed_toast_auto else R.string.capture_armed_toast,
                        profile.ranges.first().detail(),
                    ),
                )
                menu?.closeMenu()
            }
        }.start()
    }

    /** The profile list: select one, make one, or remove the current custom one. */
    private fun captureProfilesScreen(): PesMenu.Screen {
        val rows = ArrayList<PesMenu.Row>()
        for (profile in StateCapture.profiles) {
            rows += PesMenu.Row(
                profile.name,
                detail = profile.summary(),
                checked = profile.id == StateCapture.profile.id,
            ) { paused ->
                StateCapture.selectProfile(profile)
                paused.back()
            }
        }
        rows += PesMenu.Row(getString(R.string.capture_profile_new)) { paused ->
            paused.push { captureNewProfileScreen() }
        }
        if (StateCapture.profile.custom) {
            rows += PesMenu.Row(getString(R.string.capture_profile_delete)) { paused ->
                if (StateCapture.deleteProfile(this)) toast(getString(R.string.capture_profile_deleted))
                paused.back()
            }
        }
        return PesMenu.Screen(
            getString(R.string.capture_profiles_title),
            message = getString(R.string.capture_profiles_help),
            rows = rows,
        )
    }

    /**
     * A profile the player describes: a name, the memory to watch, and what
     * kind of change to rank first. This is the whole "new investigation" path,
     * and it is saved, so the app never has to be rebuilt for the next value.
     */
    private fun captureNewProfileScreen(): PesMenu.Screen = PesMenu.Screen(
        getString(R.string.capture_new_title),
        message = getString(R.string.capture_new_help),
        rows = WatchReport.Mode.values().map { mode ->
            PesMenu.Row(
                getString(R.string.capture_mode, getString(modeLabel(mode))),
                checked = pendingMode == mode,
            ) { paused ->
                pendingMode = mode
                paused.refresh()
            }
        },
        fields = listOf(
            PesMenu.Field(getString(R.string.capture_new_name), hint = getString(R.string.capture_new_name_hint)),
            PesMenu.Field(
                getString(R.string.capture_new_ranges),
                initial = "0x91BC0000:256",
                hint = "0xADDR:KB; 0xADDR:KB",
            ),
        ),
        submit = getString(R.string.capture_save_profile),
        onSubmit = { values ->
            val ranges = Investigation.parseRanges(values.getOrNull(1).orEmpty())
            val added = ranges?.let {
                StateCapture.addProfile(this, values.getOrNull(0).orEmpty(), pendingMode, it)
            }
            if (added == null) {
                toast(getString(R.string.capture_new_invalid))
            } else {
                menu?.back()
                toast(getString(R.string.capture_profile_saved, added.name))
            }
        },
    )

    /** The optional note for the capture being armed, written into the report. */
    private fun captureActionScreen(): PesMenu.Screen = PesMenu.Screen(
        getString(R.string.capture_action_title),
        message = getString(R.string.capture_action_help),
        fields = listOf(
            PesMenu.Field(
                getString(R.string.capture_action_label),
                initial = StateCapture.action,
                hint = getString(R.string.capture_action_hint),
            ),
        ),
        submit = getString(R.string.capture_action_save),
        onSubmit = { values ->
            StateCapture.action = values.getOrNull(0).orEmpty().trim().take(48)
            menu?.back()
        },
    )

    private fun modeLabel(mode: WatchReport.Mode): Int = when (mode) {
        WatchReport.Mode.POSSESSION -> R.string.capture_mode_possession
        WatchReport.Mode.GENERIC -> R.string.capture_mode_generic
        else -> R.string.capture_mode_orientation
    }

    /** Reads the capture, ranks it and writes the report, then shows it. */
    private fun stopCapture() {
        if (StateCapture.phase != StateCapture.Phase.ARMED) return
        toast(getString(R.string.capture_analysing))
        menu?.refresh()
        Thread {
            StateCapture.stopAndAnalyze(this)
            runOnUiThread {
                val error = StateCapture.lastError
                if (error != null && StateCapture.lastText.isEmpty()) {
                    toast(getString(R.string.capture_report_failed, error))
                    menu?.refresh()
                    return@runOnUiThread
                }
                toast(
                    getString(
                        R.string.capture_stopped_toast,
                        StateCapture.lastFaults,
                        StateCapture.lastSavedTo,
                    ),
                )
                menu?.push { captureResultsScreen() }
            }
        }.start()
    }

    /** The answer first: the hottest addresses, then the file they came from. */
    private fun captureResultsScreen(): PesMenu.Screen {
        if (StateCapture.lastText.isEmpty()) {
            return PesMenu.Screen(
                getString(R.string.capture_results_title),
                message = getString(R.string.capture_results_empty),
            )
        }
        val rows = ArrayList<PesMenu.Row>()
        for (line in StateCapture.lastGlance.take(9)) rows += PesMenu.Row(line, enabled = false)
        // The comparison is the answer, so the next step is one tap away rather
        // than something the player has to remember from the report.
        rows += PesMenu.Row(
            getString(R.string.capture_second),
            detail = getString(
                when (StateCapture.mode) {
                    WatchReport.Mode.POSSESSION -> R.string.capture_second_possession
                    WatchReport.Mode.GENERIC -> R.string.capture_second_generic
                    else -> R.string.capture_second_orientation
                },
            ),
        ) { startCapture(StateCapture.profile, automatic = true) }
        rows += PesMenu.Row(getString(R.string.capture_show_all)) { paused ->
            paused.push { captureReportScreen() }
        }
        return PesMenu.Screen(
            getString(R.string.capture_results_title),
            message = getString(R.string.capture_report_saved, StateCapture.lastSavedTo),
            rows = rows,
        )
    }

    /** The report itself, one line a row, so it scrolls like any other page. */
    private fun captureReportScreen(): PesMenu.Screen {
        // A report is a page or two; the ceiling keeps a huge one from building
        // thousands of rows in a dialog that has to stay usable.
        val lines = StateCapture.lastText.lines().take(140)
        return PesMenu.Screen(
            getString(R.string.capture_report_title),
            rows = lines.map { PesMenu.Row(it.ifBlank { " " }, enabled = false) },
        )
    }

    /** HUD: Off / Minimal / Normal / Complete, as in Settings > Performance. */
    private fun hudScreen(): PesMenu.Screen {
        val names = listOf(
            getString(R.string.hud_off), getString(R.string.hud_minimal),
            getString(R.string.hud_normal), getString(R.string.hud_complete),
        )
        val rows = names.mapIndexed { level, name ->
            PesMenu.Row(name, checked = prefs.hudLevel == level) { paused ->
                prefs.hudLevel = level
                hudContainer.visibility = if (prefs.shellHudVisible) View.VISIBLE else View.GONE
                paused.back()
            }
        }
        return PesMenu.Screen(getString(R.string.hud_menu), rows = rows)
    }

    private fun quitScreen(): PesMenu.Screen = PesMenu.Screen(
        getString(R.string.quit),
        message = getString(R.string.quit_explained),
        rows = listOf(
            PesMenu.Row(getString(R.string.cancel)) { it.back() },
            // quit() owns the whole teardown, including closing this page. It
            // sets the quitting flag first so the dismissal cannot resume the
            // paused match for a frame on its way out.
            PesMenu.Row(getString(R.string.quit)) { quit() },
        ),
        // Cancel is this page's way back, so the menu does not print a second one.
        backRow = false,
    )

    /** A physical pad took over: the touch pad is out of the way until the screen is touched. */
    private var touchHiddenByPad = false

    private fun hideTouchForPad() {
        if (touchHiddenByPad || !prefs.touchControls || overlay.editing) return
        touchHiddenByPad = true
        overlay.releaseEverything()
        overlay.visibility = View.GONE
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // The run is going: swallow whatever is left of the gesture instead of
        // letting a release or a second tap act on anything on the way out.
        if (quitting) return true
        if (touchHiddenByPad && event.actionMasked == MotionEvent.ACTION_DOWN &&
            event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)
        ) {
            touchHiddenByPad = false
            if (prefs.touchControls) overlay.visibility = View.VISIBLE
        }
        return super.dispatchTouchEvent(event)
    }

    private fun setTouchControls(on: Boolean) {
        touchHiddenByPad = false
        prefs.touchControls = on
        overlay.releaseEverything()
        overlay.visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun setGamepad(on: Boolean) {
        prefs.gamepadEnabled = on
        pads.setEnabled(on)
    }

    /**
     * Lets go of every physical pad. A skill macro owns the pad for the whole
     * of its sequence, and a state the runtime is already holding -- a button
     * pressed before the macro started, with no new event to replace it --
     * would otherwise be merged into each of its frames.
     */
    fun muteGamepads() {
        pads.muteAll()
    }

    private fun setDefendingPad(defending: Boolean) {
        prefs.defendingPad = defending
        // One path for the pause menu and the on-pitch chip, so the two can
        // never disagree about which pad is out.
        overlay.switchStance(if (defending) PadStance.DEFEND else PadStance.ATTACK)
    }

    private fun quit() {
        if (quitting) return
        quitting = true
        Diagnostics.event("game", "quit: ending the run on purpose")
        Diagnostics.snapshotLogcat(this, "quit")
        overlay.layout.save(this)
        // Nothing stays held or queued from the pause menu: the touch pad lets
        // go of every finger and latch, the menu is taken down without its own
        // close resuming the guest, and the run is left paused and out of
        // gameplay before the process is ended.
        overlay.releaseEverything()
        menu?.dismissNow()
        menu = null
        menuOpen = false
        editingFromMenu = false
        syncPause()
        handler.removeCallbacks(statsTick)
        handler.removeCallbacks(phasePoll)
        // Quit Game lands on the launcher, which sits under this activity in
        // the same task: finish() uncovers it. finishAndRemoveTask() used to be
        // here, and it takes the whole task down -- the launcher included -- so
        // the launcher was rebuilt from scratch and its "kick off straight
        // away" started another match the instant the player quit this one.
        //
        // The marker tells a rebuilt launcher the same thing, in case this
        // process was the only one left: one menu, no match, until the player
        // asks for one. A file rather than a preference, because the launcher
        // has its own copy of the preferences cached and would never see a
        // change made from this process (Prefs.markMatchQuit).
        prefs.markMatchQuit()
        if (NativeBridge.isLoaded()) NativeBridge.nativeRequestStop()
        finish()
        // The only way to end a guest that is inside recompiled code. The
        // launcher is another process and carries on.
        handler.postDelayed({ Process.killProcess(Process.myPid()) }, 120)
    }

    private fun fail(message: String) {
        Diagnostics.event("fail", message)
        AlertDialog.Builder(this)
            .setTitle(R.string.cannot_start)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(R.string.close) { _, _ ->
                finish()
                handler.postDelayed({ Process.killProcess(Process.myPid()) }, 80)
            }
            .show()
    }

    // ---- editing the pad -----------------------------------------------------------

    private fun beginEditing() {
        if (!prefs.touchControls) setTouchControls(true)
        overlay.editing = true
        overlay.select(null)
        menuButton.visibility = View.GONE
        captureButton.visibility = View.GONE
        macroButton.visibility = View.GONE
        if (editPanel == null) {
            editPanel = ControlEditPanel(this, root, overlay) { endEditing(save = true) }
        }
        editPanel?.attach()
        syncPause()
    }

    private fun endEditing(save: Boolean) {
        overlay.editing = false
        overlay.select(null)
        editPanel?.detach()
        menuButton.visibility = View.VISIBLE
        applyDeveloperTools()
        if (save) overlay.layout.save(this)
        syncPause()
        goFullscreen()
    }

    // ---- input ------------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // The dialogs and the editor come first; a pad should not fire a gun
        // through a menu, and nothing may be forwarded once the run is ending.
        if (quitting) return true
        trackPadHold(event)
        trackMenuChord(event)
        if (started && !overlay.editing && pads.onKey(event)) {
            if (event.action == KeyEvent.ACTION_DOWN) hideTouchForPad()
            // A pad's START is the same key as the on-screen one: it opens the
            // title's in-match menu, and the overlay follows it for the auto
            // MATCH/MENU switch. Only the first DOWN, or a held Start would
            // toggle the latch on every repeat.
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                (event.keyCode == KeyEvent.KEYCODE_BUTTON_START ||
                    event.keyCode == KeyEvent.KEYCODE_MENU)
            ) {
                overlay.noteStartPressed()
            }
            // A pad's Cross is the same resume the on-screen A is: while the
            // title's sheet is open it closes it, and the stick goes back to
            // MATCH on that press, not on the next sample. Only the first DOWN,
            // for the same reason as START.
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                event.keyCode == KeyEvent.KEYCODE_BUTTON_A
            ) {
                overlay.noteMenuCancel()
            }
            // A d-pad walked into the sheet is navigation too: Cross after it
            // selects a row rather than resuming.
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                    event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                    event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                    event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
            ) {
                overlay.noteSheetNavigate()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (started && !overlay.editing && pads.onMotion(event)) {
            // A stick pushed while a button is down is play, not a request for
            // the menu: the hold is cancelled and starts over from a release.
            if (padHolds.isNotEmpty() || chordKeys.isNotEmpty()) {
                if (abs(event.getAxisValue(MotionEvent.AXIS_X)) > PAD_STICK_CANCEL ||
                    abs(event.getAxisValue(MotionEvent.AXIS_Y)) > PAD_STICK_CANCEL
                ) {
                    clearPadHolds()
                    clearMenuChord()
                }
            }
            // A pad that only moves its sticks takes the screen over the same
            // way one with buttons does; otherwise the overlay sits on top of a
            // match already being played with a controller, and both drive
            // player 1.
            hideTouchForPad()
            // A stick walked into the title's sheet has left Resume behind, so
            // the Cross after it picks a row instead of resuming.
            val padX = event.getAxisValue(MotionEvent.AXIS_X)
            val padY = event.getAxisValue(MotionEvent.AXIS_Y)
            if (abs(padX) > PAD_SHEET_NAVIGATE || abs(padY) > PAD_SHEET_NAVIGATE) {
                overlay.noteSheetNavigate()
            }
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    /** Starts, keeps or ends the 3 s timer for a button the pad is holding. */
    private fun trackPadHold(event: KeyEvent) {
        if (!started || quitting || menuOpen || overlay.editing) {
            clearPadHolds()
            return
        }
        val source = event.source
        val fromPad = source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
        if (!fromPad || event.keyCode == KeyEvent.KEYCODE_BACK) return
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // A pad repeats DOWN while a button is held; only the first one
                // starts the clock.
                if (event.repeatCount > 0) return
                if (padHolds.isNotEmpty()) {
                    // Two buttons down is a combination, never a hold.
                    clearPadHolds()
                    return
                }
                padHolds[event.keyCode] = SystemClock.uptimeMillis()
                if (!padHoldPolling) {
                    padHoldPolling = true
                    handler.postDelayed(padHoldPoll, PAD_HOLD_POLL_MS)
                }
            }

            KeyEvent.ACTION_UP -> {
                padHolds.remove(event.keyCode)
                if (padHolds.isEmpty()) clearPadHolds()
            }
        }
    }

    private fun pollPadMenuHold() {
        if (!padHoldPolling) return
        val since = padHolds.values.minOrNull()
        if (since == null || !started || quitting || menuOpen || overlay.editing) {
            clearPadHolds()
            return
        }
        if (SystemClock.uptimeMillis() - since >= PAD_MENU_HOLD_MS) {
            // One opening per hold: the clock is cleared before the menu
            // appears, so holding on cannot close and open it again.
            clearPadHolds()
            showMenu()
            return
        }
        handler.postDelayed(padHoldPoll, PAD_HOLD_POLL_MS)
    }

    private fun clearPadHolds() {
        padHolds.clear()
        if (padHoldPolling) {
            padHoldPolling = false
            handler.removeCallbacks(padHoldPoll)
        }
    }

    // ---- the D-Pad up + RB menu chord -------------------------------------------

    /** Keeps the chord's two keys and starts its own timer while both are down. */
    private fun trackMenuChord(event: KeyEvent) {
        if (!started || quitting || menuOpen || overlay.editing) {
            clearMenuChord()
            return
        }
        val source = event.source
        val fromPad = source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
        if (!fromPad) return
        val key = event.keyCode
        if (key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_BUTTON_R1) return
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount > 0) return
                chordKeys.add(key)
                if (chordKeys.size == 2 && chordArmed && !chordPolling) {
                    chordPolling = true
                    chordSince = SystemClock.uptimeMillis()
                    handler.postDelayed(chordPoll, CHORD_POLL_MS)
                }
            }

            KeyEvent.ACTION_UP -> {
                chordKeys.remove(key)
                // Both released: the next time they meet is a new request.
                if (chordKeys.isEmpty()) {
                    chordArmed = true
                    stopChordPoll()
                }
            }
        }
    }

    private fun pollMenuChord() {
        if (!chordPolling) return
        if (chordKeys.size < 2 || !chordArmed || !started || quitting || menuOpen || overlay.editing) {
            clearMenuChord()
            return
        }
        if (SystemClock.uptimeMillis() - chordSince >= CHORD_HOLD_MS) {
            // One opening per chord: the keys stay in the set until they are
            // released, so holding on cannot toggle the menu again.
            chordArmed = false
            stopChordPoll()
            chordKeys.clear()
            clearPadHolds()
            showMenu()
            return
        }
        handler.postDelayed(chordPoll, CHORD_POLL_MS)
    }

    private fun stopChordPoll() {
        if (!chordPolling) return
        chordPolling = false
        handler.removeCallbacks(chordPoll)
    }

    private fun clearMenuChord() {
        chordKeys.clear()
        chordArmed = true
        stopChordPoll()
    }

    // ---- lifecycle ---------------------------------------------------------------------

    override fun onResume() {
        super.onResume()
        goFullscreen()
        warnIfPowerSaving()
        if (!started) return
        // The surface may have survived the trip out; the hint is per-window
        // and is cleared in onPause, so it is set again here.
        applySurfaceFrameRate(matchFrameRateHint())
        // A menu still open across a trip out of the app stays a pause: its own
        // dismissal is what starts the match again. So does quick graphics.
        // A run that is quitting never resumes, whatever brings this window back.
        if (!menuOpen && !quitting && !overlay.editing) {
            syncPause()
        }
        // A trim while the window was away may have cut the texture cache.
        // Without this it stays cut, and every texture is uploaded again on
        // every draw for the rest of the run.
        NativeBridge.nativeRestoreMemory()
        pads.firstSlot = if (prefs.padAsPlayer2 && prefs.developerTools) 1 else 0
        pads.setEnabled(prefs.gamepadEnabled)
        // Feel settings may have been changed in Settings while the run was away.
        applyInputSettings()
        pads.refreshDevices()
        // The pad may have been arranged in Settings meanwhile (ControlsEditorActivity,
        // another process): this run saved its own copy on the way out, so read it back.
        if (!overlay.editing) overlay.layout = ControlLayout.load(this)
        overlay.stance = if (prefs.defendingPad) PadStance.DEFEND else PadStance.ATTACK
        overlay.playStation = prefs.playStationButtons
        hudContainer.visibility = if (prefs.shellHudVisible) View.VISIBLE else View.GONE
        applyDeveloperTools()
        handler.post(statsTick)
        handler.post(phasePoll)
        handler.removeCallbacks(aliveTick)
        handler.post(aliveTick)
    }

    /** The temperature sampler: started with the match, stopped with the window. */
    private var tempSampler: TempSampler? = null

    private fun startTempSampler() {
        if (prefs.temperatureLimit <= 0) { stopTempSampler(); return }
        val sampler = tempSampler ?: TempSampler(this).also { tempSampler = it }
        sampler.start()
    }

    private fun stopTempSampler() {
        tempSampler?.stop()
    }

    override fun onPause() {
        super.onPause()
        // The whole question this build answers: did the app leave on purpose,
        // or was it taken away? Both are one line, and the logcat snapshot
        // beside it carries the system's own account.
        Diagnostics.event(
            "game",
            "onPause finishing=$isFinishing config=$isChangingConfigurations started=$started quitting=$quitting",
        )
        Diagnostics.snapshotLogcat(this, "pause")
        handler.removeCallbacks(aliveTick)
        stopTempSampler()
        // Clear the compositor hint before the window goes away, so the panel
        // is not left at a fixed 30 Hz for the launcher or another app.
        applySurfaceFrameRate(0f)
        if (!started) return
        // Nothing is presented while the activity is away, the mixer is
        // muted, and the touch pad lets go of whatever was held -- a trigger
        // stuck down through a phone call would empty a magazine into a wall.
        NativeBridge.nativeSetPaused(true)
        setGameState(playing = false)
        overlay.releaseEverything()
        handler.removeCallbacks(statsTick)
        handler.removeCallbacks(phasePoll)
        overlay.layout.save(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        Diagnostics.event("window", if (hasFocus) "focus gained" else "focus lost")
        if (hasFocus) {
            goFullscreen()
        } else if (::overlay.isInitialized) {
            // A dialog, the notification shade or a system panel takes the
            // window away without pausing us on every phone. Every finger is
            // gone, so nothing may stay held -- a fake shot's pass or a
            // swipe's modifier included.
            overlay.releaseEverything()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        goFullscreen()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The texture cache is the only thing here big enough to be worth
        // giving back, and it can rebuild what it drops
        // (runtime/android/perf.cpp).
        // UI_HIDDEN (20) says the window went away, not that memory is
        // short, and it arrives on every switch away. It is passed on so the
        // runtime can say so in the log, but the levels that mean pressure
        // while running are RUNNING_LOW and RUNNING_CRITICAL.
        if (NativeBridge.isLoaded() && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            NativeBridge.nativeTrimMemory(level)
        }
    }

    // ---- controller macros ----------------------------------------------------

    private val macroControl = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            // Remote control is opt-in: it exists only while a file says so
            // (adb shell touch .../files/macros/.remote_control).
            if (!java.io.File(Macro.directory(this@GameActivity), ".remote_control").exists()) return
            val name = intent.getStringExtra("name") ?: "last"
            val log = { text: String -> android.util.Log.i("PES17.Macro", text) }
            when (intent.getStringExtra("cmd")) {
                "record" -> { Macro.startRecording(); log("recording") }
                "stop" -> log("saved ${Macro.stopRecording(this@GameActivity, name)} events as $name")
                "play" -> Macro.play(this@GameActivity, name, intent.getIntExtra("loops", 1)) { log("play $name: $it") }
                "stopplay" -> Macro.stopPlayback()
                "list" -> log("macros: ${Macro.names(this@GameActivity)}")
                "capture_start" -> runOnUiThread { if (!capture.active) toggleCapture() }
                "capture_stop" -> runOnUiThread {
                    if (capture.active) {
                        captureButton.text = getString(R.string.capture_saving)
                        capture.stop(surfaceView, name, intent.getStringExtra("note") ?: "") { folder, message ->
                            resetCaptureButton()
                            log("capture ${folder?.name ?: message}")
                        }
                    }
                }
            }
        }
    }

    private fun registerMacroControl() {
        androidx.core.content.ContextCompat.registerReceiver(
            this, macroControl,
            android.content.IntentFilter("com.pes2017.recomp.MACRO"),
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED,
        )
    }

    private val capture by lazy { CaptureSession(this, prefs) }

    private fun toggleCapture() {
        if (!capture.active) {
            capture.onTick = { seconds ->
                captureButton.text = getString(R.string.capture_stop_button, seconds / 60, seconds % 60)
            }
            capture.start(surfaceView)
            captureButton.alpha = 1f
            captureButton.setTextColor(Color.rgb(255, 90, 90))
            captureButton.text = getString(R.string.capture_stop_button, 0, 0)
            toast(getString(R.string.capture_started))
            return
        }
        // Stopping: say what to call it and what went wrong, then save.
        val name = EditText(this).apply {
            hint = getString(R.string.capture_name_hint)
            setSingleLine()
        }
        val note = EditText(this).apply {
            hint = getString(R.string.capture_note_hint)
            minLines = 2
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad(20), pad(8), pad(20), 0)
            addView(name)
            addView(note)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.capture_stop_title)
            .setView(box)
            .setCancelable(false)
            .setPositiveButton(R.string.capture_save) { _, _ ->
                finishCapture(name.text.toString(), note.text.toString())
            }
            .setNegativeButton(R.string.capture_discard) { _, _ ->
                capture.cancel()
                resetCaptureButton()
            }
            .setOnDismissListener { goFullscreen() }
            .show()
    }

    private fun finishCapture(name: String, note: String) {
        captureButton.text = getString(R.string.capture_saving)
        capture.stop(surfaceView, name, note) { folder, message ->
            resetCaptureButton()
            if (folder == null) {
                toast(getString(R.string.capture_failed, message))
            } else {
                AlertDialog.Builder(this)
                    .setTitle(R.string.capture_saved_title)
                    .setMessage(getString(R.string.capture_saved_body, folder.name))
                    .setPositiveButton(R.string.capture_share) { _, _ -> shareCapture(folder) }
                    .setNegativeButton(R.string.close, null)
                    .setOnDismissListener { goFullscreen() }
                    .show()
            }
        }
    }

    /** Zips the capture and hands it to the system share sheet (a chat, mail or a drive). */
    private fun shareCapture(folder: java.io.File) {
        Thread {
            val ok = try { Captures.share(this, folder) } catch (_: Throwable) { false }
            if (!ok) runOnUiThread { toast(getString(R.string.capture_failed, "zip")) }
        }.start()
    }

    /**
     * The debug-only views follow Settings > Advanced > Developer tools. A capture
     * already running keeps its button, so it can still be stopped.
     */
    private fun applyDeveloperTools() {
        val show = prefs.developerTools || capture.active
        captureButton.visibility = if (show && !overlay.editing) View.VISIBLE else View.GONE
        macroButton.visibility =
            if ((prefs.developerTools || Macro.recording) && !overlay.editing) View.VISIBLE else View.GONE
        refreshMacroButton()
        if (!prefs.developerTools && hudIsExpanded) {
            hudIsExpanded = false
            hudExpandedCard.visibility = View.GONE
            statsText.visibility = View.VISIBLE
        }
    }

    private fun resetCaptureButton() {
        captureButton.text = getString(R.string.capture_button)
        captureButton.alpha = 0.55f
        captureButton.setTextColor(Color.WHITE)
    }

    private fun refreshMacroButton() {
        if (Macro.recording) {
            macroButton.text = getString(R.string.macro_stop_button)
            macroButton.alpha = 1f
            macroButton.setTextColor(Color.rgb(255, 90, 90))
        } else {
            macroButton.text = getString(R.string.macro_record_button)
            macroButton.alpha = 0.55f
            macroButton.setTextColor(Color.WHITE)
        }
    }

    private fun toggleRecording() {
        if (!Macro.recording) {
            Macro.startRecording()
            refreshMacroButton()
            toast(getString(R.string.macro_recording))
            return
        }
        // Stopping: ask what to call it, so a particular macro can be named later.
        val input = EditText(this).apply {
            hint = getString(R.string.macro_name_hint)
            setText(suggestedMacroName())
            setSelectAllOnFocus(true)
            setSingleLine()
        }
        val box = LinearLayout(this).apply {
            setPadding(pad(20), pad(8), pad(20), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.macro_name_title)
            .setMessage(getString(R.string.macro_existing, Macro.names(this).joinToString(", ").ifEmpty { "-" }))
            .setView(box)
            .setCancelable(false)
            .setPositiveButton(R.string.macro_save) { _, _ ->
                val name = input.text.toString().ifBlank { "last" }
                val count = Macro.stopRecording(this, name)
                toast(if (count < 0) getString(R.string.macro_nothing) else getString(R.string.macro_saved, count, name))
            }
            .setNegativeButton(R.string.capture_discard) { _, _ ->
                Macro.stopRecording(this, "discarded")
                java.io.File(Macro.directory(this), "discarded.macro").delete()
            }
            .setOnDismissListener { applyDeveloperTools(); goFullscreen() }
            .show()
    }

    /** macro1, macro2 ... the first not yet used. */
    private fun suggestedMacroName(): String {
        val taken = Macro.names(this).toSet()
        return generateSequence(1) { it + 1 }.map { "macro$it" }.first { it !in taken }
    }

    private fun macroScreen(): PesMenu.Screen {
        val names = Macro.names(this)
        if (names.isEmpty()) {
            return PesMenu.Screen(
                getString(R.string.macro_play),
                message = getString(R.string.macro_none),
                rows = listOf(PesMenu.Row(getString(R.string.close)) { it.back() }),
                // Close is this page's way back, so the menu does not print a second one.
                backRow = false,
            )
        }
        val rows = names.map { name ->
            PesMenu.Row(name) { paused ->
                Macro.play(this, name) { handler.post { toast(getString(R.string.macro_done, it)) } }
                paused.closeMenu()
            }
        }
        return PesMenu.Screen(getString(R.string.macro_play), rows = rows)
    }

    private fun toast(text: String) = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()

    private var thermalListener: Any? = null

    /**
     * The phone's own heat status, from Android 10, handed to the runtime: the adaptive scene
     * scale (Settings > Adaptive quality) lowers the picture when it reaches MODERATE, before the
     * GPU is throttled, rather than after. Without a status the runtime reads none.
     */
    private fun watchThermalStatus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val power = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager ?: return
        val listener = android.os.PowerManager.OnThermalStatusChangedListener { status ->
            try { NativeBridge.nativeSetThermalStatus(status) } catch (_: Throwable) {}
        }
        thermalListener = listener
        try {
            NativeBridge.nativeSetThermalStatus(power.currentThermalStatus)
            power.addThermalStatusListener(listener)
        } catch (_: Throwable) {
            thermalListener = null
        }
    }

    // Android 13+: tells the system (and a vendor game booster listening to GameManager)
    // that gameplay that must not be interrupted is running, or that it stopped.
    private fun setGameState(playing: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val games = getSystemService(Context.GAME_SERVICE) as? android.app.GameManager ?: return
        val mode = if (playing) android.app.GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE else android.app.GameState.MODE_NONE
        try { games.setGameState(android.app.GameState(false, mode)) } catch (_: Throwable) {}
    }

    private fun stopWatchingThermalStatus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val listener = thermalListener as? android.os.PowerManager.OnThermalStatusChangedListener ?: return
        (getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.removeThermalStatusListener(listener)
        thermalListener = null
    }

    override fun onStop() {
        Diagnostics.event("game", "onStop finishing=$isFinishing config=$isChangingConfigurations")
        super.onStop()
    }

    override fun onUserLeaveHint() {
        // Called when the player leaves the screen (Home, Recents, another app)
        // rather than the app finishing it: the one hint that separates a
        // person leaving from the system taking the window.
        Diagnostics.event("game", "onUserLeaveHint")
        super.onUserLeaveHint()
    }

    override fun onDestroy() {
        Diagnostics.event(
            "game",
            "onDestroy finishing=$isFinishing config=$isChangingConfigurations started=$started quitting=$quitting",
        )
        displayListener?.let { listener ->
            (getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
                ?.unregisterDisplayListener(listener)
        }
        displayListener = null
        applySurfaceFrameRate(0f)
        stopTempSampler()
        stopWatchingThermalStatus()
        try { unregisterReceiver(macroControl) } catch (_: Throwable) {}
        Macro.stopPlayback()
        super.onDestroy()
        monitoringActive = false
        monitorThread?.interrupt()
        monitorThread = null
        handler.removeCallbacksAndMessages(null)
        NativeBridge.listener = null
        if (started && !isChangingConfigurations) {
            // The activity is going for good: the run goes with it.
            GameService.stop(this)
            NativeBridge.nativeRequestStop()
            Process.killProcess(Process.myPid())
        }
    }

    // ---- what the runtime tells the app ---------------------------------------------------

    // Battery Saver halves the fast cores' clock (2.84 GHz to 1.5 GHz on a Snapdragon 865): a match falls from
    // about 58 fps to about 45, and the uneven frames show as a stuttering ball. Said once a resume.
    private fun warnIfPowerSaving() {
        val power = getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager ?: return
        if (power.isPowerSaveMode)
            android.widget.Toast.makeText(this, getString(R.string.battery_saver_warning),
                android.widget.Toast.LENGTH_LONG).show()
    }

    // XamShowKeyboardUI: a text dialog, so the phone's keyboard comes up for a name.
    override fun onKeyboard(title: String, description: String, initial: String, maxLength: Int) {
        runOnUiThread {
            val input = android.widget.EditText(this).apply {
                setText(initial)
                setSelection(text.length)
                filters = arrayOf(android.text.InputFilter.LengthFilter(if (maxLength > 0) maxLength else 256))
                inputType = android.text.InputType.TYPE_CLASS_TEXT
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                setSingleLine(true)
            }
            val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(if (title.isBlank()) getString(R.string.enter_text) else title)
                .setMessage(description)
                .setView(input)
                .setCancelable(false)
                .setPositiveButton(android.R.string.ok) { _, _ -> NativeBridge.nativeKeyboardResult(true, input.text.toString()) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> NativeBridge.nativeKeyboardResult(false, "") }
                .create()
            input.setOnEditorActionListener { _, action, _ ->
                if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                    dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick(); true
                } else false
            }
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            dialog.show()
            input.requestFocus()
        }
    }

    /**
     * The layout import picker's answer while the pad is being edited mid-match.
     * The panel validates and applies; this only forwards.
     */
    @Deprecated("The panel's own document picker answers here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        editPanel?.handleActivityResult(requestCode, resultCode, data)
    }

    override fun onRumble(user: Int, lowFrequency: Int, highFrequency: Int) {
        // One switch for every buzz in the app: the same policy the pad's own
        // ticks go through, so turning haptics off silences the match too.
        if (!haptics.allowed(HapticEvent.MATCH) || user != 0) return
        val strength = max(lowFrequency, highFrequency)
        // Only on a change, and the runtime only calls on a change, so this
        // is not a vibration started sixty times a second.
        if (strength == lastRumble) return
        lastRumble = strength
        val device = vibrator ?: return
        handler.post {
            try {
                if (strength <= 0) {
                    device.cancel()
                } else {
                    val amplitude = (strength * 255 / 65535).coerceIn(1, 255)
                    device.vibrate(VibrationEffect.createOneShot(160, amplitude))
                }
            } catch (_: Throwable) {
                // A phone that refuses to vibrate is not a reason to stop
                // playing.
            }
        }
    }

    override fun onGamePhase(phase: Int) {
        // The runtime calls this from its input thread, at most twice a second
        // and only when the answer changes, so this is not a per-frame hop.
        Diagnostics.event("phase", "${GamePhase.entries.getOrNull(phase) ?: GamePhase.UNKNOWN}")
        handler.post {
            if (isFinishing) return@post
            overlay.gamePhase = GamePhase.entries.getOrNull(phase) ?: GamePhase.UNKNOWN
        }
    }

    override fun onMatchState(state: Int, event: Int) {
        // The runtime calls this from its own threads, once per change: the
        // flow names the title enters, and the pause this activity causes.
        // Nothing on the pad follows it yet -- the phase still decides what is
        // drawn -- so this records it for the next thing that needs it.
        val next = MatchState.entries.getOrNull(state) ?: MatchState.UNKNOWN
        val why = MatchEvent.entries.getOrNull(event) ?: MatchEvent.NONE
        Diagnostics.event("match", "$next ($why)")
        handler.post {
            if (isFinishing) return@post
            if (next != matchState) Log.i("PES17Stick", "stick: match $next ($why)")
            matchState = next
            // Pushed the moment the flow changes, so the pad's match controls
            // are already the right ones when the pre-match screens begin.
            if (overlay.matchState != next) overlay.matchState = next
        }
    }

    override fun onStatus(text: String) {
        if (text.isNotEmpty()) Diagnostics.event("status", text)
        handler.post {
            if (isFinishing) return@post
            if (text.startsWith("GPU lacks") || text.startsWith("Failed to") || text.startsWith("No Vulkan")) {
                AlertDialog.Builder(this)
                    .setTitle(R.string.renderer_notice)
                    .setMessage(getString(R.string.renderer_notice_body, text))
                    .setPositiveButton(R.string.view_log_button) { _, _ ->
                        finish()
                    }
                    .setNegativeButton(R.string.continue_headless, null)
                    .show()
            } else if (text.isNotEmpty() && prefs.showStats) {
                statsText.text = text
            }
        }
    }

    companion object {
        /** How often the title's phase is read, in ms: twice a second, as the runtime samples it. */
        private const val PHASE_POLL_MS = 500L

        /** How long a gamepad button must stay down to open the menu. */
        private const val PAD_MENU_HOLD_MS = 3000L

        /** The timer's resolution: how often a hold is checked, in milliseconds. */
        private const val PAD_HOLD_POLL_MS = 100L

        /** Past this a pad's stick is walking a menu, not resting. */
        private const val PAD_SHEET_NAVIGATE = 0.5f

        /** How long D-Pad up and RB must be down together to count as the chord. */
        private const val CHORD_HOLD_MS = 250L

        /** The chord timer's resolution. */
        private const val CHORD_POLL_MS = 50L

        /** Past this much stick the hold is gameplay, not a request for the menu. */
        private const val PAD_STICK_CANCEL = 0.5f

        /** Started by the launcher once the files are in place. */
        fun start(activity: Activity) {
            activity.startActivity(Intent(activity, GameActivity::class.java))
        }
    }
}

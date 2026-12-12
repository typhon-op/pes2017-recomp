package com.pes2017.recomp

import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong

/**
 * The Kick Off diagnostics: a small event log for each process, and one
 * report that gathers those events, the runtime's own log and the run's
 * crash trail.
 *
 * Why it exists: on an Adreno 830 the title was reported to drop back to the
 * launcher about two seconds after KICK OFF. Nothing in an apk could say why,
 * and the owner of the phone has no PC to attach. So the app writes down what
 * it did, with a sequence number and a time, and EXPORT DIAGNOSTICS turns that
 * into one text file in a folder any file manager can reach.
 *
 * What this is not: it does not talk to Vulkan itself and it does not guess a
 * cause. The native side already writes `game.log` (runtime/log.h); this
 * gathers it. The app's own half is the Kick Off press, the activity
 * lifecycle, the surface, the phase and match-state changes, the start's
 * answer, and the exceptions the handlers see.
 *
 * Cost: one line per event, on one background thread, with a hard cap on the
 * file. Nothing here runs per frame, takes a lock on the render thread, or
 * changes what the run does.
 */
object Diagnostics {

    /** The folder under the app's files and cache, and under external files. */
    const val FOLDER = "diagnostics"

    /** Events kept per process launch. Past this the file is closed. */
    private const val MAX_BYTES = 1L * 1024 * 1024

    /** Session files kept on disk; older ones are deleted. */
    private const val KEEP_SESSIONS = 6

    /** How much of each native log the report carries. */
    private const val NATIVE_LOG_BYTES = 700 * 1024

    /** The report's own cap, so a broken run cannot fill the phone. */
    private const val MAX_REPORT_BYTES = 3 * 1024 * 1024

    /** Lines taken from each logcat buffer, and the cap on one snapshot file. */
    private const val LOGCAT_LINES = "800"
    private const val MAX_SNAPSHOT_BYTES = 512 * 1024

    private val sequence = AtomicLong(0L)

    @Volatile private var started = false
    @Volatile private var capped = false
    @Volatile private var logFile: File? = null
    @Volatile private var bootTime = 0L

    private val queue = ArrayBlockingQueue<String>(4096)

    @Volatile private var writer: Thread? = null

    /**
     * Opens this process's event file. Safe to call more than once: the second
     * call does nothing. [process] is "launcher" or "game", so the two logs of
     * one launch sit side by side and are easy to read in order.
     */
    @Synchronized
    fun start(context: Context, process: String) {
        if (started) return
        started = true
        bootTime = SystemClock.elapsedRealtime()
        try {
            val folder = File(context.filesDir, FOLDER).apply { mkdirs() }
            prune(folder)
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val file = File(folder, "$stamp-${android.os.Process.myPid()}-$process.log")
            logFile = file
            startWriter(file)
            header(context, process)
        } catch (_: Throwable) {
            // A full disk must not be the reason the game does not start.
        }
    }

    /** Whether events are being recorded (the exporter says so when they are not). */
    fun isRecording(): Boolean = started && logFile?.isFile == true

    /** One event: a short tag and what happened. Never throws, never blocks. */
    fun event(tag: String, text: String) {
        if (!started || capped) return
        val line = buildString {
            append(String.format(Locale.US, "%08d", sequence.incrementAndGet()))
            append(' ')
            append(String.format(Locale.US, "%9d", SystemClock.elapsedRealtime() - bootTime))
            append("ms ")
            append(tag)
            append(": ")
            append(text.replace('\n', ' '))
        }
        // A full queue means the writer is behind: drop rather than stall a
        // caller on the UI or the input thread.
        queue.offer("$line\n")
    }

    private fun header(context: Context, process: String) {
        val version = try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "${info.versionName} (${versionCode(info)})"
        } catch (_: Throwable) {
            "unknown"
        }
        event(
            "session",
            "process=$process pid=${android.os.Process.myPid()} " +
                "device=${Build.MANUFACTURER} ${Build.MODEL} android=${Build.VERSION.RELEASE} " +
                "(API ${Build.VERSION.SDK_INT}) app=$version build=${BuildConfig.BUILD_SHA}/${BuildConfig.BUILD_STAMP}",
        )
    }

    private fun startWriter(file: File) {
        if (writer != null) return
        val thread = Thread({
            var out: FileOutputStream? = null
            try {
                val stream = FileOutputStream(file, true)
                out = stream
                while (true) {
                    val line = queue.take()
                    if (capped) continue
                    stream.write(line.toByteArray(Charsets.UTF_8))
                    stream.flush()
                    if (file.length() > MAX_BYTES) {
                        stream.write("diagnostics: event log capped at $MAX_BYTES bytes\n".toByteArray())
                        stream.flush()
                        capped = true
                    }
                }
            } catch (_: InterruptedException) {
                // The process is going away.
            } catch (_: IOException) {
                capped = true
            } finally {
                try {
                    out?.close()
                } catch (_: Throwable) {
                }
            }
        }, "diagnostics-writer")
        thread.isDaemon = true
        thread.start()
        writer = thread
    }

    /**
     * Writes this process's own logcat beside the event log.
     *
     * Called the moment the screen goes away, because that is the question the
     * event log cannot answer on its own: whether the app asked to leave or the
     * system took it. The three buffers are kept apart -- main for the system's
     * own lines, crash for a signal, events for what the activity manager did --
     * and a refusal is written down rather than left out. Runs on its own
     * thread: the caller is usually a pause callback.
     */
    fun snapshotLogcat(context: Context, tag: String) {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val folder = try {
            File(context.filesDir, FOLDER).apply { mkdirs() }
        } catch (_: Throwable) {
            return
        }
        val name = "$stamp-${android.os.Process.myPid()}-$tag-logcat.txt"
        val uid = android.os.Process.myUid()
        Thread({
            val text = buildString {
                append("== logcat, uid ").append(uid).append(" ==\n")
                append(capture("logcat", "-d", "-t", LOGCAT_LINES, "--uid=$uid"))
                append("\n== logcat, crash buffer ==\n")
                append(capture("logcat", "-d", "-b", "crash", "-t", "200"))
                append("\n== logcat, events buffer ==\n")
                append(capture("logcat", "-d", "-b", "events", "-t", "200"))
            }
            try {
                File(folder, name).writeText(text.take(MAX_SNAPSHOT_BYTES))
                prune(folder)
            } catch (_: Throwable) {
                // A full disk costs the snapshot, not the run.
            }
        }, "diagnostics-logcat").apply {
            isDaemon = true
            start()
        }
    }

    private fun capture(vararg command: String): String = try {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor()
        text.take(200 * 1024).ifBlank { "(empty)" }
    } catch (_: Throwable) {
        "(unavailable)"
    }

    /** "game" for the run's process, "launcher" for the rest. */
    fun processName(): String = try {
        val name = File("/proc/self/cmdline").readText().trim('\u0000')
        if (name.endsWith(":game")) "game" else "launcher"
    } catch (_: Throwable) {
        "launcher"
    }

    /**
     * Keeps the newest [KEEP_SESSIONS] files so a second attempt keeps the first.
     * Event logs and logcat snapshots are counted apart: a snapshot must not
     * push out the event log of the attempt before it.
     */
    private fun prune(folder: File) {
        try {
            val files = folder.listFiles()?.filter { it.isFile } ?: return
            files.filter { it.name.endsWith(".log") }
                .sortedByDescending { it.name }
                .drop(KEEP_SESSIONS - 1)
                .forEach { it.delete() }
            files.filter { it.name.endsWith("-logcat.txt") }
                .sortedByDescending { it.name }
                .drop(4)
                .forEach { it.delete() }
        } catch (_: Throwable) {
        }
    }

    /** The newest logcat snapshots, newest first. */
    fun snapshots(context: Context): List<File> = try {
        File(context.filesDir, FOLDER).listFiles()
            ?.filter { it.isFile && it.name.endsWith("-logcat.txt") }
            ?.sortedByDescending { it.name }
            ?: emptyList()
    } catch (_: Throwable) {
        emptyList()
    }

    /** Session files, newest first, for the report and for a "is there anything" check. */
    fun sessions(context: Context): List<File> = try {
        File(context.filesDir, FOLDER).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".log") }
            ?.sortedByDescending { it.name }
            ?: emptyList()
    } catch (_: Throwable) {
        emptyList()
    }

    /**
     * Writes one report and returns the file the player can reach. The report
     * is in two places: `cache/diagnostics` for the share sheet, and
     * `Android/data/com.pes2017.recomp/files/diagnostics` for a file manager.
     */
    fun export(context: Context, prefs: Prefs): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val name = "pes17-diagnostics-$stamp.txt"
        val report = build(context, prefs, stamp)
        val externalFolder = File(context.getExternalFilesDir(null) ?: context.filesDir, FOLDER)
            .apply { mkdirs() }
        val external = File(externalFolder, name)
        val text = bounded(report)
        external.writeText(text)
        // A copy for the share sheet's provider, which is granted the cache.
        try {
            val cache = File(context.cacheDir, FOLDER).apply { mkdirs() }
            val copy = File(cache, name)
            copy.writeText(text)
            return external
        } catch (_: Throwable) {
            return external
        }
    }

    /** The file the share button sends, or null when the cache copy was not made. */
    fun shareable(context: Context, exported: File): File {
        val cache = File(context.cacheDir, FOLDER)
        val copy = File(cache, exported.name)
        if (copy.isFile) return copy
        return exported
    }

    private fun build(context: Context, prefs: Prefs, stamp: String): String = buildString {
        append("PES 2017 Kick Off diagnostics\n")
        append("exported: ").append(stamp).append('\n')
        append("note: the events below are the app's record, the native log is the engine's own\n")
        append("      (runtime/log.h). Neither is a verdict; they are the evidence.\n\n")

        // ---- what the phone and the build are --------------------------------
        append("== build ==\n")
        val info = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (_: Throwable) {
            null
        }
        append("package: ").append(context.packageName).append('\n')
        append("versionName: ").append(info?.versionName ?: "?").append('\n')
        append("versionCode: ").append(if (info != null) versionCode(info) else "?").append('\n')
        append("buildSHA: ").append(BuildConfig.BUILD_SHA).append(' ').append(BuildConfig.BUILD_STAMP).append('\n')
        append("engine: ").append(engineInfo(context)).append('\n')

        // ---- the device ------------------------------------------------------
        append("\n== device ==\n")
        append("manufacturer: ").append(Build.MANUFACTURER).append('\n')
        append("model: ").append(Build.MODEL).append('\n')
        append("device: ").append(Build.DEVICE).append(" (").append(Build.HARDWARE).append(")\n")
        append("android: ").append(Build.VERSION.RELEASE).append(" API ").append(Build.VERSION.SDK_INT).append('\n')
        append("abis: ").append(Build.SUPPORTED_ABIS.joinToString(", ")).append('\n')
        append("fingerprint: ").append(Build.FINGERPRINT).append('\n')
        append("display: ").append(displayInfo(context)).append('\n')
        append("vulkan-feature: ").append(vulkanFeature(context)).append('\n')
        try {
            val gpu = prefs.gpuInfo()
            if (gpu != null) {
                append("gpu: ").append(gpu.name).append(" vendor=0x")
                    .append(Integer.toHexString(gpu.vendorId)).append(" device=0x")
                    .append(Integer.toHexString(gpu.deviceId)).append('\n')
                append("gpu-api: ").append(gpu.apiVersion).append(" driver: ").append(gpu.driverVersion).append('\n')
            }
        } catch (_: Throwable) {
        }
        append("driver-selected: ").append(prefs.driverDirectory.ifEmpty { "system" }).append('\n')
        append("renderer: ").append(runCatching { NativeBridge.nativeRendererInfo() }.getOrDefault("?")).append('\n')
        append("status: ").append(runCatching { NativeBridge.nativeStatus() }.getOrDefault("?")).append('\n')

        // ---- the app's events -------------------------------------------------
        append("\n== app events ==\n")
        val sessions = sessions(context).take(KEEP_SESSIONS)
        if (sessions.isEmpty()) {
            append("(no session file: the recorder did not start)\n")
        }
        for (file in sessions) {
            append("\n-- ").append(file.name).append(" --\n")
            append(readTail(file, NATIVE_LOG_BYTES))
            if (file.length() > NATIVE_LOG_BYTES) append("\n(truncated: the file is larger)\n")
        }

        // ---- the process logcat, taken when a screen went away --------------
        val snapshots = snapshots(context).take(2)
        if (snapshots.isNotEmpty()) {
            append("\n== process logcat ==\n")
            for (file in snapshots) {
                append("\n-- ").append(file.name).append(" --\n")
                append(readTail(file, 300 * 1024))
                if (file.length() > 300 * 1024) append("\n(truncated: the file is larger)\n")
            }
        }

        // ---- the runtime's own log -------------------------------------------
        append("\n== runtime log ==\n")
        for (file in listOf(File(context.filesDir, "game.log"), File(context.filesDir, "launcher.log"))) {
            if (!file.isFile) continue
            append("\n-- ").append(file.name).append(" --\n")
            append(readTail(file, NATIVE_LOG_BYTES))
            if (file.length() > NATIVE_LOG_BYTES) append("\n(truncated: the file is larger)\n")
        }

        // ---- the trails and the last crash -----------------------------------
        append("\n== crash trail ==\n")
        append("launcher: ").append(Trail.trail(context).ifEmpty { "(empty)" }).append('\n')
        append("last crash: ").append(Trail.lastCrash(context).ifEmpty { "(none)" }).append('\n')
        append("logcat (own process, last lines): ").append(ownLogcat()).append('\n')
    }

    /** The installed version code, on either side of API 28's long form. */
    private fun versionCode(info: android.content.pm.PackageInfo): String =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toString() else info.versionCode.toString()

    /** The engine file the apk shipped: its size and its SHA-256, so a report names one build. */
    private fun engineInfo(context: Context): String {
        val file = try {
            File(context.applicationInfo.nativeLibraryDir, "libpes17.so")
        } catch (_: Throwable) {
            return "unreadable"
        }
        if (!file.isFile) return "missing (${file.absolutePath})"
        val sha = try {
            sha256(file)
        } catch (_: Throwable) {
            "unreadable"
        }
        return "${file.length()} bytes sha256=$sha"
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun displayInfo(context: Context): String = try {
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        val display = manager.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val modes = display?.supportedModes?.joinToString(", ") { "%.3fHz".format(Locale.US, it.refreshRate) }
        "refresh=%.3fHz modes=%s".format(Locale.US, display?.refreshRate ?: 0f, modes ?: "?")
    } catch (_: Throwable) {
        "?"
    }

    private fun vulkanFeature(context: Context): String = try {
        val feature = context.packageManager.systemAvailableFeatures
            .firstOrNull { it.name == "android.hardware.vulkan.version" }
        val value = feature?.version ?: 0
        if (value == 0) "none" else "Vulkan ${value shr 22}.${(value shr 12) and 0x3ff}"
    } catch (_: Throwable) {
        "?"
    }

    /**
     * This app's own logcat lines. Android only grants an app its own UID's
     * records, and this is a debug build, so the call normally answers; a
     * refusal is written as such rather than left out.
     */
    private fun ownLogcat(): String = try {
        val process = ProcessBuilder("logcat", "-d", "-t", "400", "--pid=${android.os.Process.myPid()}")
            .redirectErrorStream(true)
            .start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor()
        text.take(200 * 1024).ifBlank { "(no logcat access)" }
    } catch (_: Throwable) {
        "(logcat unavailable)"
    }

    private fun readTail(file: File, bytes: Int): String = try {
        val length = file.length()
        if (length <= bytes) file.readText()
        else file.inputStream().use { input ->
            input.skip(length - bytes)
            input.readBytes().toString(Charsets.UTF_8)
        }
    } catch (_: Throwable) {
        "(unreadable)"
    }

    /** Trims a report that grew past the cap, keeping the head and the tail. */
    fun bounded(text: String): String =
        if (text.length <= MAX_REPORT_BYTES) text
        else text.take(MAX_REPORT_BYTES / 2) + "\n...(report truncated)...\n" +
            text.takeLast(MAX_REPORT_BYTES / 2)
}

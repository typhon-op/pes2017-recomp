package com.pes2017.recomp

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import java.io.File

/**
 * The device temperature the temperature limit follows (PES17_TEMP_LIMIT).
 *
 * One thermal zone is read on its own thread, every two seconds, while a match runs: the
 * first scan picks a zone whose type names the SoC (cpu, soc, ap, gpu, tsens, mtktscpu,
 * bigcore) and every later read opens only that file. Nothing here runs on the main thread
 * or the render thread.
 *
 * The reading is validated (20.0-110.0 C) and timestamped: an older reading than 15 s is
 * treated as no sensor, not as a cool phone. If no zone can be read at all, the battery
 * temperature is used as a clearly flagged approximation, because it tracks the pack, not
 * the die.
 */
class TempSampler(private val context: Context) {

    companion object {
        const val SOURCE_NONE = 0
        const val SOURCE_ZONE = 1
        const val SOURCE_BATTERY = 2

        /** Two seconds between samples: the dwell in dynamic_scale.h counts two of them. */
        const val PERIOD_MS = 2000L

        /** A reading older than this is not a temperature any more. */
        const val STALE_MS = 15_000L

        /** The range a phone's SoC can report, in tenths of a degree C. */
        const val MIN_TENTHS = 200
        const val MAX_TENTHS = 1100

        /** Only these zone types are the SoC's own temperature. */
        private val ZONE_TYPES = listOf("cpu", "soc", "ap", "gpu", "tsens", "mtktscpu", "bigcore")

        /** 0.25 C: a change smaller than this is not worth a JNI call. */
        private const val SEND_DELTA = 3
    }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var zonePath: String? = null
    private var scanned = false
    private var lastTenths = Int.MIN_VALUE
    private var lastSource = SOURCE_NONE
    private var lastReadingAt = 0L

    @Volatile
    private var running = false

    /** True when the last sample was a usable reading and is not stale. */
    val hasReading: Boolean
        get() = running && lastTenths in MIN_TENTHS..MAX_TENTHS &&
            System.currentTimeMillis() - lastReadingAt <= STALE_MS

    /** 0 none, 1 thermal zone, 2 battery. */
    val source: Int
        get() = if (hasReading) lastSource else SOURCE_NONE

    /** The last reading in tenths of a degree C, or 0 when there is none. */
    val tenths: Int
        get() = if (hasReading) lastTenths else 0

    /** The zone this run reads, for the log and the dashboard. */
    val zone: String?
        get() = zonePath

    fun start() {
        if (running) return
        running = true
        val t = HandlerThread("pes17-temp").apply { start() }
        thread = t
        handler = Handler(t.looper).also { h -> h.postDelayed(sample, 0L) }
    }

    fun stop() {
        if (!running) return
        running = false
        handler?.removeCallbacksAndMessages(null)
        handler = null
        thread?.quitSafely()
        thread = null
        lastTenths = Int.MIN_VALUE
        lastSource = SOURCE_NONE
        // Tell the runtime there is no reading, so nothing keeps acting on the last one.
        try {
            NativeBridge.nativeSetDeviceTemperature(0, SOURCE_NONE)
        } catch (_: Throwable) {
        }
    }

    private val sample = object : Runnable {
        override fun run() {
            if (!running) return
            read()
            handler?.postDelayed(this, PERIOD_MS)
        }
    }

    private fun read() {
        var tenths = readZone()
        var from = SOURCE_ZONE
        if (tenths <= 0) {
            tenths = readBattery()
            from = SOURCE_BATTERY
        }
        if (tenths < MIN_TENTHS || tenths > MAX_TENTHS) {
            // No usable reading: no sensor, not 0 C.
            if (lastSource != SOURCE_NONE) {
                lastSource = SOURCE_NONE
                lastTenths = Int.MIN_VALUE
                try {
                    NativeBridge.nativeSetDeviceTemperature(0, SOURCE_NONE)
                } catch (_: Throwable) {
                }
            }
            return
        }
        val sourceChanged = from != lastSource
        lastTenths = tenths
        lastSource = from
        lastReadingAt = System.currentTimeMillis()
        if (sourceChanged || Math.abs(tenths - lastSent) >= SEND_DELTA) {
            lastSent = tenths
            try {
                NativeBridge.nativeSetDeviceTemperature(tenths, from)
            } catch (_: Throwable) {
            }
        }
    }

    private var lastSent = Int.MIN_VALUE

    /** The remembered zone, read as a number in tenths of a degree C. */
    private fun readZone(): Int {
        if (!scanned) {
            scanned = true
            zonePath = findZone()
        }
        val path = zonePath ?: return 0
        return try {
            val text = File(path).readText().trim()
            val value = text.toIntOrNull() ?: return 0
            // Some kernels report millidegrees, some degrees. The magnitude says which.
            when {
                value >= 10_000 -> value / 100
                value in 20..110 -> value * 10
                else -> value
            }
        } catch (_: Throwable) {
            0
        }
    }

    /**
     * One scan of /sys/class/thermal. A zone is taken when its type names the SoC; among
     * those, the first that reads a usable value. The scan happens once per run.
     */
    private fun findZone(): String? {
        val dir = File("/sys/class/thermal")
        val zones = dir.listFiles { f -> f.name.startsWith("thermal_zone") } ?: return null
        var fallback: String? = null
        for (zone in zones.sortedBy { it.name }) {
            val type = try {
                File(zone, "type").readText().trim().lowercase()
            } catch (_: Throwable) {
                ""
            }
            if (type.isEmpty()) continue
            if (ZONE_TYPES.any { type.contains(it) }) {
                val path = File(zone, "temp").absolutePath
                if (readFileTenths(path) in MIN_TENTHS..MAX_TENTHS) return path
                if (fallback == null) fallback = path
            }
        }
        return fallback
    }

    private fun readFileTenths(path: String): Int = try {
        val value = File(path).readText().trim().toIntOrNull() ?: return 0
        when {
            value >= 10_000 -> value / 100
            value in 20..110 -> value * 10
            else -> value
        }
    } catch (_: Throwable) {
        0
    }

    /**
     * The pack's temperature, from the sticky battery broadcast. It lags the die and it
     * flattens, so it is only used when no zone can be read, and the runtime is told so.
     */
    private fun readBattery(): Int = try {
        val intent: Intent? = context.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        )
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        if (tenths in MIN_TENTHS..MAX_TENTHS) tenths else 0
    } catch (_: Throwable) {
        0
    }
}

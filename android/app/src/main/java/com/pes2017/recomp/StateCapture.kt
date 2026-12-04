package com.pes2017.recomp

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The pause menu's find-a-game-state tool: one button to arm the engine's write
 * watch over a range of the game's memory, one to stop, and a text file at the
 * end that says which code wrote what.
 *
 * ## Why a watch and not a dump
 *
 * A memory dump can show that a value is there; it cannot say what writes it.
 * The runtime's watch (`files/watch_guest`, `runtime/gpu/debug_watch.cpp`) makes
 * the pages of one range read-only, and the match's next store into them faults
 * and prints the host stack, where the recompiled functions are named
 * `sub_XXXXXXXX`. That stack is the missing half: with it a dump's address can
 * be tied to the function that owns the field.
 *
 * ## What it records
 *
 * * the watch over [Preset] -- a start address and a size, in 4 KB pages, the
 *   way the runtime takes them;
 * * the position in `game.log` the capture starts at, so a capture is its own
 *   slice of the log and not the whole run;
 * * the bytes at the addresses the previous capture found, before the match is
 *   resumed ([baseline]), so the next stop can say what moved while it ran --
 *   which is how a body heading is found: it moves by half a turn.
 *
 * `PES17_LOG_ALL=1` is set for the run (`NativeBridge.load`), because the log
 * writes a repeating line once and then counts it, and every fault repeats the
 * same header. Without it the log would say "312 writes" and print one stack.
 *
 * Everything here is the app's own bookkeeping around two request files the
 * engine polls (`watch_guest`, `dump_guest`), both in this app's external files
 * folder. Nothing in the player's own `pes17dumps` folder is touched except the
 * text reports this writes into its own subfolder there.
 */
object StateCapture {

    /** A range to watch: the start address, and how much of it, in 4 KB pages. */
    class Preset(val nameRes: Int, val address: Long, val pages: Int) {
        /** Where it ends, exclusive, for a reader who wants to know. */
        val end: Long get() = address + pages * 4096L

        fun range(): String = String.format(Locale.US, "0x%08X - 0x%08X", address, end - 1)

        fun detail(): String =
            String.format(Locale.US, "0x%08X · %d pages · %d KB", address, pages, pages * 4)
    }

    /**
     * The starting points. The first is the one the heading work arrived at
     * (`docs/handoff-pes17-heading.md`: the two candidates at `0x91BCC9D8` and
     * `0x91BF5418` sit inside it); the others widen the question when it does
     * not, and every one of them is only a starting point rather than a fact.
     */
    val PRESETS: List<Preset> = listOf(
        Preset(R.string.capture_preset_heading, 0x91BC0000L, 64),   // 256 KB
        Preset(R.string.capture_preset_player, 0x91A00000L, 1024),  // 4 MB
        Preset(R.string.capture_preset_heap, 0x84100000L, 256),     // 1 MB
    )

    /**
     * What the player is hunting. It changes the ranking and the advice in the
     * report, never which bytes are watched: the same capture answers either
     * question once it has been run twice.
     */
    @Volatile
    var mode: WatchReport.Mode = WatchReport.Mode.ORIENTATION

    /** The profiles the secondary page offers: the built-ins plus any saved ones. */
    @Volatile
    var profiles: List<Investigation.Profile> = Investigation.BUILT_IN
        private set

    /** The profile the next capture runs. */
    @Volatile
    var profile: Investigation.Profile = Investigation.BUILT_IN.first()
        private set

    /** What the player says they did for the capture being armed; used at the stop. */
    @Volatile
    var action: String = ""

    /** The ranges the armed capture works through, in order (auto escalation). */
    @Volatile
    private var armedRanges: List<Investigation.Range> = Investigation.DEFAULT_RANGES

    /** The ranges this capture has watched, in order (the automatic one widens). */
    @Volatile
    var ranges: List<String> = emptyList()
        private set

    /** Whether the capture widens its own range when a range stays silent. */
    @Volatile
    var automatic: Boolean = false
        private set

    /** Where `game.log` was when the current range was armed, for the watchdog. */
    @Volatile
    private var rangeOffset: Long = 0

    @Volatile
    private var watchdog: Thread? = null

    enum class Phase { IDLE, ARMING, ARMED, ANALYSING }

    @Volatile
    var phase: Phase = Phase.IDLE
        private set

    @Volatile
    var armedAddress: Long = 0
        private set

    @Volatile
    var armedPages: Int = 0
        private set

    @Volatile
    var armedAtMillis: Long = 0
        private set

    /** The report as text, for the pause menu's results page. */
    @Volatile
    var lastText: String = ""
        private set

    @Volatile
    var lastFile: File? = null
        private set

    @Volatile
    var lastSavedTo: String = ""
        private set

    @Volatile
    var lastFaults: Int = 0
        private set

    @Volatile
    var lastGlance: List<String> = emptyList()
        private set

    @Volatile
    var lastError: String? = null
        private set

    /** Where the capture starts in `game.log`, so a report is one slice of it. */
    @Volatile
    private var logOffset: Long = 0

    /** The bytes at the previous capture's addresses, taken before resuming. */
    @Volatile
    private var baseline: Map<Long, ByteArray?> = emptyMap()

    /** Reports and captures are the only thing this writes; never a `.bin`. */
    fun folder(context: Context): File {
        val shared = File("/storage/emulated/0/pes17dumps/pes17-tool")
        try {
            if ((shared.isDirectory || shared.mkdirs()) && shared.canWrite()) return shared
        } catch (_: Exception) {
            // MANAGE_EXTERNAL_STORAGE not granted, or no shared storage at all.
        }
        val fallback = File(context.getExternalFilesDir(null) ?: context.filesDir, "pes17-tool")
        fallback.mkdirs()
        return fallback
    }

    /** The log the runtime writes beside the game, in this app's external folder. */
    fun logFile(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "game.log")

    fun secondsArmed(): Int =
        if (armedAtMillis == 0L) 0 else ((System.currentTimeMillis() - armedAtMillis) / 1000L).toInt()

    /**
     * Arms the watch over [preset] and remembers where the log was, so the
     * report is this capture's lines and not every run's. Blocking: the previous
     * capture's addresses are read back first, which takes a moment per address.
     *
     * [automatic] is the one-tap flow: the same watch, but if the range stays
     * silent the watchdog moves to the next preset by itself instead of asking
     * the player to come back and pick another.
     *
     * Returns "" on success, or a sentence for the player when the request could
     * not be written.
     */
    fun arm(context: Context, preset: Preset, automatic: Boolean = false): String =
        armProfile(
            context,
            Investigation.Profile(
                id = "manual",
                name = context.getString(preset.nameRes),
                mode = mode,
                ranges = listOf(Investigation.Range(preset.address, preset.pages)),
            ),
            automatic,
        )

    /**
     * Arms the watch over [target]'s ranges, starting with the first, and
     * remembers where the log was, so the report is this capture's lines and
     * not every run's. Blocking: the previous capture's addresses are read back
     * first, which takes a moment per address.
     *
     * [automatic] is the one-tap flow: the same watch, but if a range stays
     * silent the watchdog moves to the profile's next range by itself instead
     * of asking the player to come back and pick another.
     *
     * Returns "" on success, or a sentence for the player when the request could
     * not be written.
     */
    fun armProfile(context: Context, target: Investigation.Profile, automatic: Boolean = false): String {
        if (!NativeBridge.isLoaded()) return context.getString(R.string.dump_guest_absent)
        phase = Phase.ARMING
        lastError = null
        baseline = readBaseline(context)
        mode = target.mode
        // A one-off preset is not a profile the player picked; the selection stays.
        if (target.id != "manual") profile = target
        armedRanges = target.ranges.ifEmpty { Investigation.DEFAULT_RANGES }
        val first = armedRanges.first()

        val request = File(context.getExternalFilesDir(null) ?: context.filesDir, "watch_guest")
        return try {
            // The watcher scans the address and the page count as hex
            // ("%llx %llx"), so both are written in hex: "64" would be 100.
            request.writeText(first.request())
            armedAddress = first.address
            armedPages = first.pages
            armedAtMillis = System.currentTimeMillis()
            logOffset = logFile(context).length()
            rangeOffset = logOffset
            this.automatic = automatic
            ranges = listOf(label(target.name, first, automatic))
            phase = Phase.ARMED
            if (automatic) startWatchdog(context)
            ""
        } catch (error: Exception) {
            phase = Phase.IDLE
            lastError = error.message ?: error.toString()
            context.getString(R.string.dump_guest_failed, request.absolutePath)
        }
    }

    // ---- profiles ------------------------------------------------------------

    /** Reloads the saved profiles and keeps the selection when it still exists. */
    fun refreshProfiles(context: Context) {
        profiles = Investigation.load(Investigation.profilesFile(context.filesDir))
        if (profiles.none { it.id == profile.id }) profile = profiles.first()
    }

    fun selectProfile(selected: Investigation.Profile) {
        profile = selected
        mode = selected.mode
    }

    /** Saves a profile the player described; null when the name or ranges are bad. */
    fun addProfile(
        context: Context,
        name: String,
        mode: WatchReport.Mode,
        ranges: List<Investigation.Range>,
    ): Investigation.Profile? {
        val clean = name.trim().replace('|', '/').take(48)
        if (clean.isEmpty() || ranges.isEmpty()) return null
        val added = Investigation.Profile(Investigation.newId(profiles), clean, mode, ranges, custom = true)
        profiles = profiles + added
        Investigation.save(Investigation.profilesFile(context.filesDir), profiles)
        selectProfile(added)
        return added
    }

    /** Removes the selected profile when the player made it; the built-ins stay. */
    fun deleteProfile(context: Context): Boolean {
        val current = profile
        if (!current.custom) return false
        profiles = profiles.filter { it.id != current.id }
        Investigation.save(Investigation.profilesFile(context.filesDir), profiles)
        selectProfile(profiles.first())
        return true
    }

    /** `auto: Player facing / turning · 0x91BC0000 · 256 KB`. */
    private fun label(name: String, range: Investigation.Range, automatic: Boolean): String =
        String.format(
            Locale.US, "%s: %s \u00b7 %s",
            if (automatic) "auto" else "manual",
            name,
            range.detail(),
        )

    /**
     * The one-tap watchdog: while the capture is armed, a range that has caught
     * nothing for [AUTO_FALLBACK_MS] is replaced by the next preset. The log
     * offset is kept, so the report still covers every range in order; the
     * runtime re-arms on the next poll (its `watch_guest` handler calls
     * `Protect(true)` before moving the watch).
     */
    private fun startWatchdog(context: Context) {
        watchdog?.interrupt()
        val plan = armedRanges
        val name = profile.name
        val thread = Thread {
            var step = 0
            var since = System.currentTimeMillis()
            while (phase == Phase.ARMED) {
                try {
                    Thread.sleep(WATCHDOG_POLL_MS)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                if (phase != Phase.ARMED) return@Thread
                if (writesSince(context, rangeOffset) > 0) return@Thread
                if (System.currentTimeMillis() - since < AUTO_FALLBACK_MS) continue
                if (step + 1 >= plan.size) return@Thread
                step++
                if (!escalate(context, name, plan[step])) return@Thread
                since = System.currentTimeMillis()
            }
        }
        thread.isDaemon = true
        watchdog = thread
        thread.start()
    }

    /** Moves the running capture to [range], keeping its log offset. */
    @Synchronized
    private fun escalate(context: Context, name: String, range: Investigation.Range): Boolean {
        if (phase != Phase.ARMED) return false
        return try {
            File(context.getExternalFilesDir(null) ?: context.filesDir, "watch_guest")
                .writeText(range.request())
            armedAddress = range.address
            armedPages = range.pages
            rangeOffset = logFile(context).length()
            ranges = ranges + label(name, range, true)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Stops the capture (by reading it), ranks what was written, reads 64 bytes
     * at each of the hottest addresses, compares them with the previous
     * capture's bytes, and writes the report. Blocking, so callers run it off
     * the main thread. Returns the report text, or "" when it could not be read.
     */
    fun stopAndAnalyze(context: Context): String {
        phase = Phase.ANALYSING
        lastError = null
        watchdog?.interrupt()
        watchdog = null
        // Stop the faulting before reading: a page of the title's own image that
        // nothing stores to is the quietest range the runtime can be pointed at
        // (the image ends at 0x840E0000), and every fault costs a signal and an
        // unwind, so the watch is moved off the capture instead of left on it.
        disarm(context)
        val seconds = (System.currentTimeMillis() - armedAtMillis) / 1000.0
        return try {
            val log = readLog(context, logOffset)
            val faults = WatchReport.parse(log)
            val tally = WatchReport.tally(faults)

            // The previous capture's addresses first, so the values that matter
            // to the comparison are always read; then this capture's hottest,
            // which is what a first run has to show.
            val wanted = LinkedHashSet<Long>()
            for (address in baseline.keys) if (wanted.size < MAX_DUMPS) wanted += address
            for ((address, _) in tally.addresses) if (wanted.size < MAX_DUMPS) wanted += address
            val windows = LinkedHashMap<Long, ByteArray?>()
            for (address in wanted) windows[address] = readWindow(context, address)

            val folder = folder(context)
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val results = File(folder, "results-$stamp.txt")
            val capture = File(folder, "capture-$stamp.txt")

            // The values each capture saw at its own top candidates, kept per
            // profile: a value's behaviour over several actions is the answer
            // to a question two captures cannot settle.
            val pickList = WatchReport.picks(tally, baseline, windows, mode)
            val historyFile = File(folder, "history-${profile.id}.txt")
            val historyBefore = try {
                if (historyFile.isFile) historyFile.readText() else ""
            } catch (_: Exception) {
                ""
            }
            val number = Investigation.History.nextNumber(historyBefore)
            val actionText = action.trim().ifBlank { "capture $number (not described)" }
            val historyText = Investigation.History.append(
                historyBefore,
                Investigation.History.Entry(
                    number = number,
                    action = actionText,
                    values = pickList.take(3).map { it.address to it.now },
                ),
            )
            try {
                historyFile.writeText(historyText)
            } catch (_: Exception) {
                // The report carries the same history lines; the file is a convenience.
            }
            val historyLines = Investigation.History.render(historyText, pickList.take(3).map { it.address })

            val text = WatchReport.text(
                title = "PES 2017 recomp · state capture",
                header = String.format(
                    Locale.US, "%s · build %s · watch request 0x%08X +%d pages",
                    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()),
                    BuildConfig.BUILD_SHA, armedAddress, armedPages,
                ),
                rangeStart = armedAddress,
                pages = armedPages,
                seconds = seconds,
                tally = tally,
                baseline = baseline,
                windows = windows,
                savedTo = results.absolutePath,
                mode = mode,
                ranges = ranges.joinToString(" -> "),
                profileName = profile.name,
                action = actionText,
                history = historyLines,
            )

            results.writeText(text)
            capture.writeText(
                buildString {
                    append("# PES 2017 recomp · raw watch capture\n")
                    append("# ").append(text.lineSequence().elementAtOrNull(1) ?: "").append('\n')
                    append("# the lines below are game.log's own, as the watch printed them\n\n")
                    append(log.take(RAW_LIMIT))
                },
            )
            File(folder, "latest-results.txt").writeText(text)
            writeCandidates(context, tally.addresses.take(SAVED_CANDIDATES).map { it.first })

            action = ""   // an action describes one capture, not every later one
            lastText = text
            lastGlance = WatchReport.glance(tally, baseline, windows, mode)
            lastFile = results
            lastSavedTo = results.absolutePath
            lastFaults = tally.faults
            phase = Phase.IDLE
            text
        } catch (error: Exception) {
            phase = Phase.IDLE
            lastError = error.message ?: error.toString()
            ""
        }
    }

    /**
     * Points the watch at an image page instead of the capture. The runtime has
     * no "off": a watch is armed by naming a range, so the quietest range is
     * the one to name.
     */
    @Synchronized
    private fun disarm(context: Context) {
        try {
            File(context.getExternalFilesDir(null) ?: context.filesDir, "watch_guest")
                .writeText(String.format(Locale.US, "%08X %X\n", QUIET_PAGE, 1))
        } catch (_: Exception) {
            // The capture has already been read; a watch left armed only costs
            // the reports it still has room for.
        }
    }

    /** How many write faults the log has carried since the capture started. */
    fun progressWrites(context: Context): Int = writesSince(context, logOffset)

    /** How many write faults the log has carried since [offset]. */
    private fun writesSince(context: Context, offset: Long): Int =
        try {
            readLog(context, offset).split("debugwatch: write #").size - 1
        } catch (_: Exception) {
            0
        }

    /** A start address and a size in KB, from the custom page's two boxes. */
    fun custom(addressText: String, kbText: String): Preset? {
        val address = parseHex(addressText) ?: return null
        val kb = kbText.trim().toIntOrNull() ?: return null
        if (kb < 1 || kb > 64 * 1024) return null
        val pages = (kb * 1024 + 4095) / 4096
        // A watch address is a bank byte, and the cached window is where the
        // title's own pointers point: 0x80000000 .. 0xA0000000.
        if (address < 0x80000000L || address + pages * 4096L > 0xA0000000L) return null
        return Preset(R.string.capture_preset_custom, address, pages)
    }

    fun parseHex(text: String): Long? {
        val cleaned = text.trim().removePrefix("0x").removePrefix("0X").replace("_", "")
        if (cleaned.isEmpty() || cleaned.length > 8) return null
        return cleaned.toLongOrNull(16)
    }

    // ---- the two request files ----------------------------------------------

    /**
     * 64 bytes at [guest], through the runtime's `dump_guest` request.
     *
     * The watcher services one request per poll (300 ms) and writes
     * `guest_dump.bin` beside it, so the old copy is removed first and the new
     * one is waited for: a stale file would otherwise read as this address's
     * bytes.
     */
    private fun readWindow(context: Context, guest: Long): ByteArray? {
        if (!NativeBridge.isLoaded()) return null
        val folder = context.getExternalFilesDir(null) ?: context.filesDir
        val file = File(folder, "guest_dump.bin")
        val request = File(folder, "dump_guest")
        val base = WatchReport.windowBase(guest)
        for (attempt in 0 until 2) {
            try {
                file.delete()
                request.writeText(String.format(Locale.US, "%08X %X\n", base, WatchReport.WINDOW))
            } catch (_: Exception) {
                return null
            }
            val deadline = System.currentTimeMillis() + DUMP_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                if (file.isFile && file.length() >= WatchReport.WINDOW.toLong()) {
                    return file.readBytes().copyOf(WatchReport.WINDOW)
                }
                try {
                    Thread.sleep(25)
                } catch (_: InterruptedException) {
                    return null
                }
            }
            if (attempt == 0) Thread.sleep(250)   // a request still in flight took this slot
        }
        return null
    }

    private fun readBaseline(context: Context): Map<Long, ByteArray?> {
        val addresses = readCandidates(context)
        if (addresses.isEmpty()) return emptyMap()
        val windows = LinkedHashMap<Long, ByteArray?>()
        for (address in addresses.take(MAX_DUMPS)) windows[address] = readWindow(context, address)
        return windows
    }

    private fun candidatesFile(context: Context): File = File(folder(context), "candidates.txt")

    private fun readCandidates(context: Context): List<Long> = try {
        candidatesFile(context).readLines()
            .mapNotNull { parseHex(it) }
            .distinct()
            .take(SAVED_CANDIDATES)
    } catch (_: Exception) {
        emptyList()
    }

    private fun writeCandidates(context: Context, addresses: List<Long>) {
        try {
            candidatesFile(context).writeText(
                addresses.joinToString("\n") { String.format(Locale.US, "%08X", it) } + "\n",
            )
        } catch (_: Exception) {
            // The comparison is a convenience; a folder that cannot hold it is not an error.
        }
    }

    /** The end of the log from [offset], capped: a capture is not the whole run. */
    private fun readLog(context: Context, offset: Long): String {
        val file = logFile(context)
        if (!file.isFile) return ""
        val length = file.length()
        if (offset >= length) return ""
        val start = offset.coerceAtLeast(0)
        val bytes = minOf(length - start, READ_LIMIT.toLong()).toInt()
        return try {
            file.inputStream().use { stream ->
                stream.skip(start)
                val buffer = ByteArray(bytes)
                var read = 0
                while (read < bytes) {
                    val got = stream.read(buffer, read, bytes - read)
                    if (got <= 0) break
                    read += got
                }
                String(buffer, 0, read, Charsets.UTF_8)
            }
        } catch (_: Exception) {
            ""
        }
    }

    /** A page of the title's image no store targets: where a stopped watch is left. */
    private const val QUIET_PAGE = 0x83FFF000L

    /** The most addresses one stop reads back: each dump waits for a 300 ms poll. */
    private const val MAX_DUMPS = 6

    /** A silent range is widened after this long; the watchdog checks every 2 s. */
    private const val AUTO_FALLBACK_MS = 20_000L
    private const val WATCHDOG_POLL_MS = 2_000L
    private const val SAVED_CANDIDATES = 24
    private const val DUMP_TIMEOUT_MS = 1200L
    private const val READ_LIMIT = 6 shl 20
    private const val RAW_LIMIT = 400_000
}

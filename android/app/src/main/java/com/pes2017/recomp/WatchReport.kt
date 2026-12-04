package com.pes2017.recomp

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs

/**
 * What the engine's write watch caught, read back as an answer instead of a log.
 *
 * The runtime's watch (`runtime/gpu/debug_watch.cpp`, the `files/watch_guest`
 * request) makes pages of the guest's bank read-only, and every store into them
 * faults once and prints the host call stack, where the recompiled functions
 * are named `sub_XXXXXXXX`. That output lands in `game.log`, which is a crowd of
 * lines: a fault header, twenty frames, the next fault. This turns that into
 * three things a person can act on -- which function wrote, which address it
 * wrote, and what the values around that address are -- and ranks them into a
 * short Top Picks list so nobody has to read the long tables.
 *
 * The one field that matters for a body heading is a float that moves by half a
 * turn (3.1416 rad, 180 degrees) when the player turns around, so the comparison
 * against the previous capture is kept here rather than left to the reader: a
 * capture run twice prints the value that changed and by how much. Possession is
 * the same comparison asked of a 0/1-style value instead of an angle, which is
 * why [Mode] exists: it only re-weights the ranking and the advice, never which
 * bytes are captured.
 *
 * Pure Kotlin, no Android types, so `WatchReportTest` covers the parse, the
 * ranking and the delta on the host.
 */
object WatchReport {

    /** What the two captures are being compared for. */
    enum class Mode(val label: String) {
        ORIENTATION("player facing (turn)"),
        POSSESSION("possession (who has the ball)"),
        GENERIC("any value (unknown)"),
    }

    /** One store the watch caught: the bank byte, and who wrote it. */
    data class Fault(
        val index: Int,
        val guest: Long,
        val function: String?,
    )

    /** A capture, counted. Lists are sorted hottest first. */
    data class Tally(
        val faults: Int,
        val functions: List<Pair<String, Int>>,
        val addresses: List<Pair<Long, Int>>,
        val writers: Map<Long, String>,
        val unnamed: Int,
    )

    /** One ranked candidate: the address, its writer, and what its float did. */
    data class Pick(
        val address: Long,
        val writes: Int,
        val writer: String?,
        val before: Float?,
        val now: Float?,
        val delta: Double?,
        val score: Int,
    ) {
        val changed: Boolean get() = delta != null && abs(delta) > 1e-6
    }

    /**
     * The bytes read around one address: four 16-byte vectors, which is enough
     * to see a float and the three beside it that a transform or a struct would
     * keep with it.
     */
    const val WINDOW = 64

    /** `debugwatch: write #12 to 0x7f... (physical 11BCC9E4)`. */
    private val HEADER =
        Regex("""debugwatch: write #([0-9]+) to (?:0x)?[0-9a-fA-F]+ \(physical ([0-9a-fA-F]+)\)""")

    /** A recompiled function, as the unwinder names it. */
    private val SYMBOL = Regex("""sub_[0-9A-Fa-f]{8}""")

    /**
     * The faults in a slice of `game.log`.
     *
     * The bank is reached through three windows that differ only in caching
     * (`runtime/guest_memory.h`), so the watch prints the fault as a physical
     * offset; the cached window's name for that byte is `0x80000000 + offset`,
     * which is the address a `dump_guest` request takes, and the same byte
     * whichever window the title wrote through.
     */
    fun parse(log: String): List<Fault> {
        val faults = ArrayList<Fault>()
        var header: Fault? = null
        for (line in log.lineSequence()) {
            val match = HEADER.find(line)
            if (match != null) {
                val index = match.groupValues[1].toIntOrNull() ?: faults.size
                val physical = match.groupValues[2].toLongOrNull(16) ?: continue
                if (header != null) faults += header
                header = Fault(index, 0x80000000L + physical, null)
                continue
            }
            val current = header ?: continue
            // The first recompiled frame in the stack is the function that
            // stored: frames above it are the fault handler and the unwinder.
            if (current.function == null) {
                val symbol = SYMBOL.find(line) ?: continue
                header = current.copy(function = symbol.value)
            }
        }
        if (header != null) faults += header
        return faults
    }

    /** The faults counted both ways, hottest first, ties broken by address. */
    fun tally(faults: List<Fault>): Tally {
        val byFunction = HashMap<String, Int>()
        val byAddress = HashMap<Long, Int>()
        val writers = HashMap<Long, String>()
        var unnamed = 0
        for (fault in faults) {
            byAddress[fault.guest] = (byAddress[fault.guest] ?: 0) + 1
            val name = fault.function
            if (name == null) {
                unnamed++
                continue
            }
            byFunction[name] = (byFunction[name] ?: 0) + 1
            if (!writers.containsKey(fault.guest)) writers[fault.guest] = name
        }
        return Tally(
            faults = faults.size,
            functions = byFunction.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .map { it.key to it.value },
            addresses = byAddress.entries
                .sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }.thenBy { it.key })
                .map { it.key to it.value },
            writers = writers,
            unnamed = unnamed,
        )
    }

    /**
     * The few candidates worth trying first, strongest first.
     *
     * Hotness alone is a poor guide (a scoreboard or a clock is written far
     * more often than a heading), so a value that moved between two captures
     * outranks one that did not, and in facing mode a half turn outranks
     * everything. In possession mode the 0/1-style changes are the ones that
     * score, and a half turn is only a curiosity.
     */
    fun picks(
        tally: Tally,
        baseline: Map<Long, ByteArray?>,
        windows: Map<Long, ByteArray?>,
        mode: Mode,
    ): List<Pick> {
        val ranked = ArrayList<Pick>(tally.addresses.size)
        for ((address, writes) in tally.addresses) {
            val now = valueAt(address, windows[address])
            val before = valueAt(address, baseline[address])
            val delta = if (before != null && now != null &&
                !before.isNaN() && !now.isNaN() &&
                !before.isInfinite() && !now.isInfinite()
            ) {
                (now - before).toDouble()
            } else {
                null
            }
            var score = minOf(writes, 60)
            if (delta != null && abs(delta) > 1e-6) score += 40
            if (delta != null && halfTurn(delta)) score += if (mode == Mode.ORIENTATION) 70 else 10
            if (before != null && now != null && possessionLike(before, now)) {
                score += if (mode == Mode.POSSESSION) 60 else 4
            }
            if (landmark(before) || landmark(now)) score += if (mode == Mode.ORIENTATION) 25 else 2
            ranked += Pick(address, writes, tally.writers[address], before, now, delta, score)
        }
        return ranked.sortedWith(
            compareByDescending<Pick> { it.score }
                .thenByDescending { it.writes }
                .thenBy { it.address },
        )
    }

    /** The 64-byte block a `dump_guest` request can name, around [guest]. */
    fun windowBase(guest: Long): Long = guest and 0xFFFFFFC0L

    /** The window decoded as big-endian floats, the guest's own byte order. */
    fun floats(bytes: ByteArray): List<Float> {
        if (bytes.size < 4) return emptyList()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return List(bytes.size / 4) { buffer.getFloat(it * 4) }
    }

    /** The float at [address] in a window, for a caller that wants just that one. */
    fun valueAt(address: Long, bytes: ByteArray?): Float? {
        if (bytes == null) return null
        val at = ((address - windowBase(address)) / 4).toInt()
        return floats(bytes).getOrNull(at)
    }

    /** Whether a difference of [delta] radians is a half turn, within 8.6 degrees. */
    fun halfTurn(delta: Double): Boolean = abs(abs(delta) - Math.PI) < 0.15

    /**
     * Whether a pair of values reads like the toggle a possession flag is:
     * two small numbers that differ, which an angle hardly ever does.
     */
    fun possessionLike(before: Float, after: Float): Boolean =
        whole(before) && whole(after) &&
            abs(before) <= 32f && abs(after) <= 32f && abs(before - after) >= 0.5f

    /** A value with nothing after the point: a flag or a small id, not an angle. */
    private fun whole(value: Float): Boolean =
        !value.isNaN() && !value.isInfinite() && abs(value - Math.round(value)) < 0.01f

    /** Whether a value sits on one of the angles a heading passes through. */
    private fun landmark(value: Float?): Boolean {
        if (value == null || value.isNaN() || value.isInfinite()) return false
        val turn = abs(value.toDouble())
        return abs(turn - Math.PI) < 0.05 || abs(turn - Math.PI / 2) < 0.05
    }

    /**
     * The short list the file and the pause menu both lead with: at most three
     * candidates, each as a name, its value change, and what to make of it.
     * Plain text, one fact a line, because this is read on a phone.
     */
    fun topPicks(
        tally: Tally,
        baseline: Map<Long, ByteArray?>,
        windows: Map<Long, ByteArray?>,
        mode: Mode,
        limit: Int = PICKS,
    ): List<String> {
        val lines = ArrayList<String>()
        lines += "TOP PICKS  (start with 1)"
        if (tally.addresses.isEmpty()) {
            lines += "  no writes were caught, so there is nothing to rank yet"
            return lines
        }
        val compared = baseline.isNotEmpty()
        for ((at, pick) in picks(tally, baseline, windows, mode).take(limit).withIndex()) {
            lines += String.format(
                Locale.US, "  %d. 0x%08X   %s   %d writes",
                at + 1, pick.address, pick.writer ?: "unresolved function", pick.writes,
            )
            lines += "     " + valueLine(pick)
            lines += "     " + verdict(pick, mode, compared)
        }
        return lines
    }

    /**
     * The lines the pause menu's results page shows: the Top Picks without the
     * heading, which the page's own title already says.
     */
    fun glance(
        tally: Tally,
        baseline: Map<Long, ByteArray?>,
        windows: Map<Long, ByteArray?>,
        mode: Mode = Mode.ORIENTATION,
    ): List<String> =
        if (tally.addresses.isEmpty()) {
            listOf("no write faults were recorded in the range")
        } else {
            topPicks(tally, baseline, windows, mode).drop(1)
        }

    /**
     * The markdown-free report that is written beside the capture, and shown in
     * the pause menu one page down: what was asked, the Top Picks, the tables,
     * and what to do with them.
     */
    fun text(
        title: String,
        header: String,
        rangeStart: Long,
        pages: Int,
        seconds: Double,
        tally: Tally,
        baseline: Map<Long, ByteArray?>,
        windows: Map<Long, ByteArray?>,
        savedTo: String,
        mode: Mode = Mode.ORIENTATION,
        ranges: String = "",
        profileName: String = "",
        action: String = "",
        history: List<String> = emptyList(),
    ): String = buildString {
        append(title).append('\n')
        append(header).append('\n')
        append("profile: ").append(profileName.ifEmpty { mode.label })
        append(" \u00b7 looking for: ").append(mode.label).append('\n')
        append("action: ").append(action.ifEmpty { "not described" }).append(" \u00b7 ")
        append(
            if (baseline.isEmpty()) "capture 1 (run it again to compare)"
            else "capture 2 (compared with the previous capture)",
        )
        append('\n')
        append(
            String.format(
                Locale.US,
                "range 0x%08X  %d pages (%d KB)  watched %.1f s\n",
                rangeStart, pages, pages * 4, seconds,
            ),
        )
        if (ranges.isNotEmpty()) append("ranges: ").append(ranges).append('\n')

        append('\n')
        for (line in topPicks(tally, baseline, windows, mode)) append(line).append('\n')

        if (history.isNotEmpty()) {
            append('\n')
            for (line in history) append(line).append('\n')
        }

        append("\nWHAT WAS SEEN\n")
        append(
            String.format(
                Locale.US,
                "  %d write faults, %d distinct addresses, %d recompiled functions",
                tally.faults, tally.addresses.size, tally.functions.size,
            ),
        )
        if (tally.unnamed > 0) append(" (").append(tally.unnamed).append(" with no named frame)")
        append(".\n")
        if (tally.faults == 0) {
            append("  Nothing was written in this range while it was watched: try a wider one,\n")
            append("  or check that the match was running (the watch only sees a resumed game).\n")
        }

        if (tally.functions.isNotEmpty()) {
            append("\nTOP FUNCTIONS (most writes in the range)\n")
            for ((at, entry) in tally.functions.take(TOP_FUNCTIONS).withIndex()) {
                append(String.format(Locale.US, "  %2d. %-22s %6d\n", at + 1, entry.first, entry.second))
            }
        }

        if (tally.addresses.isNotEmpty()) {
            append("\nTOP ADDRESSES\n")
            for ((at, entry) in tally.addresses.take(TOP_ADDRESSES).withIndex()) {
                val address = entry.first
                val writer = tally.writers[address] ?: "unresolved function"
                append(
                    String.format(
                        Locale.US, "  %d. 0x%08X  %d writes  %s\n", at + 1, address, entry.second, writer,
                    ),
                )
                values(address, windows[address])
                change(address, baseline[address], windows[address])?.let {
                    append("     ").append(it.first).append('\n')
                    it.second?.let { hint -> append("     ").append(hint).append('\n') }
                }
            }
        }

        append("\nWHAT TO DO NEXT\n")
        when (mode) {
            Mode.ORIENTATION -> {
                append("  * Run the tool twice with the player facing opposite ways. A float that moves\n")
                append("    by about 3.14 rad (180 deg) between the two is the body heading; the address\n")
                append("    holding it is the one `runtime/title.h` wants.\n")
                append("  * If the first run caught nothing, the automatic capture widened the range by\n")
                append("    itself; a manual preset or a custom range can be narrower.\n")
            }
            Mode.POSSESSION -> {
                append("  * Capture twice: once while your player has the ball, once while the\n")
                append("    opponent does. A value under TOP PICKS that moves between them is the\n")
                append("    possession/ball-control value to look at.\n")
                append("  * Addresses that stay put across both captures are more likely to identify\n")
                append("    the players (a slot id or a team id) than to be possession itself.\n")
            }
            Mode.GENERIC -> {
                append("  * This is the generic profile: capture once, do the thing you want to\n")
                append("    observe, capture again, and read the values under TOP PICKS that changed\n")
                append("    between the two. The action line above says what was done.\n")
                append("  * To watch different memory, add your own profile under Investigation\n")
                append("    profiles in the pause menu: no rebuild of the app is needed.\n")
            }
        }
        append("  * The bytes are the guest's own, big-endian; the function names are the\n")
        append("    recompiled `sub_XXXXXXXX`, which is what a dump of the same address shows.\n")

        if (savedTo.isNotEmpty()) {
            append("\nFILES (this report, and the raw capture beside it)\n  ").append(savedTo).append('\n')
        }
    }

    // ---- values, and what moved ---------------------------------------------

    /** One pick's value, and how it changed since the previous capture. */
    private fun valueLine(pick: Pick): String {
        val base = windowBase(pick.address)
        val at = String.format(Locale.US, "float +0x%02X", ((pick.address - base) / 4).toInt() * 4)
        val now = pick.now
        if (now == null) return "$at: not read (the dump request timed out)"
        val before = pick.before
        if (before == null) return String.format(Locale.US, "%s: %.4f", at, now)
        val delta = pick.delta
        return if (delta != null && abs(delta) > 1e-6) {
            String.format(Locale.US, "%s: %.4f -> %.4f   delta %s", at, before, now, radians(delta))
        } else {
            String.format(Locale.US, "%s: %.4f (unchanged)", at, now)
        }
    }

    /** What a candidate's change means for the question being asked. */
    fun verdict(pick: Pick, mode: Mode, compared: Boolean): String {
        val flip = pick.delta != null && halfTurn(pick.delta)
        val moved = pick.delta != null && abs(pick.delta) > 0.5
        return when (mode) {
            Mode.ORIENTATION -> when {
                flip -> "a half turn: this is the body heading"
                pick.changed && moved ->
                    String.format(
                        Locale.US,
                        "moved %.2f rad \u2014 likely a turn; confirm with a second capture",
                        abs(pick.delta!!),
                    )
                landmark(pick.now) || landmark(pick.before) ->
                    "reads like an angle on its own \u2014 turn the player 180\u00b0 and capture again"
                !compared -> "turn the player 180\u00b0 and capture again: the heading should flip"
                else -> "steady across the two captures: less likely to be the heading"
            }
            Mode.POSSESSION -> when {
                pick.before != null && pick.now != null &&
                    possessionLike(pick.before, pick.now) && pick.changed ->
                    "0/1-style change: looks like possession or ball control"
                pick.changed -> "changed between the captures: watch it when the ball changes hands"
                !compared -> "capture again with the other team in possession to compare"
                else -> "steady across the captures: less likely to be possession"
            }
            Mode.GENERIC -> when {
                pick.changed -> "changed between the captures: a candidate for the value you want"
                !compared -> "run the capture again after a different action to compare"
                else -> "steady across the captures: less likely to be the value"
            }
        }
    }

    /** `3.1416` and `180.0 deg`, the two ways a heading is written in the docs. */
    private fun radians(value: Double): String =
        String.format(Locale.US, "%.4f rad (%.1f deg)", value, Math.toDegrees(value))

    /**
     * The floats in the window, four a line, with the word the fault named
     * marked `*`: that is the "nearby values" the reader wants beside an
     * address, in the guest's own big-endian order.
     */
    private fun StringBuilder.values(address: Long, bytes: ByteArray?) {
        val base = windowBase(address)
        if (bytes == null) {
            append("     floats: not read (the dump request timed out)\n")
            return
        }
        val all = floats(bytes)
        if (all.isEmpty()) {
            append("     floats: none read\n")
            return
        }
        val marked = ((address - base) / 4).toInt()
        for (at in all.indices step 4) {
            append(String.format(Locale.US, "     floats +0x%02X (0x%08X):", at * 4, base + at * 4))
            for (slot in at until minOf(at + 4, all.size)) {
                val value = all[slot]
                val shown = if (value.isNaN() || value.isInfinite()) "-" else String.format(Locale.US, "%.4f", value)
                append(' ').append(shown)
                if (slot == marked) append('*')
            }
            append('\n')
        }
        val angle = all.withIndex()
            .filter { !it.value.isNaN() && !it.value.isInfinite() }
            .firstOrNull { landmark(it.value) }
        if (angle != null) {
            append(
                String.format(
                    Locale.US, "     angle-like: +0x%02X reads %s\n",
                    angle.index * 4, radians(angle.value.toDouble()),
                ),
            )
        }
    }

    /**
     * The line for what changed at this address since the previous capture, and
     * a hint when the change is a half turn. Null when there is nothing to
     * compare or nothing moved.
     */
    private fun change(
        address: Long,
        before: ByteArray?,
        now: ByteArray?,
    ): Pair<String, String?>? {
        if (now == null) return null
        if (before == null) return null
        val base = windowBase(address)
        val old = floats(before)
        val fresh = floats(now)
        if (old.size != fresh.size || old.isEmpty()) return null
        var bestAt = -1
        var best = 0.0
        for (at in old.indices) {
            val a = old[at]
            val b = fresh[at]
            if (a.isNaN() || b.isNaN() || a.isInfinite() || b.isInfinite()) continue
            val delta = (b - a).toDouble()
            if (abs(delta) > abs(best)) {
                best = delta
                bestAt = at
            }
        }
        if (bestAt < 0 || abs(best) < 1e-6) return null
        val line = String.format(
            Locale.US,
            "changed: +0x%02X (0x%08X)  %.4f -> %.4f  delta %s",
            bestAt * 4, base + bestAt * 4, old[bestAt], fresh[bestAt], radians(best),
        )
        val hint = if (halfTurn(best)) {
            "  ^ a half turn: this is the shape of a body heading" +
                (if (landmark(old[bestAt])) " (and it reads like an angle on its own)" else "")
        } else {
            null
        }
        return line to hint
    }

    private const val PICKS = 3
    private const val TOP_FUNCTIONS = 8
    private const val TOP_ADDRESSES = 6
}

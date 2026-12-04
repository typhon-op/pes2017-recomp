package com.pes2017.recomp

import java.io.File
import java.util.Locale

/**
 * A reusable investigation: which parts of the game's memory to watch, and what
 * kind of change answers the question. The heading and possession questions
 * this tool started with are just the first three profiles; the rest are made
 * from the pause menu, so a new value can be hunted without rebuilding the app
 * or writing a script.
 *
 * The two halves of a profile are deliberately separate:
 *
 * * [Range] is mechanical -- an address and a size, exactly what the runtime's
 *   `files/watch_guest` request takes.
 * * [WatchReport.Mode] is only a ranking hint. It never changes which bytes are
 *   captured, just which change the Top Picks lead with (an angle flip, a 0/1
 *   toggle, or any change at all).
 *
 * [History] is the third piece: the candidate values kept from capture to
 * capture, so a value's behaviour over several actions is visible in the report
 * rather than only the last two runs. Everything here is plain text so a person
 * (and a test) can read it.
 */
object Investigation {

    /** A watched block: the start address, and its size in 4 KB pages. */
    data class Range(val address: Long, val pages: Int) {
        fun detail(): String = String.format(Locale.US, "0x%08X \u00b7 %d KB", address, pages * 4)

        /** The line the runtime's watcher parses (`%llx %llx`). */
        fun request(): String = String.format(Locale.US, "%08X %X\n", address, pages)

        /** `address:KB`, the same shape [parseRanges] reads back. */
        fun line(): String = String.format(Locale.US, "%08X:%d", address, pages * 4)
    }

    /** One investigation, as the menu and the report see it. */
    data class Profile(
        val id: String,
        val name: String,
        val mode: WatchReport.Mode,
        val ranges: List<Range>,
        /** A profile the player made, so it can be deleted; the built-ins cannot. */
        val custom: Boolean = false,
    ) {
        /** `0x91BC0000 · 256 KB -> 0x91A00000 · 4 MB -> ...`. */
        fun summary(): String = ranges.joinToString(" -> ") { it.detail() }

        fun line(): String = String.format(
            Locale.US, "%s|%s|%s|%s",
            id, name, modeName(mode), ranges.joinToString(",") { it.line() },
        )
    }

    /**
     * The ranges the original heading work arrived at
     * (`docs/handoff-pes17-heading.md`: `0x91BCC9D8` and `0x91BF5418` sit in the
     * first), then two wider guesses. Every profile starts from these and can
     * be given its own.
     */
    val DEFAULT_RANGES: List<Range> = listOf(
        Range(0x91BC0000L, 64),    // 256 KB
        Range(0x91A00000L, 1024),  // 4 MB
        Range(0x84100000L, 256),   // 1 MB
    )

    /** The questions this tool shipped with, now profiles like any other. */
    val BUILT_IN: List<Profile> = listOf(
        Profile("facing", "Player facing / turning", WatchReport.Mode.ORIENTATION, DEFAULT_RANGES),
        Profile("possession", "Possession / ball control", WatchReport.Mode.POSSESSION, DEFAULT_RANGES),
        Profile("generic", "Unknown value (any change)", WatchReport.Mode.GENERIC, DEFAULT_RANGES),
    )

    // ---- profiles on disk ----------------------------------------------------

    private const val PROFILES = "investigation-profiles.txt"

    fun profilesFile(folder: File): File = File(folder, PROFILES)

    /** The built-ins, then whatever the player saved. Never fails: a bad file is skipped. */
    fun load(file: File): List<Profile> {
        val saved = ArrayList<Profile>()
        try {
            if (file.isFile) {
                for (line in file.readLines()) {
                    if (line.isBlank() || line.startsWith("#")) continue
                    val parts = line.split("|")
                    if (parts.size < 4) continue
                    val id = parts[0].trim()
                    val name = parts[1].trim().take(48)
                    val ranges = parseRanges(parts[3]) ?: continue
                    if (id.isEmpty() || name.isEmpty()) continue
                    if (BUILT_IN.any { it.id == id }) continue
                    saved += Profile(id, name, modeOf(parts[2]), ranges, custom = true)
                }
            }
        } catch (_: Exception) {
            // A file that cannot be read leaves the built-ins, which always work.
        }
        return BUILT_IN + saved
    }

    /** Saves the custom profiles only: the built-ins are code, not data. */
    fun save(file: File, profiles: List<Profile>) {
        val text = buildString {
            append("# investigations saved by the pause menu tool\n")
            append("# id|name|kind|address:pages,...\n")
            for (profile in profiles) if (profile.custom) append(profile.line()).append('\n')
        }
        try {
            file.parentFile?.mkdirs()
            file.writeText(text)
        } catch (_: Exception) {
            // The profile stays in memory for this run; the report still works.
        }
    }

    /** An id a custom profile can keep, even after another one is deleted. */
    fun newId(existing: List<Profile>): String {
        var n = existing.count { it.custom } + 1
        while (existing.any { it.id == "custom-$n" }) n++
        return "custom-$n"
    }

    // ---- parsing -------------------------------------------------------------

    fun modeName(mode: WatchReport.Mode): String = when (mode) {
        WatchReport.Mode.ORIENTATION -> "facing"
        WatchReport.Mode.POSSESSION -> "possession"
        WatchReport.Mode.GENERIC -> "generic"
    }

    fun modeOf(name: String): WatchReport.Mode = when (name.trim().lowercase(Locale.US)) {
        "facing", "orientation", "angle", "heading" -> WatchReport.Mode.ORIENTATION
        "possession", "ball", "control", "flag" -> WatchReport.Mode.POSSESSION
        else -> WatchReport.Mode.GENERIC
    }

    /**
     * `0x91BC0000:256; 0x91A00000 4096` -> ranges, or null when anything in the
     * text cannot be watched. Null rather than a partial list: a silently
     * dropped range would produce a confident report about the wrong memory.
     */
    fun parseRanges(text: String): List<Range>? {
        val ranges = ArrayList<Range>()
        for (piece in text.split(';', ',', '\n')) {
            val cleaned = piece.trim()
            if (cleaned.isEmpty()) continue
            val match = RANGE.find(cleaned) ?: return null
            val address = match.groupValues[1].toLongOrNull(16) ?: return null
            val kb = match.groupValues[2].toIntOrNull() ?: return null
            if (kb < 1 || kb > 64 * 1024) return null
            if (address < 0x80000000L || address >= 0xA0000000L) return null
            val pages = (kb * 1024 + 4095) / 4096
            if (address + pages * 4096L > 0xA0000000L) return null
            ranges += Range(address and 0xFFFFF000L, pages)
            if (ranges.size > 8) return null
        }
        return ranges.ifEmpty { null }
    }

    private val RANGE = Regex("""^(?:0[xX])?([0-9a-fA-F]{1,8})\s*[:, ]\s*(\d{1,6})$""")

    // ---- history -------------------------------------------------------------

    /**
     * The values each capture saw at its own top candidates, one line per
     * capture. It is what makes a value's behaviour visible over several
     * actions ("0.12, 3.26, 0.12") rather than only the last comparison, and it
     * lives beside the reports as text.
     */
    object History {

        data class Entry(
            val number: Int,
            /** What the player did between this capture and the previous one. */
            val action: String,
            val values: List<Pair<Long, Float?>>,
        )

        /** The capture number the next one should use. */
        fun nextNumber(text: String): Int =
            (parse(text).lastOrNull()?.number ?: 0) + 1

        /** The last [KEEP] entries plus [entry], as the file's text. */
        fun append(text: String, entry: Entry): String {
            val entries = (parse(text) + entry).takeLast(KEEP)
            return buildString {
                append("# candidate values, one line per capture (number|action|address=value;...)\n")
                for (each in entries) {
                    append(each.number).append('|').append(clean(each.action)).append('|')
                    append(
                        each.values.joinToString(";") { (address, value) ->
                            String.format(
                                Locale.US, "%08X=%s", address,
                                value?.let { String.format(Locale.US, "%.5f", it) } ?: "",
                            )
                        },
                    )
                    append('\n')
                }
            }
        }

        fun parse(text: String): List<Entry> {
            val entries = ArrayList<Entry>()
            for (line in text.lineSequence()) {
                if (line.isBlank() || line.startsWith("#")) continue
                val parts = line.split("|")
                if (parts.size < 3) continue
                val number = parts[0].trim().toIntOrNull() ?: continue
                val values = parts[2].split(';').mapNotNull { piece ->
                    val at = piece.trim().indexOf('=')
                    if (at <= 0) return@mapNotNull null
                    val address = piece.substring(0, at).trim().removePrefix("0x").toLongOrNull(16)
                        ?: return@mapNotNull null
                    val value = piece.substring(at + 1).trim().toFloatOrNull()
                    address to value
                }
                entries += Entry(number, parts[1].trim(), values)
            }
            return entries
        }

        /**
         * `VALUE HISTORY` lines for [addresses], one block each, oldest line
         * first, with the change from the previous capture beside each value.
         * Empty when there is nothing to show, so a first capture adds no noise.
         */
        fun render(text: String, addresses: List<Long>, limit: Int = 4): List<String> {
            val entries = parse(text).takeLast(limit)
            if (entries.isEmpty() || addresses.isEmpty()) return emptyList()
            val lines = ArrayList<String>()
            lines += "VALUE HISTORY (this profile's captures)"
            for (address in addresses) {
                val column = entries.map { entry ->
                    entry to entry.values.firstOrNull { it.first == address }?.second
                }
                if (column.all { it.second == null }) continue
                lines += String.format(Locale.US, "  0x%08X", address)
                var previous: Float? = null
                for ((entry, value) in column) {
                    val shown = value?.let { String.format(Locale.US, "%.4f", it) } ?: "not read"
                    val delta = if (value != null && previous != null) value - previous!! else null
                    val note = if (delta != null && kotlin.math.abs(delta) > 1e-6) {
                        String.format(Locale.US, "   change %+.4f", delta)
                    } else {
                        ""
                    }
                    lines += String.format(
                        Locale.US, "    capture %d  %-20s %s%s",
                        entry.number, entry.action.take(20), shown, note,
                    )
                    if (value != null) previous = value
                }
            }
            return lines
        }

        /** A `|` would break the line's shape, so it is folded to `/`. */
        private fun clean(action: String): String =
            action.replace('|', '/').replace('\n', ' ').trim().take(40)

        private const val KEEP = 20
    }
}

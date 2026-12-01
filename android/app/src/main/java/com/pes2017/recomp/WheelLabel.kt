package com.pes2017.recomp

/**
 * The words drawn inside one sector of a skill wheel.
 *
 * The wheel used to draw [SkillCatalog.short] -- the eight-character code for
 * the debug list -- so a thumb rolling over it read "ROUL-U" where the skill
 * picker says "Roulette Up". A sector now carries the same name the picker
 * shows; this only wraps it into the wedge, where a line cannot run past the
 * ring.
 *
 * Pure, so [WheelLabelTest] can check every label in the catalogue: the words
 * are never shortened, never replaced by a number, and always come back in
 * order when the lines are joined again.
 */
object WheelLabel {

    /** The longest line a sector's radius comfortably holds at the wheel's text size. */
    const val MAX_LINE = 12

    /** At most this many lines: more would run into the ring's rim. */
    const val MAX_LINES = 3

    /**
     * [label] split on spaces into as few lines as fit [MAX_LINE], balanced so
     * the top and bottom lines are about the same width. A single word longer
     * than [MAX_LINE] stays whole rather than being cut: a truncated skill name
     * is the generic label this feature exists to remove.
     */
    fun lines(label: String): List<String> {
        val words = label.trim().split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        if (label.trim().length <= MAX_LINE) return listOf(label.trim())

        // Greedy, then rebalance the last line: a 15-character name reads
        // better as "Double Touch" / "Up" than as "Double Touch Up" clipped.
        val lines = ArrayList<String>()
        var current = StringBuilder()
        for (word in words) {
            if (current.isNotEmpty() && current.length + 1 + word.length > MAX_LINE) {
                lines += current.toString()
                current = StringBuilder()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(word)
        }
        if (current.isNotEmpty()) lines += current.toString()

        // Move trailing words down while the line above is longer than the one
        // below and the line below can still take one.
        var i = 0
        while (i < lines.size - 1) {
            val above = lines[i].split(' ')
            val below = lines[i + 1]
            if (above.size > 1) {
                val moved = above.last()
                if (below.length + 1 + moved.length <= MAX_LINE) {
                    lines[i] = above.dropLast(1).joinToString(" ")
                    lines[i + 1] = "$moved $below"
                    continue
                }
            }
            i++
        }
        return if (lines.size <= MAX_LINES) lines else listOf(label.trim())
    }
}

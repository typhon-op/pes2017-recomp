package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The investigation profiles and their history are what make the tool reusable
 * without a rebuild, so the parsing, the persistence round trip and the
 * history's delta lines are pinned here.
 */
class InvestigationTest {

    @Test
    fun `ranges parse in the shapes the menu asks for`() {
        val one = Investigation.parseRanges("0x91BC0000:256")
        assertEquals(listOf(Investigation.Range(0x91BC0000L, 64)), one)
        val two = Investigation.parseRanges("0x91BC0000 4096; 0x91A00000:1024")
        assertEquals(listOf(Investigation.Range(0x91BC0000L, 1024), Investigation.Range(0x91A00000L, 256)), two)
    }

    @Test
    fun `a range outside the bank is refused, not dropped`() {
        assertEquals(null, Investigation.parseRanges("0xE0000000:256"))
        assertEquals(null, Investigation.parseRanges("0x91BC0000:0"))
        assertEquals(null, Investigation.parseRanges("nothing"))
        assertEquals(null, Investigation.parseRanges("0x91BC0000:256; junk"))
        assertEquals(null, Investigation.parseRanges(""))
    }

    @Test
    fun `a profile a person made survives a save and a load`() {
        val file = File.createTempFile("investigation", ".txt")
        try {
            val made = Investigation.Profile(
                id = "custom-1",
                name = "Stamina",
                mode = WatchReport.Mode.GENERIC,
                ranges = listOf(Investigation.Range(0x91BC0000L, 64)),
                custom = true,
            )
            Investigation.save(file, Investigation.BUILT_IN + made)
            val loaded = Investigation.load(file)
            assertEquals(Investigation.BUILT_IN.size + 1, loaded.size)
            val back = loaded.last()
            assertEquals("Stamina", back.name)
            assertEquals(WatchReport.Mode.GENERIC, back.mode)
            assertEquals(made.ranges, back.ranges)
            assertTrue(back.custom)
            // Built-ins are never written to the file, so deleting one cannot happen.
            assertFalse(file.readText().contains("facing|"))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `ids stay unique after a deletion`() {
        val existing = listOf(
            Investigation.Profile("facing", "Facing", WatchReport.Mode.ORIENTATION, Investigation.DEFAULT_RANGES),
            Investigation.Profile("custom-1", "One", WatchReport.Mode.GENERIC, Investigation.DEFAULT_RANGES, true),
        )
        assertEquals("custom-2", Investigation.newId(existing))
    }

    @Test
    fun `history keeps captures and shows the change from the previous one`() {
        var text = ""
        text = Investigation.History.append(
            text,
            Investigation.History.Entry(1, "facing north", listOf(0x91BCC9E4L to 0.12f, 0x91BF5418L to 2.5f)),
        )
        text = Investigation.History.append(
            text,
            Investigation.History.Entry(2, "turned around", listOf(0x91BCC9E4L to 3.26f, 0x91BF5418L to 2.5f)),
        )
        assertEquals(3, Investigation.History.nextNumber(text))
        val lines = Investigation.History.render(text, listOf(0x91BCC9E4L, 0x91BF5418L))
        assertTrue(lines.first().contains("VALUE HISTORY"))
        assertTrue(lines.any { it.contains("0x91BCC9E4") })
        assertTrue(lines.any { it.contains("3.2600") && it.contains("+3.1400") })
        // An unchanged address reports no delta note.
        assertTrue(lines.any { it.contains("2.5000") && !it.contains("change") })
    }

    @Test
    fun `an empty history adds nothing to a first capture`() {
        assertEquals(emptyList<String>(), Investigation.History.render("", listOf(0x91BCC9E4L)))
        assertEquals(1, Investigation.History.nextNumber(""))
    }

    @Test
    fun `generic mode ranks any change above a steady but hot address`() {
        val hot = 0x91B00000L
        val changed = 0x91BCC9C0L
        val tally = WatchReport.tally(
            listOf(
                WatchReport.Fault(0, hot, "sub_82810000"),
                WatchReport.Fault(1, hot, "sub_82810000"),
                WatchReport.Fault(2, hot, "sub_82810000"),
                WatchReport.Fault(3, changed, "sub_828EB178"),
            ),
        )
        val picks = WatchReport.picks(
            tally,
            mapOf(hot to window(7f), changed to window(4f)),
            mapOf(hot to window(7f), changed to window(5.5f)),
            WatchReport.Mode.GENERIC,
        )
        assertEquals(changed, picks.first().address)
        assertTrue(WatchReport.verdict(picks.first(), WatchReport.Mode.GENERIC, true).contains("candidate"))
    }

    @Test
    fun `the report carries the profile, the action and the history block`() {
        val address = 0x91BCC9E4L
        val tally = WatchReport.tally(listOf(WatchReport.Fault(0, address, "sub_828EB178")))
        val text = WatchReport.text(
            title = "PES 2017 recomp · state capture",
            header = "2026-12-04 · build test",
            rangeStart = 0x91BC0000L,
            pages = 64,
            seconds = 5.0,
            tally = tally,
            baseline = mapOf(address to window(0f)),
            windows = mapOf(address to window(3.14f)),
            savedTo = "/tmp/results-1.txt",
            mode = WatchReport.Mode.GENERIC,
            profileName = "Stamina",
            action = "sprinted",
            history = listOf("VALUE HISTORY (this profile's captures)", "  0x91BCC9E4"),
        )
        assertTrue(text, text.contains("profile: Stamina"))
        assertTrue(text, text.contains("action: sprinted"))
        assertTrue(text, text.contains("VALUE HISTORY"))
        assertTrue(text, text.indexOf("VALUE HISTORY") < text.indexOf("TOP ADDRESSES"))
    }

    private fun window(value: Float, at: Int = 0): ByteArray {
        val buffer = ByteBuffer.allocate(WatchReport.WINDOW).order(ByteOrder.BIG_ENDIAN)
        buffer.putFloat(at, value)
        return buffer.array()
    }

    @Test
    fun `the built-in questions are profiles, not special cases`() {
        val ids = Investigation.BUILT_IN.map { it.id }
        assertEquals(listOf("facing", "possession", "generic"), ids)
        assertNotNull(Investigation.BUILT_IN.first { it.id == "facing" }.ranges.first())
        assertFalse(Investigation.BUILT_IN.any { it.custom })
    }
}

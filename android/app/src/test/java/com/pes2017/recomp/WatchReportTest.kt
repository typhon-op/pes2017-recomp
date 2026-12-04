package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The state-capture report is the whole point of the tool, so its parse, its
 * ranking and its half-turn comparison are pinned here: a log line that the
 * runtime prints one way must keep reading the same way after a change to the
 * formatter, and the Top Picks must keep putting the answer first.
 */
class WatchReportTest {

    /** Two faults, both into the same 64-byte block, from the same function. */
    private val log = """
        [T] ---- debugwatch: write #0 to 0x7a1b2c3d40 (physical 11BCC9E4) (14 frames) ----
        [T]  #00 sub_828EB178+0x1a4 (libpes17.so)
        [T]  #01 sub_828EA210+0x88 (libpes17.so)
        [T] --------------------------------
        [T] ---- debugwatch: write #1 to 0x7a1b2c3d44 (physical 11BCC9E4) (14 frames) ----
        [T]  #00 libpes17.so+0x1a2b3c
        [T]  #01 sub_828EB178+0x1b0 (libpes17.so)
        [T] --------------------------------
    """.trimIndent()

    @Test
    fun `a fault reads as the bank address and the function that stored`() {
        val faults = WatchReport.parse(log)
        assertEquals(2, faults.size)
        // The cached window's name for the bank byte the watch printed.
        assertEquals(0x91BCC9E4L, faults[0].guest)
        assertEquals(0x91BCC9E4L, faults[1].guest)
        // The first recompiled frame is the store's own function; a helper
        // above it (here an unsymbolised frame) is not.
        assertEquals("sub_828EB178", faults[0].function)
        assertEquals("sub_828EB178", faults[1].function)
    }

    @Test
    fun `the ranking is by writes, with the writer named per address`() {
        val tally = WatchReport.tally(WatchReport.parse(log))
        assertEquals(2, tally.faults)
        assertEquals(listOf("sub_828EB178" to 2), tally.functions)
        assertEquals(listOf(0x91BCC9E4L to 2), tally.addresses)
        assertEquals("sub_828EB178", tally.writers[0x91BCC9E4L])
        assertEquals(0, tally.unnamed)
    }

    @Test
    fun `a log with no fault is an empty report, not a crash`() {
        val tally = WatchReport.tally(WatchReport.parse("[i] android: files /data\n"))
        assertEquals(0, tally.faults)
        assertTrue(WatchReport.glance(tally, emptyMap(), emptyMap()).single().contains("no write"))
    }

    @Test
    fun `the window is the 64 bytes a dump_guest request can name`() {
        assertEquals(0x91BCC9C0L, WatchReport.windowBase(0x91BCC9E4L))
        assertEquals(0x91BCC9C0L, WatchReport.windowBase(0x91BCC9C0L))
    }

    @Test
    fun `a half turn between two captures leads the top picks`() {
        // The heading sits at +0x20 in the block: 0.0 facing one way, pi the other.
        val address = 0x91BCC9C0L + 0x20
        val before = window(0f, at = 0x20)
        val after = window(Math.PI.toFloat(), at = 0x20)
        val tally = WatchReport.tally(listOf(WatchReport.Fault(0, address, "sub_828EB178")))
        val glance = WatchReport.glance(tally, mapOf(address to before), mapOf(address to after))
        assertEquals(3, glance.size)
        assertTrue(glance[0], glance[0].contains("0x91BCC9E0"))
        assertTrue(glance[0], glance[0].contains("sub_828EB178"))
        assertTrue(glance[1], glance[1].contains("delta 3.1416"))
        assertTrue(glance[2], glance[2].contains("half turn"))
    }

    @Test
    fun `a hot but steady address ranks below a value that moved`() {
        val cold = 0x91B00000L
        val heading = 0x91BCC9C0L
        val tally = WatchReport.tally(
            listOf(
                WatchReport.Fault(0, cold, "sub_82810000"),
                WatchReport.Fault(1, cold, "sub_82810000"),
                WatchReport.Fault(2, cold, "sub_82810000"),
                WatchReport.Fault(3, heading, "sub_828EB178"),
            ),
        )
        val picks = WatchReport.picks(
            tally,
            mapOf(cold to window(1f), heading to window(0f)),
            mapOf(cold to window(1f), heading to window(Math.PI.toFloat())),
            WatchReport.Mode.ORIENTATION,
        )
        assertEquals(heading, picks.first().address)
        assertTrue(picks.first().changed)
    }

    @Test
    fun `possession mode ranks a 0 or 1 change over an angle`() {
        val flag = 0x91C00000L
        val angle = 0x91BCC9C0L
        val tally = WatchReport.tally(
            listOf(
                WatchReport.Fault(0, angle, "sub_828EB178"),
                WatchReport.Fault(1, flag, "sub_82800010"),
            ),
        )
        val picks = WatchReport.picks(
            tally,
            mapOf(angle to window(0f), flag to window(0f)),
            mapOf(angle to window(Math.PI.toFloat()), flag to window(1f)),
            WatchReport.Mode.POSSESSION,
        )
        assertEquals(
            picks.joinToString { "${it.address.toString(16)}:${it.score}:${it.before}->${it.now}" },
            flag,
            picks.first().address,
        )
        assertTrue(WatchReport.verdict(picks.first(), WatchReport.Mode.POSSESSION, true).contains("0/1"))
    }

    @Test
    fun `top picks never grows past three candidates`() {
        val faults = (0 until 10).map { WatchReport.Fault(it, 0x91BCC900L + it * 4, "sub_828EB178") }
        val tally = WatchReport.tally(faults)
        val lines = WatchReport.topPicks(tally, emptyMap(), emptyMap(), WatchReport.Mode.ORIENTATION)
        assertEquals(1 + 3 * 3, lines.size)
        assertTrue(lines.first().contains("TOP PICKS"))
    }

    @Test
    fun `a custom range is refused when it leaves the bank`() {
        assertEquals(0x91BC0000L, StateCapture.parseHex("0x91BC0000"))
        assertEquals(0x91BC0000L, StateCapture.parseHex("91BC0000"))
        assertEquals(256, StateCapture.custom("0x91BC0000", "256")?.pages?.times(4))
        assertEquals(null, StateCapture.custom("0xE0000000", "256"))
        assertEquals(null, StateCapture.custom("0x91BC0000", "0"))
        assertEquals(null, StateCapture.custom("not hex", "256"))
    }

    @Test
    fun `the report leads with the picks and names the file it was saved to`() {
        val address = 0x91BCC9E4L
        val tally = WatchReport.tally(WatchReport.parse(log))
        val text = WatchReport.text(
            title = "PES 2017 recomp · state capture",
            header = "2026-12-04 · build test",
            rangeStart = 0x91BC0000L,
            pages = 64,
            seconds = 12.5,
            tally = tally,
            baseline = mapOf(address to window(0f)),
            windows = mapOf(address to window(Math.PI.toFloat())),
            savedTo = "/storage/emulated/0/pes17dumps/pes17-tool/results-1.txt",
            mode = WatchReport.Mode.ORIENTATION,
            ranges = "auto: Heading candidates · 0x91BC0000 · 64 pages · 256 KB",
        )
        assertTrue(text, text.contains("0x91BCC9E4"))
        assertTrue(text, text.contains("sub_828EB178"))
        assertTrue(text, text.contains("half turn"))
        assertTrue(text, text.contains("results-1.txt"))
        assertTrue(text, text.contains("64 pages (256 KB)"))
        // The picks are above the tables, not buried under them.
        assertTrue(text, text.indexOf("TOP PICKS") < text.indexOf("TOP ADDRESSES"))
        assertTrue(text, text.contains("capture 2"))
    }

    /** A 64-byte window, zero but for one big-endian float at byte [at]. */
    private fun window(value: Float, at: Int = 0): ByteArray {
        val buffer = ByteBuffer.allocate(WatchReport.WINDOW).order(ByteOrder.BIG_ENDIAN)
        buffer.putFloat(at, value)
        return buffer.array()
    }
}

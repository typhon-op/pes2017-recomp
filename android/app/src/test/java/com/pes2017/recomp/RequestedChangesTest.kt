package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The 2026-12-12 request, pinned where it can be pinned without a phone: the
 * menu rows that were removed, the two radio groups, the sprint glow list on
 * the left stick page, the driver page's two buttons, the pad's menu row and
 * the JCK removal.
 */
class RequestedChangesTest {

    private val res: File = listOf(
        File("src/main/res"),
        File("android/app/src/main/res"),
    ).firstOrNull { it.isDirectory } ?: error("cannot find res")

    private fun layout(name: String): String = File(res, "layout/$name").readText()

    @Test
    fun crowdAndTemperatureAreRadioGroups() {
        val text = layout("activity_settings.xml")
        for (group in listOf("crowd_level", "temperature_limit")) {
            assertTrue("no @+id/$group", text.contains("@+id/$group"))
        }
        assertTrue(text.contains("android:id=\"@+id/crowd_full\""))
        assertTrue(text.contains("android:id=\"@+id/temp_38\""))
        // The old button rows are gone.
        assertTrue(!text.contains("style=\"@style/TabEntry\"\n                            android:layout_width=\"0dp\"\n                            android:layout_weight=\"1\"\n                            android:text=\"@string/image_crowd_full\""))
    }

    @Test
    fun theLeftStickPageHasTheSprintGlowList() {
        val text = layout("activity_left_stick.xml")
        assertTrue("no glow list", text.contains("@+id/left_stick_glow\""))
        assertTrue("no glow dot", text.contains("@+id/left_stick_glow_dot"))
        // It sits below the sprint ring's own hint.
        val sprint = text.indexOf("@string/left_stick_sprint_hint")
        val glow = text.indexOf("@+id/left_stick_glow\"")
        assertTrue("the glow list is not below the sprint ring", sprint in 0 until glow)
    }

    @Test
    fun theDriverPagePutsBothButtonsOnOneLineInOneColour() {
        val text = layout("activity_driver.xml")
        val download = text.indexOf("@+id/driver_download")
        val import = text.indexOf("@+id/driver_import")
        val catalogue = text.indexOf("@+id/driver_catalogue")
        assertTrue("the order changed", download in 0 until import && import < catalogue)
        val importBlock = text.substring(import, text.indexOf("/>", import))
        assertTrue("Import is not the Download colour", importBlock.contains("@drawable/bg_crystal_download"))
        val catalogueBlock = text.substring(catalogue, text.indexOf("/>", catalogue))
        assertTrue("the catalogue is not below the pair", catalogueBlock.contains("layout_marginTop=\"12dp\""))
    }

    @Test
    fun thePadNoLongerCarriesJck() {
        val pad = ControlLayout.defaults(800f, 360f)
        assertNull("JCK is still on the pad", pad.find("jockey"))
    }

    @Test
    fun setPieceMatchesSelectAndSitsLeftOfStart() {
        val pad = ControlLayout.defaults(800f, 360f)
        val setPiece = pad.find(SetPieceWheel.TOGGLE)
        val start = pad.find("start")
        val select = pad.find("back")
        assertNotNull("no SET PIECE", setPiece)
        assertNotNull("no START", start)
        assertNotNull("no SELECT", select)
        assertEquals("SET PIECE is not SELECT's size", select!!.sizeDp, setPiece!!.sizeDp, 0.01f)
        assertEquals("SET PIECE is not on START's row", start!!.yFrac, setPiece.yFrac, 0.01f)
        // Immediately to the left: one size and a small gap, never a gap that
        // reads as another column.
        val gapDp = (start.xFrac - setPiece.xFrac) * 800f - setPiece.sizeDp
        assertTrue("SET PIECE is not next to START (gap $gapDp dp)", gapDp in 0f..20f)
        assertTrue("SELECT is to the right of SET PIECE", select.xFrac < setPiece.xFrac)
    }

    @Test
    fun diagnosticsReportIsBounded() {
        val huge = "x".repeat(10 * 1024 * 1024)
        val bounded = Diagnostics.bounded(huge)
        assertTrue("the report is not bounded", bounded.length < huge.length)
        assertTrue(bounded.contains("report truncated"))
    }

    @Test
    fun theSprintGlowPaletteStillHasTenDistinctChoices() {
        assertEquals(10, SprintGlow.OPTIONS.size)
        assertEquals(10, SprintGlow.OPTIONS.map { it.id }.toSet().size)
        assertEquals(SprintGlow.DEFAULT, SprintGlow.normalize("no-such-colour"))
    }
}

package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P7-T01: the HUD's corners, sizes and solidity. */
class HudGeometryTest {

    @Test
    fun eachCornerMapsToItsOwnEdges() {
        val topStart = HudGeometry.placement(HudGeometry.TOP_START, HudGeometry.SIZE_NORMAL)
        assertTrue(topStart.top)
        assertTrue(topStart.start)

        val topEnd = HudGeometry.placement(HudGeometry.TOP_END, HudGeometry.SIZE_NORMAL)
        assertTrue(topEnd.top)
        assertFalse(topEnd.start)

        val bottomStart = HudGeometry.placement(HudGeometry.BOTTOM_START, HudGeometry.SIZE_NORMAL)
        assertFalse(bottomStart.top)
        assertTrue(bottomStart.start)

        val bottomEnd = HudGeometry.placement(HudGeometry.BOTTOM_END, HudGeometry.SIZE_NORMAL)
        assertFalse(bottomEnd.top)
        assertFalse(bottomEnd.start)
    }

    @Test
    fun aBiggerHudIsBiggerButKeepsItsCorner() {
        val small = HudGeometry.placement(HudGeometry.TOP_END, HudGeometry.SIZE_SMALL)
        val normal = HudGeometry.placement(HudGeometry.TOP_END, HudGeometry.SIZE_NORMAL)
        val large = HudGeometry.placement(HudGeometry.TOP_END, HudGeometry.SIZE_LARGE)
        assertTrue(small.textSize < normal.textSize)
        assertTrue(normal.textSize < large.textSize)
        // The corner is the position's business, never the size's.
        assertTrue(small.top && normal.top && large.top)
        assertFalse(small.start || normal.start || large.start)
    }

    @Test
    fun opacityIsClampedToWhatCanBeRead() {
        assertEquals(1f, HudGeometry.alpha(100))
        assertEquals(0.6f, HudGeometry.alpha(60))
        assertEquals("below the floor it is the floor", 0.4f, HudGeometry.alpha(5))
        assertEquals("above 100 it is 100", 1f, HudGeometry.alpha(300))
    }

    @Test
    fun anUnknownPositionOrSizeGetsTheDefaultRatherThanACrashedLayout() {
        val odd = HudGeometry.placement(99, 99)
        assertFalse(odd.top)
        assertFalse(odd.start)
        assertEquals(11f, odd.textSize, 0.01f)
    }
}

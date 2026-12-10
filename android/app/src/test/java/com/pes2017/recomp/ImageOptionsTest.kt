package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The IMAGE page's second half (P2-T02): which switches the vocabulary lands on,
 * and which choices are not offered because the runtime has nothing behind them.
 */
class ImageOptionsTest {

    @Test
    fun theFrameRateChoiceOffersHalfTheConsoleRateTheConsoleRateAndTheDoubledOne() {
        assertEquals(listOf(30, 60, 120), ImageOptions.FRAME_RATES.toList())
        assertTrue("30 is offered", ImageOptions.offersFrameRate(30))
        assertTrue("60 is offered", ImageOptions.offersFrameRate(60))
        // A11: above 60 the run leaves the display's blank and the title's own limiter
        // paces it, so 120 is a real option and not a number with nothing to cap.
        assertTrue("120 is offered", ImageOptions.offersFrameRate(120))
        assertFalse("45 is not on the page's list", ImageOptions.offersFrameRate(45))
        assertEquals(60, ImageOptions.TITLE_RATE)
        // 120 is above the console's pacing; 60 and 30 are not.
        assertFalse(ImageOptions.aboveConsoleRate(30))
        assertFalse(ImageOptions.aboveConsoleRate(60))
        assertTrue(ImageOptions.aboveConsoleRate(120))
    }

    @Test
    fun theShadowBufferIsOffWhenEitherWriterSaysSo() {
        // The default: shadows on, low-memory off, so PES17_NO_SHADOW is unset.
        assertFalse(ImageOptions.shadowsOff(lowMemory = false, shadows = true))
        // The new switch on its own.
        assertTrue(ImageOptions.shadowsOff(lowMemory = false, shadows = false))
        // Low-memory mode, which turned the buffer off before this switch existed.
        assertTrue(ImageOptions.shadowsOff(lowMemory = true, shadows = true))
        assertTrue(ImageOptions.shadowsOff(lowMemory = true, shadows = false))
    }

    @Test
    fun turningLowMemoryOffLeavesTheShadowSwitchWhereThePlayerPutIt() {
        // The point of the decoupling: low-memory on, player had turned shadows off.
        assertTrue(ImageOptions.shadowsOff(lowMemory = true, shadows = false))
        // Low-memory then turned off: the player's own choice still holds.
        assertTrue(ImageOptions.shadowsOff(lowMemory = false, shadows = false))
        // And a player who never touched it gets the buffer back.
        assertFalse(ImageOptions.shadowsOff(lowMemory = false, shadows = true))
    }

    @Test
    fun coolerModeIsInertUntilTheHeatRuleIsOn() {
        assertFalse(ImageOptions.coolerActive(heatScale = false, coolerBias = false))
        assertFalse(ImageOptions.coolerActive(heatScale = false, coolerBias = true))
        assertFalse(ImageOptions.coolerActive(heatScale = true, coolerBias = false))
        assertTrue(ImageOptions.coolerActive(heatScale = true, coolerBias = true))
    }
}

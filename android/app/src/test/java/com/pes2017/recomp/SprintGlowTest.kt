package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A13: the run's colour is one stored word, ten choices, and a lookup that never
 * fails. The property that matters most is that a phone which never opens the
 * setting draws exactly what it drew before.
 */
class SprintGlowTest {

    @Test
    fun thereAreTenColoursWithDistinctNames() {
        assertEquals(10, SprintGlow.OPTIONS.size)
        val ids = SprintGlow.OPTIONS.map { it.id }
        assertEquals("every name is distinct", ids.size, ids.toSet().size)
        assertEquals(SprintGlow.DEFAULT, ids.first())
    }

    @Test
    fun theDefaultIsTheColourEveryEarlierBuildDrew() {
        assertEquals(SprintGlow.DEFAULT, SprintGlow.normalize(null))
        assertEquals(SprintGlow.DEFAULT, SprintGlow.normalize(""))
        assertEquals(StickArt.SPRINT_GLOW, SprintGlow.color(null))
        // The shipped blue, byte for byte, so the halo is unchanged by default.
        assertEquals(0xFF3B82F6.toInt(), SprintGlow.color(SprintGlow.DEFAULT))
    }

    @Test
    fun anUnknownNameReadsAsTheDefaultRatherThanNoLight() {
        assertEquals(SprintGlow.DEFAULT, SprintGlow.normalize("chartreuse"))
        assertEquals(SprintGlow.color(SprintGlow.DEFAULT), SprintGlow.color("chartreuse"))
        assertEquals(SprintGlow.option(SprintGlow.DEFAULT).labelRes, SprintGlow.option("chartreuse").labelRes)
    }

    @Test
    fun everyChoiceIsAnOpaqueDistinctColourWithALabel() {
        val colours = SprintGlow.OPTIONS.map { it.color }
        assertEquals("no two choices share a colour", colours.size, colours.toSet().size)
        SprintGlow.OPTIONS.forEach { option ->
            assertEquals("${option.id} is opaque", 255, option.color ushr 24 and 0xFF)
            assertNotEquals("${option.id} has a label", 0, option.labelRes)
            assertEquals(option.color, SprintGlow.color(option.id))
        }
    }

    @Test
    fun theChoiceSurvivesAStoredRoundTrip() {
        // What the page writes is what the pad reads: normalize is the only reader.
        SprintGlow.OPTIONS.forEach { option ->
            val stored = SprintGlow.normalize(option.id)
            assertEquals(option.id, stored)
            assertTrue(SprintGlow.OPTIONS.any { it.id == stored })
        }
    }
}

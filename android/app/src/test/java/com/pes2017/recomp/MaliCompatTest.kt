package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The saved word behind `mali_compat_mode`.
 *
 * The real decision is the runtime's (runtime/gpu/vulkan/mali_compat.h, where it
 * is a pure function of the mode and the device's own BC/ASTC answers, checked by
 * tests/mali_compat_test.cpp). What is pinned here is the part the app owns: that
 * the menu offers exactly the three values the runtime parses, that a fresh
 * install is Auto, and that a stored value the build does not recognise -- an
 * older file, a hand edit, a truncated write -- never turns a workaround on.
 */
class MaliCompatTest {

    @Test
    fun theDefaultIsAuto() {
        assertEquals("auto", MaliCompat.DEFAULT)
        assertEquals("auto", MaliCompat.normalize(null))
        assertEquals("auto", MaliCompat.normalize(""))
    }

    @Test
    fun everyMenuChoiceIsOneTheRuntimeParses() {
        // "auto", "off" and "on" are the three words ParseMode in mali_compat.h
        // accepts; anything else it reads as Auto.
        assertEquals(listOf("auto", "off", "on"), MaliCompat.VALUES.toList())
        for (value in MaliCompat.VALUES) assertEquals(value, MaliCompat.normalize(value))
    }

    @Test
    fun anUnknownValueFallsBackToAutoAndNotToOn() {
        // The dangerous direction would be falling back to a mode that changes the
        // upload path; Auto is the one that only acts on a device that needs it.
        for (odd in listOf("On", "ON", "true", "1", "yes", "mali", "off ", " auto")) {
            assertEquals(odd, "auto", MaliCompat.normalize(odd))
        }
    }

    @Test
    fun offStaysOffAndOnStaysOn() {
        assertEquals("off", MaliCompat.normalize("off"))
        assertEquals("on", MaliCompat.normalize("on"))
        assertFalse(MaliCompat.VALUES.contains("OFF"))
        assertTrue(MaliCompat.VALUES.size == 3)
    }

    @Test
    fun theStatusRecordIsWhatTheRuntimeWrites() {
        // The exact text vk::mali::FormatStatus writes (tests/mali_compat_test.cpp
        // pins the C++ side of the same contract).
        val seen = MaliCompat.parseStatus(
            "mode=on\nactive=0\nreason=On, but this device samples BC or cannot sample ASTC 4x4; nothing applies\n",
        )!!
        assertEquals("on", seen.mode)
        assertFalse(seen.active)
        assertTrue(seen.reason.startsWith("On, but this device samples BC"))
    }

    @Test
    fun anActiveRecordIsActive() {
        val seen = MaliCompat.parseStatus(
            "mode=auto\nactive=1\nreason=Auto: Mali without BC sampling, ASTC 4x4 available\n",
        )!!
        assertEquals("auto", seen.mode)
        assertTrue(seen.active)
    }

    @Test
    fun aRecordThatCannotBeTrustedIsNoRecord() {
        // No record yet, a truncated write, a missing field, a mode this build does
        // not know: the page says "not known", it never guesses at an outcome.
        for (text in listOf(
            "",
            "mode=on\n",
            "active=1\n",
            "mode=on\nactive=yes\nreason=x\n",
            "mode=off\nactive=\nreason=x\n",
            "mode=sometimes\nactive=1\nreason=x\n",
            "\u0000\u0001garbage",
        )) {
            assertEquals(text, null, MaliCompat.parseStatus(text))
        }
    }

    @Test
    fun extraFieldsAndUnusualLineEndingsAreTolerated() {
        // A newer writer may add fields, and a file that went through a copy may
        // carry CRLF; neither may cost the page the facts it does understand.
        val seen = MaliCompat.parseStatus(
            "# written by vk::mali::Configure\r\nvendor=13B5\r\nmode=off\r\nactive=0\r\nreason=Off: the original upload path\r\n",
        )!!
        assertEquals("off", seen.mode)
        assertFalse(seen.active)
        assertEquals("Off: the original upload path", seen.reason)
    }
}

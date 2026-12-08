package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P6-T01: the shell migration seeds once and never overwrites. */
class ShellMigrationTest {

    @Test
    fun aFreshVersionPlansNothing() {
        val plan = ShellMigration.plan(
            shellVersion = ShellMigration.VERSION,
            hudSeeded = false,
            storedHudLevel = Prefs.HUD_NORMAL,
            profileId = "",
            overrides = "",
            matchedProfileId = "mali-g57",
        )
        assertFalse(plan.writes)
        assertNull(plan.hudLevel)
        assertNull(plan.profileId)
    }

    @Test
    fun theFirstRunSeedsTheHudFromTheOldKeys() {
        val plan = ShellMigration.plan(
            shellVersion = 0,
            hudSeeded = false,
            storedHudLevel = Prefs.HUD_MINIMAL,
            profileId = "",
            overrides = "",
            matchedProfileId = null,
        )
        assertEquals(Prefs.HUD_MINIMAL, plan.hudLevel)
        assertEquals(true, plan.hudVisible)
        assertNull("no profile matched, so none is pinned", plan.profileId)
    }

    @Test
    fun anHudThatIsOffStaysOff() {
        val plan = ShellMigration.plan(
            shellVersion = 0, hudSeeded = false, storedHudLevel = Prefs.HUD_OFF,
            profileId = "", overrides = "", matchedProfileId = null,
        )
        assertEquals(false, plan.hudVisible)
        assertEquals(Prefs.HUD_OFF, plan.hudLevel)
    }

    @Test
    fun aPlayerWhoAlreadyUsedTheHudPageIsNotOverwritten() {
        val plan = ShellMigration.plan(
            shellVersion = 0, hudSeeded = true, storedHudLevel = Prefs.HUD_COMPLETE,
            profileId = "", overrides = "", matchedProfileId = null,
        )
        assertNull("an existing shell value is the player's", plan.hudLevel)
        assertNull(plan.hudVisible)
    }

    @Test
    fun aChosenProfileOrAnOverrideIsNeverReseeded() {
        val chosen = ShellMigration.plan(
            shellVersion = 0, hudSeeded = true, storedHudLevel = Prefs.HUD_OFF,
            profileId = "generic", overrides = "", matchedProfileId = "mali-g57",
        )
        assertNull(chosen.profileId)

        val overridden = ShellMigration.plan(
            shellVersion = 0, hudSeeded = true, storedHudLevel = Prefs.HUD_OFF,
            profileId = "", overrides = "fps=30", matchedProfileId = "mali-g57",
        )
        assertNull("an override means automatic was already in use", overridden.profileId)
    }

    @Test
    fun anAutomaticPhoneGetsItsMatchPinned() {
        val plan = ShellMigration.plan(
            shellVersion = 0, hudSeeded = true, storedHudLevel = Prefs.HUD_OFF,
            profileId = "", overrides = "", matchedProfileId = "adreno-650",
        )
        assertEquals("adreno-650", plan.profileId)
        assertEquals("the plan only ever raises the version", ShellMigration.VERSION, plan.version)
    }

    @Test
    fun runningTwicePlansTheSameNothing() {
        val first = ShellMigration.plan(
            0, false, Prefs.HUD_NORMAL, "", "", "adreno-650",
        )
        assertTrue(first.writes)
        // The version is what the first run writes; a second run reads it back.
        val second = ShellMigration.plan(
            first.version, true, Prefs.HUD_NORMAL, "adreno-650", "", "adreno-650",
        )
        assertFalse(second.writes)
    }
}

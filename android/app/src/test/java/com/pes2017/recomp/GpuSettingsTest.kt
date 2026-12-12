package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The GPU page's pure side (P4-T02): the cycle, the stored form, the values. */
class GpuSettingsTest {

    @Test
    fun aFlagCyclesAutoOnOff() {
        var overrides = GpuProfiles.Overrides()
        // In force and on: the next choice is off, then AUTO again.
        val first = GpuSettings.next(GpuSettings.Field.MSAA, effective = 1)
        assertEquals(0, first)
        overrides = GpuSettings.with(overrides, GpuSettings.Field.MSAA, first)
        assertEquals(0, GpuSettings.override(overrides, GpuSettings.Field.MSAA))

        val second = GpuSettings.next(GpuSettings.Field.MSAA, effective = 0)
        assertNull("after the last value the cycle is AUTO", second)
        overrides = GpuSettings.with(overrides, GpuSettings.Field.MSAA, second)
        assertNull(GpuSettings.override(overrides, GpuSettings.Field.MSAA))
        assertTrue(overrides.empty)
    }

    @Test
    fun aCycleStartsAfterTheValueInForce() {
        assertEquals(60, GpuSettings.next(GpuSettings.Field.FPS, effective = 30))
        // A11 added 120 above the console's 60, so 60 is no longer the last value.
        assertEquals(120, GpuSettings.next(GpuSettings.Field.FPS, effective = 60))
        assertNull(GpuSettings.next(GpuSettings.Field.FPS, effective = 120))
        // A value the cycle does not contain starts at its first entry.
        assertEquals(2, GpuSettings.next(GpuSettings.Field.CROWD, effective = 7))
    }

    @Test
    fun onlyTheChosenFieldChanges() {
        val overrides = GpuSettings.with(GpuProfiles.Overrides(), GpuSettings.Field.CROWD, 1)
        assertEquals(1, overrides.crowdLevel)
        assertEquals("crowd=1", overrides.encode())
        // And the rest of the stored form round-trips through the preference.
        val parsed = GpuProfiles.Overrides.parse(overrides.encode())
        assertEquals(overrides, parsed)
    }

    @Test
    fun thePageReportsTheRoutedValues() {
        val profile = GpuProfiles.Profile(
            id = "test",
            settings = GpuProfiles.Settings(sceneScalePercent = 75, multisampling = false, crowdLevel = 1),
        )
        val stored = GpuRouter.Values(
            sceneScalePercent = 100,
            multisampling = true,
            fsr = false,
            fpsLimit = 60,
            lowMemory = false,
            heatScale = true,
            loadScale = false,
            maxAniso = 4,
            crowdLevel = 2,
            shadows = true,
        )
        val routed = GpuRouter.resolve(profile, stored)

        assertEquals(75, GpuSettings.value(routed, GpuSettings.Field.SCENE))
        assertEquals(0, GpuSettings.value(routed, GpuSettings.Field.MSAA))
        assertEquals(1, GpuSettings.value(routed, GpuSettings.Field.CROWD))
        // What the profile does not state stays as stored.
        assertEquals(60, GpuSettings.value(routed, GpuSettings.Field.FPS))

        // An override outranks the profile, and clearing it returns to the profile.
        val overridden = GpuRouter.resolve(
            profile,
            stored,
            overrides = GpuProfiles.Overrides.parse("fps=30"),
        )
        assertEquals(30, GpuSettings.value(overridden, GpuSettings.Field.FPS))
        assertEquals(75, GpuSettings.value(overridden, GpuSettings.Field.SCENE))
    }

    @Test
    fun aFreshOverrideListIsAutomaticForEveryField() {
        for (field in GpuSettings.Field.values()) {
            assertNull("${field.key} starts automatic", GpuSettings.override(GpuProfiles.Overrides(), field))
        }
    }
}

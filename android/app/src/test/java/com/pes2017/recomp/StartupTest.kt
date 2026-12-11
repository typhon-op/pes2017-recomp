package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Where a cold launch goes, without a launch.
 *
 * The bug this pins: a "welcome seen" flag written before the setup page had
 * appeared sent a phone with no game to the launcher, and the only screen that
 * could install one was gone. The rule now reads the installation itself, so no
 * stored flag can strand a phone.
 */
class StartupTest {

    @Test
    fun noInstallationAlwaysOpensSetup() {
        for (cold in listOf(true, false)) {
            for (engine in listOf(true, false)) {
                assertEquals(
                    Startup.Destination.SETUP_REQUIRED,
                    Startup.destination(coldStart = cold, gameInstalled = false, engineReady = engine),
                )
            }
        }
    }

    @Test
    fun anEngineThatCannotLoadStillOpensSetup() {
        // The setup page owns its own runtime start and stays usable without it.
        assertEquals(
            Startup.Destination.SETUP_REQUIRED,
            Startup.destination(coldStart = true, gameInstalled = false, engineReady = false),
        )
    }

    @Test
    fun anInstallationOpensTheLauncherEveryTime() {
        for (cold in listOf(true, false)) {
            for (engine in listOf(true, false)) {
                assertEquals(
                    Startup.Destination.LAUNCHER,
                    Startup.destination(coldStart = cold, gameInstalled = true, engineReady = engine),
                )
            }
        }
    }

    @Test
    fun aStoredFolderIsAnInstallationOnlyWithItsExecutable() {
        assertEquals(true, Startup.isInstalled("/games/pes", executablePresent = true))
        assertEquals(false, Startup.isInstalled("/games/pes", executablePresent = false))
        assertEquals(false, Startup.isInstalled("", executablePresent = true))
    }
}

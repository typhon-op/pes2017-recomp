package com.pes2017.recomp

/**
 * Which screen a cold launch opens.
 *
 * The only fact that decides is whether a game is installed. This used to be a
 * "welcome seen" preference, written by the launcher before the setup page had
 * even appeared: if setup failed, or the player left it, that flag was already
 * true and the next launch went to the launcher with no game and no way back.
 * A phone without an installation has nothing the launcher can do, so it opens
 * on setup, every time, whatever any stored flag says.
 *
 * `engineReady` is a parameter on purpose and is deliberately not used: the
 * setup page must open whether the native runtime loads or not. Only the
 * Install button waits for the engine.
 */
object Startup {

    enum class Destination { SETUP_REQUIRED, LAUNCHER }

    fun destination(
        coldStart: Boolean,
        gameInstalled: Boolean,
        engineReady: Boolean,
    ): Destination = if (gameInstalled) Destination.LAUNCHER else Destination.SETUP_REQUIRED

    /** A stored folder is an installation when its executable is really there. */
    fun isInstalled(storedDirectory: String, executablePresent: Boolean): Boolean =
        storedDirectory.isNotEmpty() && executablePresent
}

package com.pes2017.recomp

import java.io.File

/**
 * Which copy of the game the launcher should start.
 *
 * The rule was inside `MainActivity.refresh()`: trust the folder the player
 * chose, but only while it still holds an installation; when it does not, look
 * for one and adopt it. It is here so it can be exercised without a screen --
 * the launcher's behaviour is unchanged, it is just no longer a side effect of
 * building a status line.
 *
 * P1-T01 (docs/IMPLEMENTATION_TASKS.md).
 */
object GameLocator {

    /** What a launcher refresh should believe about the installation. */
    data class Resolution(
        /** The folder a run would use: the player's, or the one found. */
        val directory: String,
        /** True when [directory] is not the player's stored choice but one we found. */
        val autoFound: Boolean,
        /** True when [directory] holds an installation the engine recognises. */
        val installed: Boolean,
    ) {
        /** True when the player has to point at their game before it can run. */
        val needsChoice: Boolean get() = !installed && directory.isEmpty()
    }

    /**
     * The stored folder if it is still an installation, otherwise the first one
     * `autoDetect` finds that is. A stored folder that is gone is not replaced
     * in the caller's preference unless something found is used, which is what
     * keeps a half-moved game folder recoverable.
     */
    fun resolve(
        stored: String,
        installed: (String) -> Boolean,
        autoDetect: () -> String?,
    ): Resolution {
        val storedIsInstalled = stored.isNotEmpty() && holdsGame(installed, stored)
        if (storedIsInstalled) return Resolution(stored, autoFound = false, installed = true)
        val found = safely { autoDetect() }
        if (!found.isNullOrEmpty() && holdsGame(installed, found)) {
            return Resolution(found, autoFound = true, installed = true)
        }
        return Resolution(stored, autoFound = false, installed = false)
    }

    /**
     * True when [file] hashes to the hash this build expects. A build with no
     * expected hash accepts nothing rather than everything: the check exists to
     * catch the wrong disc, so an unset hash cannot mean "any disc".
     */
    fun verify(file: File, expectedSha256: String, sha256: (File) -> String): Boolean {
        if (expectedSha256.isEmpty()) return false
        val got = runCatching { sha256(file) }.getOrNull() ?: return false
        return got.equals(expectedSha256, ignoreCase = true)
    }

    /** A native check that fails is an unusable folder, not a crash. */
    private fun holdsGame(installed: (String) -> Boolean, dir: String): Boolean =
        safely { installed(dir) } == true

    private fun <T> safely(call: () -> T): T? = runCatching(call).getOrNull()
}

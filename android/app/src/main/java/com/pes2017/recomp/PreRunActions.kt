package com.pes2017.recomp

import kotlin.concurrent.thread

/**
 * The two things a launcher does around starting a match, lifted out of
 * `MainActivity` (P1-T01) so their timing can be tested.
 *
 * Both are about ordering rather than about the game: the saves are copied
 * before the game's process exists, so nothing is writing them while they are
 * read; and a run that asked to be restarted is waited out, because starting
 * the new one while the old activity is still alive would only bring it forward
 * and lose it a moment later.
 */
object PreRunActions {

    /** How long a restart waits for the previous run's process to go. */
    const val RESTART_WAIT_ATTEMPTS = 40

    /** The gap between those checks. */
    const val RESTART_WAIT_MS = 100L

    /** The most a start waits for the save copy; a slow disc must not block play. */
    const val SAVE_BACKUP_JOIN_MS = 3_000L

    /** True while a restart should keep waiting instead of starting. */
    fun keepWaiting(attempt: Int, previousRunAlive: Boolean): Boolean =
        previousRunAlive && attempt < RESTART_WAIT_ATTEMPTS

    /**
     * Copies the saves on its own thread, waits at most [joinMillis] for it, and
     * only then starts the game. A backup that throws or hangs cannot stop the
     * match: the failure is swallowed, exactly as before.
     */
    fun backupThenStart(
        joinMillis: Long = SAVE_BACKUP_JOIN_MS,
        backup: () -> Unit,
        start: () -> Unit,
    ) {
        thread(name = "save-backup", isDaemon = true) {
            try {
                backup()
            } catch (_: Throwable) {
            }
        }.join(joinMillis)
        start()
    }
}

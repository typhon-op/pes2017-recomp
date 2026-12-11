package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Stopping an install, and never confusing a finished one with a stopped one.
 *
 * What the native side does (runtime/install/install.cpp) is the other half of
 * this. It checks the cancel flag before each 8 MB read, writes into `.part`
 * and renames on success, and removes the `.part` when it stops, so a stopped
 * install leaves complete files only and is never a valid installation. Two
 * states have no cancel flag to observe:
 *
 *   before the copy loop   the checks run first; a request made then stops the
 *                          install at the first chunk, nothing is written;
 *   after the last rename  the install is complete and valid, and the flag is
 *                          no longer looked at: it must count as finished.
 *
 * These tests pin the Kotlin half of that contract, state by state.
 */
class InstallCancellationTest {

    // ---- before copying ----------------------------------------------------

    @Test
    fun leavingWithNothingChosenNeedsNoConfirmation() {
        assertEquals(
            InstallExit.Decision.LEAVE,
            InstallExit.decide(running = false, copying = false, pendingSource = false, installed = false),
        )
    }

    @Test
    fun aChosenSourceNotYetInstalledIsWorthOneQuestion() {
        assertEquals(
            InstallExit.Decision.CONFIRM,
            InstallExit.decide(running = false, copying = false, pendingSource = true, installed = false),
        )
    }

    // ---- during copying ----------------------------------------------------

    @Test
    fun anInstallThatIsRunningIsConfirmedBeforeLeaving() {
        assertEquals(
            InstallExit.Decision.CONFIRM,
            InstallExit.decide(running = true, copying = false, pendingSource = true, installed = false),
        )
    }

    @Test
    fun aDocumentCopyIsConfirmedBeforeLeaving() {
        assertEquals(
            InstallExit.Decision.CONFIRM,
            InstallExit.decide(running = false, copying = true, pendingSource = true, installed = false),
        )
    }

    @Test
    fun aStoppedInstallIsCancelled() {
        assertEquals(InstallExit.Outcome.CANCELLED, InstallExit.outcome(InstallExit.CANCELLED))
        assertEquals(InstallExit.Outcome.CANCELLED, InstallExit.outcome(" cancelled "))
    }

    // ---- immediately before completion ------------------------------------

    @Test
    fun aCancelRequestThatArrivesTooLateStillLeavesAFinishedInstall() {
        // The installer reports success, because it was; nothing on this side
        // may turn that into "cancelled" and throw the result away.
        assertEquals(InstallExit.Outcome.FINISHED, InstallExit.outcome(null))
    }

    @Test
    fun aRealFailureIsNeitherFinishedNorCancelled() {
        assertEquals(
            InstallExit.Outcome.FAILED,
            InstallExit.outcome("Not enough disk space: 7.0 GB needed, 2.0 GB free."),
        )
    }

    // ---- after successful completion --------------------------------------

    @Test
    fun aFinishedInstallationIsNeverStoppedAgain() {
        assertEquals(
            InstallExit.Decision.LEAVE,
            InstallExit.decide(running = false, copying = false, pendingSource = true, installed = true),
        )
    }
}

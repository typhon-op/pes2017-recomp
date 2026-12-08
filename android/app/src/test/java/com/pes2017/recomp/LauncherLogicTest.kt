package com.pes2017.recomp

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The launcher's rules, without a launcher.
 *
 * P1-T01 moved these decisions out of `MainActivity` so they could be checked
 * here: which installation a refresh believes, what a hash mismatch means, what
 * happens to a saved driver package, the two timings around starting a match,
 * and which update answers are worth showing. Nothing in this file touches a
 * device, a view or the native library -- these are the same rules, expressed as
 * values.
 */
class LauncherLogicTest {

    // ---- GameLocator ------------------------------------------------------

    @Test
    fun theChosenFolderWinsWhileItIsStillAnInstallation() {
        var looked = false
        val got = GameLocator.resolve(
            stored = "/games/pes",
            installed = { it == "/games/pes" },
            autoDetect = { looked = true; "/elsewhere" },
        )
        assertEquals("/games/pes", got.directory)
        assertTrue(got.installed)
        assertFalse(got.autoFound)
        assertFalse("the player's folder was usable, so nothing is searched for", looked)
    }

    @Test
    fun aFoundFolderIsAdoptedWhenTheStoredOneHasGone() {
        val got = GameLocator.resolve(
            stored = "/gone",
            installed = { it == "/found" },
            autoDetect = { "/found" },
        )
        assertEquals("/found", got.directory)
        assertTrue(got.installed)
        assertTrue("the caller stores this one, as before", got.autoFound)
    }

    @Test
    fun nothingFoundLeavesTheStoredFolderAndSaysSo() {
        val got = GameLocator.resolve(stored = "/gone", installed = { false }, autoDetect = { null })
        assertEquals("/gone", got.directory)
        assertFalse(got.installed)
        assertFalse(got.autoFound)
    }

    @Test
    fun aFailedNativeCheckIsAnUnusableFolderNotACrash() {
        val got = GameLocator.resolve(
            stored = "/games/pes",
            installed = { throw IllegalStateException("library not loaded") },
            autoDetect = { null },
        )
        assertFalse(got.installed)
    }

    @Test
    fun anEmptyChoiceIsNotTreatedAsAPath() {
        var asked = false
        val got = GameLocator.resolve(stored = "", installed = { asked = true; true }, autoDetect = { null })
        assertFalse(got.installed)
        assertFalse("an empty folder is never handed to the engine", asked)
        assertTrue(got.needsChoice)
    }

    // ---- the disc check ---------------------------------------------------

    @Test
    fun theDiscHashMustMatchAndIsCaseInsensitive() {
        assertTrue(GameLocator.verify(File("default.xex"), "B914EC", { "b914ec" }))
        assertFalse(GameLocator.verify(File("default.xex"), "b914ec", { "deadbeef" }))
    }

    @Test
    fun anUnsetExpectedHashAcceptsNothing() {
        // A build without the hash must refuse every disc, not wave them through.
        assertFalse(GameLocator.verify(File("default.xex"), "", { "anything" }))
    }

    @Test
    fun anUnreadableDiscIsAWrongDisc() {
        assertFalse(GameLocator.verify(File("missing.xex"), "b914ec", { error("cannot read") }))
    }

    // ---- DriverApplier ----------------------------------------------------

    @Test
    fun theOtherFamilysDriverIsNeverApplied() {
        val decision = DriverApplier.decide(
            directory = "/data/drivers/adreno/turnip",
            library = "libvulkan.so",
            expectedVendor = DriverVendor.MALI,
            storedVendor = DriverVendor.ofStorePath("/data/drivers/adreno/turnip"),
            libraryExists = true,
        )
        assertEquals(DriverDecision.CLEAR_FOREIGN, decision)
    }

    @Test
    fun aStoredPackageThatStillExistsIsApplied() {
        val dir = "/data/drivers/mali/pkg"
        assertEquals(
            DriverDecision.APPLY,
            DriverApplier.decide(dir, "libvulkan.so", DriverVendor.MALI, DriverVendor.ofStorePath(dir), true),
        )
    }

    @Test
    fun aStoredPackageThatWasDeletedIsCleared() {
        val dir = "/data/drivers/mali/pkg"
        assertEquals(
            DriverDecision.CLEAR_MISSING,
            DriverApplier.decide(dir, "libvulkan.so", DriverVendor.MALI, DriverVendor.ofStorePath(dir), false),
        )
    }

    @Test
    fun noStoredPackageLeavesTheSystemDriverAlone() {
        assertEquals(
            DriverDecision.NOTHING,
            DriverApplier.decide("", "", DriverVendor.ADRENO, null, false),
        )
    }

    @Test
    fun anUnknownGpuStillAppliesAPackageThatIsThere() {
        // Before the GPU has been probed there is no family to judge by; the
        // package is not guessed away, exactly as before.
        val dir = "/data/drivers/mali/pkg"
        assertEquals(
            DriverDecision.APPLY,
            DriverApplier.decide(dir, "libvulkan.so", null, DriverVendor.ofStorePath(dir), true),
        )
    }

    @Test
    fun theDriverLabelIsThePackagesFolderName() {
        assertEquals("system", DriverApplier.label("", "system"))
        assertEquals("pkg", DriverApplier.label("/data/drivers/mali/pkg", "system"))
    }

    // ---- PreRunActions ----------------------------------------------------

    @Test
    fun aRestartWaitsForThePreviousRunButNotForever() {
        assertTrue(PreRunActions.keepWaiting(0, previousRunAlive = true))
        assertTrue(PreRunActions.keepWaiting(PreRunActions.RESTART_WAIT_ATTEMPTS - 1, previousRunAlive = true))
        assertFalse(
            "the wait is bounded so a stuck process cannot block the launcher",
            PreRunActions.keepWaiting(PreRunActions.RESTART_WAIT_ATTEMPTS, previousRunAlive = true),
        )
        assertFalse(PreRunActions.keepWaiting(0, previousRunAlive = false))
    }

    @Test
    fun theSavesAreCopiedBeforeTheMatchStarts() {
        val order = mutableListOf<String>()
        PreRunActions.backupThenStart(
            joinMillis = 5_000,
            backup = { order.add("backup") },
            start = { order.add("start") },
        )
        assertEquals(listOf("backup", "start"), order)
    }

    @Test
    fun aFailingBackupStillStartsTheMatch() {
        var started = false
        PreRunActions.backupThenStart(
            joinMillis = 5_000,
            backup = { error("no space left") },
            start = { started = true },
        )
        assertTrue(started)
    }

    // ---- UpdatePresenter --------------------------------------------------

    private fun newer(tag: String) = UpdateResult.Newer(
        tag = tag,
        versionName = tag.removePrefix("v").removePrefix("V"),
        releaseCode = 70,
        apkUrl = "https://example.invalid/app.apk",
        page = "https://example.invalid/release",
        notes = "notes",
    )

    @Test
    fun aSkippedVersionStaysSkippedOnTheStartupCheck() {
        val action = UpdatePresenter.decide(newer("V0.2.6"), manual = false, seenTag = "V0.2.6")
        assertEquals(UpdateAction.Silence, action)
    }

    @Test
    fun theStartupCheckSpeaksWhenThereIsSomethingNew() {
        val action = UpdatePresenter.decide(newer("V0.2.6"), manual = false, seenTag = "V0.2.5")
        assertTrue(action is UpdateAction.Offer)
        assertEquals("V0.2.6", (action as UpdateAction.Offer).update.tag)
    }

    @Test
    fun theCheckThePlayerAskedForOffersTheSkippedVersionAgain() {
        val action = UpdatePresenter.decide(newer("V0.2.6"), manual = true, seenTag = "V0.2.6")
        assertTrue(action is UpdateAction.Offer)
    }

    @Test
    fun anAutomaticCheckWithNothingToSayStaysQuiet() {
        assertEquals(UpdateAction.Silence, UpdatePresenter.decide(UpdateResult.Current("V0.2.5"), false, ""))
        assertEquals(UpdateAction.Silence, UpdatePresenter.decide(UpdateResult.NoReleases, false, ""))
        assertEquals(UpdateAction.Silence, UpdatePresenter.decide(UpdateResult.RateLimited, false, ""))
        assertEquals(
            UpdateAction.Silence,
            UpdatePresenter.decide(UpdateResult.Unreachable("offline"), false, ""),
        )
    }

    @Test
    fun aFailedCheckIsNeverReportedAsUpToDate() {
        val asked = UpdatePresenter.decide(UpdateResult.Unreachable("offline"), manual = true, seenTag = "")
        assertTrue(asked is UpdateAction.Unreachable)
        val unreadable = UpdatePresenter.decide(UpdateResult.Unreadable("bad json"), manual = true, seenTag = "")
        assertTrue(unreadable is UpdateAction.Unreadable)
        assertEquals("bad json", (unreadable as UpdateAction.Unreadable).detail)
        val current = UpdatePresenter.decide(UpdateResult.Current("V0.2.5"), manual = true, seenTag = "")
        assertTrue(current is UpdateAction.UpToDate)
    }
}

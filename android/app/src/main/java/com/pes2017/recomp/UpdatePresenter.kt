package com.pes2017.recomp

/**
 * What the update check should do with its result.
 *
 * `MainActivity.checkForUpdates()` used to decide in the middle of building
 * dialogs: the start-up check only speaks when there is something newer the
 * player has not skipped, and the check they asked for always answers -- never
 * "up to date" because a request failed. Those rules are here (P1-T01) so they
 * can be tested; the dialogs stay with the screen that shows them.
 */
sealed class UpdateAction {

    /** Offer this release. */
    class Offer(val update: UpdateResult.Newer) : UpdateAction()

    /** The check the player asked for: this install is the newest release. */
    class UpToDate(val installed: String) : UpdateAction()

    object NoReleases : UpdateAction()
    object RateLimited : UpdateAction()
    class Unreachable(val detail: String) : UpdateAction()
    class Unreadable(val detail: String) : UpdateAction()

    /** Stay quiet: an automatic check with nothing to say. */
    object Silence : UpdateAction()
}

object UpdatePresenter {

    /**
     * [manual] is the check the player asked for, [seenTag] the version they told
     * the launcher to skip.
     */
    fun decide(result: UpdateResult, manual: Boolean, seenTag: String): UpdateAction =
        when (result) {
            is UpdateResult.Newer ->
                if (manual || result.tag != seenTag) UpdateAction.Offer(result)
                else UpdateAction.Silence
            is UpdateResult.Current ->
                if (manual) UpdateAction.UpToDate(result.installed) else UpdateAction.Silence
            UpdateResult.NoReleases ->
                if (manual) UpdateAction.NoReleases else UpdateAction.Silence
            UpdateResult.RateLimited ->
                if (manual) UpdateAction.RateLimited else UpdateAction.Silence
            is UpdateResult.Unreachable ->
                if (manual) UpdateAction.Unreachable(result.detail) else UpdateAction.Silence
            is UpdateResult.Unreadable ->
                if (manual) UpdateAction.Unreadable(result.detail) else UpdateAction.Silence
        }
}

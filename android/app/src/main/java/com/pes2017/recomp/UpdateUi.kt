package com.pes2017.recomp

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/**
 * The update check's screens and its download.
 *
 * They moved out of `MainActivity` (P1-T03) because the shell needs exactly the
 * same behaviour: the start-up check only speaks when there is something newer
 * the player has not skipped, the check they asked for always answers, and a
 * release with an APK can be downloaded and handed to the installer without
 * leaving the app. [UpdatePresenter] decides which answer is worth showing;
 * this is the part that can only run with an Activity.
 */
object UpdateUi {

    /** The download the installer is waiting for, or -1. */
    private var pendingInstallId: Long = -1

    /** Set when the player has to grant "install unknown apps" first. */
    private var pendingUrl: String? = null

    private var receiver: BroadcastReceiver? = null

    /**
     * Ask the feed, then show what [UpdatePresenter] says is worth showing.
     * [onMessage] is how a "no update" or a failed check is told to the player;
     * it is never called for an automatic check with nothing to say.
     */
    fun check(activity: AppCompatActivity, manual: Boolean, onMessage: (String) -> Unit) {
        val app = activity.applicationContext
        thread(name = "update-check", isDaemon = true) {
            val info = try {
                activity.packageManager.getPackageInfo(activity.packageName, 0)
            } catch (_: Throwable) {
                null
            }
            val installedCode = when {
                info == null -> 0
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> info.longVersionCode.toInt()
                else -> @Suppress("DEPRECATION") info.versionCode
            }
            val installedName = info?.versionName.orEmpty()
            val result = UpdateCheck.check(installedCode, installedName)
            val action = UpdatePresenter.decide(result, manual, Prefs(app).seenUpdateTag)
            activity.runOnUiThread {
                when (action) {
                    is UpdateAction.Offer ->
                        offer(activity, action.update, installedName, installedCode)
                    is UpdateAction.UpToDate ->
                        onMessage(activity.getString(R.string.up_to_date, action.installed))
                    UpdateAction.NoReleases ->
                        onMessage(activity.getString(R.string.update_check_none))
                    UpdateAction.RateLimited ->
                        onMessage(activity.getString(R.string.update_check_rate_limited))
                    is UpdateAction.Unreachable ->
                        onMessage(activity.getString(R.string.update_check_offline))
                    is UpdateAction.Unreadable ->
                        onMessage(activity.getString(R.string.update_check_failed, action.detail))
                    UpdateAction.Silence -> Unit
                }
            }
        }
    }

    /**
     * A download that was waiting for the "install unknown apps" permission
     * starts when the player comes back. Both screens call this from onResume.
     */
    fun resume(activity: AppCompatActivity) {
        val url = pendingUrl ?: return
        pendingUrl = null
        if (activity.packageManager.canRequestPackageInstalls()) download(activity, url)
    }

    /** Stop listening for the download. Call from the screen's onDestroy. */
    fun release(activity: AppCompatActivity) {
        receiver?.let { registered ->
            try {
                activity.unregisterReceiver(registered)
            } catch (_: Throwable) {
            }
        }
        receiver = null
    }

    private fun offer(
        activity: AppCompatActivity,
        update: UpdateResult.Newer,
        installedName: String,
        installedCode: Int,
    ) {
        val body = TextView(activity)
        body.setPadding(32, 8, 32, 8)
        body.textSize = 12f
        val installedText = activity.getString(R.string.build_label, installedName, installedCode)
        val releaseText = if (update.releaseCode > 0) {
            activity.getString(R.string.build_label, update.versionName, update.releaseCode)
        } else {
            update.versionName
        }
        body.text = activity.getString(R.string.update_message, installedText, releaseText) +
            "\n\n" + update.notes
        val scroll = ScrollView(activity)
        scroll.addView(body)
        androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.update_title, update.versionName))
            .setView(scroll)
            .setPositiveButton(R.string.update_download) { _, _ ->
                if (update.apkUrl.isNotEmpty()) downloadOrAllow(activity, update.apkUrl)
                else openPage(activity, update.page)
            }
            .setNeutralButton(R.string.skip_version) { _, _ ->
                Prefs(activity).seenUpdateTag = update.tag
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun downloadOrAllow(activity: AppCompatActivity, apkUrl: String) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            // The system sends the player to allow installs from this app; the
            // download starts when they come back (resume).
            pendingUrl = apkUrl
            try {
                activity.startActivity(
                    Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}"),
                    )
                )
            } catch (_: Throwable) {
                pendingUrl = null
            }
            return
        }
        download(activity, apkUrl)
    }

    private fun download(activity: AppCompatActivity, apkUrl: String) {
        try {
            val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            watch(activity)
            val request = DownloadManager.Request(Uri.parse(apkUrl))
                .setTitle(activity.getString(R.string.update_download_name))
                .setDescription(activity.getString(R.string.update_download_description))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    "pes17-update.apk",
                )
                .setAllowedOverMetered(true)
            pendingInstallId = manager.enqueue(request)
            Toast.makeText(activity, R.string.update_downloading, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            openPage(activity, UpdateCheck.PAGE)
        }
    }

    private fun watch(activity: AppCompatActivity) {
        if (receiver != null) return
        val registered = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
                if (id != pendingInstallId) return
                pendingInstallId = -1
                install(activity, id)
            }
        }
        try {
            ContextCompat.registerReceiver(
                activity, registered,
                IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiver = registered
        } catch (_: Throwable) {
        }
    }

    private fun install(activity: AppCompatActivity, id: Long) {
        try {
            val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val uri = manager.getUriForDownloadedFile(id) ?: return
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(intent)
        } catch (_: Throwable) {
            androidx.appcompat.app.AlertDialog.Builder(activity)
                .setMessage(R.string.update_failed)
                .setPositiveButton(R.string.open_page) { _, _ -> openPage(activity, UpdateCheck.PAGE) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun openPage(activity: AppCompatActivity, page: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)))
        } catch (_: Throwable) {
        }
    }

}

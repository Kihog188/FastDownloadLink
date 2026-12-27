package com.fdv.videodownloader.core.download

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.fdv.videodownloader.core.common.locale.AppLanguageController
import com.fdv.videodownloader.core.common.ui.messageRes
import com.fdv.videodownloader.core.data.storage.SavedMedia
import com.fdv.videodownloader.core.model.DownloadItem
import com.fdv.videodownloader.core.model.ErrorCode
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Extras read by MainActivity. */
object DownloadIntentExtras {
    /** Boolean: open Downloads, tab Active. */
    const val EXTRA_OPEN_DOWNLOADS = "com.fdv.videodownloader.extra.OPEN_DOWNLOADS"

    /** Long: item to scroll to (failure notification). */
    const val EXTRA_ITEM_ID = "com.fdv.videodownloader.extra.ITEM_ID"

    /** Boolean: a finished file could not be opened because no app accepts it. */
    const val EXTRA_NO_APP = "com.fdv.videodownloader.extra.NO_APP"
}

/** Result notifications posted by the queue. Interface so DownloadQueueManager is unit-testable. */
interface DownloadResultNotifier {
    fun notifyCompleted(item: DownloadItem, saved: SavedMedia)
    fun notifyFailed(item: DownloadItem, code: ErrorCode)
}

/**
 * Notification channels and notifications.
 * Small icon = monochrome download glyph, accent = primary, no large icon, no emoji.
 * Without POST_NOTIFICATIONS (Android 13+) nothing is posted; the foreground service still runs.
 */
@Singleton
class DownloadNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val language: AppLanguageController,
) : DownloadResultNotifier {

    /** Source of every text: [context] may be in another language than the app. */
    private val localized: Context get() = language.localizedContext()

    private val manager = NotificationManagerCompat.from(context)

    fun ensureChannels() {
        manager.createNotificationChannelsCompat(
            listOf(
                NotificationChannelCompat.Builder(CHANNEL_PROGRESS, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName(localized.getString(R.string.notif_channel_progress))
                    .setShowBadge(false)
                    .build(),
                NotificationChannelCompat.Builder(CHANNEL_RESULT, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName(localized.getString(R.string.notif_channel_result))
                    .build(),
            ),
        )
    }

    /** "Downloading N items" + title and progress of the oldest running item + "Cancel all". */
    fun ongoing(running: Collection<RunningDownload>): Notification {
        ensureChannels()
        val first = running.minByOrNull { it.id }
        val count = running.size.coerceAtLeast(1)
        val fraction = first?.progress?.fraction?.takeIf { first.processing.not() }
        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(localized.resources.getQuantityString(R.plurals.notif_downloading, count, count))
            .setContentText(first?.title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openDownloadsIntent(itemId = null))
            .addAction(0, localized.getString(R.string.notif_cancel_all), cancelAllIntent())
        if (fraction == null) {
            builder.setProgress(0, 0, true)
        } else {
            builder.setProgress(100, (fraction * 100).toInt(), false)
        }
        return builder.build()
    }

    fun updateOngoing(running: Collection<RunningDownload>) {
        if (running.isEmpty()) return
        post(NOTIFICATION_ID_ONGOING, ongoing(running))
    }

    fun cancelOngoing() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_ONGOING)
    }

    override fun notifyCompleted(item: DownloadItem, saved: SavedMedia) {
        ensureChannels()
        val open = OpenDownloadActivity.intent(context, saved.contentUri, saved.mimeType)
        val notification = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(item.title)
            .setContentText(localized.getString(R.string.notif_done))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(PendingIntent.getActivity(context, requestCode(item.id), open, PENDING_FLAGS))
            .setGroup(GROUP_COMPLETED)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .build()
        post(resultId(item.id), notification)
        postCompletedSummary()
    }

    /** Lets the system bundle several "Download complete" notifications into one group. */
    private fun postCompletedSummary() {
        val summary = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(localized.getString(R.string.notif_done))
            .setGroup(GROUP_COMPLETED)
            .setGroupSummary(true)
            // Each child alerts (once per download); the summary, re-posted every time, stays silent.
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openDownloadsIntent(null))
            .build()
        post(NOTIFICATION_ID_COMPLETED_SUMMARY, summary)
    }

    override fun notifyFailed(item: DownloadItem, code: ErrorCode) {
        ensureChannels()
        val text = localized.run { getString(R.string.notif_failed, getString(code.messageRes())) }
        val notification = NotificationCompat.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(item.title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setContentIntent(openDownloadsIntent(item.id))
            .build()
        post(resultId(item.id), notification)
    }

    @SuppressLint("MissingPermission") // checked in canPost()
    private fun post(id: Int, notification: Notification) {
        if (!canPost()) return
        try {
            manager.notify(id, notification)
        } catch (e: SecurityException) {
            // Permission revoked between the check and the call: nothing to show.
        }
    }

    private fun canPost(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** MainActivity is in :app, so the launcher intent of the package is used (singleTask -> onNewIntent). */
    private fun openDownloadsIntent(itemId: Long?): PendingIntent {
        val launch = (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent().setPackage(context.packageName))
            .apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(DownloadIntentExtras.EXTRA_OPEN_DOWNLOADS, true)
                if (itemId != null) putExtra(DownloadIntentExtras.EXTRA_ITEM_ID, itemId)
            }
        val code = itemId?.let { REQUEST_OPEN_ITEM_BASE + requestCode(it) } ?: REQUEST_OPEN_DOWNLOADS
        return PendingIntent.getActivity(context, code, launch, PENDING_FLAGS)
    }

    private fun cancelAllIntent(): PendingIntent = PendingIntent.getService(
        context,
        REQUEST_CANCEL_ALL,
        Intent(context, DownloadService::class.java).setAction(DownloadService.ACTION_CANCEL_ALL),
        PENDING_FLAGS,
    )

    private fun requestCode(itemId: Long): Int = (itemId % 1_000_000L).toInt()

    private fun resultId(itemId: Long): Int = NOTIFICATION_ID_RESULT_BASE + requestCode(itemId)

    companion object {
        const val CHANNEL_PROGRESS = "downloads_progress"
        const val CHANNEL_RESULT = "downloads_result"
        const val NOTIFICATION_ID_ONGOING = 1
        private const val NOTIFICATION_ID_COMPLETED_SUMMARY = 2
        private const val GROUP_COMPLETED = "com.fdv.videodownloader.group.COMPLETED"
        private const val NOTIFICATION_ID_RESULT_BASE = 1_000
        private const val REQUEST_OPEN_DOWNLOADS = 1
        private const val REQUEST_CANCEL_ALL = 2
        private const val REQUEST_OPEN_ITEM_BASE = 2_000_000
        private const val PENDING_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}

package app.photocompressor.jobs

import app.photocompressor.mediaRes
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import app.photocompressor.MainActivity
import app.photocompressor.R
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.SaveMode

/** Builds and posts the job notifications (ongoing progress + final/interrupted/paused results). */
internal class JobNotifications(context: Context) {
    private val context = context.applicationContext
    private val manager = NotificationManagerCompat.from(this.context)

    /** Creates both channels; safe to call repeatedly. */
    fun ensureChannels() {
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        system.createNotificationChannels(
            listOf(
                NotificationChannel(
                    CHANNEL_PROGRESS,
                    context.getString(R.string.jobs_channel_progress_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = context.getString(R.string.jobs_channel_progress_description)
                    setShowBadge(false)
                },
                NotificationChannel(
                    CHANNEL_RESULTS,
                    context.getString(R.string.jobs_channel_results_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { description = context.getString(R.string.jobs_channel_results_description) },
            ),
        )
    }

    /** Ongoing progress notification; [cancelIntent] is WorkManager's cancel PendingIntent for this worker. */
    fun progress(jobId: Long, snapshot: JobSnapshot?, scanningFolder: String?, cancelIntent: PendingIntent, itemFraction: Float = 0f): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_compress)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openJobIntent(jobId))
            .addAction(0, context.getString(R.string.jobs_notif_action_cancel), cancelIntent)
        when {
            snapshot == null -> builder
                .setContentTitle(context.getString(R.string.jobs_notif_title_starting))
                .setProgress(0, 0, true)

            scanningFolder != null -> builder
                .setContentTitle(context.getString(R.string.jobs_notif_title_scanning))
                .setContentText(context.getString(R.string.jobs_notif_text_scanning, scanningFolder, snapshot.total))
                .setProgress(0, 0, true)

            else -> {
                val title = if (snapshot.kind == JobKind.SINGLE) {
                    R.string.jobs_notif_title_running_single
                } else {
                    R.string.jobs_notif_title_running_batch
                }
                val failed = snapshot.failed + snapshot.notReplaced
                builder
                    .setContentTitle(context.getString(mediaRes(title, snapshot.settings.isVideo)))
                    .setContentText(
                        context.getString(
                            R.string.jobs_notif_text_progress,
                            snapshot.processed, snapshot.total, snapshot.skipped, failed,
                        ),
                    )
                    .setSubText(snapshot.currentItemName)
                    .setProgress(
                        snapshot.total.coerceAtLeast(1) * 100,
                        (snapshot.processed * 100 + (itemFraction * 100).toInt()).coerceAtMost(snapshot.total.coerceAtLeast(1) * 100),
                        snapshot.total == 0,
                    )
            }
        }
        return builder.build()
    }

    /** Wraps [notification] for setForeground with the right FGS type for the API level. */
    fun foregroundInfo(jobId: Long, notification: Notification): ForegroundInfo {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        return ForegroundInfo(progressId(jobId), notification, type)
    }

    /** Updates the ongoing notification in place (no-op when notifications are not allowed). */
    fun updateProgress(jobId: Long, notification: Notification) = post(progressId(jobId), notification)

    fun showCompleted(snapshot: JobSnapshot) {
        val parts = mutableListOf(
            context.getString(
                R.string.jobs_notif_text_done,
                snapshot.compressed + snapshot.replaced, snapshot.skipped, snapshot.failed,
            ),
        )
        if (snapshot.targetNotMet > 0) parts += context.getString(R.string.jobs_notif_part_target_not_met, snapshot.targetNotMet)
        if (snapshot.notReplaced > 0) parts += context.getString(R.string.jobs_notif_part_not_replaced, snapshot.notReplaced)
        if (snapshot.settings.save.mode == SaveMode.REPLACE && snapshot.freedBytes > 0) {
            parts += context.getString(R.string.jobs_notif_part_freed, formatBytes(snapshot.freedBytes))
        } else if (snapshot.settings.save.mode == SaveMode.COPY && snapshot.potentialSavedBytes > 0) {
            parts += context.getString(R.string.jobs_notif_part_potential_savings, formatBytes(snapshot.potentialSavedBytes))
        }
        showResult(snapshot.jobId, context.getString(R.string.jobs_notif_title_done), parts.joinToString(" · "))
    }

    fun showInterrupted(jobId: Long, message: String) =
        showResult(jobId, context.getString(R.string.jobs_notif_title_interrupted), message)

    fun showPaused(jobId: Long, message: String) =
        showResult(jobId, context.getString(R.string.jobs_notif_title_paused), message)

    fun cancelProgress(jobId: Long) = manager.cancel(progressId(jobId))

    fun cancelAll(jobId: Long) {
        manager.cancel(progressId(jobId))
        manager.cancel(resultId(jobId))
    }

    private fun showResult(jobId: Long, title: String, text: String) {
        val notification = NotificationCompat.Builder(context, CHANNEL_RESULTS)
            .setSmallIcon(R.drawable.ic_stat_compress)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openJobIntent(jobId))
            .build()
        post(resultId(jobId), notification)
    }

    private fun post(id: Int, notification: Notification) {
        if (!canPost()) return
        try {
            manager.notify(id, notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call: notifications are best-effort.
        }
    }

    private fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return manager.areNotificationsEnabled()
    }

    private fun openJobIntent(jobId: Long): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_JOB_ID, jobId)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            jobId.toInt(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun formatBytes(bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

    companion object {
        const val CHANNEL_PROGRESS = "compression"
        const val CHANNEL_RESULTS = "compression_results"
        private const val ID_BASE = 10_000

        /** Ongoing (foreground) notification id; removed by WorkManager when the worker ends. */
        fun progressId(jobId: Long): Int = ID_BASE + (jobId * 2).toInt()

        /** Separate id for result notifications so they survive the foreground service teardown. */
        fun resultId(jobId: Long): Int = progressId(jobId) + 1
    }
}

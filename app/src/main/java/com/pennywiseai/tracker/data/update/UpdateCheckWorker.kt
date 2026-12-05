package com.pennywiseai.tracker.data.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pennywiseai.tracker.MainActivity
import com.pennywiseai.tracker.R
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * Once a day, when there's a network: looks for a new version and, the first time one
 * is found, says so in a notification. The check itself is throttled and ETag-cached
 * ([AppUpdates.check]), so this costs one tiny request.
 */
@HiltWorker
class UpdateCheckWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val updates: AppUpdates,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val release = updates.check() ?: return Result.success()
        val prefs = applicationContext.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
        if (prefs.getString(KEY_NOTIFIED, null) != release.version) {
            notify(release)
            prefs.edit().putString(KEY_NOTIFIED, release.version).apply()
        }
        return Result.success()
    }

    private fun notify(release: AppRelease) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, applicationContext.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            applicationContext, 0,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_ft_foreground)
            .setContentTitle(applicationContext.getString(R.string.update_available_title, release.version))
            .setContentText(applicationContext.getString(R.string.update_available_body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    companion object {
        private const val WORK_NAME = "app_update_check"
        private const val CHANNEL = "app_updates"
        private const val NOTIFICATION_ID = 7301
        private const val KEY_NOTIFIED = "notified_version"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

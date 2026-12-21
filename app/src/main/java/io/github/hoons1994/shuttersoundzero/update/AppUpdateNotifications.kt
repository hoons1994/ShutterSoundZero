package io.github.hoons1994.shuttersoundzero.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.core.SetupSettingsNavigator
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.data.withAppLanguage
import java.util.concurrent.TimeUnit

internal object AppUpdateNotifications {
    internal const val WORK = "daily-app-release-check"
    internal const val CHANNEL = "app_release_updates"
    private const val ID = 2003

    private fun request() = PeriodicWorkRequest.Builder(AppUpdateWorker::class.java, 24, TimeUnit.HOURS)
        .setInitialDelay(24, TimeUnit.HOURS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()

    @Synchronized
    fun scheduleIfEnabled(context: Context): Operation? {
        if (!PreferencesRepository.getInstance(context).appUpdateNotificationsEnabled) return null
        return try {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK, ExistingPeriodicWorkPolicy.KEEP, request()
            )
        } catch (error: RuntimeException) {
            Log.w("AppUpdates", "Scheduling failed: ${error.javaClass.simpleName}")
            null
        }
    }

    fun onAppReplaced(context: Context) {
        cancelNotice(context)
        scheduleIfEnabled(context)
    }

    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean): Operation? {
        PreferencesRepository.getInstance(context).appUpdateNotificationsEnabled = enabled
        return if (enabled) {
            scheduleIfEnabled(context)
        } else {
            cancelNotice(context)
            try {
                WorkManager.getInstance(context).cancelUniqueWork(WORK)
            } catch (error: RuntimeException) {
                // The persisted switch still prevents network access and delivery.
                Log.w("AppUpdates", "Cancellation failed: ${error.javaClass.simpleName}")
                null
            }
        }
    }

    private fun cancelNotice(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(ID)
        } catch (_: RuntimeException) {
            // Notification services may be unavailable during package replacement.
        }
    }

    private fun appAllowed(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) && NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun allowed(context: Context): Boolean = try {
        if (!appAllowed(context)) false else {
            val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL, context.withAppLanguage().getString(R.string.update_notifications_title),
                NotificationManager.IMPORTANCE_DEFAULT
            ))
            val channel = manager.getNotificationChannel(CHANNEL)
            channel != null && channel.importance != NotificationManager.IMPORTANCE_NONE
        }
    } catch (_: RuntimeException) {
        false
    }

    fun openSettings(context: Context) = SetupSettingsNavigator.launchSettings(
        primary = {
            val action = if (appAllowed(context)) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                else Settings.ACTION_APP_NOTIFICATION_SETTINGS
            context.startActivity(Intent(action).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                if (action == Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS) {
                    putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        },
        fallback = { context.startActivity(SetupSettingsNavigator.appPermissionSettingsIntent(context)) }
    )

    internal fun notification(context: Context, release: LatestRelease): android.app.Notification {
        val strings = context.withAppLanguage()
        val open = PendingIntent.getActivity(
            context, ID,
            Intent(context, ReleaseNotesActivity::class.java)
                .setIdentifier(release.tag)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_update_download)
            .setContentTitle(strings.getString(R.string.update_notification_available, release.tag.displayVersion()))
            .setContentText(strings.getString(R.string.app_update_view_release))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
    }

    // Serialize delivery with the switch so disabling during a lookup cannot leave a late alert.
    @Synchronized
    fun notifyIfNew(context: Context, result: UpdateCheckResult) {
        val prefs = PreferencesRepository.getInstance(context)
        if (!result.shouldNotify(prefs.appUpdateNotificationsEnabled, prefs.lastNotifiedUpdateTag)) return
        if (!allowed(context)) return
        try {
            NotificationManagerCompat.from(context).notify(ID, notification(context, result.release))
            prefs.lastNotifiedUpdateTag = result.release.tag
        } catch (_: SecurityException) {
            // A permission change between check and post must not consume the version.
        }
    }
}

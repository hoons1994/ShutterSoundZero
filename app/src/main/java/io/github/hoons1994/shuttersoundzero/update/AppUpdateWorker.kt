package io.github.hoons1994.shuttersoundzero.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.hoons1994.shuttersoundzero.AppDependencies
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

internal class AppUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val prefs = PreferencesRepository.getInstance(app)
        if (!prefs.appUpdateNotificationsEnabled || !AppUpdateNotifications.allowed(app)) {
            return Result.success()
        }
        val result = try {
            AppDependencies.appUpdates().check(currentVersionName(app))
        } catch (_: UpdateCheckException) {
            // Leave the next attempt to the daily schedule, including GitHub rate limits.
            return Result.success()
        }
        deliverIfActive { AppUpdateNotifications.notifyIfNew(app, result) }
        return Result.success()
    }
}

internal suspend inline fun deliverIfActive(deliver: () -> Unit) {
    currentCoroutineContext().ensureActive()
    deliver()
}

internal fun UpdateCheckResult.shouldNotify(enabled: Boolean, lastTag: String?): Boolean {
    if (!enabled || status != UpdateStatus.AVAILABLE) return false
    val last = lastTag?.let { AppVersion.parse(it) } ?: return true
    return release.version > last
}

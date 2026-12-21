package io.github.hoons1994.shuttersoundzero.update

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import androidx.work.WorkManager
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateNotificationsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun dailyCheckIsUniqueRequiresNetworkAndCanBeCancelled() {
        val manager = WorkManager.getInstance(context)
        val prefs = PreferencesRepository.getInstance(context)
        val original = prefs.appUpdateNotificationsEnabled
        fun active() = manager.getWorkInfosForUniqueWork(AppUpdateNotifications.WORK)
            .get(15, TimeUnit.SECONDS).filterNot { it.state.isFinished }
        fun toggle(enabled: Boolean) {
            requireNotNull(AppUpdateNotifications.setEnabled(context, enabled)).result.get(15, TimeUnit.SECONDS)
        }
        try {
            toggle(true)
            val job = active().single()
            assertEquals(TimeUnit.HOURS.toMillis(24), requireNotNull(job.periodicityInfo).repeatIntervalMillis)
            assertEquals(TimeUnit.HOURS.toMillis(24), job.initialDelayMillis)
            assertEquals(NetworkType.CONNECTED, job.constraints.requiredNetworkType)
            toggle(true)
            assertEquals(job.id, active().single().id)
            toggle(false)
            assertNull(AppUpdateNotifications.scheduleIfEnabled(context))
            assertTrue(active().isEmpty())
        } finally {
            toggle(original)
        }
    }

    @Test fun releaseNoticeHasASeparateChannelAndOpensTheTaggedRelease() {
        val release = LatestRelease("v1.6.12", AppVersion(1, 6, 12))
        val notice = AppUpdateNotifications.notification(context, release)
        assertEquals("app_release_updates", notice.channelId)
        assertTrue(notice.extras.getCharSequence(Notification.EXTRA_TITLE).toString().contains(release.tag))
        assertNotNull(notice.contentIntent)
        val expected = PendingIntent.getActivity(
            context, 2003,
            Intent(context, ReleaseNotesActivity::class.java).setIdentifier(release.tag),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        )
        assertEquals(expected, notice.contentIntent)
        assertEquals("https://github.com/hoons1994/ShutterSoundZero/releases/tag/v1.6.12", releasePageForTag(release.tag))
        assertNull(releasePageForTag(null))
        assertNull(releasePageForTag("https://example.org"))
        assertNull(releasePageForTag("v1.6.12/other"))
        assertTrue(notice.flags and Notification.FLAG_AUTO_CANCEL != 0)
    }
}

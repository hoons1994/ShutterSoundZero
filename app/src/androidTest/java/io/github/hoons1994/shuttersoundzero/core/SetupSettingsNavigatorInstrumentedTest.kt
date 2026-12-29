package io.github.hoons1994.shuttersoundzero.core

import android.app.Application
import android.app.ActivityManager
import android.os.SystemClock
import io.github.hoons1994.shuttersoundzero.service.PairingForegroundService
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hoons1994.shuttersoundzero.AppDependencies
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.core.coordination.CameraMuteOperationGate
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import io.github.hoons1994.shuttersoundzero.ui.main.MainScreenViewModel
import io.github.hoons1994.shuttersoundzero.ui.notification.PairingNotificationHelper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SetupSettingsNavigatorInstrumentedTest {
    private fun awaitPairingState(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 5_000
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(25)
        assertTrue("Pairing service did not reach expected state", condition())
    }

    @Suppress("DEPRECATION")
    private fun pairingStopped(): Boolean =
        application.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
            .none { it.service.className == PairingForegroundService::class.java.name }

    @Test fun inactiveRejectedStartsStopAndReplacementKeepsItsTarget() {
        val prefs = PreferencesRepository.getInstance(application)
        assertTrue(pairingStopped())
        val original = prefs.beginPairingSetup(true)
        var ownedRevision = original.revision
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                fun start(revision: Long) {
                    scenario.onActivity {
                        assertTrue(PairingForegroundService.start(it, true, setupRevision = revision))
                    }
                }
                requireNotNull(CameraMuteOperationGate.tryBeginRequest()).use {
                    start(original.revision)
                    awaitPairingState(::pairingStopped)
                }
                start(original.revision - 1)
                awaitPairingState(::pairingStopped)
                scenario.onActivity { assertTrue(PairingForegroundService.submitCode(it, "123456", "expired")) }
                awaitPairingState(::pairingStopped)
                assertEquals(original, prefs.pendingPairingSetup())

                start(original.revision)
                awaitPairingState { PairingForegroundService.codePrompt.value?.revision == original.revision }
                val replacement = prefs.beginPairingSetup(false)
                ownedRevision = replacement.revision
                awaitPairingState { pairingStopped() && PairingForegroundService.codePrompt.value == null }
                assertEquals(replacement, prefs.pendingPairingSetup())
            }
        } finally {
            application.stopService(Intent(application, PairingForegroundService::class.java))
            prefs.finishPairingSetup(ownedRevision)
        }
    }

    @Test fun busyOperationPreservesAuthenticatedRequestAndDoesNotOpenSettings() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val prefs = PreferencesRepository.getInstance(application)
            val request = prefs.beginPairingSetup(false)
            val claim = requireNotNull(CameraMuteOperationGate.tryBeginRequest())
            try {
                prefs.recordPairingAuthenticated(request.revision)
                val before = prefs.pendingPairingSetup()
                val context = RecordingContext(application, 0)
                val model = MainScreenViewModel(application, androidx.lifecycle.SavedStateHandle())
                model.startNotificationPairing(context, targetMuted = true, resetIdentity = true)
                assertEquals(before, prefs.pendingPairingSetup())
                assertTrue(context.attempts.isEmpty())
                assertEquals(0, context.serviceStarts)
                assertEquals(R.string.camera_operation_busy, model.uiState.value.errorMessage)
            } finally {
                claim.close()
                prefs.finishPairingSetup(request.revision)
            }
        }
    }

    private fun readyViewModel() = MainScreenViewModel(
        application, AppDependencies.changeCameraMute(application), AppDependencies.cameraSettings(application),
        developerOptionsState = { true }, wirelessDebuggingState = { true }, wifiConnected = { true },
        savedStateHandle = androidx.lifecycle.SavedStateHandle()
    )

    @Test fun homeApplyRetryPreservesSavedEndpointAndDoesNotAskForAnotherCode() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val prefs = PreferencesRepository.getInstance(application)
            val savedPort = prefs.lastConnectPort
            val savedIssue = prefs.lastSetupIssue
            val request = prefs.beginPairingSetup(true)
            try {
                val viewModel = readyViewModel()
                prefs.recordPairingAuthenticated(request.revision)
                prefs.lastConnectPort = 43210
                prefs.lastSetupIssue = SetupIssue.CAMERA_APPLY
                val context = RecordingContext(application, 0)
                viewModel.startNotificationPairing(context)
                assertEquals(43210, prefs.lastConnectPort)
                assertEquals(SetupIssue.CAMERA_APPLY, prefs.lastSetupIssue)
                assertEquals(request.revision, context.serviceIntent!!.getLongExtra("setup_revision", -1L))
                assertTrue(requireNotNull(prefs.pendingPairingSetup()).authenticated)
                assertEquals(R.string.pairing_help_connection_retry, viewModel.uiState.value.infoMessage)
            } finally {
                prefs.finishPairingSetup(request.revision)
                prefs.lastConnectPort = savedPort
                prefs.lastSetupIssue = savedIssue
            }
        }
    }

    @Test fun rejectedPairingStartKeepsTheRequestAndOnlyClearsStateOnRetry() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val prefs = PreferencesRepository.getInstance(application)
            val savedPort = prefs.lastConnectPort
            val savedHistory = prefs.hasAdbLinkageHistory
            val savedIssue = prefs.lastSetupIssue
            val request = prefs.beginPairingSetup(targetMuted = false, resetIdentity = true)
            try {
                val viewModel = readyViewModel()
                prefs.lastConnectPort = 43210
                prefs.lastSetupIssue = SetupIssue.PAIRING_DISCOVERY
                val context = RecordingContext(application, 0)
                for (failure in listOf(IllegalStateException(), SecurityException(), null)) {
                    context.startServiceResult = { if (failure != null) throw failure else null }
                    viewModel.startNotificationPairing(context)
                    assertNull(viewModel.uiState.value.infoMessage)
                    assertEquals(R.string.pairing_start_failed, viewModel.uiState.value.errorMessage)
                    assertEquals(request, prefs.pendingPairingSetup())
                    assertEquals(43210, prefs.lastConnectPort)
                    assertEquals(SetupIssue.PAIRING_DISCOVERY, prefs.lastSetupIssue)
                }
                context.startServiceResult = { it.component }
                viewModel.startNotificationPairing(context)
                assertEquals(4, context.serviceStarts)
                assertEquals(request.revision, context.serviceIntent!!.getLongExtra("setup_revision", -1L))
                assertFalse(context.serviceIntent!!.getBooleanExtra("target_muted", true))
                assertTrue(context.serviceIntent!!.getBooleanExtra("reset_identity", false))
                assertEquals(-1, prefs.lastConnectPort)
                assertNull(prefs.lastSetupIssue)
                assertNull(viewModel.uiState.value.errorMessage)
                assertEquals(R.string.main_pairing_code_entry_guidance, viewModel.uiState.value.infoMessage)
            } finally {
                prefs.finishPairingSetup(request.revision)
                prefs.lastConnectPort = savedPort
                prefs.hasAdbLinkageHistory = savedHistory
                prefs.lastSetupIssue = savedIssue
            }
        }
    }

    @Test fun notificationSettingsFallsBackToAppDetailsAndReportsBothFailures() {
        val context = RecordingContext(application, failures = 1)
        assertTrue(PairingNotificationHelper.openNotificationSettings(context).isSuccess)
        assertEquals(2, context.attempts.size)
        assertEquals(application.packageName, context.attempts.first().getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, context.attempts.last().action)
        assertEquals("package:${application.packageName}", context.attempts.last().dataString)
        val blocked = RecordingContext(application, failures = Int.MAX_VALUE)
        assertTrue(PairingNotificationHelper.openNotificationSettings(blocked).isFailure)
        assertEquals(2, blocked.attempts.size)
        assertEquals(0, blocked.serviceStarts)
    }

    @Test fun permissionSettingsTargetsOnlyThisAppAndReportsUnavailableSettings() {
        val context = RecordingContext(application, failures = 0)
        assertTrue(SetupSettingsNavigator.openAppPermissionSettings(context).isSuccess)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, context.attempts.single().action)
        assertEquals("com.android.settings", context.attempts.single().`package`)
        assertTrue(context.attempts.single().flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals("package:${application.packageName}", context.attempts.single().data.toString())
        assertTrue(SetupSettingsNavigator.openAppPermissionSettings(RecordingContext(application, Int.MAX_VALUE)).isFailure)
    }

    private val application: Application get() = ApplicationProvider.getApplicationContext()

    @Test fun wifiSettingsUsesTheActivityTaskAndReportsLaunchFailure() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val context = RecordingContext(activity, failures = 0)
                assertTrue(SetupSettingsNavigator.openWifiSettings(context).isSuccess)
                val intent = context.attempts.single()
                assertEquals(Settings.ACTION_WIFI_SETTINGS, intent.action)
                assertEquals(0, intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        val context = RecordingContext(application, failures = 1)
        assertTrue(SetupSettingsNavigator.openWifiSettings(context).isFailure)
        assertTrue(context.attempts.single().flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun primarySettingsLaunchKeepsItsIntentAndDoesNotRetry() {
        val context = RecordingContext(application, failures = 0)
        assertTrue(SetupSettingsNavigator.openWirelessDebuggingOrDevOptions(context).isSuccess)
        assertEquals(1, context.attempts.size)
        assertEquals("com.android.settings", context.attempts.single().`package`)
        assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, context.attempts.single().action)
        assertTrue(context.attempts.single().flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun fallbackSettingsLaunchDropsThePackageAndKeepsTheAction() {
        val context = RecordingContext(application, failures = 1)
        assertTrue(SetupSettingsNavigator.openWirelessDebuggingOrDevOptions(context).isSuccess)
        assertEquals(2, context.attempts.size)
        assertEquals("com.android.settings", context.attempts.first().`package`)
        assertNull(context.attempts.last().`package`)
        assertEquals(context.attempts.first().action, context.attempts.last().action)
    }

    @Test fun bothSettingsLaunchFailuresAreReported() {
        val context = RecordingContext(application, failures = Int.MAX_VALUE)
        assertTrue(SetupSettingsNavigator.openWirelessDebuggingOrDevOptions(context).isFailure)
        assertEquals(2, context.attempts.size)
    }

    @Test fun failedSettingsLaunchDoesNotStartPairingOrDiscardSavedRecoveryState() {
        verifyPairingFlow(failures = Int.MAX_VALUE, shouldStart = false)
    }

    @Test fun successfulSettingsLaunchPrecedesPairingServiceAndGuidance() {
        verifyPairingFlow(failures = 0, shouldStart = true)
    }

    private fun verifyPairingFlow(failures: Int, shouldStart: Boolean) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val prefs = PreferencesRepository.getInstance(application)
            val savedPort = prefs.lastConnectPort
            val savedIssue = prefs.lastSetupIssue
            val request = prefs.beginPairingSetup(true)
            try {
                val context = RecordingContext(application, failures)
                val viewModel = readyViewModel()
                prefs.lastConnectPort = 43210
                prefs.lastSetupIssue = SetupIssue.PAIRING_DISCOVERY
                viewModel.startNotificationPairing(context)
                if (shouldStart) {
                    assertEquals(listOf("settings", "service"), context.events)
                    assertEquals(1, context.serviceStarts)
                    assertEquals(application.getString(R.string.main_pairing_code_entry_guidance), viewModel.uiState.value.infoMessage?.let(application::getString))
                    assertNull(viewModel.uiState.value.errorMessage)
                    assertEquals(-1, prefs.lastConnectPort)
                } else {
                    assertEquals(0, context.serviceStarts)
                    assertNull(viewModel.uiState.value.infoMessage)
                    assertEquals(application.getString(R.string.settings_launch_failed), viewModel.uiState.value.errorMessage?.let(application::getString))
                    assertEquals(43210, prefs.lastConnectPort)
                    assertEquals(SetupIssue.PAIRING_DISCOVERY, prefs.lastSetupIssue)
                }
            } finally {
                prefs.finishPairingSetup(request.revision)
                prefs.lastConnectPort = savedPort
                prefs.lastSetupIssue = savedIssue
            }
        }
    }

    private class RecordingContext(base: Context, private val failures: Int) : ContextWrapper(base) {
        val attempts = mutableListOf<Intent>()
        val events = mutableListOf<String>()
        var serviceStarts = 0
        var startServiceResult: (Intent) -> ComponentName? = { it.component }
        var serviceIntent: Intent? = null
        override fun startActivity(intent: Intent) {
            attempts.add(intent)
            events.add("settings")
            if (attempts.size <= failures) throw ActivityNotFoundException("injected settings launch failure")
        }
        override fun startForegroundService(service: Intent): ComponentName? {
            serviceIntent = Intent(service)
            serviceStarts++
            events.add("service")
            return startServiceResult(service)
        }
        override fun startService(service: Intent): ComponentName? = startForegroundService(service)
    }
}

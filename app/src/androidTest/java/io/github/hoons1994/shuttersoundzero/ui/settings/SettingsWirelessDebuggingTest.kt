package io.github.hoons1994.shuttersoundzero.ui.settings

import io.github.hoons1994.shuttersoundzero.testing.targetString
import io.github.hoons1994.shuttersoundzero.R
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.mutableStateOf
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.hoons1994.shuttersoundzero.core.CscMuteManager
import io.github.hoons1994.shuttersoundzero.core.DeveloperOptionsManager
import io.github.hoons1994.shuttersoundzero.core.WifiConnectionStatus
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Exercises the real Settings observer without resuming the Activity. Emulator only. */
class SettingsWirelessDebuggingTest {
    @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test fun reapplyGuideAdvancesWhenWirelessDebuggingIsEnabled() = verifyPrompt(muted = false)
    @Test fun restoreGuideAdvancesWhenWirelessDebuggingIsEnabled() = verifyPrompt(muted = true)

    private fun verifyPrompt(muted: Boolean) {
        assumeTrue("System settings changes are limited to an emulator", isEmulator())
        val context = composeTestRule.activity
        val resolver = context.contentResolver
        val permission = "android.permission.WRITE_SECURE_SETTINGS"
        val hadPermission = CscMuteManager.hasWritePermission(context)
        val developerOptions = Settings.Global.getString(resolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
        val wireless = Settings.Global.getString(resolver, "adb_wifi_enabled")
        val csc = Settings.System.getString(resolver, CscMuteManager.CSC_KEY)
        assumeTrue("Original settings must be safely restorable", listOf(developerOptions, wireless, csc).all {
            it == null || it.toIntOrNull() != null
        })
        try {
            shell("pm grant ${context.packageName} $permission")
            shell("settings put global development_settings_enabled 1")
            val showSettings = mutableStateOf(false)
            composeTestRule.setContent {
                if (showSettings.value) SettingsScreen(onBackClick = {})
                else androidx.compose.material3.Text("무선 디버깅 테스트 준비")
            }
            composeTestRule.onNodeWithText("무선 디버깅 테스트 준비").assertExists()
            // A fresh AVD otherwise opens SystemUI's Wi-Fi approval Activity in the middle
            // of the assertion, hiding every Compose root and introducing ON_RESUME.
            // Approve only this emulator network before exercising the observer.
            approveEmulatorWifiNetwork()
            shell("settings put global adb_wifi_enabled 0")
            awaitCondition("Wireless debugging did not stop before the test") {
                DeveloperOptionsManager.readWirelessDebuggingEnabled(context) == false
            }
            shell("settings put system ${CscMuteManager.CSC_KEY} ${if (muted) 0 else 1}")
            composeTestRule.runOnIdle { showSettings.value = true }
            composeTestRule.onNodeWithText(
                if (muted) targetString(R.string.settings_restore) else targetString(R.string.settings_reapply)
            ).performClick()
            composeTestRule.onNodeWithText(targetString(R.string.guide_wireless_title)).assertExists()

            val resumeEvents = AtomicInteger()
            val lifecycleObserver = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) resumeEvents.incrementAndGet()
            }
            composeTestRule.runOnIdle {
                context.lifecycle.addObserver(lifecycleObserver)
                resumeEvents.set(0) // Ignore the initial lifecycle catch-up callback.
            }
            try {
                // A provider notification must advance the guide without a lifecycle refresh.
                shell("settings put global adb_wifi_enabled 1")
                composeTestRule.waitUntil(timeoutMillis = 10_000) {
                    val settingsVisible = composeTestRule.onAllNodesWithText(targetString(R.string.action_settings))
                        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                    val nextStepVisible = composeTestRule.onAllNodesWithText(targetString(if (muted) R.string.guide_restore_title else R.string.guide_apply_title))
                        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                    settingsVisible && nextStepVisible
                }
                composeTestRule.onNodeWithText(targetString(R.string.action_settings)).assertExists()
                assertTrue(DeveloperOptionsManager.readWirelessDebuggingEnabled(context) == true)
                assertEquals("The observer must work without ON_RESUME", 0, resumeEvents.get())
            } finally {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    context.lifecycle.removeObserver(lifecycleObserver)
                }
            }
        } finally {
            restoreSetting("system", CscMuteManager.CSC_KEY, csc)
            restoreSetting("global", "adb_wifi_enabled", wireless)
            restoreSetting("global", Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, developerOptions)
            if (!hadPermission) shell("pm revoke ${context.packageName} $permission")
        }
    }

    private fun restoreSetting(namespace: String, key: String, value: String?) {
        if (value == null) shell("settings delete $namespace $key")
        else {
            // These three test settings are numeric; never interpolate arbitrary provider data.
            val numericValue = value.toInt()
            shell("settings put $namespace $key $numericValue")
        }
    }

    /** The CI creates disposable AVDs; never approve a network on a physical device. */
    private fun approveEmulatorWifiNetwork() {
        check(isEmulator())
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = composeTestRule.activity
        val automation = instrumentation.uiAutomation
        val originalFlags = automation.serviceInfo.flags
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        try {
            shell("svc wifi enable")
            var connectedSince: Long? = null
            awaitCondition("The disposable emulator did not connect to Wi-Fi") {
                val now = SystemClock.elapsedRealtime()
                connectedSince = if (WifiConnectionStatus.isWifiConnected(instrumentation.targetContext)) {
                    connectedSince ?: now
                } else null
                connectedSince?.let { now - it >= 1_000 } == true
            }
            // Force an actual off -> on transition rather than accepting a stale
            // enabled value left by an earlier real Settings Activity.
            shell("settings put global adb_wifi_enabled 0")
            var disabledSince: Long? = null
            awaitCondition("Wireless debugging did not reset before approval") {
                val now = SystemClock.elapsedRealtime()
                disabledSince = if (DeveloperOptionsManager.readWirelessDebuggingEnabled(instrumentation.targetContext) == false) {
                    disabledSince ?: now
                } else null
                disabledSince?.let { now - it >= 1_000 } == true
            }
            shell("settings put global adb_wifi_enabled 1")
            var enableAttempts = 1
            var lastEnableAt = SystemClock.elapsedRealtime()
            var resetSince: Long? = null
            var readySince: Long? = null
            var approvalState = "waiting"
            awaitCondition("The emulator Wi-Fi debugging approval did not complete", { "; $approvalState" }) {
                val wifiApprovalActive = shell("dumpsys activity activities").lineSequence().any {
                    it.contains("ResumedActivity") && it.contains("WifiDebuggingActivity")
                }
                val wirelessEnabled = DeveloperOptionsManager.readWirelessDebuggingEnabled(instrumentation.targetContext)
                var activityReady = false
                instrumentation.runOnMainSync {
                    activityReady = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        activity.hasWindowFocus()
                }
                approvalState = "approval=${if (wifiApprovalActive) "visible" else "absent"}; " +
                    "wireless=$wirelessEnabled; activityReady=$activityReady; enableAttempts=$enableAttempts"
                val now = SystemClock.elapsedRealtime()
                // The OS can reset the first enable while Wi-Fi/adbd is still starting.
                // Retry only that observed reset, at most three times in the same setup
                // deadline. Never retry or relax the observer assertions below.
                resetSince = if (!wifiApprovalActive && wirelessEnabled == false &&
                    WifiConnectionStatus.isWifiConnected(instrumentation.targetContext)) resetSince ?: now else null
                if (enableAttempts < 3 && now - lastEnableAt >= 2_000 &&
                    resetSince?.let { now - it >= 1_000 } == true) {
                    shell("settings put global adb_wifi_enabled 1")
                    enableAttempts++
                    lastEnableAt = SystemClock.elapsedRealtime()
                    resetSince = null
                }
                if (wifiApprovalActive) {
                    // On API 32 the active accessibility root can still belong to the
                    // previous window when the SystemUI Activity is already resumed.
                    // Inspect interactive windows as well, and refresh their snapshots.
                    val roots = automation.windows.mapNotNull { it.root } +
                        listOfNotNull(automation.rootInActiveWindow)
                    for (root in roots) {
                        root.refresh()
                        if (root.packageName?.toString() !in setOf("com.android.systemui", "android")) continue
                        val checkbox = root.findAccessibilityNodeInfosByViewId("android:id/alwaysUse")
                            .singleOrNull()
                        val allow = root.findAccessibilityNodeInfosByViewId("android:id/button1")
                            .singleOrNull()
                        if (checkbox != null && allow != null && allow.isEnabled) {
                            if (!checkbox.isChecked) {
                                check(checkbox.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                            }
                            check(allow.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                            approvalState = "approval accepted"
                            break
                        }
                    }
                }
                // The setting becomes true before the approval Activity appears. Require a
                // stable return to the test Activity. Internal adbd properties are SELinux-
                // restricted even for shell and are not a readiness signal for this UI test.
                val ready = !wifiApprovalActive &&
                    wirelessEnabled == true && activityReady
                readySince = if (ready) readySince ?: now else null
                readySince?.let { now - it >= 1_000 } == true
            }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
        }
    }

    private fun awaitCondition(message: String, diagnostic: () -> String = { "" }, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        fail(message + diagnostic())
    }

    private fun shell(command: String): String {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor)
            .bufferedReader().use { it.readText() }
    }

    private fun isEmulator(): Boolean = Build.FINGERPRINT.startsWith("generic") ||
        Build.FINGERPRINT.startsWith("google/sdk_gphone") || Build.MODEL.contains("sdk_gphone")
}

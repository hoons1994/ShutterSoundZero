package io.github.hoons1994.shuttersoundzero.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.testing.targetString
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SetupGuideDialogTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun reapplyingAfterAnUpdateGuidesEachStepWithoutReinstallingOrPairingAgain() {
        val developer = mutableStateOf(false)
        val wifi = AtomicBoolean(false)
        val wireless = mutableStateOf<Boolean?>(false)
        var phoneInfoOpens = 0
        var wifiOpens = 0
        var wirelessOpens = 0
        var applies = 0
        rule.setContent {
            SetupGuideDialog(developer.value, wireless.value, pairingRequired = false, targetMuted = true,
                wifiConnected = rememberGuideWifiConnected { wifi.get() }, onOpenWifiSettings = { wifiOpens++ },
                onOpenSoftwareInfo = { phoneInfoOpens++ }, onOpenWirelessDebugging = { wirelessOpens++ },
                onContinue = { applies++ }, onDismiss = {})
        }
        rule.onNodeWithText(targetString(R.string.guide_developer_body)).assertExists()
        rule.onNodeWithText(targetString(R.string.setup_open_device_info)).performClick()
        rule.runOnIdle {
            assertEquals(1, phoneInfoOpens)
            assertEquals(0, applies)
            developer.value = true
        }
        rule.onNodeWithText(targetString(R.string.wifi_open)).performClick()
        val scenario = rule.activityRule.scenario
        scenario.moveToState(Lifecycle.State.STARTED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        rule.onNodeWithText(targetString(R.string.wifi_needed)).assertIsDisplayed()
        rule.onNodeWithText(targetString(R.string.action_later)).assertIsDisplayed()
        rule.onNodeWithText(targetString(R.string.wireless_enable)).assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(1, wifiOpens)
            assertEquals(0, wirelessOpens)
            assertEquals(0, applies)
        }
        rule.onNodeWithText(targetString(R.string.wifi_open)).performClick()
        scenario.moveToState(Lifecycle.State.STARTED)
        wifi.set(true)
        scenario.moveToState(Lifecycle.State.RESUMED)
        rule.onNodeWithText(targetString(R.string.guide_wireless_title)).assertIsDisplayed()
        rule.onNodeWithText(targetString(R.string.guide_wireless_body), substring = true).assertExists()
        rule.onNodeWithText(targetString(R.string.wireless_enable)).performClick()
        rule.runOnIdle {
            assertEquals(2, wifiOpens)
            assertEquals(1, wirelessOpens)
            wireless.value = true
        }
        rule.onNodeWithText(targetString(R.string.guide_apply_title)).assertIsDisplayed()
        rule.onNodeWithText(targetString(R.string.guide_pairing_title)).assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, applies) }
        rule.onNodeWithText(targetString(R.string.home_reapply)).performClick()
        rule.runOnIdle { assertEquals(1, applies) }
    }

    @Test fun lastGuideStepNamesTheActualNotificationHomeAndRestoreActions() {
        val needsCode = mutableStateOf(true)
        rule.setContent {
            SetupGuideDialog(true, true, pairingRequired = needsCode.value, targetMuted = false,
                wifiConnected = true, onOpenWifiSettings = {}, onOpenSoftwareInfo = {},
                onOpenWirelessDebugging = {}, onContinue = {}, onDismiss = {})
        }
        val pairing = rule.activity.getString(
            R.string.guide_pairing_body,
            targetString(R.string.guide_start_pairing),
            targetString(R.string.pairing_action_enter_code),
            targetString(R.string.pairing_restore_notification)
        )
        rule.onNodeWithText(pairing).assertExists()
        rule.onNodeWithText(targetString(R.string.guide_start_pairing)).assertIsDisplayed()
        rule.runOnIdle { needsCode.value = false }
        val restore = targetString(R.string.restore_action)
        rule.onNodeWithText(rule.activity.getString(R.string.guide_restore_body, restore)).assertExists()
        rule.onNodeWithText(restore).assertIsDisplayed()
        rule.onNodeWithText(pairing).assertDoesNotExist()
    }

    @Test fun turningDeveloperOptionsOffAgainReturnsToBuildNumberInstructions() {
        val developer = mutableStateOf(true)
        val confirmed = mutableStateOf(false)
        rule.setContent {
            SetupGuideDialog(developer.value, false, pairingRequired = true, targetMuted = false,
                developerConfirmedByUser = confirmed.value, onConfirmDeveloperOptions = { confirmed.value = true },
                wifiConnected = true, onOpenWifiSettings = {},
                onOpenSoftwareInfo = {}, onOpenWirelessDebugging = {}, onContinue = {}, onDismiss = {})
        }
        rule.onNodeWithText(targetString(R.string.guide_wireless_title)).assertExists()
        rule.onNodeWithText(targetString(R.string.guide_wireless_pairing_body), substring = true).assertExists()
        rule.onNodeWithText(targetString(R.string.guide_wireless_body), substring = true).assertDoesNotExist()
        rule.runOnIdle { developer.value = false }
        rule.onNodeWithText(targetString(R.string.guide_developer_title)).assertExists()
        rule.onNodeWithText(targetString(R.string.guide_developer_body)).assertExists()
        rule.onNodeWithText(targetString(R.string.guide_developer_confirmed)).performScrollTo().performClick()
        rule.onNodeWithText(targetString(R.string.guide_wireless_body), substring = true).assertExists()
        rule.onNodeWithText(targetString(R.string.guide_wireless_pairing_body), substring = true).assertDoesNotExist()
        rule.onNodeWithText(targetString(R.string.guide_wireless_confirmed)).assertDoesNotExist()
    }

    @Test fun unreadableWirelessSettingOffersAnExplicitNextStepAndCanBeDeferred() {
        val wifi = mutableStateOf(true)
        var dismissals = 0
        rule.setContent {
            SetupGuideDialog(true, null, pairingRequired = true, targetMuted = false,
                wifiConnected = wifi.value, onOpenWifiSettings = {},
                onOpenSoftwareInfo = {}, onOpenWirelessDebugging = {}, onContinue = {},
                onDismiss = { dismissals++ })
        }
        rule.onNodeWithText(targetString(R.string.guide_wireless_title)).assertExists()
        rule.onNodeWithText(targetString(R.string.guide_wireless_confirmed)).performScrollTo().performClick()
        rule.onNodeWithText(targetString(R.string.guide_pairing_title)).assertExists()
        rule.onNodeWithText(targetString(R.string.guide_start_pairing)).assertIsDisplayed()
        rule.runOnIdle { wifi.value = false }
        rule.onNodeWithText(targetString(R.string.wifi_open)).assertIsDisplayed()
        rule.onNodeWithText(targetString(R.string.guide_start_pairing)).assertDoesNotExist()
        rule.onNodeWithText(targetString(R.string.action_later)).performClick()
        rule.runOnIdle { assertEquals(1, dismissals) }
    }
}

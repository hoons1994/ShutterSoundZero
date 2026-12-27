package io.github.hoons1994.shuttersoundzero.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class SetupGuideStepTest {
    @Test fun onlyPairingWithoutManualConfirmationStartsNotificationsOnWirelessOpen() {
        assertEquals(true, startsPairingOnWirelessOpen(pairingRequired = true, developerConfirmedByUser = false))
        assertEquals(false, startsPairingOnWirelessOpen(pairingRequired = true, developerConfirmedByUser = true))
        for (manual in listOf(false, true)) {
            assertEquals(false, startsPairingOnWirelessOpen(pairingRequired = false, developerConfirmedByUser = manual))
        }
    }

    @Test fun resettingDeveloperOptionsAfterAnUpdateRepeatsTheFullGuide() {
        assertEquals(SetupGuideStep.CONNECT_OR_APPLY, resolveSetupGuideStep(true, true, wifiConnected = true))
        assertEquals(SetupGuideStep.DEVELOPER_OPTIONS, resolveSetupGuideStep(false, false, wifiConnected = true))
        assertEquals(SetupGuideStep.WIRELESS_DEBUGGING, resolveSetupGuideStep(true, false, wifiConnected = true))
        assertEquals(SetupGuideStep.CONNECT_OR_APPLY, resolveSetupGuideStep(true, true, wifiConnected = true))
    }

    @Test fun staleWirelessStateCannotSkipBuildNumberInstructions() {
        for (wireless in listOf(true, false, null)) {
            assertEquals(SetupGuideStep.DEVELOPER_OPTIONS,
                resolveSetupGuideStep(false, wireless, wifiConnected = true, wirelessConfirmedByUser = true))
        }
    }

    @Test fun unreadableWirelessSettingNeedsExplicitConfirmation() {
        assertEquals(SetupGuideStep.WIRELESS_DEBUGGING, resolveSetupGuideStep(true, null, wifiConnected = true))
        assertEquals(SetupGuideStep.CONNECT_OR_APPLY,
            resolveSetupGuideStep(true, null, wifiConnected = true, wirelessConfirmedByUser = true))
        assertEquals(SetupGuideStep.WIRELESS_DEBUGGING,
            resolveSetupGuideStep(true, false, wifiConnected = true, wirelessConfirmedByUser = true))
    }

    @Test fun manualDeveloperConfirmationRequiresTheWirelessDebuggingStep() {
        for (wireless in listOf(true, false, null)) {
            assertEquals(
                SetupGuideStep.WIRELESS_DEBUGGING,
                resolveSetupGuideStep(false, wireless, wifiConnected = true, developerConfirmedByUser = true)
            )
            assertEquals(
                if (wireless == false) SetupGuideStep.WIRELESS_DEBUGGING else SetupGuideStep.CONNECT_OR_APPLY,
                resolveSetupGuideStep(false, wireless, wifiConnected = true,
                    wirelessConfirmedByUser = true, developerConfirmedByUser = true)
            )
        }
    }

    @Test fun returningFromWifiSettingsUsesTheCurrentConnection() {
        assertEquals(SetupGuideStep.DEVELOPER_OPTIONS, resolveSetupGuideStep(false, false, wifiConnected = false))
        assertEquals(SetupGuideStep.WIFI_CONNECTION, resolveSetupGuideStep(true, false, wifiConnected = false))
        assertEquals(SetupGuideStep.WIRELESS_DEBUGGING, resolveSetupGuideStep(true, false, wifiConnected = true))
        assertEquals(SetupGuideStep.CONNECT_OR_APPLY, resolveSetupGuideStep(true, true, wifiConnected = true))
        assertEquals(SetupGuideStep.WIFI_CONNECTION, resolveSetupGuideStep(true, true, wifiConnected = false))
    }

    @Test fun confirmedOrStaleDebuggingStateCannotSkipWifi() {
        for (wireless in listOf(true, false, null)) {
            assertEquals(SetupGuideStep.WIFI_CONNECTION, resolveSetupGuideStep(false, wireless, wifiConnected = false,
                wirelessConfirmedByUser = true, developerConfirmedByUser = true))
        }
    }
}

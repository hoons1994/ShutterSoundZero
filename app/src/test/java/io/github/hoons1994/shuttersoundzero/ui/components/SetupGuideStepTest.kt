package io.github.hoons1994.shuttersoundzero.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class SetupGuideStepTest {
    @Test fun resettingDeveloperOptionsAfterAnUpdateRepeatsTheFullGuide() {
        assertEquals(SetupGuideStep.CONNECT_OR_APPLY, resolveSetupGuideStep(true, true))
        assertEquals(SetupGuideStep.DEVELOPER_OPTIONS, resolveSetupGuideStep(false, false))
        assertEquals(SetupGuideStep.WIRELESS_DEBUGGING, resolveSetupGuideStep(true, false))
        assertEquals(SetupGuideStep.CONNECT_OR_APPLY, resolveSetupGuideStep(true, true))
    }

    @Test fun staleWirelessStateCannotSkipBuildNumberInstructions() {
        for (wireless in listOf(true, false, null)) {
            assertEquals(SetupGuideStep.DEVELOPER_OPTIONS, resolveSetupGuideStep(false, wireless, true))
        }
    }

    @Test fun unreadableWirelessSettingNeedsExplicitConfirmation() {
        assertEquals(SetupGuideStep.WIRELESS_DEBUGGING, resolveSetupGuideStep(true, null))
        assertEquals(SetupGuideStep.CONNECT_OR_APPLY, resolveSetupGuideStep(true, null, true))
        assertEquals(SetupGuideStep.WIRELESS_DEBUGGING, resolveSetupGuideStep(true, false, true))
    }

    @Test fun manualDeveloperConfirmationRequiresTheWirelessDebuggingStep() {
        for (wireless in listOf(true, false, null)) {
            assertEquals(
                SetupGuideStep.WIRELESS_DEBUGGING,
                resolveSetupGuideStep(false, wireless, developerConfirmedByUser = true)
            )
            assertEquals(
                if (wireless == false) SetupGuideStep.WIRELESS_DEBUGGING else SetupGuideStep.CONNECT_OR_APPLY,
                resolveSetupGuideStep(false, wireless, wirelessConfirmedByUser = true, developerConfirmedByUser = true)
            )
        }
    }
}

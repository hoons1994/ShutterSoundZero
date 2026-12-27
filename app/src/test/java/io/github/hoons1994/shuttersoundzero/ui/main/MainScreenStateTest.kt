package io.github.hoons1994.shuttersoundzero.ui.main

import io.github.hoons1994.shuttersoundzero.core.adb.CameraMuteFailure
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import io.github.hoons1994.shuttersoundzero.service.PairingCodePrompt
import io.github.hoons1994.shuttersoundzero.service.PairingPromptStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainScreenStateTest {
    @Test fun networkReturnRechecksNotificationAccessOnlyWhenCodeEntryIsNeeded() {
        var enabled = false
        var checks = 0
        fun ready(): Boolean {
            checks++
            return enabled
        }
        assertFalse(canResumePairing(networkGranted = false, authenticated = false, ::ready))
        assertFalse(canResumePairing(networkGranted = false, authenticated = true, ::ready))
        assertTrue(canResumePairing(networkGranted = true, authenticated = true, ::ready))
        assertEquals(0, checks)
        assertFalse(canResumePairing(networkGranted = true, authenticated = false, ::ready))
        enabled = true
        assertTrue(canResumePairing(networkGranted = true, authenticated = false, ::ready))
        assertEquals(2, checks)
    }

    @Test fun setupStepsFollowPrerequisitesAndActualCodeAction() {
        val waiting = PairingCodePrompt("current", 1)
        val ready = waiting.copy(stage = PairingPromptStage.CODE_AVAILABLE)
        val developer = MainUiState(isDeveloperOptionsEnabled = true)
        val wireless = developer.copy(isWirelessDebuggingEnabled = true)
        assertEquals(1, MainUiState().currentSetupStep(null))
        assertEquals(2, developer.currentSetupStep(waiting))
        assertEquals(2, developer.copy(isWirelessDebuggingEnabled = false).currentSetupStep(ready))
        assertEquals(3, developer.currentSetupStep(ready))
        assertEquals(3, wireless.currentSetupStep(waiting))
        assertEquals(3, wireless.currentSetupStep(ready.copy(stage = PairingPromptStage.CHECKING)))
        assertEquals(4, wireless.currentSetupStep(ready.copy(stage = PairingPromptStage.APPLYING)))
        assertEquals(4, wireless.copy(pendingPairingAuthenticated = true).currentSetupStep(null))
    }

    @Test fun existingLinkageGetsPermissionRecoveryWithoutBecomingFirstTimeSetup() {
        val state = MainUiState(
            hasCscPermission = true,
            isCscMuted = false,
            setupIssue = SetupIssue.CAMERA_APPLY
        ).awaitCameraMutePermission(true)

        assertEquals(HomeStatus.REAPPLY_REQUIRED, resolveHomeStatus(state))
        assertEquals(CameraMuteFailure.LOCAL_NETWORK_PERMISSION, state.cameraMuteFailure)
        assertEquals(true, state.pendingCameraMuteTarget)
        assertEquals(SetupIssue.CAMERA_APPLY, state.setupIssue)
        assertTrue(state.hasCscPermission)
        assertEquals(null, state.errorMessage)
    }

    @Test fun permissionRecoveryPreservesRestoreEvenWhenAnEarlierRequestWasMute() {
        val state = MainUiState(hasCscPermission = true, isCscMuted = true)
            .awaitCameraMutePermission(true)
            .awaitCameraMutePermission(false)

        assertEquals(false, state.pendingCameraMuteTarget)
        assertEquals(CameraMuteFailure.LOCAL_NETWORK_PERMISSION, state.cameraMuteFailure)
        assertEquals(true, state.isCscMuted)
        assertTrue(state.hasCscPermission)
    }

    @Test fun unreadableCscStateCannotBePresentedAsReadyOrConfirmedReset() {
        assertEquals(HomeStatus.STATE_UNKNOWN, resolveHomeStatus(MainUiState(
            hasCscPermission = true,
            isCscMuted = null
        )))
    }

    @Test fun recoveringCscReadReturnsToTheConfirmedState() {
        val unknown = MainUiState(hasCscPermission = true, isCscMuted = null)
        assertEquals(HomeStatus.READY, resolveHomeStatus(unknown.copy(isCscMuted = true)))
        assertEquals(HomeStatus.REAPPLY_REQUIRED, resolveHomeStatus(unknown.copy(isCscMuted = false)))
    }
    @Test fun enablingWirelessDebuggingDismissesEnableHelpWithoutReopeningItLater() {
        val disabled = MainUiState(showSwitchFailureHelp = true)
        assertTrue(disabled.withWirelessDebuggingState(false).showSwitchFailureHelp)
        val enabled = disabled.withWirelessDebuggingState(true)
        assertEquals(true, enabled.isWirelessDebuggingEnabled)
        assertFalse(enabled.showSwitchFailureHelp)
        assertFalse(enabled.withWirelessDebuggingState(false).showSwitchFailureHelp)
    }

    @Test fun manualWirelessCleanupDismissesCleanupHelpWithoutReopeningItLater() {
        val enabled = MainUiState(
            isWirelessDebuggingEnabled = true,
            showWirelessDebuggingCleanupHelp = true
        )
        assertTrue(enabled.withWirelessDebuggingState(true).showWirelessDebuggingCleanupHelp)
        val disabled = enabled.withWirelessDebuggingState(false)
        assertEquals(false, disabled.isWirelessDebuggingEnabled)
        assertFalse(disabled.showWirelessDebuggingCleanupHelp)
        assertFalse(disabled.withWirelessDebuggingState(true).showWirelessDebuggingCleanupHelp)
    }

    @Test fun wirelessSettingsChangesPreserveActualAdbFailureAndCameraState() {
        val failure = MainUiState(
            isCscMuted = false,
            hasCscPermission = true,
            cameraMuteFailure = CameraMuteFailure.CONNECTION
        )
        val refreshed = failure.withWirelessDebuggingState(true).withWirelessDebuggingState(false)
        assertEquals(CameraMuteFailure.CONNECTION, refreshed.cameraMuteFailure)
        assertTrue(refreshed.hasCscPermission)
        assertEquals(false, refreshed.isCscMuted)
    }

    @Test fun unreadableWirelessStateCannotKeepAnEnablePromptOrConfirmCleanup() {
        val state = MainUiState(
            showSwitchFailureHelp = true,
            showWirelessDebuggingCleanupHelp = true,
            cameraMuteFailure = CameraMuteFailure.CONNECTION
        ).withWirelessDebuggingState(null)
        assertEquals(null, state.isWirelessDebuggingEnabled)
        assertFalse(state.showSwitchFailureHelp)
        assertTrue(state.showWirelessDebuggingCleanupHelp)
        assertEquals(CameraMuteFailure.CONNECTION, state.cameraMuteFailure)
    }

    @Test fun pendingMuteCannotBePresentedAsReady() {
        assertEquals(HomeStatus.APPLYING, resolveHomeStatus(MainUiState(
            hasCscPermission = true,
            isCscMuted = false,
            isCscChangeInProgress = true
        )))
    }

    @Test fun pendingRestoreHidesPreviouslyConfirmedReadyState() {
        assertEquals(HomeStatus.APPLYING, resolveHomeStatus(MainUiState(
            hasCscPermission = true,
            isCscMuted = true,
            isCscChangeInProgress = true
        )))
    }

    @Test fun failedMuteReturnsToReapplyState() {
        assertEquals(HomeStatus.REAPPLY_REQUIRED, resolveHomeStatus(MainUiState(
            hasCscPermission = true,
            isCscMuted = false
        )))
    }

    @Test fun confirmedMuteCanBePresentedAsReady() {
        assertEquals(HomeStatus.READY, resolveHomeStatus(MainUiState(
            hasCscPermission = true,
            isCscMuted = true
        )))
    }

    @Test fun verifiedRestoreIsNotAnUnexpectedReset() {
        val linked = MainUiState(hasCscPermission = true, isCscMuted = false)
        assertEquals(HomeStatus.REAPPLY_REQUIRED, resolveHomeStatus(linked))
        assertEquals(HomeStatus.REAPPLY_REQUIRED, resolveHomeStatus(linked.copy(lastVerifiedMuteTarget = true)))
        val restored = linked.copy(lastVerifiedMuteTarget = false)
        assertEquals(HomeStatus.RESTORED, resolveHomeStatus(restored))
        assertEquals(HomeStatus.READY, resolveHomeStatus(restored.copy(isCscMuted = true)))
        assertEquals(HomeStatus.STATE_UNKNOWN, resolveHomeStatus(restored.copy(isCscMuted = null)))
        assertEquals(HomeStatus.SETUP_REQUIRED, resolveHomeStatus(restored.copy(hasCscPermission = false)))
        assertEquals(HomeStatus.SETUP_REQUIRED, resolveHomeStatus(restored.copy(pendingPairingTarget = true)))
        assertEquals(HomeStatus.APPLYING, resolveHomeStatus(restored.copy(isCscChangeInProgress = true)))
    }
}

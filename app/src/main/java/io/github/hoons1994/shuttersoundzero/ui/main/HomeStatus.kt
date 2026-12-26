package io.github.hoons1994.shuttersoundzero.ui.main

import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import io.github.hoons1994.shuttersoundzero.service.PairingCodePrompt

/** The status header and checklist must agree even when the system setting is unreadable. */
internal fun MainUiState.currentSetupStep(prompt: PairingCodePrompt?): Int = when {
    prompt?.applying == true -> 4
    prompt?.submitting == true -> 3
    !isDeveloperOptionsEnabled -> 1
    isWirelessDebuggingEnabled == false -> 2
    isWirelessDebuggingEnabled == null && prompt?.codeAvailable != true -> 2
    pendingPairingAuthenticated || setupIssue == SetupIssue.CAMERA_APPLY -> 4
    else -> 3
}

internal enum class HomeStatus {
    APPLYING,
    READY,
    RESTORED,
    REAPPLY_REQUIRED,
    STATE_UNKNOWN,
    SETUP_REQUIRED
}

internal fun resolveHomeStatus(uiState: MainUiState): HomeStatus = when {
    uiState.isCscChangeInProgress -> HomeStatus.APPLYING
    uiState.pendingPairingIdentityReset || (uiState.pendingPairingTarget != null &&
        (uiState.setupIssue != null || uiState.pendingPairingTarget != uiState.isCscMuted)) ->
        HomeStatus.SETUP_REQUIRED
    uiState.isCscMuted == true && uiState.hasCscPermission -> HomeStatus.READY
    uiState.isCscMuted == null && uiState.hasCscPermission -> HomeStatus.STATE_UNKNOWN
    uiState.hasCscPermission && uiState.isCscMuted == false &&
        uiState.lastVerifiedMuteTarget == false -> HomeStatus.RESTORED
    uiState.hasCscPermission -> HomeStatus.REAPPLY_REQUIRED
    else -> HomeStatus.SETUP_REQUIRED
}

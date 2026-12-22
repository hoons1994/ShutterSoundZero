package io.github.hoons1994.shuttersoundzero.ui.main

import androidx.annotation.StringRes
import io.github.hoons1994.shuttersoundzero.core.adb.CameraMuteFailure
import io.github.hoons1994.shuttersoundzero.data.SetupIssue

data class MainUiState(
    val isCscMuted: Boolean? = null,
    val hasCscPermission: Boolean = false,
    val isDeveloperOptionsEnabled: Boolean = false,
    val isWirelessDebuggingEnabled: Boolean? = null,
    val setupIssue: SetupIssue? = null,
    val pendingSetupRevision: Long? = null,
    val pendingPairingTarget: Boolean? = null,
    val pendingPairingIdentityReset: Boolean = false,
    val pendingPairingAuthenticated: Boolean = false,
    @StringRes val infoMessage: Int? = null,
    @StringRes val errorMessage: Int? = null,
    val showSwitchFailureHelp: Boolean = false,
    val cameraMuteFailure: CameraMuteFailure? = null,
    val pendingCameraMuteTarget: Boolean? = null,
    val isCscChangeInProgress: Boolean = false,
    val showWirelessDebuggingCleanupHelp: Boolean = false,
    val systemVolume: SystemVolumeUiState = SystemVolumeUiState(),
    val lastVerifiedMuteTarget: Boolean? = null,
    val reconnecting: Boolean = false
)

/** Keep an existing linkage and the user's exact operation while permission is repaired. */
internal fun MainUiState.awaitCameraMutePermission(enableMute: Boolean): MainUiState = copy(
    pendingCameraMuteTarget = enableMute,
    cameraMuteFailure = CameraMuteFailure.LOCAL_NETWORK_PERMISSION,
    showSwitchFailureHelp = false,
    showWirelessDebuggingCleanupHelp = false,
    infoMessage = null,
    errorMessage = null
)

data class SystemVolumeUiState(
    val current: Int? = null,
    val min: Int = 0,
    val max: Int = 0,
    val isFixed: Boolean = false,
    @StringRes val error: Int? = null,
    val isRingerMuted: Boolean = false,
    val isStreamMuted: Boolean = false,
    val requested: Int? = null
)

internal fun MainUiState.withWirelessDebuggingState(enabled: Boolean?): MainUiState = copy(
    isWirelessDebuggingEnabled = enabled,
    showSwitchFailureHelp = showSwitchFailureHelp && enabled == false,
    showWirelessDebuggingCleanupHelp = showWirelessDebuggingCleanupHelp && enabled != false
)

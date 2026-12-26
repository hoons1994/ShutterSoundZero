package io.github.hoons1994.shuttersoundzero.ui.settings

import io.github.hoons1994.shuttersoundzero.R
import android.app.Application
import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.hoons1994.shuttersoundzero.AppDependencies
import io.github.hoons1994.shuttersoundzero.camera.ChangeCameraMute
import io.github.hoons1994.shuttersoundzero.ui.components.CameraSearchController
import io.github.hoons1994.shuttersoundzero.core.DeveloperOptionsManager
import io.github.hoons1994.shuttersoundzero.core.adb.CameraMuteFailure
import io.github.hoons1994.shuttersoundzero.core.adb.LocalNetworkAccess
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.security.AppLockSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class CameraAction { REAPPLY, RESTORE }

internal enum class SettingsPermissionRecovery {
    WAITING_REAPPLY, WAITING_RESTORE, READY_REAPPLY, READY_RESTORE, CONFIRM_RESTORE
}

internal data class CameraSettingsOperationUiState(
    val isReapplyInProgress: Boolean = false,
    val isRestoreInProgress: Boolean = false,
    val completionId: Long = 0,
    @StringRes val resultMessage: Int? = null,
    val appliedMutedState: Boolean? = null,
    val failure: CameraMuteFailure? = null,
    val requestedMutedState: Boolean = true
)

/** Keeps user-started CSC changes alive while the settings destination leaves composition. */
internal class CameraSettingsOperationViewModel(
    application: Application,
    private val changeCameraMute: ChangeCameraMute,
    private val savedStateHandle: SavedStateHandle,
    private val localNetworkGranted: (Context) -> Boolean = LocalNetworkAccess::isGranted,
    private val wirelessDebuggingState: (Context) -> Boolean? = DeveloperOptionsManager::readWirelessDebuggingEnabled
) : AndroidViewModel(application) {
    constructor(application: Application, savedStateHandle: SavedStateHandle) :
        this(application, AppDependencies.changeCameraMute(application), savedStateHandle)

    private val prefs = PreferencesRepository.getInstance(application)
    internal val cameraSearch = CameraSearchController()
    private val _uiState = MutableStateFlow(CameraSettingsOperationUiState())
    val uiState = _uiState.asStateFlow()
    val permissionRecovery = savedStateHandle.getStateFlow<SettingsPermissionRecovery?>(PERMISSION_RECOVERY, null)
    val guideTarget = savedStateHandle.getStateFlow<Boolean?>(GUIDE_TARGET, null)
    val developerConfirmedTarget = savedStateHandle.getStateFlow<Boolean?>(DEVELOPER_CONFIRMED_TARGET, null)

    fun showSetupGuide(targetMuted: Boolean, developerConfirmed: Boolean = false) {
        savedStateHandle[PERMISSION_RECOVERY] = null
        savedStateHandle[DEVELOPER_CONFIRMED_TARGET] = targetMuted.takeIf { developerConfirmed }
        savedStateHandle[GUIDE_TARGET] = targetMuted
    }

    fun confirmDeveloperOptions() {
        guideTarget.value?.let { savedStateHandle[DEVELOPER_CONFIRMED_TARGET] = it }
    }

    fun dismissSetupGuide() {
        savedStateHandle[DEVELOPER_CONFIRMED_TARGET] = null
        savedStateHandle[GUIDE_TARGET] = null
    }

    fun isLocalNetworkGranted(context: Context) = localNetworkGranted(context)

    fun isWirelessDebuggingEnabled(context: Context) = wirelessDebuggingState(context)

    fun preparePermissionRecovery(
        action: CameraAction,
        confirmedTarget: Boolean? = developerConfirmedTarget.value
    ) {
        // Hide the guide without discarding a confirmation for this specific action.
        savedStateHandle[GUIDE_TARGET] = null
        savedStateHandle[DEVELOPER_CONFIRMED_TARGET] = confirmedTarget?.takeIf { it == (action == CameraAction.REAPPLY) }
        savedStateHandle[PERMISSION_RECOVERY] = when (action) {
            CameraAction.REAPPLY -> SettingsPermissionRecovery.WAITING_REAPPLY
            CameraAction.RESTORE -> SettingsPermissionRecovery.WAITING_RESTORE
        }
    }

    fun resumePermissionRecovery() {
        if (prefs.isAppLockEnabled && !AppLockSession.isUnlocked) return
        val ready = when (permissionRecovery.value) {
            SettingsPermissionRecovery.WAITING_REAPPLY -> SettingsPermissionRecovery.READY_REAPPLY
            SettingsPermissionRecovery.WAITING_RESTORE -> SettingsPermissionRecovery.READY_RESTORE
            else -> return
        }
        savedStateHandle[PERMISSION_RECOVERY] = ready
    }

    fun takeReadyPermissionAction(): CameraAction? {
        if (prefs.isAppLockEnabled && !AppLockSession.isUnlocked) return null
        val action = when (permissionRecovery.value) {
            SettingsPermissionRecovery.READY_REAPPLY -> CameraAction.REAPPLY
            SettingsPermissionRecovery.READY_RESTORE -> CameraAction.RESTORE
            else -> return null
        }
        // Consume before starting an operation so multiple resume callbacks cannot repeat it.
        savedStateHandle[PERMISSION_RECOVERY] = null
        return action
    }

    fun requireRestoreConfirmation() {
        savedStateHandle[GUIDE_TARGET] = null
        savedStateHandle[PERMISSION_RECOVERY] = SettingsPermissionRecovery.CONFIRM_RESTORE
    }

    fun cancelPermissionRecovery() {
        savedStateHandle[DEVELOPER_CONFIRMED_TARGET] = null
        // Assign null rather than removing the key: existing StateFlow collectors stay attached.
        savedStateHandle[PERMISSION_RECOVERY] = null
    }

    fun setCameraMute(mute: Boolean) {
        dismissSetupGuide()
        synchronized(this) {
            if (_uiState.value.isReapplyInProgress || _uiState.value.isRestoreInProgress) return
            _uiState.update {
                it.copy(
                    isReapplyInProgress = mute,
                    requestedMutedState = mute,
                    isRestoreInProgress = !mute,
                    resultMessage = null,
                    appliedMutedState = null,
                    failure = null
                )
            }
        }

        viewModelScope.launch {
            var resultMessage: Int? = R.string.change_failed
            var appliedMutedState: Boolean? = null
            var failure: CameraMuteFailure? = null
            try {
                val result = cameraSearch.run(changeCameraMute, mute)

                if (result.isSuccess) {
                    appliedMutedState = mute
                    val cleanup = result.getOrThrow().wirelessCleanup
                    resultMessage = when {
                        mute && cleanup.isSuccess -> R.string.change_reapplied
                        !mute && cleanup.isSuccess -> R.string.change_restored
                        mute -> R.string.change_reapplied_manual
                        else -> R.string.change_restored_manual
                    }
                } else {
                    failure = CameraMuteFailure.from(result.exceptionOrNull())
                    resultMessage = failure.messageRes
                }
            } catch (error: CancellationException) {
                resultMessage = null
                throw error
            } catch (error: Exception) {
                failure = CameraMuteFailure.from(error)
                resultMessage = failure.messageRes
            } finally {
                _uiState.update {
                    it.copy(
                        isReapplyInProgress = false,
                        isRestoreInProgress = false,
                        completionId = it.completionId + 1,
                        resultMessage = resultMessage,
                        appliedMutedState = appliedMutedState,
                        failure = failure
                    )
                }
            }
        }
    }

    fun consumeCompletion() {
        _uiState.update {
            it.copy(resultMessage = null, appliedMutedState = null, failure = null)
        }
    }

    private companion object {
        const val GUIDE_TARGET = "settingsSetupGuideTarget"
        const val DEVELOPER_CONFIRMED_TARGET = "settingsDeveloperConfirmedTarget"
        const val PERMISSION_RECOVERY = "settingsPermissionRecovery"
    }
}

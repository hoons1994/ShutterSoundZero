package io.github.hoons1994.shuttersoundzero.ui.main

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.widget.Toast
import io.github.hoons1994.shuttersoundzero.logging.DiagnosticLogger
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.hoons1994.shuttersoundzero.camera.CameraSettingsRepository
import io.github.hoons1994.shuttersoundzero.camera.ChangeCameraMute
import io.github.hoons1994.shuttersoundzero.ui.components.CameraSearchController
import io.github.hoons1994.shuttersoundzero.AppDependencies
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.core.CscMuteManager
import io.github.hoons1994.shuttersoundzero.core.coordination.CameraMuteOperationGate
import io.github.hoons1994.shuttersoundzero.core.DeveloperOptionsManager
import io.github.hoons1994.shuttersoundzero.core.SetupSettingsNavigator
import io.github.hoons1994.shuttersoundzero.core.WifiConnectionStatus
import io.github.hoons1994.shuttersoundzero.core.SystemVolumeVerifier
import io.github.hoons1994.shuttersoundzero.core.adb.LocalNetworkAccess
import io.github.hoons1994.shuttersoundzero.core.adb.CameraMuteFailure
import io.github.hoons1994.shuttersoundzero.core.adb.StandaloneAdbManager
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import io.github.hoons1994.shuttersoundzero.data.isSetupTargetApplied
import io.github.hoons1994.shuttersoundzero.service.PairingForegroundService
import io.github.hoons1994.shuttersoundzero.security.AppLockSession
import io.github.hoons1994.shuttersoundzero.ui.components.SetupGuideStep
import io.github.hoons1994.shuttersoundzero.ui.components.resolveSetupGuideStep
import io.github.hoons1994.shuttersoundzero.ui.notification.PairingNotificationHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MainScreenViewModel internal constructor(
    application: Application,
    private val changeCameraMute: ChangeCameraMute,
    private val cameraSettings: CameraSettingsRepository,
    private val isSamsungDevice: () -> Boolean = CscMuteManager::isSamsungDevice,
    private val localNetworkGranted: (Context) -> Boolean = LocalNetworkAccess::isGranted,
    private val wirelessDebuggingState: (Context) -> Boolean? = DeveloperOptionsManager::readWirelessDebuggingEnabled,
    private val developerOptionsState: (Context) -> Boolean = DeveloperOptionsManager::isDeveloperOptionsEnabled,
    internal val wifiConnected: (Context) -> Boolean = WifiConnectionStatus::isWifiConnected,
    private val savedStateHandle: SavedStateHandle,
    private val notificationsEnabled: (Context) -> Boolean = PairingNotificationHelper::areNotificationsEnabled
) : AndroidViewModel(application) {
    constructor(application: Application, savedStateHandle: SavedStateHandle) : this(
        application, AppDependencies.changeCameraMute(application), AppDependencies.cameraSettings(application),
        savedStateHandle = savedStateHandle
    )
    private val prefs = PreferencesRepository.getInstance(application)
    private val adbManager = StandaloneAdbManager.getInstance(application)
    private val audioManager = application.getSystemService(AudioManager::class.java)

    internal val cameraSearch = CameraSearchController()
    private val _uiState = MutableStateFlow(createInitialState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
    val pairingGuideRevision = savedStateHandle.getStateFlow<Long?>(PAIRING_GUIDE_REVISION, null)
    val cameraGuideTarget = savedStateHandle.getStateFlow<Boolean?>(CAMERA_GUIDE_TARGET, null)
    internal val developerConfirmedTarget = savedStateHandle.getStateFlow<Boolean?>(CAMERA_DEVELOPER_TARGET, null)
    internal val confirmedPairingRevision = savedStateHandle.getStateFlow<Long?>(CONFIRMED_PAIRING_REVISION, null)

    fun showPairingGuide() {
        cancelAfterPermissionSettings()
        cancelCameraMuteAfterWirelessSettings()
        dismissCameraGuide()
        savedStateHandle[CONFIRMED_PAIRING_REVISION] = null
        savedStateHandle[PAIRING_GUIDE_REVISION] = prefs.pairingSetupRevision
    }

    internal fun setupReady(): Boolean {
        val app = getApplication<Application>()
        return developerOptionsState(app) && wirelessDebuggingState(app) == true && wifiConnected(app)
    }

    internal fun skipReadyPairingGuide(): Boolean {
        val revision = pairingGuideRevision.value ?: return false
        if (!setupReady()) return false
        return continuePairingGuide(revision, developerConfirmed = false, wirelessConfirmed = false)
    }

    fun dismissPairingGuide() {
        savedStateHandle[PAIRING_GUIDE_REVISION] = null
    }

    internal fun continuePairingGuide(revision: Long, developerConfirmed: Boolean, wirelessConfirmed: Boolean): Boolean {
        if (pairingGuideRevision.value != revision || prefs.pendingPairingSetup()?.revision != revision) return false
        if (developerConfirmed && !wirelessConfirmed) return false
        savedStateHandle[CONFIRMED_PAIRING_REVISION] = revision.takeIf { developerConfirmed }
        dismissPairingGuide()
        return true
    }

    fun showCameraGuide(targetMuted: Boolean) {
        cancelAfterPermissionSettings()
        cancelCameraMuteAfterWirelessSettings()
        dismissPairingGuide()
        savedStateHandle[CAMERA_DEVELOPER_TARGET] = null
        savedStateHandle[CAMERA_GUIDE_TARGET] = targetMuted
    }

    internal fun confirmCameraDeveloperOptions() {
        savedStateHandle[CAMERA_DEVELOPER_TARGET] = cameraGuideTarget.value
    }

    fun dismissCameraGuide() {
        savedStateHandle[CAMERA_DEVELOPER_TARGET] = null
        savedStateHandle[CAMERA_GUIDE_TARGET] = null
        dismissSwitchFailureHelp()
    }
    private val pairingSetupListener = prefs.registerPairingSetupListener {
        if (confirmedPairingRevision.value != prefs.pairingSetupRevision) {
            savedStateHandle[CONFIRMED_PAIRING_REVISION] = null
        }
        _uiState.update { it.withPairingSetupState() }
    }

    init {
        prefs.ensureSoftwareUpdateBaseline(android.os.Build.FINGERPRINT)
        refreshState()
    }

    override fun onCleared() {
        prefs.unregisterPairingSetupListener(pairingSetupListener)
    }

    private fun MainUiState.withPairingSetupState(): MainUiState {
        val request = prefs.pendingPairingSetup()
        return copy(
            lastVerifiedMuteTarget = prefs.lastVerifiedMuteTarget,
            setupIssue = prefs.lastSetupIssue,
            pendingPairingTarget = request?.targetMuted,
            pendingPairingIdentityReset = request?.resetIdentity == true,
            pendingPairingAuthenticated = request?.authenticated == true,
            reconnecting = request?.reconnecting ?: prefs.hasPreviousPairing
        )
    }

    private fun createInitialState(): MainUiState {
        val app = getApplication<Application>()
        val hasPermission = CscMuteManager.hasActiveLinkage(app)
        val isMuted = CscMuteManager.readCscMutedState(app)
        return MainUiState(
            isCscMuted = isMuted,
            hasCscPermission = hasPermission,
            isDeveloperOptionsEnabled = developerOptionsState(app),
            isWirelessDebuggingEnabled = wirelessDebuggingState(app),
            systemVolume = readSystemVolume()
        ).withPairingSetupState()
    }

    fun refreshState() {
        val app = getApplication<Application>()
        val perm = CscMuteManager.hasActiveLinkage(app)
        val isMuted = CscMuteManager.readCscMutedState(app)
        val wirelessDebuggingEnabled = wirelessDebuggingState(app)
        val pendingSetup = prefs.pendingPairingSetup()
        val developerEnabled = developerOptionsState(app)
        if (developerEnabled || wirelessDebuggingEnabled == false ||
            pendingSetup?.revision != confirmedPairingRevision.value
        ) {
            savedStateHandle[CONFIRMED_PAIRING_REVISION] = null
        }
        if (developerEnabled) savedStateHandle[CAMERA_DEVELOPER_TARGET] = null
        val issue = prefs.lastSetupIssue

        if (issue != null && (pendingSetup == null || issue == SetupIssue.CAMERA_APPLY) &&
            pendingSetup?.resetIdentity != true && isSetupTargetApplied(perm, isMuted, pendingSetup?.targetMuted)
        ) {
            prefs.lastSetupIssue = null
        }

        _uiState.update { current ->
            current.withWirelessDebuggingState(wirelessDebuggingEnabled).copy(
                isCscMuted = isMuted,
                hasCscPermission = perm,
                isDeveloperOptionsEnabled = developerEnabled,
                systemVolume = readSystemVolume().copy(requested = current.systemVolume.requested)
            ).withPairingSetupState()
        }
    }

    private fun readSystemVolume(): SystemVolumeUiState = try {
        SystemVolumeUiState(
            current = audioManager.getStreamVolume(AudioManager.STREAM_SYSTEM),
            min = audioManager.getStreamMinVolume(AudioManager.STREAM_SYSTEM),
            max = audioManager.getStreamMaxVolume(AudioManager.STREAM_SYSTEM),
            isFixed = audioManager.isVolumeFixed,
            isRingerMuted = audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL,
            isStreamMuted = audioManager.isStreamMute(AudioManager.STREAM_SYSTEM)
        )
    } catch (_: RuntimeException) {
        SystemVolumeUiState(error = R.string.system_volume_read_failed)
    }

    fun setSystemVolume(index: Int): Int? {
        val existing = _uiState.value.systemVolume
        if (existing.requested != null) return existing.requested
        val volume = readSystemVolume()
        if (volume.current == null || volume.isFixed || volume.isRingerMuted || volume.max <= volume.min) {
            DiagnosticLogger.recordSystemVolume(getApplication(), index, volume.current, DiagnosticLogger.Outcome.FAILURE,
                when {
                    volume.current == null -> DiagnosticLogger.VolumeReason.READ_FAILED
                    volume.isFixed -> DiagnosticLogger.VolumeReason.FIXED
                    volume.isRingerMuted -> DiagnosticLogger.VolumeReason.RINGER_MUTED
                    else -> DiagnosticLogger.VolumeReason.NO_RANGE
                })
            _uiState.update { it.copy(systemVolume = volume) }
            return volume.current
        }

        val requested = index.coerceIn(volume.min, volume.max)
        val started = SystemClock.elapsedRealtime()
        DiagnosticLogger.recordSystemVolume(getApplication(), requested, volume.current,
            DiagnosticLogger.Outcome.STARTED, DiagnosticLogger.VolumeReason.REQUESTED)
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_SYSTEM, requested, 0)
        } catch (_: SecurityException) {
            DiagnosticLogger.recordSystemVolume(getApplication(), requested, volume.current,
                DiagnosticLogger.Outcome.FAILURE, DiagnosticLogger.VolumeReason.SECURITY_BLOCKED,
                SystemClock.elapsedRealtime() - started)
            _uiState.update { it.copy(systemVolume = volume.copy(
                error = R.string.system_volume_permission_blocked
            )) }
            return volume.current
        } catch (_: RuntimeException) {
            DiagnosticLogger.recordSystemVolume(getApplication(), requested, volume.current,
                DiagnosticLogger.Outcome.FAILURE, DiagnosticLogger.VolumeReason.CHANGE_FAILED,
                SystemClock.elapsedRealtime() - started)
            _uiState.update { it.copy(systemVolume = volume.copy(
                error = R.string.system_volume_change_failed
            )) }
            return volume.current
        }

        // Keep the requested thumb position separate from the last confirmed audio-service value.
        _uiState.update { it.copy(systemVolume = volume.copy(requested = requested)) }
        viewModelScope.launch {
            SystemVolumeVerifier.readAfterChange(requested) {
                try {
                    audioManager.getStreamVolume(AudioManager.STREAM_SYSTEM)
                } catch (_: RuntimeException) {
                    null
                }
            }
            val actual = readSystemVolume()
            val reason = when {
                actual.current == null -> DiagnosticLogger.VolumeReason.READ_FAILED
                actual.isRingerMuted -> DiagnosticLogger.VolumeReason.RINGER_MUTED
                actual.current == requested -> DiagnosticLogger.VolumeReason.INDEX_APPLIED
                actual.isStreamMuted && isDoNotDisturbEnabled() -> DiagnosticLogger.VolumeReason.DND_BLOCKED
                else -> DiagnosticLogger.VolumeReason.NOT_APPLIED
            }
            DiagnosticLogger.recordSystemVolume(getApplication(), requested, actual.current,
                if (reason == DiagnosticLogger.VolumeReason.INDEX_APPLIED) DiagnosticLogger.Outcome.SUCCESS
                else DiagnosticLogger.Outcome.FAILURE, reason, SystemClock.elapsedRealtime() - started)
            val updated = if (actual.current != null && actual.current != requested && !actual.isRingerMuted) {
                val error = if (actual.isStreamMuted && isDoNotDisturbEnabled()) {
                    R.string.system_volume_dnd_blocked
                } else {
                    R.string.system_volume_not_applied
                }
                actual.copy(error = error)
            } else {
                actual
            }
            _uiState.update { it.copy(systemVolume = updated) }
        }
        return requested
    }

    fun refreshSystemVolume() {
        _uiState.update { current ->
            current.copy(systemVolume = readSystemVolume().copy(requested = current.systemVolume.requested))
        }
    }

    private fun isDoNotDisturbEnabled(): Boolean = try {
        getApplication<Application>().getSystemService(NotificationManager::class.java).currentInterruptionFilter.let {
            it != NotificationManager.INTERRUPTION_FILTER_ALL &&
                it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }
    } catch (_: RuntimeException) {
        false
    }

    internal fun canStartCameraRequest(): Boolean {
        if (!CameraMuteOperationGate.isRequestActive) return true
        _uiState.update { it.copy(infoMessage = null, errorMessage = R.string.camera_operation_busy) }
        return false
    }

    fun startNotificationPairing(context: Context, targetMuted: Boolean = prefs.pendingPairingTarget ?: true,
                                 resetIdentity: Boolean = false) {
        if (!canStartCameraRequest()) return
        cancelAfterPermissionSettings()
        val pending = prefs.pendingPairingSetup()
        val request = if (pending?.targetMuted == targetMuted && (!resetIdentity || pending.resetIdentity)) {
            pending
        } else {
            prefs.beginPairingSetup(targetMuted, resetIdentity)
        }
        val developerEnabled = developerOptionsState(context)
        val confirmed = !developerEnabled && confirmedPairingRevision.value == request.revision
        if ((!developerEnabled && !confirmed) || !wifiConnected(context) || (confirmed && wirelessDebuggingState(context) == false)) {
            refreshState()
            showPairingGuide()
            return
        }
        val resumeApply = request.authenticated
        if (!handleSettingsLaunch(SetupSettingsNavigator.openWirelessDebuggingOrDevOptions(context))) return
        if (!PairingForegroundService.start(context, !developerEnabled, targetMuted, request.resetIdentity, request.revision, confirmed)) {
            _uiState.update {
                it.withPairingSetupState().copy(infoMessage = null, errorMessage = R.string.pairing_start_failed)
            }
            return
        }
        if (!resumeApply) {
            prefs.clearTransientAdbConnectionState()
            prefs.lastSetupIssue = null
            adbManager.clearDiscoveredPorts()
        }
        _uiState.update {
            it.withPairingSetupState().copy(
                cameraMuteFailure = null,
                pendingCameraMuteTarget = null,
                showSwitchFailureHelp = false,
                showWirelessDebuggingCleanupHelp = false,
                infoMessage = when {
                    resumeApply -> R.string.pairing_help_connection_retry
                    prefs.showSetupGuide -> R.string.main_pairing_code_entry_guidance
                    else -> null
                },
                errorMessage = null
            )
        }
    }

    fun reportLocalNetworkPermissionDenied() {
        prefs.lastSetupIssue = SetupIssue.LOCAL_NETWORK_PERMISSION
    }

    internal fun pairingNotificationsReady(context: Context): Boolean {
        if (notificationsEnabled(context)) return true
        Toast.makeText(context, R.string.setup_notifications_off, Toast.LENGTH_LONG).show()
        handleSettingsLaunch(PairingNotificationHelper.openNotificationSettings(context))
        return false
    }

    fun reportNotificationRecoveryFailure() {
        _uiState.update { it.copy(infoMessage = null, errorMessage = R.string.pairing_restore_notification_failed) }
    }

    fun handleSettingsLaunch(result: Result<Unit>): Boolean {
        if (result.isFailure) {
            _uiState.update {
                it.copy(
                    infoMessage = null,
                    errorMessage = R.string.settings_launch_failed
                )
            }
        }
        return result.isSuccess
    }

    fun toggleCscMute(enableMute: Boolean) {
        if (_uiState.value.isCscChangeInProgress) return
        dismissCameraGuide()
        applyCameraMute(enableMute, developerConfirmedByUser = false, wirelessConfirmedByUser = true)
    }

    internal fun applyCameraGuide(enableMute: Boolean, wirelessConfirmedByUser: Boolean) {
        if (cameraGuideTarget.value != enableMute) return
        applyCameraMute(
            enableMute,
            developerConfirmedByUser = developerConfirmedTarget.value == enableMute,
            wirelessConfirmedByUser = wirelessConfirmedByUser
        )
    }

    private fun applyCameraMute(
        enableMute: Boolean,
        developerConfirmedByUser: Boolean,
        wirelessConfirmedByUser: Boolean
    ) {
        if (_uiState.value.isCscChangeInProgress) return
        cancelAfterPermissionSettings()
        cancelCameraMuteAfterWirelessSettings()
        val app = getApplication<Application>()

        if (!isSamsungDevice()) {
            dismissCameraGuide()
            _uiState.update {
                it.copy(errorMessage = R.string.main_non_samsung_device_error)
            }
            return
        }

        if (!CscMuteManager.hasActiveLinkage(app)) {
            dismissCameraGuide()
            _uiState.update {
                it.copy(errorMessage = R.string.main_write_secure_settings_required)
            }
            return
        }

        if (!localNetworkGranted(app)) {
            // Keep only a completed confirmation for this target during the permission round trip.
            if (!wirelessConfirmedByUser) savedStateHandle[CAMERA_DEVELOPER_TARGET] = null
            savedStateHandle[CAMERA_GUIDE_TARGET] = null
            dismissSwitchFailureHelp()
            reportCameraMutePermissionRequired(enableMute)
            return
        }

        val wirelessDebuggingEnabled = wirelessDebuggingState(app)
        val developerEnabled = developerOptionsState(app)
        val step = resolveSetupGuideStep(
            developerEnabled, wirelessDebuggingEnabled, wifiConnected(app),
            wirelessConfirmedByUser, developerConfirmedByUser
        )
        if (step != SetupGuideStep.CONNECT_OR_APPLY) {
            savedStateHandle[CAMERA_GUIDE_TARGET] = enableMute
            _uiState.update {
                it.copy(
                    isWirelessDebuggingEnabled = wirelessDebuggingEnabled,
                    isDeveloperOptionsEnabled = developerEnabled,
                    showSwitchFailureHelp = true,
                    showWirelessDebuggingCleanupHelp = false,
                    cameraMuteFailure = null,
                    pendingCameraMuteTarget = enableMute,
                    errorMessage = null,
                    infoMessage = null
                )
            }
            return
        }

        dismissCameraGuide()
        // 실제 CSC 적용을 확인하기 전에는 완료 상태를 표시하지 않는다.
        _uiState.update {
            it.copy(
                isCscChangeInProgress = true,
                cameraMuteFailure = null,
                pendingCameraMuteTarget = null,
                showSwitchFailureHelp = false,
                showWirelessDebuggingCleanupHelp = false
            )
        }

        viewModelScope.launch {
            try {
                val adbResult = cameraSearch.run(changeCameraMute, enableMute)
                if (adbResult.isSuccess) {
                    val wirelessCleanup = adbResult.getOrThrow().wirelessCleanup
                    _uiState.update {
                        it.withPairingSetupState().copy(
                            isWirelessDebuggingEnabled = wirelessDebuggingState(app),
                            infoMessage = when {
                                enableMute && wirelessCleanup.isSuccess ->
                                    R.string.main_mute_applied_wireless_disabled
                                !enableMute && wirelessCleanup.isSuccess ->
                                    R.string.main_restore_applied_wireless_disabled
                                enableMute ->
                                    R.string.main_mute_applied_disable_wireless_manually
                                else ->
                                    R.string.main_restore_applied_disable_wireless_manually
                            },
                            errorMessage = null,
                            showWirelessDebuggingCleanupHelp = wirelessCleanup.isFailure
                        )
                    }
                } else {
                    val failure = CameraMuteFailure.from(adbResult.exceptionOrNull())
                    _uiState.update {
                        if (failure == CameraMuteFailure.LOCAL_NETWORK_PERMISSION) {
                            it.awaitCameraMutePermission(enableMute)
                        } else it.copy(
                            showSwitchFailureHelp = false,
                            cameraMuteFailure = failure,
                            pendingCameraMuteTarget = enableMute,
                            errorMessage = null,
                            infoMessage = null
                        )
                    }
                }
            } finally {
                refreshState()
                _uiState.update { it.copy(isCscChangeInProgress = false) }
            }
        }
    }

    fun reportCameraMutePermissionRequired(enableMute: Boolean) {
        _uiState.update { it.awaitCameraMutePermission(enableMute) }
    }

    fun dismissCameraMuteFailure() {
        _uiState.update { it.copy(cameraMuteFailure = null, pendingCameraMuteTarget = null) }
    }

    fun dismissSwitchFailureHelp() {
        _uiState.update { it.copy(showSwitchFailureHelp = false, pendingCameraMuteTarget = null) }
    }

    fun prepareCameraMuteAfterWirelessSettings(targetMuted: Boolean?) {
        cancelAfterPermissionSettings()
        savedStateHandle[WIRELESS_SETTINGS_TARGET] = targetMuted
        dismissSwitchFailureHelp()
    }

    fun cancelCameraMuteAfterWirelessSettings() {
        savedStateHandle.remove<Boolean>(WIRELESS_SETTINGS_TARGET)
    }

    fun resumeCameraMuteAfterWirelessSettings() {
        // ON_RESUME can arrive before the old home composition is removed by app lock.
        // Keep the request pending until authentication, independently of that composition.
        if (prefs.isAppLockEnabled && !AppLockSession.isUnlocked) return
        if (_uiState.value.isCscChangeInProgress) return
        val targetMuted = savedStateHandle.remove<Boolean>(WIRELESS_SETTINGS_TARGET) ?: return
        toggleCscMute(targetMuted)
    }

    fun prepareAfterPermissionSettings(cameraTarget: Boolean? = null, resumePairing: Boolean = false) {
        cancelCameraMuteAfterWirelessSettings()
        savedStateHandle[PERMISSION_PAIR_REVISION] = if (resumePairing) prefs.pairingSetupRevision else null
        savedStateHandle[PERMISSION_SETTINGS_REQUEST] = when {
            cameraTarget == true -> PERMISSION_MUTE
            cameraTarget == false -> PERMISSION_RESTORE
            resumePairing && prefs.pendingPairingTarget == false -> PERMISSION_PAIR_RESTORE
            resumePairing -> PERMISSION_PAIR_MUTE
            else -> null
        }
    }

    fun cancelAfterPermissionSettings() {
        savedStateHandle.remove<String>(PERMISSION_SETTINGS_REQUEST)
        savedStateHandle.remove<Long>(PERMISSION_PAIR_REVISION)
    }

    fun resumeAfterPermissionSettings(context: Context) {
        if (prefs.isAppLockEnabled && !AppLockSession.isUnlocked) return
        if (_uiState.value.isCscChangeInProgress) return
        val request = savedStateHandle.remove<String>(PERMISSION_SETTINGS_REQUEST) ?: return
        val revision = savedStateHandle.remove<Long>(PERMISSION_PAIR_REVISION)
        when (request) {
            PERMISSION_MUTE, PERMISSION_RESTORE -> {
                val target = request == PERMISSION_MUTE
                applyCameraMute(target, developerConfirmedTarget.value == target, wirelessConfirmedByUser = true)
            }
            PERMISSION_PAIR_MUTE, PERMISSION_PAIR_RESTORE -> {
                if (revision != prefs.pairingSetupRevision) return
                val networkGranted = localNetworkGranted(context)
                val authenticated = prefs.pendingPairingSetup()?.authenticated == true
                if (!canResumePairing(networkGranted, authenticated) { pairingNotificationsReady(context) }) {
                    if (!networkGranted) return reportLocalNetworkPermissionDenied()
                    if (prefs.lastSetupIssue == SetupIssue.LOCAL_NETWORK_PERMISSION) prefs.lastSetupIssue = null
                    return
                }
                startNotificationPairing(context, request == PERMISSION_PAIR_MUTE)
            }
        }
    }

    private companion object {
        const val PAIRING_GUIDE_REVISION = "setupGuidePairingRevision"
        const val CAMERA_GUIDE_TARGET = "setupGuideCameraTarget"
        const val CAMERA_DEVELOPER_TARGET = "cameraDeveloperConfirmedTarget"
        const val CONFIRMED_PAIRING_REVISION = "confirmedPairingRevision"
        const val WIRELESS_SETTINGS_TARGET = "cameraMuteAfterWirelessSettings"
        const val PERMISSION_SETTINGS_REQUEST = "permissionSettingsRequest"
        const val PERMISSION_PAIR_REVISION = "permissionPairingRevision"
        const val PERMISSION_MUTE = "mute"
        const val PERMISSION_RESTORE = "restore"
        const val PERMISSION_PAIR_MUTE = "pair_mute"
        const val PERMISSION_PAIR_RESTORE = "pair_restore"
    }

    fun dismissWirelessDebuggingCleanupHelp() {
        _uiState.update { it.copy(showWirelessDebuggingCleanupHelp = false) }
    }

    fun dismissMessages() {
        _uiState.update { it.copy(infoMessage = null, errorMessage = null) }
    }

    fun resetPermission() {
        if (!canStartCameraRequest()) return
        val app = getApplication<Application>()
        if (!LocalNetworkAccess.isGranted(app)) {
            _uiState.update {
                it.copy(
                    infoMessage = null,
                    errorMessage = R.string.main_reset_local_network_permission_required
                )
            }
            return
        }

        viewModelScope.launch {
            val result = cameraSettings.revokePermissionViaAdb()
            refreshState()
            _uiState.update {
                if (result.isSuccess) {
                    it.copy(
                        setupIssue = null,
                        infoMessage = R.string.main_permission_reset_success,
                        errorMessage = null
                    )
                } else {
                    it.copy(
                        infoMessage = null,
                        errorMessage = R.string.main_permission_reset_failed
                    )
                }
            }
        }
    }
}

// Only a new code entry needs the notification action. Recheck access after leaving Settings.
internal fun canResumePairing(networkGranted: Boolean, authenticated: Boolean, notificationsReady: () -> Boolean) =
    networkGranted && (authenticated || notificationsReady())

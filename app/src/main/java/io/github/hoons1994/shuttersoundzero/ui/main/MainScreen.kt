package io.github.hoons1994.shuttersoundzero.ui.main

import io.github.hoons1994.shuttersoundzero.ui.components.SetupDialogActions
import io.github.hoons1994.shuttersoundzero.ui.components.AppDialogShape
import android.Manifest
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.Settings
import io.github.hoons1994.shuttersoundzero.core.CscMuteManager
import io.github.hoons1994.shuttersoundzero.core.DeveloperOptionsManager
import io.github.hoons1994.shuttersoundzero.core.SetupSettingsNavigator
import io.github.hoons1994.shuttersoundzero.core.adb.CameraMuteFailure
import io.github.hoons1994.shuttersoundzero.core.adb.LocalNetworkAccess
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.ui.components.CameraMuteFailureDialog
import io.github.hoons1994.shuttersoundzero.ui.components.DeveloperDonationPromptHost
import io.github.hoons1994.shuttersoundzero.ui.components.SetupGuideDialog
import io.github.hoons1994.shuttersoundzero.ui.components.startsPairingOnWirelessOpen
import io.github.hoons1994.shuttersoundzero.ui.components.CameraSearchDialog
import io.github.hoons1994.shuttersoundzero.ui.components.rememberGuideWifiConnected
import io.github.hoons1994.shuttersoundzero.ui.notification.PairingNotificationHelper
import io.github.hoons1994.shuttersoundzero.service.PairingForegroundService

private const val AccessLocalNetworkPermission = "android.permission.ACCESS_LOCAL_NETWORK"

// Samsung may publish several device-specific System settings for a single volume change.
internal class VolumeRefreshObserver(
    private val handler: Handler,
    private val refresh: () -> Unit
) : ContentObserver(handler) {
    private var disposed = false
    private val pending = Runnable { refresh() }

    override fun onChange(selfChange: Boolean) {
        if (!disposed && !handler.hasCallbacks(pending)) handler.postDelayed(pending, 100L)
    }

    fun cancelPending() = handler.removeCallbacks(pending)

    fun dispose() {
        disposed = true
        cancelPending()
    }
}

@Composable
fun MainScreen(
    modifier: Modifier = Modifier,
    onItemClick: (NavKey) -> Unit = {},
    viewModel: MainScreenViewModel = viewModel(),
    pairingRecoveryTarget: Boolean? = null,
    pairingRecoveryResetIdentity: Boolean = false,
    onPairingRecoveryHandled: () -> Unit = {},
    setupGuideRequested: Boolean = false,
    onSetupGuideHandled: () -> Unit = {},
    updateAvailable: Boolean = false,
    updateNotice: @Composable () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val prefs = remember(context) { PreferencesRepository.getInstance(context) }
    var showSetupGuide by remember(prefs) { mutableStateOf(prefs.showSetupGuide) }
    val livePrompt by PairingForegroundService.codePrompt.collectAsStateWithLifecycle()
    val codePrompt = livePrompt?.takeIf {
        it.revision == prefs.pairingSetupRevision && (it.submitting ||
            (uiState.setupIssue != SetupIssue.LOCAL_NETWORK_PERMISSION && uiState.setupIssue != SetupIssue.PAIRING_IDENTITY))
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var permissionRequestRevision by rememberSaveable { mutableStateOf<Long?>(null) }
    val pairingGuideRevision by viewModel.pairingGuideRevision.collectAsStateWithLifecycle()
    val reapplyGuideTarget by viewModel.cameraGuideTarget.collectAsStateWithLifecycle()
    val developerConfirmedTarget by viewModel.developerConfirmedTarget.collectAsStateWithLifecycle()
    val confirmedPairingRevision by viewModel.confirmedPairingRevision.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.pendingPairingTarget, pairingGuideRevision) {
        if (pairingGuideRevision != null && pairingGuideRevision != prefs.pairingSetupRevision) {
            viewModel.dismissPairingGuide()
        }
    }

    fun notificationsReady() = viewModel.pairingNotificationsReady(context)

    val startPairing = {
        prefs.pendingPairingSetup()?.let { viewModel.startNotificationPairing(context, it.targetMuted) }
    }

    val permissionSettingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            viewModel.resumeAfterPermissionSettings(context)
        }
    }

    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        val revision = permissionRequestRevision
        permissionRequestRevision = null
        if (revision != prefs.pairingSetupRevision) return@rememberLauncherForActivityResult
        if (LocalNetworkAccess.isGranted(context)) {
            if (notificationsReady()) startPairing()
        } else {
            viewModel.reportLocalNetworkPermissionDenied()
            Toast.makeText(
                context,
                resources.getString(R.string.setup_network_permission),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val requestLocalNetworkAccess: () -> Unit = {
        if (
            Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(
                context,
                AccessLocalNetworkPermission
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            if (permissionRequestRevision == null) {
                permissionRequestRevision = prefs.pairingSetupRevision
                localNetworkPermissionLauncher.launch(AccessLocalNetworkPermission)
            }
        } else {
            startPairing()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        val revision = permissionRequestRevision
        permissionRequestRevision = null
        if (revision != prefs.pairingSetupRevision) return@rememberLauncherForActivityResult
        if (isGranted) {
            if (notificationsReady()) requestLocalNetworkAccess()
        } else {
            PairingNotificationHelper.recordPermissionDenied(context)
            Toast.makeText(
                context,
                resources.getString(R.string.setup_notification_permission),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val requestPairingNotification: () -> Unit = {
        if (!viewModel.wifiConnected(context)) {
            viewModel.showPairingGuide()
        } else if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            if (permissionRequestRevision == null) {
                permissionRequestRevision = prefs.pairingSetupRevision
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else if (notificationsReady()) {
            requestLocalNetworkAccess()
        }
    }

    DisposableEffect(lifecycleOwner, context, viewModel) {
        val volumeObserver = VolumeRefreshObserver(Handler(Looper.getMainLooper()), viewModel::refreshSystemVolume)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                volumeObserver.cancelPending()
                showSetupGuide = prefs.showSetupGuide
                viewModel.refreshState()
                viewModel.resumeCameraMuteAfterWirelessSettings()
                viewModel.resumeAfterPermissionSettings(context)
            }
        }
        // Opening Quick Settings does not necessarily pause/resume this Activity.
        // Observe the actual settings changed by a tile instead of waiting for ON_RESUME.
        val stateObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                volumeObserver.cancelPending()
                viewModel.refreshState()
            }
        }
        val ringerReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                volumeObserver.cancelPending()
                viewModel.refreshSystemVolume()
            }
        }
        context.contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, volumeObserver)
        context.contentResolver.registerContentObserver(
            android.provider.Settings.System.getUriFor(CscMuteManager.CSC_KEY),
            false,
            stateObserver
        )
        // Some settings providers restrict observation. Keep ON_RESUME as a fallback.
        runCatching {
            context.contentResolver.registerContentObserver(
                DeveloperOptionsManager.wirelessDebuggingUri, false, stateObserver
            )
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
                false, stateObserver
            )
        }
        ContextCompat.registerReceiver(
            context,
            ringerReceiver,
            IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION).apply {
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            volumeObserver.dispose()
            context.contentResolver.unregisterContentObserver(volumeObserver)
            context.contentResolver.unregisterContentObserver(stateObserver)
            context.unregisterReceiver(ringerReceiver)
        }
    }

    LaunchedEffect(lifecycleOwner, uiState.infoMessage, uiState.errorMessage) {
        uiState.infoMessage?.let {
            snackbarHostState.showSnackbar(resources.getString(it))
            viewModel.dismissMessages()
        }
        uiState.errorMessage?.let { message ->
            if (message == R.string.pairing_start_failed) {
                // Leaving for Settings cancels the snackbar, not the pending error.
                lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    snackbarHostState.showSnackbar(resources.getString(message))
                    viewModel.dismissMessages()
                }
            } else {
                snackbarHostState.showSnackbar(resources.getString(message))
                viewModel.dismissMessages()
            }
        }
    }

    val openCamera: () -> Unit = {
        try {
            val cameraIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(cameraIntent)
        } catch (_: Exception) {
            Toast.makeText(context, resources.getString(R.string.camera_launch_failed), Toast.LENGTH_SHORT).show()
        }
    }

    val reapplyAction: () -> Unit = {
        viewModel.showCameraGuide(true)
        if (!showSetupGuide && viewModel.setupReady()) {
            viewModel.applyCameraGuide(true, wirelessConfirmedByUser = false)
        }
    }
    fun startSetup(targetMuted: Boolean, resetIdentity: Boolean, reconnect: Boolean = false) {
        if (!viewModel.canStartCameraRequest()) return
        viewModel.cancelAfterPermissionSettings()
        viewModel.cancelCameraMuteAfterWirelessSettings()
        viewModel.dismissCameraGuide()
        if (!CscMuteManager.isSamsungDevice()) {
            Toast.makeText(
                context,
                resources.getString(R.string.galaxy_only),
                Toast.LENGTH_LONG
            ).show()
        } else {
            val request = prefs.beginPairingSetup(
                targetMuted, resetIdentity, alreadyLinked = CscMuteManager.hasActiveLinkage(context)
            )
            viewModel.refreshState()
            if (showSetupGuide && reconnect && request.reconnecting && viewModel.uiState.value.isDeveloperOptionsEnabled) {
                requestPairingNotification()
            } else {
                viewModel.showPairingGuide()
                if (!showSetupGuide && viewModel.skipReadyPairingGuide()) requestPairingNotification()
            }
        }
    }

    val setupAction: () -> Unit = {
        if (codePrompt != null && ((!uiState.isDeveloperOptionsEnabled && confirmedPairingRevision != codePrompt.revision) ||
                uiState.isWirelessDebuggingEnabled == false || !viewModel.wifiConnected(context))
        ) {
            viewModel.showPairingGuide()
        } else if (codePrompt != null) {
            if (!codePrompt.submitting && codePrompt == PairingForegroundService.codePrompt.value &&
                codePrompt.revision == prefs.pairingSetupRevision) {
                if (notificationsReady()) {
                    runCatching { PairingForegroundService.recoverNotification(context, codePrompt) }
                        .onFailure { viewModel.reportNotificationRecoveryFailure() }
                        .onSuccess {
                            viewModel.handleSettingsLaunch(SetupSettingsNavigator.openWirelessDebuggingOrDevOptions(context))
                        }
                }
            }
        } else if (prefs.pendingPairingSetup() == null) {
            startSetup(true, false, reconnect = uiState.reconnecting)
        } else {
            viewModel.cancelAfterPermissionSettings()
            viewModel.showPairingGuide()
            if (!showSetupGuide && viewModel.skipReadyPairingGuide()) requestPairingNotification()
        }
    }

    LaunchedEffect(setupGuideRequested) {
        if (setupGuideRequested) {
            onSetupGuideHandled()
            viewModel.refreshState()
            if (prefs.pendingPairingSetup() != null) {
                // An update can invalidate authentication without changing the requested camera state.
                viewModel.showPairingGuide()
            } else if (CscMuteManager.hasActiveLinkage(context)) {
                viewModel.showCameraGuide(true)
            } else {
                startSetup(true, false)
            }
        }
    }

    LaunchedEffect(pairingRecoveryTarget) {
        if (pairingRecoveryTarget != null) {
            val resetIdentity = pairingRecoveryResetIdentity
            onPairingRecoveryHandled()
            val pending = prefs.pendingPairingSetup()
            if (!resetIdentity && pending != null && !pending.reconnecting && pending.targetMuted == pairingRecoveryTarget) {
                // The first setup may already have a live notification or a verified code.
                setupAction()
            } else {
                startSetup(pairingRecoveryTarget, resetIdentity, reconnect = !resetIdentity)
            }
        }
    }

    DeveloperDonationPromptHost(
        prefs = prefs,
        enabled = !uiState.isCscChangeInProgress && uiState.infoMessage == null && uiState.errorMessage == null &&
            !uiState.showWirelessDebuggingCleanupHelp && !uiState.showSwitchFailureHelp &&
            uiState.cameraMuteFailure == null &&
            pairingGuideRevision == null && reapplyGuideTarget == null
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        HomeContent(
            updateAvailable = updateAvailable,
            updateNotice = updateNotice,
            uiState = uiState,
            pairingGuideConfirmed = confirmedPairingRevision == prefs.pairingSetupRevision,
            showSetupGuide = showSetupGuide,
            onSettingsClick = { onItemClick(Settings) },
            onSetup = setupAction,
            onCancelSearch = { token ->
                runCatching { checkNotNull(context.startService(PairingForegroundService.cancelSearchIntent(context, token))) }
                    .onFailure { Toast.makeText(context, R.string.cancel_search_failed, Toast.LENGTH_SHORT).show() }
            },
            codePrompt = codePrompt,
            onReapply = reapplyAction,
            onRefreshCscState = viewModel::refreshState,
            onOpenCamera = openCamera,
            onOpenWirelessDebugging = {
                if (viewModel.wifiConnected(context)) {
                    viewModel.handleSettingsLaunch(SetupSettingsNavigator.openWirelessDebuggingOrDevOptions(context))
                } else {
                    viewModel.showCameraGuide(true)
                }
            },
            onOpenSoftwareInfo = {
                viewModel.handleSettingsLaunch(SetupSettingsNavigator.openSoftwareInfoSettings(context))
            },
            onOpenAppSettings = {
                viewModel.prepareAfterPermissionSettings(
                    resumePairing = uiState.setupIssue == SetupIssue.LOCAL_NETWORK_PERMISSION
                )
                try {
                    permissionSettingsLauncher.launch(SetupSettingsNavigator.appPermissionSettingsIntent(context))
                } catch (_: Exception) {
                    viewModel.cancelAfterPermissionSettings()
                    viewModel.handleSettingsLaunch(Result.failure(IllegalStateException()))
                }
            },
            onSystemVolumeChange = viewModel::setSystemVolume,
            onOpenSoundSettings = {
                try {
                    context.startActivity(Intent(android.provider.Settings.ACTION_SOUND_SETTINGS))
                } catch (_: Exception) {
                    Toast.makeText(context, R.string.system_volume_settings_unavailable, Toast.LENGTH_SHORT).show()
                }
            },
            modifier = Modifier.padding(innerPadding)
        )
    }

    val cameraSearch by viewModel.cameraSearch.search.collectAsStateWithLifecycle()
    cameraSearch?.let { search -> CameraSearchDialog(search) { viewModel.cameraSearch.cancel(search) } }

    uiState.cameraMuteFailure?.let { failure ->
        val cameraMuteTarget = uiState.pendingCameraMuteTarget
        CameraMuteFailureDialog(
            failure = failure,
            onDismiss = viewModel::dismissCameraMuteFailure,
            onReconnect = { startSetup(cameraMuteTarget ?: true, false, reconnect = true) },
            onOpenSettings = {
                if (failure == CameraMuteFailure.LOCAL_NETWORK_PERMISSION) {
                    viewModel.prepareAfterPermissionSettings(cameraTarget = cameraMuteTarget)
                    try {
                        permissionSettingsLauncher.launch(SetupSettingsNavigator.appPermissionSettingsIntent(context))
                    } catch (error: Exception) {
                        viewModel.cancelAfterPermissionSettings()
                        cameraMuteTarget?.let(viewModel::reportCameraMutePermissionRequired)
                        viewModel.handleSettingsLaunch(Result.failure(error))
                    }
                } else {
                    viewModel.handleSettingsLaunch(SetupSettingsNavigator.openWirelessDebuggingOrDevOptions(context))
                }
            }
        )
    }

    pairingGuideRevision?.let { revision ->
        if (revision == prefs.pairingSetupRevision) {
            val pairingRequired = !uiState.pendingPairingAuthenticated
            var developerConfirmed by rememberSaveable(revision, uiState.isDeveloperOptionsEnabled) {
                mutableStateOf(false)
            }
            SetupGuideDialog(
                showGuide = showSetupGuide,
                wifiConnected = rememberGuideWifiConnected(viewModel.wifiConnected),
                developerConfirmedByUser = developerConfirmed,
                onConfirmDeveloperOptions = { developerConfirmed = true },
                developerOptionsEnabled = uiState.isDeveloperOptionsEnabled,
                wirelessDebuggingEnabled = uiState.isWirelessDebuggingEnabled,
                pairingRequired = pairingRequired,
                targetMuted = uiState.pendingPairingTarget ?: true,
                onOpenSoftwareInfo = {
                    viewModel.handleSettingsLaunch(SetupSettingsNavigator.openSoftwareInfoSettings(context))
                },
                onOpenWifiSettings = {
                    viewModel.handleSettingsLaunch(SetupSettingsNavigator.openWifiSettings(context))
                },
                onOpenWirelessDebugging = {
                    if (!showSetupGuide || !startsPairingOnWirelessOpen(pairingRequired, developerConfirmed)) {
                        viewModel.handleSettingsLaunch(SetupSettingsNavigator.openWirelessDebuggingOrDevOptions(context))
                    } else if (revision == prefs.pairingSetupRevision) {
                        // Start observing before the user turns on wireless debugging.
                        viewModel.dismissPairingGuide()
                        requestPairingNotification()
                    }
                },
                onContinue = { wirelessConfirmed ->
                    if (viewModel.continuePairingGuide(revision, developerConfirmed, wirelessConfirmed)) {
                        requestPairingNotification()
                    }
                },
                onDismiss = viewModel::dismissPairingGuide
            )
        }
    }

    if (reapplyGuideTarget != null || uiState.showSwitchFailureHelp) {
        val target = reapplyGuideTarget ?: uiState.pendingCameraMuteTarget ?: true
        SetupGuideDialog(
            showGuide = showSetupGuide,
            developerOptionsEnabled = uiState.isDeveloperOptionsEnabled,
            wirelessDebuggingEnabled = uiState.isWirelessDebuggingEnabled,
            pairingRequired = false,
            targetMuted = target,
            onOpenSoftwareInfo = {
                viewModel.handleSettingsLaunch(SetupSettingsNavigator.openSoftwareInfoSettings(context))
            },
            onOpenWifiSettings = {
                viewModel.handleSettingsLaunch(SetupSettingsNavigator.openWifiSettings(context))
            },
            onOpenWirelessDebugging = {
                viewModel.handleSettingsLaunch(SetupSettingsNavigator.openWirelessDebuggingOrDevOptions(context))
            },
            onContinue = { wirelessConfirmedByUser ->
                viewModel.applyCameraGuide(target, wirelessConfirmedByUser)
            },
            onDismiss = {
                viewModel.dismissCameraGuide()
            },
            wifiConnected = rememberGuideWifiConnected(viewModel.wifiConnected),
            developerConfirmedByUser = developerConfirmedTarget == target,
            onConfirmDeveloperOptions = viewModel::confirmCameraDeveloperOptions
        )
    }

    if (uiState.showWirelessDebuggingCleanupHelp) {
        AlertDialog(
            shape = AppDialogShape,
            containerColor = MaterialTheme.colorScheme.surface,
            onDismissRequest = { viewModel.dismissWirelessDebuggingCleanupHelp() },
            title = { Text(stringResource(R.string.wireless_disable_title)) },
            text = {
                Text(
                    stringResource(R.string.wireless_cleanup_failed)
                )
            },
            confirmButton = {
                SetupDialogActions(
                    primary = stringResource(R.string.action_open_settings),
                    onPrimary = {
                        viewModel.dismissWirelessDebuggingCleanupHelp()
                        viewModel.handleSettingsLaunch(SetupSettingsNavigator.openWirelessDebuggingOrDevOptions(context))
                    },
                    secondary = stringResource(R.string.action_later),
                    onSecondary = viewModel::dismissWirelessDebuggingCleanupHelp
                )
            }
        )
    }
}

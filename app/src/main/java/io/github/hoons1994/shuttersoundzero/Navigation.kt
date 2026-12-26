package io.github.hoons1994.shuttersoundzero

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import io.github.hoons1994.shuttersoundzero.ui.main.MainScreen
import io.github.hoons1994.shuttersoundzero.ui.main.MainScreenViewModel
import io.github.hoons1994.shuttersoundzero.ui.settings.SettingsScreen
import io.github.hoons1994.shuttersoundzero.ui.settings.CameraSettingsOperationViewModel
import io.github.hoons1994.shuttersoundzero.ui.settings.SettingsPermissionRecovery
import io.github.hoons1994.shuttersoundzero.ui.settings.AppUpdateViewModel
import io.github.hoons1994.shuttersoundzero.ui.settings.AvailableUpdateNotice
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.update.UpdateStatus
import io.github.hoons1994.shuttersoundzero.update.currentVersionName
import io.github.hoons1994.shuttersoundzero.ui.settings.diagnosticPreviewViewModel
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun MainNavigation(
  mainScreenViewModel: MainScreenViewModel,
  cameraSettingsViewModel: CameraSettingsOperationViewModel,
  setupGuideRequested: Boolean = false,
  onSetupGuideHandled: () -> Unit = {}
) {
  val context = LocalContext.current
  val updateFactory = remember(context) { AppUpdateViewModel.factory(currentVersionName(context), AppDependencies.appUpdates()::check) }
  val updates: AppUpdateViewModel = viewModel(factory = updateFactory)
  val updateState by updates.uiState.collectAsStateWithLifecycle()
  val preferences = remember(context) { PreferencesRepository.getInstance(context) }
  var dismissedTag by remember(preferences) { mutableStateOf(preferences.dismissedUpdateTag) }
  val available = updateState.result?.takeIf { it.status == UpdateStatus.AVAILABLE }?.release
  LaunchedEffect(updates) { updates.checkOnLaunch() }
  val permissionRecovery by cameraSettingsViewModel.permissionRecovery.collectAsState()
  val settingsGuideTarget by cameraSettingsViewModel.guideTarget.collectAsState()
  val diagnostics = diagnosticPreviewViewModel()
  val initialEntries = remember {
    if (diagnostics.report != null || diagnostics.isPreparingReport || cameraSettingsViewModel.guideTarget.value != null ||
      shouldRestoreSettings(cameraSettingsViewModel.permissionRecovery.value)) {
      arrayOf<NavKey>(Main, Settings)
    } else arrayOf<NavKey>(Main)
  }
  val backStack = rememberNavBackStack(*initialEntries)
  if (Settings !in backStack) {
    LaunchedEffect(diagnostics) { diagnostics.leaveSettings() }
  }
  var pairingRecoveryTarget by rememberSaveable { mutableStateOf<Boolean?>(null) }
  var pairingRecoveryResetIdentity by rememberSaveable { mutableStateOf(false) }

  LaunchedEffect(permissionRecovery, settingsGuideTarget) {
    if ((settingsGuideTarget != null || shouldRestoreSettings(permissionRecovery)) && backStack.lastOrNull() != Settings) {
      backStack.add(Settings)
    }
  }

  NavDisplay(
    backStack = backStack,
    onBack = {
      if (backStack.lastOrNull() == Settings) {
        cameraSettingsViewModel.cancelPermissionRecovery()
        cameraSettingsViewModel.dismissSetupGuide()
      }
      backStack.removeLastOrNull()
    },
    entryProvider =
      entryProvider {
        entry<Main> {
          MainScreen(
            updateAvailable = available != null,
            updateNotice = {
              if (available != null) {
                AvailableUpdateNotice(available, dismissedTag) {
                  preferences.dismissedUpdateTag = available.tag
                  dismissedTag = available.tag
                }
              }
            },
            viewModel = mainScreenViewModel,
            onItemClick = { navKey -> backStack.add(navKey) },
            modifier = Modifier.safeDrawingPadding(),
            pairingRecoveryTarget = pairingRecoveryTarget,
            pairingRecoveryResetIdentity = pairingRecoveryResetIdentity,
            setupGuideRequested = setupGuideRequested,
            onSetupGuideHandled = onSetupGuideHandled,
            onPairingRecoveryHandled = {
              pairingRecoveryTarget = null
              pairingRecoveryResetIdentity = false
            }
          )
        }
        entry<Settings> {
          SettingsScreen(
            onBackClick = {
              cameraSettingsViewModel.cancelPermissionRecovery()
              cameraSettingsViewModel.dismissSetupGuide()
              backStack.removeLastOrNull()
            },
            modifier = Modifier.safeDrawingPadding(),
            onPairingRecoveryRequested = { targetMuted ->
              pairingRecoveryResetIdentity = false
              pairingRecoveryTarget = targetMuted
              backStack.removeLastOrNull()
            },
            onIdentityRecoveryRequested = { targetMuted ->
              pairingRecoveryResetIdentity = true
              pairingRecoveryTarget = targetMuted
              backStack.removeLastOrNull()
            }
          )
        }
      },
  )
}

private fun shouldRestoreSettings(recovery: SettingsPermissionRecovery?): Boolean = when (recovery) {
  SettingsPermissionRecovery.READY_REAPPLY,
  SettingsPermissionRecovery.READY_RESTORE,
  SettingsPermissionRecovery.CONFIRM_RESTORE -> true
  else -> false
}


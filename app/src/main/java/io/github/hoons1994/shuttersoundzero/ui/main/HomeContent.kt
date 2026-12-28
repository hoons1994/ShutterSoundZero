package io.github.hoons1994.shuttersoundzero.ui.main

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.Settings
import io.github.hoons1994.shuttersoundzero.service.PairingCodePrompt
import io.github.hoons1994.shuttersoundzero.service.NotificationRecovery

internal val CardRadius = 24.dp
internal val ScreenPadding = 20.dp

@Composable
internal fun HomeContent(
    uiState: MainUiState,
    onSettingsClick: () -> Unit = {},
    onSetup: () -> Unit = {},
    onReapply: () -> Unit = {},
    onOpenCamera: () -> Unit = {},
    onOpenSoftwareInfo: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onSystemVolumeChange: (Int) -> Int? = { null },
    modifier: Modifier = Modifier,
    onOpenSoundSettings: () -> Unit = {},
    onOpenWirelessDebugging: () -> Unit = {},
    onRefreshCscState: () -> Unit = {},
    codePrompt: PairingCodePrompt? = null,
    pairingGuideConfirmed: Boolean = false,
    showSetupGuide: Boolean = true,
    updateNotice: @Composable () -> Unit = {}
) {
    val homeStatus = if (codePrompt != null && !uiState.isCscChangeInProgress) HomeStatus.SETUP_REQUIRED else resolveHomeStatus(uiState)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        AppHeader(onSettingsClick = onSettingsClick)
        updateNotice()
        Spacer(modifier = Modifier.height(10.dp))

        StatusHeroCard(
            status = homeStatus,
            showSetupGuide = showSetupGuide,
            onOpenAppSettings = onOpenAppSettings,
            setupIssue = uiState.setupIssue,
            pairingAuthenticated = uiState.pendingPairingAuthenticated,
            isInProgress = uiState.isCscChangeInProgress || codePrompt?.submitting == true,
            recovery = codePrompt?.recovery ?: NotificationRecovery.IDLE,
            waitingForCode = codePrompt != null && !codePrompt.submitting,
            isWirelessDebuggingEnabled = uiState.isWirelessDebuggingEnabled,
            onOpenWirelessDebugging = onOpenWirelessDebugging,
            onPrimaryAction = when (homeStatus) {
                HomeStatus.APPLYING -> null
                HomeStatus.READY -> null
                HomeStatus.REAPPLY_REQUIRED -> onReapply
                HomeStatus.STATE_UNKNOWN -> onRefreshCscState
                HomeStatus.SETUP_REQUIRED -> onSetup
            },
            onCameraAction = onOpenCamera
        )

        Spacer(modifier = Modifier.height(20.dp))
        HomeNoticeCard(status = homeStatus, onOpenCameraSettings = onSettingsClick)

        if (homeStatus == HomeStatus.SETUP_REQUIRED && showSetupGuide) {
            Spacer(modifier = Modifier.height(20.dp))
            SetupProgressCard(uiState, onOpenSoftwareInfo, onOpenAppSettings, pairingGuideConfirmed)
        }

        Spacer(modifier = Modifier.height(20.dp))
        SystemVolumeCard(uiState.systemVolume, onSystemVolumeChange, onOpenSoundSettings)

        Spacer(modifier = Modifier.height(28.dp))
    }
}

@Composable
private fun AppHeader(onSettingsClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ScreenPadding)
            .padding(top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 30.sp,
                    letterSpacing = (-0.5).sp
                ),
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = stringResource(R.string.home_overview),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        IconButton(onClick = onSettingsClick) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = stringResource(R.string.action_settings),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

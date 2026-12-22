package io.github.hoons1994.shuttersoundzero.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.ui.components.ManualPortButton
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import io.github.hoons1994.shuttersoundzero.service.PairingCodePrompt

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
    updateAvailable: Boolean = false,
    onManualPort: (Long, Int) -> Unit = { _, _ -> },
    updateNotice: @Composable () -> Unit = {}
) {
    val homeStatus = if (codePrompt != null && !uiState.isCscChangeInProgress) {
        HomeStatus.SETUP_REQUIRED
    } else resolveHomeStatus(uiState)
    val permissionRequired = homeStatus == HomeStatus.SETUP_REQUIRED &&
        codePrompt?.submitting != true && uiState.setupIssue == SetupIssue.LOCAL_NETWORK_PERMISSION

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        AppHeader(onSettingsClick, updateAvailable)
        Spacer(modifier = Modifier.height(10.dp))
        updateNotice()
        StatusHeroCard(
            status = homeStatus,
            uiState = uiState,
            codePrompt = codePrompt,
            onOpenWirelessDebugging = onOpenWirelessDebugging,
            onResumeSetup = if (permissionRequired) onSetup else null,
            onPrimaryAction = when (homeStatus) {
                HomeStatus.APPLYING -> null
                HomeStatus.READY -> onOpenCamera
                HomeStatus.RESTORED, HomeStatus.REAPPLY_REQUIRED -> onReapply
                HomeStatus.STATE_UNKNOWN -> onRefreshCscState
                HomeStatus.SETUP_REQUIRED -> if (permissionRequired) onOpenAppSettings else onSetup
            }
        )

        if (homeStatus == HomeStatus.SETUP_REQUIRED) {
            val revision = uiState.pendingSetupRevision
            if (codePrompt == null && uiState.pendingPairingAuthenticated && revision != null &&
                uiState.setupIssue?.allowsManualPort == true) {
                key(revision) {
                    ManualPortButton({ onManualPort(revision, it) }, onOpenWirelessDebugging,
                        Modifier.padding(horizontal = ScreenPadding, vertical = 8.dp))
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            SetupProgressCard(uiState, onOpenSoftwareInfo, codePrompt)
        }

        Spacer(modifier = Modifier.height(16.dp))
        SystemVolumeCard(uiState.systemVolume, onSystemVolumeChange, onOpenSoundSettings)
        Spacer(modifier = Modifier.height(16.dp))
        HomeNoticeCard(status = homeStatus, onOpenCameraSettings = onSettingsClick)
        Spacer(modifier = Modifier.height(28.dp))
    }
}

@Composable
private fun AppHeader(onSettingsClick: () -> Unit, updateAvailable: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ScreenPadding)
            .padding(top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.app_name),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 30.sp, stepSize = 0.5.sp),
            style = MaterialTheme.typography.headlineLarge.copy(
                fontWeight = FontWeight.Bold,
                lineHeight = 1.2.em,
                letterSpacing = (-0.5).sp
            ),
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.width(8.dp))
        val updateLabel = stringResource(R.string.app_update_new)
        IconButton(
            onClick = onSettingsClick,
            modifier = Modifier.semantics { if (updateAvailable) stateDescription = updateLabel }
        ) {
            Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = stringResource(R.string.action_settings),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (updateAvailable) {
                    Box(Modifier.align(Alignment.TopEnd).size(12.dp)
                        .background(MaterialTheme.colorScheme.background, CircleShape)
                        .padding(2.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                }
            }
        }
    }
}

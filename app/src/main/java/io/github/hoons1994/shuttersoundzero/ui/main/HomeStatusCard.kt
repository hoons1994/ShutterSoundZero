package io.github.hoons1994.shuttersoundzero.ui.main

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import io.github.hoons1994.shuttersoundzero.core.adb.AdbConnectionResolver
import io.github.hoons1994.shuttersoundzero.service.PairingPromptStage
import io.github.hoons1994.shuttersoundzero.service.PairingCodePrompt
import io.github.hoons1994.shuttersoundzero.theme.StatusAmber
import io.github.hoons1994.shuttersoundzero.theme.StatusGreen

private data class StatusText(
    @StringRes val label: Int,
    @StringRes val title: Int,
    @StringRes val description: Int,
    @StringRes val action: Int
)

@StringRes
internal fun SetupIssue.instruction(): Int = when (this) {
    SetupIssue.LOCAL_NETWORK_PERMISSION -> R.string.setup_allow_network
    SetupIssue.CAMERA_APPLY -> R.string.setup_code_accepted
    SetupIssue.PAIRING_DISCOVERY -> R.string.step_discovery_failed
    SetupIssue.PAIRING_CODE -> R.string.step_code_invalid
    SetupIssue.PAIRING_CONNECTION -> R.string.step_connection_failed
    SetupIssue.PAIRING_IDENTITY -> R.string.pairing_help_identity
    SetupIssue.PAIRING_TLS -> R.string.pairing_help_tls
    SetupIssue.PAIRING_AUTHENTICATION -> R.string.pairing_help_authentication
    SetupIssue.PAIRING_TIMEOUT -> R.string.step_timeout
}

private fun setupText(state: MainUiState, prompt: PairingCodePrompt?): StatusText {
    val issue = state.setupIssue
    if (prompt?.applying == true) return StatusText(
        R.string.home_setup_needed,
        if (state.pendingPairingTarget == false) R.string.home_restoring else R.string.home_applying,
        R.string.pairing_progress_text, R.string.home_busy
    )
    if (prompt?.submitting == true) return StatusText(
        R.string.home_setup_needed, R.string.home_verifying_code, R.string.home_wait_code, R.string.home_busy
    )
    if (issue == SetupIssue.LOCAL_NETWORK_PERMISSION) return StatusText(
        R.string.home_check_needed, R.string.home_network_permission, issue.instruction(), R.string.setup_permissions_open
    )
    if (prompt != null) {
        if (prompt.stage == PairingPromptStage.DISMISSED) {
            return StatusText(
                R.string.home_check_needed, R.string.home_notification_dismissed,
                R.string.home_notification_restore_hint, R.string.pairing_restore_notification
            )
        }
        if (issue != null && !prompt.recovering && !prompt.codeAvailable) {
            return StatusText(
                R.string.home_check_needed, R.string.home_restart_setup,
                issue.instruction(), R.string.pairing_restore_notification
            )
        }
        val (title, instruction) = when {
            !state.isDeveloperOptionsEnabled -> R.string.home_first_setup to R.string.home_connect_steps
            state.isWirelessDebuggingEnabled == false -> R.string.wireless_enable_title to R.string.home_prepare_wireless
            prompt.codeAvailable -> R.string.pairing_restore_code_available to R.string.setup_use_code
            state.isWirelessDebuggingEnabled == null ->
                R.string.wireless_debugging_state_unknown_title to R.string.pairing_help_wireless_debugging_state_unknown
            prompt.recovering ->
                R.string.pairing_restore_searching to R.string.pairing_restore_notification_hint
            else -> (if (state.reconnecting) R.string.home_get_new_code else R.string.home_get_code) to
                R.string.pairing_restore_notification_hint
        }
        return StatusText(R.string.home_setup_needed, title, instruction, R.string.pairing_restore_notification)
    }
    if (issue == SetupIssue.CAMERA_APPLY || state.pendingPairingAuthenticated) {
        return StatusText(
            R.string.home_check_needed, R.string.home_retry_connection,
            issue?.instruction() ?: R.string.pairing_state_connection_retry, R.string.pairing_action_retry_apply
        )
    }
    if (issue != null) return StatusText(
        R.string.home_check_needed, R.string.home_restart_setup, issue.instruction(), R.string.home_restart
    )

    val resume = state.pendingPairingTarget != null
    return StatusText(
        R.string.home_setup_needed,
        when {
            state.pendingPairingTarget == false -> R.string.home_resume_restore
            resume -> R.string.home_resume_setup
            !state.isDeveloperOptionsEnabled -> R.string.home_first_setup
            state.isWirelessDebuggingEnabled != true -> R.string.home_wireless_title
            else -> R.string.home_code_title
        },
        when {
            !state.isDeveloperOptionsEnabled -> R.string.home_connect_steps
            state.isWirelessDebuggingEnabled != true -> R.string.home_prepare_wireless
            else -> R.string.home_prepare_code
        },
        when {
            resume -> R.string.home_resume
            state.reconnecting -> R.string.recovery_reconnect
            else -> R.string.home_start
        }
    )
}

private fun statusText(status: HomeStatus, state: MainUiState, prompt: PairingCodePrompt?): StatusText = when (status) {
    HomeStatus.APPLYING -> StatusText(
        R.string.home_default_label, R.string.home_busy, R.string.home_wait_apply, R.string.camera_settings_applying
    )
    HomeStatus.READY -> StatusText(
        R.string.home_verified, R.string.home_applied, R.string.home_ready_description, R.string.home_open_camera
    )
    HomeStatus.RESTORED -> StatusText(
        R.string.home_default_label, R.string.home_restored, R.string.home_restored_description, R.string.home_reapply
    )
    HomeStatus.REAPPLY_REQUIRED -> StatusText(
        R.string.home_action_needed, R.string.home_reapply_needed,
        when (state.isWirelessDebuggingEnabled) {
            true -> R.string.home_reapply_granted
            false -> R.string.home_reapply_enable
            null -> R.string.wireless_debugging_state_unknown_guidance
        },
        R.string.home_reapply
    )
    HomeStatus.STATE_UNKNOWN -> StatusText(
        R.string.home_check_needed, R.string.csc_state_unknown_title, R.string.csc_state_unknown_guidance, R.string.csc_state_retry
    )
    HomeStatus.SETUP_REQUIRED -> setupText(state, prompt)
}

@Composable
internal fun StatusHeroCard(
    status: HomeStatus,
    uiState: MainUiState,
    codePrompt: PairingCodePrompt?,
    onOpenWirelessDebugging: () -> Unit,
    onResumeSetup: (() -> Unit)?,
    onPrimaryAction: (() -> Unit)?,
    showSetupGuide: Boolean = true,
    onCancelSearch: (String) -> Unit = {}
) {
    val original = statusText(status, uiState, codePrompt)
    val text = when {
        status != HomeStatus.SETUP_REQUIRED -> original
        uiState.setupIssue == SetupIssue.PAIRING_CODE && codePrompt != null &&
            original.title == R.string.home_restart_setup ->
            original.copy(title = R.string.quick_code_title, description = R.string.quick_code_hint)
        !showSetupGuide && original.description == R.string.home_connect_steps ->
            original.copy(description = R.string.quick_connect)
        else -> original
    }
    val label = if (showSetupGuide && status == HomeStatus.SETUP_REQUIRED && text.label == R.string.home_setup_needed) {
        stringResource(R.string.setup_step_number, uiState.currentSetupStep(codePrompt))
    } else stringResource(text.label)
    val busy = uiState.isCscChangeInProgress || codePrompt?.submitting == true
    val canResume = codePrompt?.recovering != true
    val enabled = !busy && onPrimaryAction != null && (canResume || onResumeSetup != null)
    val accent = when (status) {
        HomeStatus.READY -> StatusGreen
        HomeStatus.REAPPLY_REQUIRED, HomeStatus.STATE_UNKNOWN -> StatusAmber
        HomeStatus.SETUP_REQUIRED -> if (text.label == R.string.home_check_needed) {
            StatusAmber
        } else MaterialTheme.colorScheme.primary
        HomeStatus.APPLYING, HomeStatus.RESTORED -> MaterialTheme.colorScheme.primary
    }

    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenPadding),
        shape = RoundedCornerShape(CardRadius),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (status == HomeStatus.READY) {
                    Box(
                        modifier = Modifier.size(42.dp).background(accent.copy(alpha = 0.12f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = accent
                    )
                    Text(
                        text = stringResource(text.title),
                        modifier = Modifier.semantics {
                            heading()
                            liveRegion = LiveRegionMode.Polite
                        },
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            Text(
                text = codePrompt?.search?.let {
                    stringResource(R.string.connection_search_progress, it.attempt, AdbConnectionResolver.MAX_SEARCHES)
                } ?: stringResource(text.description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 20.sp
            )
            val actionSize = Modifier.fillMaxWidth().heightIn(min = 50.dp)
            val actionShape = RoundedCornerShape(15.dp)
            val search = codePrompt?.search
            if (search != null) {
                OutlinedButton(onClick = { onCancelSearch(search.id) }, modifier = actionSize, shape = actionShape) {
                    Text(stringResource(R.string.cancel_connection_search))
                }
            } else if (status == HomeStatus.RESTORED) {
                OutlinedButton(
                    onClick = { onPrimaryAction?.invoke() },
                    enabled = enabled, modifier = actionSize, shape = actionShape
                ) {
                    Text(stringResource(text.action), fontWeight = FontWeight.SemiBold)
                }
            } else {
                Button(
                    onClick = { onPrimaryAction?.invoke() },
                    enabled = enabled, modifier = actionSize, shape = actionShape
                ) {
                    if (status == HomeStatus.READY) {
                        Icon(painterResource(R.drawable.ic_camera), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(9.dp))
                    }
                    Text(stringResource(text.action), fontWeight = FontWeight.Bold)
                }
            }
            if (onResumeSetup != null) {
                // The user may have granted the permission outside of the app.
                TextButton(onClick = onResumeSetup, enabled = enabled && canResume) {
                    Text(stringResource(when {
                        codePrompt != null -> R.string.pairing_restore_notification
                        uiState.pendingPairingAuthenticated -> R.string.pairing_action_retry_apply
                        else -> R.string.home_resume
                    }))
                }
            }
            if (status == HomeStatus.REAPPLY_REQUIRED || status == HomeStatus.APPLYING) {
                TextButton(onClick = onOpenWirelessDebugging, enabled = !busy) {
                    Text(stringResource(
                        if (uiState.isWirelessDebuggingEnabled == false) R.string.main_reenable_wireless_debugging
                        else R.string.main_open_wireless_debugging_settings
                    ))
                }
            }
        }
    }
}

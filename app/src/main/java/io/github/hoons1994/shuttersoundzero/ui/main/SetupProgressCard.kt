package io.github.hoons1994.shuttersoundzero.ui.main

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import io.github.hoons1994.shuttersoundzero.data.isSetupTargetApplied
import io.github.hoons1994.shuttersoundzero.service.NotificationRecovery
import io.github.hoons1994.shuttersoundzero.service.PairingCodePrompt
import io.github.hoons1994.shuttersoundzero.theme.StatusGreen
import io.github.hoons1994.shuttersoundzero.ui.notification.PairingNotificationHelper

internal enum class StepVisualState {
    COMPLETE,
    CURRENT,
    ERROR,
    PENDING
}

@Composable
internal fun SetupProgressCard(
    uiState: MainUiState,
    onOpenSoftwareInfo: () -> Unit,
    codePrompt: PairingCodePrompt?
) {
    val context = LocalContext.current
    val issue = uiState.setupIssue
    val developerOptionsComplete = uiState.isDeveloperOptionsEnabled
    val wirelessComplete = developerOptionsComplete && uiState.isWirelessDebuggingEnabled == true
    // The OS permission can outlive an earlier pairing. A new request needs its own proof.
    val pairingComplete = uiState.pendingPairingAuthenticated ||
        (uiState.pendingPairingTarget == null && (uiState.hasCscPermission || issue == SetupIssue.CAMERA_APPLY))
    val targetMuted = uiState.pendingPairingTarget ?: true
    val applyComplete = pairingComplete && isSetupTargetApplied(
        uiState.hasCscPermission, uiState.isCscMuted, targetMuted
    )

    val step1State = if (developerOptionsComplete) StepVisualState.COMPLETE else StepVisualState.CURRENT
    val step2State = when {
        developerOptionsComplete && uiState.isWirelessDebuggingEnabled == null -> StepVisualState.ERROR
        wirelessComplete -> StepVisualState.COMPLETE
        developerOptionsComplete -> StepVisualState.CURRENT
        else -> StepVisualState.PENDING
    }
    val step3State = when {
        uiState.pendingPairingAuthenticated -> StepVisualState.COMPLETE
        !developerOptionsComplete -> StepVisualState.PENDING
        issue != null && issue != SetupIssue.CAMERA_APPLY && issue != SetupIssue.LOCAL_NETWORK_PERMISSION -> StepVisualState.ERROR
        pairingComplete -> StepVisualState.COMPLETE
        wirelessComplete -> StepVisualState.CURRENT
        else -> StepVisualState.PENDING
    }
    val outcome = when {
        !developerOptionsComplete -> StepVisualState.PENDING
        issue == SetupIssue.CAMERA_APPLY -> StepVisualState.ERROR
        issue == SetupIssue.LOCAL_NETWORK_PERMISSION && uiState.pendingPairingAuthenticated ->
            StepVisualState.ERROR
        applyComplete -> StepVisualState.COMPLETE
        pairingComplete -> StepVisualState.CURRENT
        else -> StepVisualState.PENDING
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ScreenPadding),
        shape = RoundedCornerShape(CardRadius),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(
                text = stringResource(R.string.pairing_title_setup_in_progress),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(10.dp))
            SetupStepRow(
                number = 1,
                title = stringResource(R.string.setup_enable_developer),
                subtitle = stringResource(R.string.setup_build_number),
                state = step1State,
                actionLabel = if (developerOptionsComplete) null else stringResource(R.string.setup_open_device_info),
                onAction = onOpenSoftwareInfo
            )
            SetupStepRow(
                number = 2,
                title = if (step2State == StepVisualState.ERROR) {
                    stringResource(R.string.wireless_debugging_state_unknown_title)
                } else stringResource(R.string.wireless_enable),
                subtitle = if (step2State == StepVisualState.ERROR) {
                    stringResource(R.string.wireless_debugging_state_unknown_guidance)
                } else stringResource(R.string.setup_open_wireless),
                state = step2State
            )
            SetupStepRow(
                number = 3,
                title = stringResource(R.string.pairing_title_code_entry),
                subtitle = when {
                    codePrompt == null -> if (step3State == StepVisualState.ERROR) null else stringResource(R.string.setup_use_code)
                    step3State == StepVisualState.ERROR && issue != null && !codePrompt.submitting &&
                        codePrompt.recovery == NotificationRecovery.SEARCHING -> stringResource(issue.instruction())
                    else -> null
                },
                state = step3State
            )
            if (wirelessComplete && !pairingComplete && issue != SetupIssue.LOCAL_NETWORK_PERMISSION) {
                NotificationPopupStyleHint(
                    onOpenSettings = {
                        if (PairingNotificationHelper.openNotificationSettings(context).isFailure) {
                            Toast.makeText(context, R.string.settings_launch_failed, Toast.LENGTH_LONG).show()
                        }
                    }
                )
            }
            // The result is automatic, not another step the user must perform.
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.surfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_camera),
                    contentDescription = null,
                    tint = when (outcome) {
                        StepVisualState.COMPLETE -> StatusGreen
                        StepVisualState.ERROR -> MaterialTheme.colorScheme.error
                        StepVisualState.CURRENT -> MaterialTheme.colorScheme.primary
                        StepVisualState.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(32.dp).padding(5.dp)
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(if (targetMuted) R.string.setup_apply_camera else R.string.settings_restore),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Text(
                        text = stringResource(when (outcome) {
                            StepVisualState.COMPLETE -> R.string.status_done
                            StepVisualState.ERROR -> R.string.setup_resume_step
                            else -> R.string.setup_apply_automatic
                        }),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (outcome == StepVisualState.ERROR) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationPopupStyleHint(
    onOpenSettings: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.setup_popup_question),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.setup_popup_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )
            OutlinedButton(
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(stringResource(R.string.setup_open_popup))
            }
        }
    }
}

@Composable
private fun SetupStepRow(
    number: Int,
    title: String,
    subtitle: String?,
    state: StepVisualState,
    actionLabel: String? = null,
    onAction: () -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    val markerColor = when (state) {
        StepVisualState.COMPLETE -> StatusGreen.copy(alpha = 0.12f)
        StepVisualState.CURRENT -> colors.primary
        StepVisualState.ERROR -> colors.errorContainer
        StepVisualState.PENDING -> MaterialTheme.colorScheme.surfaceVariant
    }
    val titleColor = when (state) {
        StepVisualState.ERROR -> MaterialTheme.colorScheme.error
        StepVisualState.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    val detailText = when (state) {
        StepVisualState.COMPLETE -> stringResource(R.string.status_done)
        StepVisualState.ERROR -> subtitle ?: stringResource(R.string.step_check)
        StepVisualState.CURRENT -> subtitle
        StepVisualState.PENDING -> null
    }
    val detailColor = when (state) {
        StepVisualState.COMPLETE -> StatusGreen
        StepVisualState.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val stepLabel = stringResource(R.string.setup_step_number, number)
    val connector = colors.onSurface.copy(alpha = 0.13f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val center = 16.dp.toPx()
                val x = if (layoutDirection == LayoutDirection.Ltr) center else size.width - center
                if (number > 1) drawLine(connector, Offset(x, 0f), Offset(x, 4.dp.toPx()), 2.dp.toPx())
                if (number < 3) drawLine(connector, Offset(x, 44.dp.toPx()), Offset(x, size.height), 2.dp.toPx())
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .background(markerColor, CircleShape)
                .clearAndSetSemantics { contentDescription = stepLabel },
            contentAlignment = Alignment.Center
        ) {
            if (state == StepVisualState.COMPLETE) {
                Icon(Icons.Default.Check, contentDescription = null, tint = StatusGreen, modifier = Modifier.size(20.dp))
            } else {
                Text(
                    text = number.toString(),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = when (state) {
                        StepVisualState.CURRENT -> colors.onPrimary
                        StepVisualState.ERROR -> colors.onErrorContainer
                        else -> colors.onSurfaceVariant
                    }
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = titleColor
            )
            if (detailText != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = detailText,
                    style = MaterialTheme.typography.bodySmall,
                    color = detailColor,
                    lineHeight = 18.sp
                )
            }
            if (actionLabel != null && state == StepVisualState.CURRENT) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

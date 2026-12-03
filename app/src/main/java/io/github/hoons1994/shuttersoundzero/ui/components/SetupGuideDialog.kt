package io.github.hoons1994.shuttersoundzero.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoons1994.shuttersoundzero.R

/** The same guide is available for first setup, re-linking and reapplying with an existing linkage. */
@Composable
internal fun SetupGuideDialog(
    developerOptionsEnabled: Boolean,
    wirelessDebuggingEnabled: Boolean?,
    pairingRequired: Boolean,
    targetMuted: Boolean,
    onOpenSoftwareInfo: () -> Unit,
    onOpenWirelessDebugging: () -> Unit,
    onContinue: (wirelessConfirmedByUser: Boolean) -> Unit,
    onDismiss: () -> Unit,
    developerConfirmedByUser: Boolean = false,
    onConfirmDeveloperOptions: (() -> Unit)? = null
) {
    var wirelessConfirmedByUser by rememberSaveable(
        developerOptionsEnabled, wirelessDebuggingEnabled, developerConfirmedByUser
    ) {
        mutableStateOf(false)
    }
    val step = resolveSetupGuideStep(
        developerOptionsEnabled, wirelessDebuggingEnabled, wirelessConfirmedByUser, developerConfirmedByUser
    )
    val title = when (step) {
        SetupGuideStep.DEVELOPER_OPTIONS -> R.string.guide_developer_title
        SetupGuideStep.WIRELESS_DEBUGGING -> R.string.guide_wireless_title
        SetupGuideStep.CONNECT_OR_APPLY -> when {
            pairingRequired -> R.string.guide_pairing_title
            targetMuted -> R.string.guide_apply_title
            else -> R.string.guide_restore_title
        }
    }
    val message = when (step) {
        SetupGuideStep.DEVELOPER_OPTIONS -> stringResource(R.string.guide_developer_body)
        SetupGuideStep.WIRELESS_DEBUGGING -> stringResource(R.string.guide_wireless_body) +
            "\n\n" + stringResource(R.string.wireless_debugging_auto_blocker_guidance) +
            if (wirelessDebuggingEnabled == null) {
                "\n\n" + stringResource(R.string.wireless_debugging_state_unknown_guidance)
            } else ""
        SetupGuideStep.CONNECT_OR_APPLY -> stringResource(when {
            pairingRequired -> R.string.guide_pairing_body
            targetMuted -> R.string.guide_apply_body
            else -> R.string.guide_restore_body
        })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = { Text(stringResource(title)) },
        text = {
            key(step) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(message)
                    if (step == SetupGuideStep.DEVELOPER_OPTIONS && onConfirmDeveloperOptions != null) {
                        TextButton(onClick = onConfirmDeveloperOptions) {
                            Text(stringResource(R.string.guide_developer_confirmed))
                        }
                    }
                    if (step == SetupGuideStep.WIRELESS_DEBUGGING && wirelessDebuggingEnabled != false) {
                        TextButton(onClick = { wirelessConfirmedByUser = true }) {
                            Text(stringResource(R.string.guide_wireless_confirmed))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when (step) {
                    SetupGuideStep.DEVELOPER_OPTIONS -> onOpenSoftwareInfo()
                    SetupGuideStep.WIRELESS_DEBUGGING -> onOpenWirelessDebugging()
                    SetupGuideStep.CONNECT_OR_APPLY -> onContinue(wirelessConfirmedByUser)
                }
            }) {
                Text(stringResource(when (step) {
                    SetupGuideStep.DEVELOPER_OPTIONS -> R.string.setup_open_device_info
                    SetupGuideStep.WIRELESS_DEBUGGING -> R.string.wireless_enable
                    SetupGuideStep.CONNECT_OR_APPLY -> when {
                        pairingRequired -> R.string.guide_start_pairing
                        targetMuted -> R.string.home_reapply
                        else -> R.string.restore_action
                    }
                }))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_later)) }
        }
    )
}

package io.github.hoons1994.shuttersoundzero.ui.components

import androidx.compose.material3.MaterialTheme
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.core.WifiConnectionStatus

/** The same guide is available for first setup, re-linking and reapplying with an existing linkage. */
@Composable
internal fun SetupGuideDialog(
    developerOptionsEnabled: Boolean,
    wirelessDebuggingEnabled: Boolean?,
    pairingRequired: Boolean,
    targetMuted: Boolean,
    onOpenSoftwareInfo: () -> Unit,
    onOpenWifiSettings: () -> Unit,
    onOpenWirelessDebugging: () -> Unit,
    onContinue: (wirelessConfirmedByUser: Boolean) -> Unit,
    onDismiss: () -> Unit,
    wifiConnected: Boolean = rememberGuideWifiConnected(),
    developerConfirmedByUser: Boolean = false,
    onConfirmDeveloperOptions: (() -> Unit)? = null,
    showGuide: Boolean = true
) {
    if (!showGuide) {
        val needsDeveloper = !developerOptionsEnabled && !developerConfirmedByUser
        val action = when {
            !wifiConnected -> R.string.wifi_open
            pairingRequired -> R.string.quick_pair
            targetMuted -> R.string.home_reapply
            else -> R.string.restore_action
        }
        AlertDialog(
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(24.dp),
            title = { Text(stringResource(if (wifiConnected) R.string.quick_check else R.string.wifi_needed)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (wifiConnected) {
                        Text(stringResource(R.string.quick_check_hint))
                        if (needsDeveloper) {
                            SetupShortcut(R.drawable.ic_setup_code, R.string.quick_developer, onOpenSoftwareInfo)
                        }
                        SetupShortcut(R.drawable.ic_setup_wifi, R.string.quick_open_settings, onOpenWirelessDebugging)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !wifiConnected || (wirelessDebuggingEnabled != false &&
                        (!needsDeveloper || onConfirmDeveloperOptions != null)),
                    onClick = {
                        if (!wifiConnected) {
                            onOpenWifiSettings()
                        } else {
                            if (needsDeveloper) onConfirmDeveloperOptions?.invoke()
                            onContinue(true)
                        }
                    }
                ) { Text(stringResource(action)) }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        )
        return
    }

    var wirelessConfirmedByUser by rememberSaveable(
        developerOptionsEnabled, wifiConnected, wirelessDebuggingEnabled, developerConfirmedByUser
    ) {
        mutableStateOf(false)
    }
    val step = resolveSetupGuideStep(
        developerOptionsEnabled, wirelessDebuggingEnabled, wifiConnected,
        wirelessConfirmedByUser, developerConfirmedByUser
    )
    val title = when (step) {
        SetupGuideStep.DEVELOPER_OPTIONS -> R.string.guide_developer_title
        SetupGuideStep.WIFI_CONNECTION -> R.string.wifi_needed
        SetupGuideStep.WIRELESS_DEBUGGING -> R.string.guide_wireless_title
        SetupGuideStep.CONNECT_OR_APPLY -> when {
            pairingRequired -> R.string.guide_pairing_title
            targetMuted -> R.string.guide_apply_title
            else -> R.string.guide_restore_title
        }
    }
    val message = when (step) {
        SetupGuideStep.DEVELOPER_OPTIONS -> stringResource(R.string.guide_developer_body)
        SetupGuideStep.WIFI_CONNECTION -> stringResource(R.string.wifi_setup_message)
        SetupGuideStep.WIRELESS_DEBUGGING -> stringResource(
            if (startsPairingOnWirelessOpen(pairingRequired, developerConfirmedByUser)) {
                R.string.guide_wireless_pairing_body
            } else R.string.guide_wireless_body
        ) +
            "\n\n" + stringResource(R.string.wireless_debugging_auto_blocker_guidance) +
            if (wirelessDebuggingEnabled == null) {
                "\n\n" + stringResource(R.string.wireless_debugging_state_unknown_guidance)
            } else ""
        SetupGuideStep.CONNECT_OR_APPLY -> when {
            pairingRequired -> stringResource(
                R.string.guide_pairing_body,
                stringResource(R.string.guide_start_pairing),
                stringResource(R.string.pairing_action_enter_code),
                stringResource(R.string.pairing_restore_notification)
            )
            targetMuted -> stringResource(R.string.guide_apply_body, stringResource(R.string.home_reapply))
            else -> stringResource(R.string.guide_restore_body, stringResource(R.string.restore_action))
        }
    }
    AlertDialog(
        shape = AppDialogShape,
        containerColor = MaterialTheme.colorScheme.surface,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            key(step, pairingRequired, targetMuted) {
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
            SetupDialogActions(
                primary = stringResource(when (step) {
                    SetupGuideStep.DEVELOPER_OPTIONS -> R.string.setup_open_device_info
                    SetupGuideStep.WIFI_CONNECTION -> R.string.wifi_open
                    SetupGuideStep.WIRELESS_DEBUGGING -> R.string.wireless_enable
                    SetupGuideStep.CONNECT_OR_APPLY -> when {
                        pairingRequired -> R.string.guide_start_pairing
                        targetMuted -> R.string.home_reapply
                        else -> R.string.restore_action
                    }
                }),
                onPrimary = {
                    when (step) {
                        SetupGuideStep.DEVELOPER_OPTIONS -> onOpenSoftwareInfo()
                        SetupGuideStep.WIFI_CONNECTION -> onOpenWifiSettings()
                        SetupGuideStep.WIRELESS_DEBUGGING -> onOpenWirelessDebugging()
                        SetupGuideStep.CONNECT_OR_APPLY -> onContinue(wirelessConfirmedByUser)
                    }
                },
                secondary = stringResource(R.string.action_later),
                onSecondary = onDismiss
            )
        }
    )
}

@Composable
private fun SetupShortcut(icon: Int, label: Int, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.primary.copy(alpha = 0.07f),
            contentColor = colors.onSurface
        )
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(21.dp), tint = colors.primary)
        Text(
            stringResource(label),
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.titleSmall
        )
        Icon(painterResource(R.drawable.ic_setup_next), contentDescription = null,
            modifier = Modifier.size(18.dp), tint = colors.onSurfaceVariant)
    }
}

@Composable
internal fun rememberGuideWifiConnected(
    readConnection: (Context) -> Boolean = WifiConnectionStatus::isWifiConnected
): Boolean {
    val context = LocalContext.current
    var connected by remember(context, readConnection) { mutableStateOf(readConnection(context)) }
    LifecycleResumeEffect(context, readConnection) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                connected = readConnection(context)
            }
        }
        // Wi-Fi can stay connected while cellular is the default data network.
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(WifiManager.NETWORK_STATE_CHANGED_ACTION), ContextCompat.RECEIVER_EXPORTED
        )
        connected = readConnection(context)
        onPauseOrDispose { context.unregisterReceiver(receiver) }
    }
    return connected
}

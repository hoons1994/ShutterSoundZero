package io.github.hoons1994.shuttersoundzero.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
        val needsWifi = !wifiConnected
        val needsWireless = wirelessDebuggingEnabled == false
        val needsDeveloper = !developerOptionsEnabled && !developerConfirmedByUser
        val action = when {
            needsWifi -> R.string.wifi_open
            needsWireless -> R.string.wireless_enable
            pairingRequired -> R.string.quick_pair
            targetMuted -> R.string.home_reapply
            else -> R.string.restore_action
        }
        AlertDialog(
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(24.dp),
            title = { Text(stringResource(when {
                needsWifi -> R.string.wifi_needed
                needsWireless -> R.string.quick_wireless_required
                else -> R.string.quick_check
            })) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (!needsWifi) {
                        if (!needsWireless) Text(stringResource(R.string.quick_check_hint))
                        if (needsDeveloper) {
                            TextButton(onClick = onOpenSoftwareInfo) {
                                Text(stringResource(R.string.setup_open_device_info))
                            }
                        }
                        if (!needsWireless) {
                            TextButton(onClick = onOpenWirelessDebugging) {
                                Text(stringResource(R.string.quick_open_settings))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = needsWifi || needsWireless || !needsDeveloper || onConfirmDeveloperOptions != null,
                    onClick = {
                        when {
                            needsWifi -> onOpenWifiSettings()
                            needsWireless -> onOpenWirelessDebugging()
                            else -> {
                                if (needsDeveloper) onConfirmDeveloperOptions?.invoke()
                                onContinue(true)
                            }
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
                    SetupGuideStep.WIFI_CONNECTION -> onOpenWifiSettings()
                    SetupGuideStep.WIRELESS_DEBUGGING -> onOpenWirelessDebugging()
                    SetupGuideStep.CONNECT_OR_APPLY -> onContinue(wirelessConfirmedByUser)
                }
            }) {
                Text(stringResource(when (step) {
                    SetupGuideStep.DEVELOPER_OPTIONS -> R.string.setup_open_device_info
                    SetupGuideStep.WIFI_CONNECTION -> R.string.wifi_open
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

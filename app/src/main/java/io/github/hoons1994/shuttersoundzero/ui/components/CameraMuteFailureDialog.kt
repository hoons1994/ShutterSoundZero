package io.github.hoons1994.shuttersoundzero.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.core.adb.CameraMuteFailure

@Composable
internal fun CameraMuteFailureDialog(
    failure: CameraMuteFailure,
    onDismiss: () -> Unit,
    onReconnect: () -> Unit,
    onOpenSettings: () -> Unit,
    reconnectLabel: String = stringResource(R.string.recovery_reconnect),
    onManualPort: ((Int) -> Unit)? = null
) {
    val reconnect = {
        onDismiss()
        onReconnect()
    }
    AlertDialog(
        shape = AppDialogShape,
        containerColor = MaterialTheme.colorScheme.surface,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(failure.titleRes)) },
        text = {
            if (failure == CameraMuteFailure.CONNECTION) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(stringResource(R.string.recovery_notification_hint, reconnectLabel))
                    Text(stringResource(R.string.recovery_no_reinstall))
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(failure.messageRes))
                    if (failure.allowsManualPort && onManualPort != null) {
                        ManualPortButton(onManualPort, onOpenSettings)
                    }
                }
            }
        },
        confirmButton = {
            when (failure) {
                CameraMuteFailure.CONNECTION -> SetupDialogActions(
                    primary = reconnectLabel, onPrimary = reconnect,
                    secondary = stringResource(R.string.recovery_close), onSecondary = onDismiss
                )
                CameraMuteFailure.DISCOVERY, CameraMuteFailure.MANUAL_PORT, CameraMuteFailure.LOCAL_NETWORK_PERMISSION -> {
                    val discovery = failure.allowsManualPort
                    SetupDialogActions(
                        primary = stringResource(
                            if (discovery) R.string.action_wireless_settings else R.string.pairing_action_permission_settings
                        ),
                        onPrimary = {
                            onDismiss()
                            onOpenSettings()
                        },
                        secondary = if (discovery) reconnectLabel else null,
                        onSecondary = if (discovery) reconnect else null
                    )
                }
                CameraMuteFailure.APPLY -> TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        }
    )
}

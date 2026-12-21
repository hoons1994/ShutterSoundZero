package io.github.hoons1994.shuttersoundzero.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
    reconnectLabel: String = stringResource(R.string.recovery_reconnect)
) {
    val reconnect = {
        onDismiss()
        onReconnect()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(failure.titleRes)) },
        text = {
            if (failure == CameraMuteFailure.CONNECTION) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(stringResource(failure.messageRes))
                    Text(stringResource(
                        R.string.recovery_pairing_steps,
                        reconnectLabel,
                        stringResource(R.string.guide_start_pairing),
                        stringResource(R.string.pairing_action_enter_code)
                    ))
                    Text(stringResource(R.string.recovery_no_reinstall))
                }
            } else {
                Text(stringResource(failure.messageRes))
            }
        },
        confirmButton = {
            when (failure) {
                CameraMuteFailure.CONNECTION -> Column {
                    Button(
                        onClick = reconnect,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(15.dp)
                    ) { Text(reconnectLabel) }
                    TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.recovery_close))
                    }
                }
                CameraMuteFailure.DISCOVERY, CameraMuteFailure.LOCAL_NETWORK_PERMISSION -> {
                    TextButton(onClick = {
                        onDismiss()
                        onOpenSettings()
                    }) {
                        Text(stringResource(
                            if (failure == CameraMuteFailure.DISCOVERY) R.string.action_wireless_settings
                            else R.string.pairing_action_permission_settings
                        ))
                    }
                }
                CameraMuteFailure.APPLY -> TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        },
        dismissButton = {
            if (failure == CameraMuteFailure.DISCOVERY) {
                TextButton(onClick = reconnect) { Text(reconnectLabel) }
            }
        }
    )
}

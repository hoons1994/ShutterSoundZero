package io.github.hoons1994.shuttersoundzero.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.core.adb.AdbConnectionResolver

@Composable
internal fun ManualPortButton(
    onSubmit: (Int) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = modifier.fillMaxWidth()) {
        Text(stringResource(R.string.port_action))
    }
    if (!open) return

    // Keep the input out of saved state. Never truncate a pasted pairing code into a valid port.
    var input by remember { mutableStateOf("") }
    val port = AdbConnectionResolver.parsePort(input)
    AlertDialog(
        shape = AppDialogShape,
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.port_action)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.port_help))
                TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.action_wireless_settings)) }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(R.string.port_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    isError = input.isNotEmpty() && port == null,
                    supportingText = {
                        if (input.isNotEmpty() && port == null) Text(stringResource(R.string.port_invalid))
                    }
                )
            }
        },
        confirmButton = {
            Button(enabled = port != null, onClick = {
                if (port != null && open) {
                    open = false
                    onSubmit(port)
                }
            }) { Text(stringResource(R.string.port_connect)) }
        },
        dismissButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(R.string.recovery_close)) }
        }
    )
}

package io.github.hoons1994.shuttersoundzero.ui.onboarding

import io.github.hoons1994.shuttersoundzero.ui.components.SetupDialogActions
import io.github.hoons1994.shuttersoundzero.ui.components.AppDialogShape
import androidx.compose.ui.res.stringResource
import io.github.hoons1994.shuttersoundzero.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun FirstRunNoticeDialog(onConfirm: () -> Unit, onLater: () -> Unit) {
    AlertDialog(
        shape = AppDialogShape,
        containerColor = MaterialTheme.colorScheme.surface,
        onDismissRequest = onLater,
        title = {
            Text(
                text = stringResource(R.string.first_run_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.first_run_purpose),
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 20.sp
                )
                Text(
                    text = stringResource(R.string.first_run_notifications),
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 20.sp
                )
            }
        },
        confirmButton = {
            SetupDialogActions(
                primary = stringResource(R.string.first_run_confirm), onPrimary = onConfirm,
                secondary = stringResource(R.string.action_later), onSecondary = onLater
            )
        }
    )
}

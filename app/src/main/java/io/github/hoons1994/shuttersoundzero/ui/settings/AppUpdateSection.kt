package io.github.hoons1994.shuttersoundzero.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.hoons1994.shuttersoundzero.AppDependencies
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.theme.StatusGreen
import io.github.hoons1994.shuttersoundzero.ui.main.CardRadius
import io.github.hoons1994.shuttersoundzero.ui.main.ScreenPadding
import io.github.hoons1994.shuttersoundzero.update.AppUpdateNotifications
import io.github.hoons1994.shuttersoundzero.update.LatestRelease
import io.github.hoons1994.shuttersoundzero.update.RELEASES_PAGE
import io.github.hoons1994.shuttersoundzero.update.UpdateCheckFailure
import io.github.hoons1994.shuttersoundzero.update.UpdateStatus

private fun openRelease(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Exception) {
        Toast.makeText(context, R.string.app_update_open_failed, Toast.LENGTH_SHORT).show()
    }
}

private fun String.displayVersion() = if (firstOrNull()?.isDigit() == true) "v$this" else this

@Composable
internal fun AvailableUpdateNotice(release: LatestRelease, dismissedTag: String?, onDismiss: () -> Unit) {
    if (release.tag == dismissedTag) return
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    // The repository publishes its release notes in Korean.
    val language = LocalResources.current.configuration.locales[0]?.language
    val summary = release.summary?.takeIf { language == "ko" }
        ?: stringResource(R.string.app_update_summary)
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenPadding).padding(bottom = 16.dp),
        shape = RoundedCornerShape(CardRadius),
        colors = CardDefaults.cardColors(containerColor = colors.primaryContainer),
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.18f))
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 8.dp)) {
            Box(
                Modifier.padding(top = 10.dp).size(40.dp).background(colors.surface, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(painterResource(R.drawable.ic_update_download), null, tint = colors.primary)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp, top = 10.dp)) {
                Text(
                    stringResource(R.string.app_update_available, release.tag.displayVersion()),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
                )
                Text(
                    summary, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3, overflow = TextOverflow.Ellipsis
                )
                TextButton(
                    onClick = { openRelease(context, release.pageUrl) },
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.secondary)
                ) {
                    ReleaseLabel()
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, stringResource(R.string.app_update_dismiss), Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun RowScope.ReleaseLabel() {
    Text(stringResource(R.string.app_update_view_release), Modifier.weight(1f, fill = false))
    Icon(painterResource(R.drawable.ic_update_external), null, Modifier.padding(start = 4.dp).size(18.dp))
}

@Composable
internal fun AppUpdateSection(currentVersion: String, owner: ViewModelStoreOwner) {
    val context = LocalContext.current
    val factory = remember(currentVersion) {
        AppUpdateViewModel.factory(currentVersion, AppDependencies.appUpdates()::check)
    }
    // Use the same activity-scoped lookup as the home notice, including manual retries.
    val viewModel: AppUpdateViewModel = viewModel(viewModelStoreOwner = owner, factory = factory)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    AppUpdateContent(currentVersion, state, viewModel::checkForUpdates) { openRelease(context, it) }
}

@Composable
internal fun AppUpdateContent(
    currentVersion: String,
    state: AppUpdateUiState,
    onCheck: () -> Unit,
    onOpenRelease: (String) -> Unit
) {
    val result = state.result
    val available = result?.takeIf { it.status == UpdateStatus.AVAILABLE }?.release
    val latest = result?.status == UpdateStatus.UP_TO_DATE
    val colors = MaterialTheme.colorScheme
    val message = when {
        state.failure != null -> stringResource(when (state.failure) {
            UpdateCheckFailure.NETWORK -> R.string.app_update_network_failed
            UpdateCheckFailure.RATE_LIMITED -> R.string.app_update_rate_limited
            UpdateCheckFailure.NO_RELEASE -> R.string.app_update_no_release
            UpdateCheckFailure.SERVER -> R.string.app_update_server_failed
            UpdateCheckFailure.INVALID_RESPONSE -> R.string.app_update_invalid_response
            UpdateCheckFailure.INSTALLED_VERSION -> R.string.app_update_installed_unknown
        })
        result?.status == UpdateStatus.INSTALLED_NEWER ->
            stringResource(R.string.app_update_installed_newer, result.release.tag.displayVersion())
        else -> null
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                stringResource(R.string.app_update_title), Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
            )
            if (available != null) {
                Box(Modifier.size(7.dp).background(colors.primary, CircleShape))
                Text(stringResource(R.string.app_update_new), color = colors.secondary,
                    style = MaterialTheme.typography.labelLarge)
            } else if (latest) {
                Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = StatusGreen)
                Text(stringResource(R.string.app_update_latest), color = StatusGreen,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(currentVersion.displayVersion(), color = colors.onSurfaceVariant)
            if (available != null) {
                Text("→", color = colors.onSurfaceVariant)
                Text(available.tag.displayVersion(), color = colors.secondary, fontWeight = FontWeight.Bold)
            }
        }
        if (message != null) {
            Text(
                message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.failure != null) colors.error else colors.onSurfaceVariant
            )
        }
        val action = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        val shape = RoundedCornerShape(15.dp)
        if (available != null) {
            Button(onClick = { onOpenRelease(available.pageUrl) }, modifier = action, shape = shape) {
                ReleaseLabel()
            }
        } else {
            OutlinedButton(onClick = onCheck, enabled = !state.isChecking, modifier = action, shape = shape) {
                Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                Text(
                    stringResource(if (state.isChecking) R.string.app_update_checking else R.string.app_update_check),
                    Modifier.padding(start = 8.dp)
                )
            }
            if (state.failure != null) {
                TextButton(onClick = { onOpenRelease(RELEASES_PAGE) }) {
                    Text(stringResource(R.string.app_update_open_releases))
                }
            }
        }
    }
}

@Composable
internal fun AppUpdateNotificationSettings(
    prefs: PreferencesRepository,
    handleSettingsLaunch: (Result<Unit>) -> Boolean
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var enabled by remember(prefs) { mutableStateOf(prefs.appUpdateNotificationsEnabled) }
    var blocked by remember { mutableStateOf(false) }
    DisposableEffect(lifecycle, enabled, context) {
        fun refresh() {
            blocked = enabled && !AppUpdateNotifications.allowed(context)
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    SwitchRow(
        title = stringResource(R.string.update_notifications_title),
        subtitle = stringResource(R.string.update_notifications_hint),
        checked = enabled,
        onCheckedChange = {
            AppUpdateNotifications.setEnabled(context, it)
            enabled = it
        }
    )
    if (enabled && blocked) {
        ClickableRow(
            title = stringResource(R.string.update_notifications_blocked),
            subtitle = stringResource(R.string.update_notifications_allow),
            onClick = { handleSettingsLaunch(AppUpdateNotifications.openSettings(context)) }
        )
    }
}

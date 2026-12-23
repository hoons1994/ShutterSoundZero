package io.github.hoons1994.shuttersoundzero.service

import io.github.hoons1994.shuttersoundzero.data.withAppLanguage
import android.content.Context
import android.util.Log
import android.widget.Toast
import io.github.hoons1994.shuttersoundzero.AppDependencies
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.core.CscMuteManager
import io.github.hoons1994.shuttersoundzero.core.DeveloperOptionsManager
import io.github.hoons1994.shuttersoundzero.core.adb.LocalNetworkAccess
import io.github.hoons1994.shuttersoundzero.core.adb.CameraMuteFailure
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal object CameraMuteTileAction {
    private const val TAG = "CameraMuteTileAction"
    private val refreshVersion = MutableStateFlow(0L)
    val refreshRequests = refreshVersion.asStateFlow()

    suspend fun execute(
        context: Context,
        onStarted: () -> Unit = {}
    ) {
        val appContext = context.applicationContext
        val currentMuted = CscMuteManager.readCscMutedState(appContext)
        if (currentMuted == null) {
            showMessage(appContext, appContext.withAppLanguage().getString(R.string.csc_state_unknown_guidance))
            requestTileRefresh()
            return
        }
        val targetMuted = !currentMuted
        executeTarget(appContext, targetMuted, onStarted)
    }

    suspend fun executeTarget(
        context: Context,
        targetMuted: Boolean,
        onStarted: () -> Unit = {}
    ) {
        val appContext = context.applicationContext
        val prefs = PreferencesRepository.getInstance(appContext)

        if (!CscMuteManager.isSamsungDevice()) {
            showMessage(
                appContext,
                appContext.withAppLanguage().getString(R.string.main_non_samsung_device_warning)
            )
            requestTileRefresh()
            return
        }

        if (prefs.isPermissionRevokedByUser || !CscMuteManager.hasWritePermission(appContext)) {
            showMessage(appContext, appContext.withAppLanguage().getString(R.string.tile_action_permission_link_revoked))
            requestTileRefresh()
            return
        }

        if (!LocalNetworkAccess.isGranted(appContext)) {
            showMessage(
                appContext,
                appContext.withAppLanguage().getString(R.string.tile_action_local_network_required)
            )
            requestTileRefresh()
            return
        }

        val wirelessDebuggingEnabled = DeveloperOptionsManager.readWirelessDebuggingEnabled(appContext)
        if (wirelessDebuggingEnabled == false) {
            showMessage(appContext, appContext.withAppLanguage().getString(R.string.tile_action_enable_wireless_debugging))
            requestTileRefresh()
            return
        }

        onStarted()

        try {
            val result = AppDependencies.changeCameraMute(appContext)(targetMuted)

            if (result.isSuccess) {
                val wirelessCleanup = result.getOrThrow().wirelessCleanup
                val message = when {
                    targetMuted && wirelessCleanup.isSuccess ->
                        appContext.withAppLanguage().getString(R.string.tile_action_mute_applied_wireless_disabled)
                    !targetMuted && wirelessCleanup.isSuccess ->
                        appContext.withAppLanguage().getString(R.string.tile_action_restore_applied_wireless_disabled)
                    targetMuted ->
                        appContext.withAppLanguage().getString(R.string.tile_action_mute_applied_disable_wireless_manually)
                    else ->
                        appContext.withAppLanguage().getString(R.string.tile_action_restore_applied_disable_wireless_manually)
                }
                showMessage(appContext, message)
            } else {
                val failure = CameraMuteFailure.from(result.exceptionOrNull())
                if (failure != CameraMuteFailure.BUSY) Log.w(TAG, "Tile camera setting change failed")
                val strings = appContext.withAppLanguage()
                val recovery = if (failure == CameraMuteFailure.BUSY) "" else strings.getString(R.string.tile_recover)
                showMessage(appContext, strings.getString(failure.messageRes) + recovery)
            }
        } finally {
            requestTileRefresh()
        }
    }

    private fun showMessage(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun requestTileRefresh() {
        // Non-active tiles cannot use TileService.requestListeningState().
        // A listening service observes this in-process completion signal.
        refreshVersion.update { it + 1 }
    }
}

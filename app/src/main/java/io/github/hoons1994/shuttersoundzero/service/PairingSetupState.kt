package io.github.hoons1994.shuttersoundzero.service

import io.github.hoons1994.shuttersoundzero.ui.notification.PairingNotificationState

/** Settings prerequisites remain observable until the pairing service stops. */
internal data class PairingSetupState(
    val developerOptionsEnabled: Boolean,
    val wirelessDebuggingEnabled: Boolean?,
    val developerConfirmedByUser: Boolean = false
) {
    val developerReady: Boolean get() = developerOptionsEnabled || developerConfirmedByUser

    // An unreadable hidden setting is not evidence that the listener is off.
    // This policy is used only by an explicitly started setup session.
    val canDiscover: Boolean get() = developerReady && wirelessDebuggingEnabled != false

    val notificationState: PairingNotificationState?
        get() = when {
            !developerReady -> null
            wirelessDebuggingEnabled == null -> PairingNotificationState.WIRELESS_DEBUGGING_STATE_UNKNOWN
            !wirelessDebuggingEnabled -> PairingNotificationState.DEVELOPER_OPTIONS_READY
            else -> PairingNotificationState.WIRELESS_DEBUGGING_READY
        }
}

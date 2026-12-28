package io.github.hoons1994.shuttersoundzero.ui.components

internal enum class SetupGuideStep { DEVELOPER_OPTIONS, WIFI_CONNECTION, WIRELESS_DEBUGGING, CONNECT_OR_APPLY }

// With manual confirmation, the user must return to SSZ and confirm wireless debugging first.
internal fun startsPairingOnWirelessOpen(pairingRequired: Boolean, developerConfirmedByUser: Boolean) =
    pairingRequired && !developerConfirmedByUser

/** Re-evaluate prerequisites on every return, including an off/on cycle after an OS update. */
internal fun resolveSetupGuideStep(
    developerOptionsEnabled: Boolean,
    wirelessDebuggingEnabled: Boolean?,
    wifiConnected: Boolean,
    wirelessConfirmedByUser: Boolean = false,
    developerConfirmedByUser: Boolean = false
): SetupGuideStep = when {
    !developerOptionsEnabled && !developerConfirmedByUser -> SetupGuideStep.DEVELOPER_OPTIONS
    !wifiConnected -> SetupGuideStep.WIFI_CONNECTION
    wirelessDebuggingEnabled == false ||
        (!wirelessConfirmedByUser && (wirelessDebuggingEnabled == null || developerConfirmedByUser)) ->
        SetupGuideStep.WIRELESS_DEBUGGING
    else -> SetupGuideStep.CONNECT_OR_APPLY
}

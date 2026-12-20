package io.github.hoons1994.shuttersoundzero.ui.notification

/**
 * Pairing workflow states that can surface a user-facing notification.
 *
 * The service reports meaning only; all copy stays in [PairingNotificationHelper] so wording can
 * evolve without coupling workflow logic to presentation strings.
 */
enum class PairingNotificationState {
    DEVELOPER_OPTIONS_READY,
    WIRELESS_DEBUGGING_READY,
    WIRELESS_DEBUGGING_STATE_UNKNOWN,
    LOCAL_NETWORK_PERMISSION_REQUIRED,
    DISCOVERY_START_FAILED,
    INVALID_PAIRING_CODE,
    PORT_LOST,
    DISCOVERY_WAITING,
    CAMERA_APPLY_FAILED,
    CONNECTION_RETRY,
    PAIRING_FAILED,
    PAIRING_IDENTITY_FAILED,
    PAIRING_TLS_FAILED,
    PAIRING_AUTHENTICATION_FAILED,
    PAIRING_TIMEOUT,
    PAIRING_ERROR
}

package io.github.hoons1994.shuttersoundzero.data

/**
 * 1회 설정 흐름에서 사용자가 다시 확인해야 하는 단계 또는 연결 조건.
 *
 * 화면에서는 내부 오류 대신 사용자가 취할 다음 조치를 안내하는 데 사용한다.
 */
enum class SetupIssue {
    LOCAL_NETWORK_PERMISSION,
    PAIRING_DISCOVERY,
    PAIRING_CODE,
    PAIRING_CONNECTION,
    PAIRING_IDENTITY,
    PAIRING_TLS,
    PAIRING_AUTHENTICATION,
    PAIRING_TIMEOUT,
    CAMERA_APPLY,
    ADB_DISCOVERY,
    MANUAL_PORT;

    val allowsManualPort: Boolean get() = this == ADB_DISCOVERY || this == MANUAL_PORT
    val isApplyFailure: Boolean get() = this == CAMERA_APPLY || allowsManualPort
}

/** A pending restore must be checked against its own target, including after a restart. */
internal fun isSetupTargetApplied(
    hasPermission: Boolean,
    mutedState: Boolean?,
    pendingTarget: Boolean?
): Boolean = hasPermission && mutedState == (pendingTarget ?: true)

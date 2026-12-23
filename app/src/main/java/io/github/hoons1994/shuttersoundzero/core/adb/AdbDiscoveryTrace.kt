package io.github.hoons1994.shuttersoundzero.core.adb

internal enum class AdbDiscoveryReason(val priority: Int) {
    UNKNOWN(0), START_TIMEOUT(0), NO_SERVICE(0), RESOLVE_TIMEOUT(0), NO_LOCAL_ENDPOINT(1), INVALID_ENDPOINT(2),
    RESOLVE_FAILED(3), START_FAILED(4), WIFI_UNAVAILABLE(5), WIRELESS_DISABLED(5)
}

/** Vary the lookup within the existing five attempts, with a final platform-default fallback. */
internal enum class AdbDiscoveryMode {
    DEFAULT, WIFI, SERVICE_INFO;

    companion object {
        fun forAttempt(sdk: Int, attempt: Int): AdbDiscoveryMode = when {
            sdk >= 37 && attempt == 3 -> SERVICE_INFO
            sdk >= 33 && (attempt == 2 || attempt == 4) -> WIFI
            else -> DEFAULT
        }
    }
}

/** Stores fixed categories only; no service names, addresses or ports enter diagnostics. */
internal class AdbDiscoveryTrace {
    private var nsdStarted = false
    private var serviceSeen = false
    private var reason: AdbDiscoveryReason? = null
    private var errorCode: Int? = null

    @Synchronized fun started() { nsdStarted = true }
    @Synchronized fun serviceFound() { serviceSeen = true }

    @Synchronized fun failed(failure: AdbDiscoveryReason, code: Int? = null) {
        if (failure.priority >= (reason?.priority ?: -1)) {
            reason = failure
            errorCode = code
        }
    }

    @Synchronized fun failure(): AdbServiceNotFoundException = AdbServiceNotFoundException(
        reason = reason ?: when {
            serviceSeen -> AdbDiscoveryReason.RESOLVE_TIMEOUT
            nsdStarted -> AdbDiscoveryReason.NO_SERVICE
            else -> AdbDiscoveryReason.START_TIMEOUT
        },
        nsdErrorCode = errorCode,
        nsdStarted = nsdStarted,
        serviceSeen = serviceSeen
    )
}

package io.github.hoons1994.shuttersoundzero.core.adb

import io.github.muntashirakon.adb.AdbShellIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import javax.net.ssl.SSLHandshakeException

/** Retries stale ports through discovery without confusing discovery with connection failure. */
internal object AdbConnectionResolver {
    private const val STARTUP_TIMEOUT_MS = 15_000L
    private const val RETRY_DELAY_MS = 500L

    fun parsePort(input: String): Int? = input
        .takeIf { it.length in 1..5 && it.all { digit -> digit in '0'..'9' } }
        ?.toIntOrNull()?.takeIf { it in 1..65535 }

    // An explicit attempt must never fall through to another port or start a new search.
    suspend fun connectManual(port: Int, connect: suspend (Int) -> Boolean): Int {
        require(port in 1..65535)
        try {
            if (connect(port)) return port
        } catch (error: CancellationException) {
            throw error
        } catch (error: LocalNetworkPermissionRequiredException) {
            throw error
        } catch (error: BlockingOperationBusyException) {
            throw error
        } catch (error: Exception) {
            throw AdbConnectionFailedException(error, manual = true)
        }
        throw AdbConnectionFailedException(manual = true)
    }

    suspend fun resolve(
        candidatePorts: List<Int>,
        connect: suspend (Int) -> Boolean,
        discover: suspend () -> Int?
    ): Int {
        for (port in candidatePorts.filter { it in 1..65535 }.distinct()) {
            try {
                if (connect(port)) return port
            } catch (error: CancellationException) {
                throw error
            } catch (error: LocalNetworkPermissionRequiredException) {
                throw error
            } catch (error: BlockingOperationBusyException) {
                throw error
            } catch (error: Exception) {
                // A stale port can move, but a rejected identity must stop this request.
                val failure = AdbConnectionFailedException(error)
                if (!failure.canRetry) throw failure
            }
        }

        // The settings switch and mDNS advertisement can precede a usable ADB listener.
        // Fast refusals must not exhaust a fixed retry count before that listener is ready.
        var failure: IOException = AdbServiceNotFoundException()
        val port = withTimeoutOrNull(STARTUP_TIMEOUT_MS) {
            var resolved: Int? = null
            while (resolved == null) {
                try {
                    resolved = discoverAndConnect(
                        connect = { candidate ->
                            failure = AdbConnectionFailedException()
                            connect(candidate)
                        },
                        discover = {
                            // A stalled lookup has no new reason or NSD code to replace the last one.
                            if (failure !is AdbServiceNotFoundException) failure = AdbServiceNotFoundException()
                            discover()
                        }
                    )
                } catch (error: AdbServiceNotFoundException) {
                    failure = error
                } catch (error: AdbConnectionFailedException) {
                    // Waiting for startup cannot repair a rejected certificate or peer identity.
                    if (!error.canRetry) throw error
                    failure = error
                }
                if (resolved == null) delay(RETRY_DELAY_MS)
            }
            requireNotNull(resolved)
        }
        return port ?: throw failure
    }

    private suspend fun discoverAndConnect(
        connect: suspend (Int) -> Boolean,
        discover: suspend () -> Int?
    ): Int {
        val discoveredPort = try {
            discover()
        } catch (error: CancellationException) {
            throw error
        } catch (error: LocalNetworkPermissionRequiredException) {
            throw error
        } catch (error: BlockingOperationBusyException) {
            throw error
        } catch (error: AdbServiceNotFoundException) {
            throw error
        } catch (error: Exception) {
            throw AdbServiceNotFoundException(error)
        }
        val port = discoveredPort?.takeIf { it in 1..65535 }
            ?: throw AdbServiceNotFoundException()
        try {
            if (connect(port)) return port
        } catch (error: CancellationException) {
            throw error
        } catch (error: LocalNetworkPermissionRequiredException) {
            throw error
        } catch (error: BlockingOperationBusyException) {
            throw error
        } catch (error: Exception) {
            throw AdbConnectionFailedException(error)
        }
        throw AdbConnectionFailedException()
    }
}

internal class AdbServiceNotFoundException(
    cause: Throwable? = null,
    val reason: AdbDiscoveryReason = AdbDiscoveryReason.UNKNOWN,
    val nsdErrorCode: Int? = null,
    val nsdStarted: Boolean? = null,
    val serviceSeen: Boolean? = null
) : IOException(
    "무선 디버깅의 연결 서비스를 찾지 못했습니다.", cause
)

internal class AdbConnectionFailedException(cause: Throwable? = null, val manual: Boolean = false) : IOException(
    "무선 디버깅 서비스는 찾았지만 기기에 연결하지 못했습니다.", cause
) {
    val canRetry: Boolean = !manual && cause !is SSLHandshakeException && cause !is SecurityException &&
        cause !is AdbShellIdentity.UnverifiedPeerException
}

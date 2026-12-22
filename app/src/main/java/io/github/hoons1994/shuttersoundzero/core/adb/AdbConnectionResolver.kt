package io.github.hoons1994.shuttersoundzero.core.adb

import io.github.muntashirakon.adb.AdbShellIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import javax.net.ssl.SSLHandshakeException

/** Retries stale ports through discovery without confusing discovery with connection failure. */
internal object AdbConnectionResolver {
    const val MAX_SEARCHES = 5
    private const val RETRY_DELAY_MS = 2_000L
    private const val CHECK_INTERVAL_MS = 500L
    // Keep a second for platform cleanup and delivery of detailed errors.
    const val CONNECTION_TIMEOUT_MS = 8_000L
    const val SETUP_DISCOVERY_MS = 7_000L
    private const val CLEANUP_MARGIN_MS = 1_000L

    suspend fun resolve(
        candidatePorts: List<Int>,
        connect: suspend (Int) -> Boolean,
        discover: suspend (attempt: Int) -> Int?,
        onSearch: suspend (Int) -> Unit = {},
        unavailable: () -> AdbDiscoveryReason? = { null }
    ): Int = coroutineScope {
        fun checkAvailable() {
            unavailable()?.let { throw AdbServiceNotFoundException(reason = it) }
        }
        checkAvailable()
        // A settings change must interrupt an in-flight lookup, including the wait between attempts.
        val monitor = launch {
            while (true) {
                delay(CHECK_INTERVAL_MS)
                checkAvailable()
            }
        }
        try {
            resolveAvailable(candidatePorts, connect, discover) { attempt ->
                checkAvailable()
                onSearch(attempt)
            }.also { checkAvailable() }
        } finally {
            monitor.cancel()
        }
    }

    private suspend fun resolveAvailable(
        candidatePorts: List<Int>,
        connect: suspend (Int) -> Boolean,
        discover: suspend (attempt: Int) -> Int?,
        onSearch: suspend (Int) -> Unit
    ): Int {
        suspend fun boundedConnect(port: Int) =
            withTimeoutOrNull(CONNECTION_TIMEOUT_MS + CLEANUP_MARGIN_MS) { connect(port) } ?: false
        for (port in candidatePorts.filter { it in 1..65535 }.distinct()) {
            try {
                if (boundedConnect(port)) return port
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

        var failure: IOException = AdbServiceNotFoundException()
        for (attempt in 1..MAX_SEARCHES) {
            if (attempt > 1) delay(RETRY_DELAY_MS)
            onSearch(attempt)
            try {
                return discoverAndConnect(::boundedConnect) {
                    // Preserve the last NSD details if a later callback never arrives.
                    withTimeoutOrNull(SETUP_DISCOVERY_MS + CLEANUP_MARGIN_MS) {
                        discover(attempt) ?: throw AdbServiceNotFoundException()
                    } ?: throw (failure as? AdbServiceNotFoundException ?: AdbServiceNotFoundException())
                }
            } catch (error: AdbServiceNotFoundException) {
                failure = error
            } catch (error: AdbConnectionFailedException) {
                if (!error.canRetry) throw error
                failure = error
            }
        }
        throw failure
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

internal class AdbConnectionFailedException(cause: Throwable? = null) : IOException(
    "무선 디버깅 서비스는 찾았지만 기기에 연결하지 못했습니다.", cause
) {
    val canRetry: Boolean = cause !is SSLHandshakeException && cause !is SecurityException &&
        cause !is AdbShellIdentity.UnverifiedPeerException
}

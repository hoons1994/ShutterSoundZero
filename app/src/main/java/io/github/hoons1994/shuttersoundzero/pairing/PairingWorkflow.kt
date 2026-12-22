package io.github.hoons1994.shuttersoundzero.pairing

import io.github.hoons1994.shuttersoundzero.core.adb.AdbServiceNotFoundException
import io.github.hoons1994.shuttersoundzero.core.adb.AdbConnectionFailedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface PairingEvent {
    data object DiscoveryTimedOut : PairingEvent
    data object PairingStarted : PairingEvent
    data object PairingSucceeded : PairingEvent
    data object ApplyStarted : PairingEvent
    data object ApplyRetrying : PairingEvent
    data object ApplySucceeded : PairingEvent
    data class ApplyFailed(val error: Throwable?) : PairingEvent
    data class PairingFailed(val error: Throwable?) : PairingEvent
    data object TimedOut : PairingEvent
    data class Failed(val error: Exception) : PairingEvent
}

/** Pairing sequence independent of Android services, preferences and notification rendering. */
internal class PairingWorkflow(
    private val discoveredPort: () -> Int?,
    private val pair: suspend (Int, String) -> Result<Unit>,
    private val applyCameraMute: suspend (Boolean) -> Result<Unit>,
    private val targetMuted: Boolean = true
) {
    companion object {
        // Two cached candidates (8s each), two 15s searches, backoff, shell commands and verification.
        const val APPLY_TIMEOUT_MS = 65_000L
        // Allow another 3s for discovery, 12s for pairing and 300ms for the listener to start.
        const val SETUP_TIMEOUT_MS = APPLY_TIMEOUT_MS + 16_000L
    }

    suspend fun run(code: String, onEvent: (PairingEvent) -> Unit) {
        suspend fun emit(event: PairingEvent) {
            currentCoroutineContext().ensureActive()
            onEvent(event)
        }
        try {
            val completed = withTimeoutOrNull(SETUP_TIMEOUT_MS) {
                var port = discoveredPort()?.takeIf { it in 1..65535 }
                if (port == null) {
                    for (attempt in 0 until 15) {
                        delay(200)
                        port = discoveredPort()?.takeIf { it in 1..65535 }
                        if (port != null) break
                    }
                }
                if (port == null) {
                    emit(PairingEvent.DiscoveryTimedOut)
                    return@withTimeoutOrNull true
                }
                emit(PairingEvent.PairingStarted)
                val pairing = pair(port, code)
                currentCoroutineContext().ensureActive()
                if (pairing.isFailure) {
                    emit(PairingEvent.PairingFailed(pairing.exceptionOrNull()))
                    return@withTimeoutOrNull true
                }
                emit(PairingEvent.PairingSucceeded)
                delay(300)
                emit(PairingEvent.ApplyStarted)
                applyWithRetry(onEvent)
                true
            }
            currentCoroutineContext().ensureActive()
            if (completed == null) emit(PairingEvent.TimedOut)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            emit(PairingEvent.Failed(error))
        }
    }

    /** Retry the established identity without retaining or asking for the pairing code. */
    suspend fun retryApply(onEvent: (PairingEvent) -> Unit) {
        try {
            val completed = withTimeoutOrNull(APPLY_TIMEOUT_MS) {
                onEvent(PairingEvent.ApplyStarted)
                applyWithRetry(onEvent)
                true
            }
            currentCoroutineContext().ensureActive()
            if (completed == null) onEvent(PairingEvent.TimedOut)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onEvent(PairingEvent.Failed(error))
        }
    }

    private suspend fun applyWithRetry(onEvent: (PairingEvent) -> Unit) {
        var applied = applyCameraMute(targetMuted)
        currentCoroutineContext().ensureActive()
        val failure = applied.exceptionOrNull()
        if (failure is AdbServiceNotFoundException || (failure is AdbConnectionFailedException && failure.canRetry)) {
            onEvent(PairingEvent.ApplyRetrying)
            delay(500)
            currentCoroutineContext().ensureActive()
            applied = applyCameraMute(targetMuted)
        }
        currentCoroutineContext().ensureActive()
        onEvent(if (applied.isSuccess) PairingEvent.ApplySucceeded
            else PairingEvent.ApplyFailed(applied.exceptionOrNull()))
    }
}

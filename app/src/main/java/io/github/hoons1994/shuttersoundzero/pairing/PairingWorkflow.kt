package io.github.hoons1994.shuttersoundzero.pairing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal sealed interface PairingEvent {
    data object DiscoveryTimedOut : PairingEvent
    data object PairingStarted : PairingEvent
    data object PairingSucceeded : PairingEvent
    data object ApplyStarted : PairingEvent
    data object ApplySucceeded : PairingEvent
    data class ApplyFailed(val error: Throwable?) : PairingEvent
    data class PairingFailed(val error: Throwable?) : PairingEvent
    data class Failed(val error: Exception) : PairingEvent
}

/** Pairing sequence independent of Android services, preferences and notification rendering. */
internal class PairingWorkflow(
    private val discoveredPort: () -> Int?,
    private val pair: suspend (Int, String) -> Result<Unit>,
    private val applyCameraMute: suspend (Boolean) -> Result<Unit>,
    private val targetMuted: Boolean = true
) {
    suspend fun run(code: String, onEvent: (PairingEvent) -> Unit) {
        suspend fun emit(event: PairingEvent) {
            currentCoroutineContext().ensureActive()
            onEvent(event)
        }
        try {
            var port = discoveredPort()?.takeIf { it in 1..65535 }
            for (attempt in 0 until 15) {
                if (port != null) break
                delay(200)
                port = discoveredPort()?.takeIf { it in 1..65535 }
            }
            if (port == null) return emit(PairingEvent.DiscoveryTimedOut)
            emit(PairingEvent.PairingStarted)
            val pairing = pair(port, code)
            if (pairing.isFailure) return emit(PairingEvent.PairingFailed(pairing.exceptionOrNull()))
            emit(PairingEvent.PairingSucceeded)
            delay(300)
            applySettings(onEvent)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            emit(PairingEvent.Failed(error))
        }
    }

    /** Retry the established identity without retaining or asking for the pairing code. */
    suspend fun retryApply(onEvent: (PairingEvent) -> Unit) {
        try {
            applySettings(onEvent)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onEvent(PairingEvent.Failed(error))
        }
    }

    // The resolver owns retries. Never repeat the permission or CSC writes.
    private suspend fun applySettings(onEvent: (PairingEvent) -> Unit) {
        currentCoroutineContext().ensureActive()
        onEvent(PairingEvent.ApplyStarted)
        currentCoroutineContext().ensureActive()
        val applied = applyCameraMute(targetMuted)
        currentCoroutineContext().ensureActive()
        onEvent(if (applied.isSuccess) PairingEvent.ApplySucceeded
            else PairingEvent.ApplyFailed(applied.exceptionOrNull()))
    }
}

package io.github.hoons1994.shuttersoundzero.service

import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal enum class PairingPromptStage { WAITING, CODE_AVAILABLE, DISMISSED, CHECKING, APPLYING }

internal data class ConnectionSearch(val id: String, val attempt: Int)

internal data class PairingCodePrompt(
    val sessionId: String,
    val revision: Long,
    val stage: PairingPromptStage = PairingPromptStage.WAITING,
    val recovering: Boolean = false,
    val search: ConnectionSearch? = null
) {
    val submitting: Boolean get() = stage == PairingPromptStage.CHECKING || applying
    val applying: Boolean get() = stage == PairingPromptStage.APPLYING
    val codeAvailable: Boolean get() = stage == PairingPromptStage.CODE_AVAILABLE
}

/** Main-thread lifecycle state shared by command admission and notification recovery. */
internal class PairingSessionState(
    private val codePrompt: MutableStateFlow<PairingCodePrompt?> = MutableStateFlow(null)
) {
    var id: String? = null
        private set
    val isActive: Boolean get() = id != null
    var hasPaired = false
        private set

    var targetMuted: Boolean = true
        private set

    var notificationDismissed = false
        private set
    private var recoveryConfirmationShown = false
    private var dismissalId: String? = null
    private var discoveryRetry: Job? = null
    private var discoveryRetryUsed = false

    fun begin(paired: Boolean = false, targetMuted: Boolean = true, revision: Long = 0, recovering: Boolean = false): String {
        cancelDiscoveryRetry()
        discoveryRetryUsed = false
        recoveryConfirmationShown = false
        dismissalId = null
        id = UUID.randomUUID().toString()
        hasPaired = paired
        this.targetMuted = targetMuted
        notificationDismissed = false
        codePrompt.value = if (paired) null else PairingCodePrompt(
            requireNotNull(id), revision, recovering = recovering
        )
        return requireNotNull(id)
    }

    /** Delivery of the start intent does not guarantee Android will allow foreground execution. */
    fun enterForeground(promote: () -> Unit): Result<Unit> = try {
        Result.success(promote())
    } catch (error: RuntimeException) {
        end()
        Result.failure(error)
    }

    fun end() {
        cancelDiscoveryRetry()
        dismissalId = null
        id = null
        hasPaired = false
        codePrompt.value = null
    }

    // A failed resolution may never produce another sighting. Restart at most once
    // per user session, even if starting discovery schedules another check.
    fun scheduleDiscoveryRetry(scope: CoroutineScope, canRetry: () -> Boolean, restart: () -> Unit) {
        cancelDiscoveryRetry()
        val owner = id ?: return
        if (discoveryRetryUsed || hasPaired || notificationDismissed) return
        discoveryRetry = scope.launch {
            delay(20_000)
            discoveryRetry = null
            if (id != owner || hasPaired || codePrompt.value?.stage != PairingPromptStage.WAITING) return@launch
            if (!canRetry()) return@launch
            discoveryRetryUsed = true
            restart()
        }
    }

    fun cancelDiscoveryRetry() {
        discoveryRetry?.cancel()
        discoveryRetry = null
    }

    // Delete intents can outlive a failed submission within the same pairing session.
    fun nextDismissalId(): String = UUID.randomUUID().toString().also { dismissalId = it }

    fun ownsDismissal(token: String?): Boolean = isActive && token != null && token == dismissalId

    fun canStop(jobPresent: Boolean, completing: Boolean): Boolean =
        !completing && !(hasPaired && jobPresent)

    fun dismissNotification(sessionId: String?) {
        if (sessionId != null && sessionId == id && !hasPaired && codePrompt.value?.submitting == false) {
            cancelDiscoveryRetry()
            notificationDismissed = true
            codePrompt.value = codePrompt.value?.copy(stage = PairingPromptStage.DISMISSED, recovering = false)
        }
    }

    fun finishNotificationRecovery(sessionId: String) {
        val prompt = codePrompt.value ?: return
        if (prompt.sessionId == sessionId) codePrompt.value = prompt.copy(recovering = false)
    }

    fun requestDismissalConfirmation(
        sessionId: String?,
        revision: Long,
        notificationsEnabled: () -> Boolean,
        showConfirmation: () -> Unit
    ) {
        val prompt = codePrompt.value ?: return
        if (prompt.sessionId != sessionId || prompt.revision != revision || prompt.submitting ||
            hasPaired || !notificationDismissed || recoveryConfirmationShown) return
        recoveryConfirmationShown = true
        if (notificationsEnabled()) showConfirmation()
    }

    // Recovery throttling expires independently of the notification's actual input action.
    fun updateCodeAction(available: Boolean) {
        val prompt = codePrompt.value ?: return
        if (prompt.submitting || notificationDismissed) return
        if (available) cancelDiscoveryRetry()
        codePrompt.value = prompt.copy(
            stage = if (available) PairingPromptStage.CODE_AVAILABLE else PairingPromptStage.WAITING
        )
    }

    fun setSubmitting(submitting: Boolean, revision: Long? = null) {
        if (submitting) {
            cancelDiscoveryRetry()
            dismissalId = null
            // Progress replaces the dismissed code notification. Its old delete callback must
            // not suppress discovery refresh or recovery of a later failure notification.
            notificationDismissed = false
            recoveryConfirmationShown = false
        }
        val activeId = id
        codePrompt.value = when {
            hasPaired && !submitting -> null
            hasPaired && activeId != null && revision != null ->
                PairingCodePrompt(activeId, revision, stage = PairingPromptStage.APPLYING)
            else -> codePrompt.value?.copy(
                stage = if (submitting) PairingPromptStage.CHECKING else PairingPromptStage.WAITING,
                recovering = false
            )
        }
    }

    fun recoverNotification(sessionId: String?, revision: Long, notificationsEnabled: () -> Boolean,
                            onBlocked: () -> Unit, rediscover: (Boolean) -> Unit) {
        val prompt = codePrompt.value ?: return
        if (prompt.sessionId != sessionId || prompt.revision != revision || prompt.submitting || prompt.recovering || hasPaired) return
        if (notificationsEnabled()) rediscover(targetMuted) else onBlocked()
    }

    fun updateSearch(attempt: Int?): ConnectionSearch? {
        val prompt = codePrompt.value?.takeIf { it.applying && hasPaired } ?: return null
        val search = attempt?.let { ConnectionSearch(prompt.search?.id ?: UUID.randomUUID().toString(), it) }
        codePrompt.value = prompt.copy(search = search)
        return search
    }

    fun ownsSearch(token: String?): Boolean =
        token != null && hasPaired && codePrompt.value?.search?.id == token

    fun markPaired() {
        if (!isActive) return
        hasPaired = true
        val prompt = codePrompt.value
        if (prompt?.submitting == true) codePrompt.value = prompt.copy(stage = PairingPromptStage.APPLYING)
    }

    /** Delayed notification actions cannot control a replacement or recreated service session. */
    fun dispatchCommand(sessionId: String?, onAccepted: () -> Unit): Boolean {
        if (sessionId == null || sessionId != id) return false
        onAccepted()
        return true
    }

    fun dispatchCode(sessionId: String?, onPair: () -> Unit, onRetryApply: () -> Unit): Boolean =
        dispatchCommand(sessionId) {
            if (hasPaired) onRetryApply() else onPair()
        }
}

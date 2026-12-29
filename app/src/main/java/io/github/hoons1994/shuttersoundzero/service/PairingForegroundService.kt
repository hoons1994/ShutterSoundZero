package io.github.hoons1994.shuttersoundzero.service

import io.github.hoons1994.shuttersoundzero.data.withAppLanguage
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import io.github.hoons1994.shuttersoundzero.AppDependencies
import io.github.hoons1994.shuttersoundzero.pairing.PairingWorkflow
import io.github.hoons1994.shuttersoundzero.pairing.PairingEvent
import java.io.IOException
import io.github.hoons1994.shuttersoundzero.pairing.PairingWorkflowFeedback
import io.github.hoons1994.shuttersoundzero.MainActivity
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.core.DeveloperOptionsManager
import io.github.hoons1994.shuttersoundzero.core.coordination.CameraMuteOperationGate
import io.github.hoons1994.shuttersoundzero.core.adb.LocalNetworkAccess
import io.github.hoons1994.shuttersoundzero.core.adb.LocalNetworkPermissionRequiredException
import io.github.hoons1994.shuttersoundzero.core.adb.PairingCode
import io.github.hoons1994.shuttersoundzero.core.adb.StandaloneAdbManager
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import io.github.hoons1994.shuttersoundzero.logging.DiagnosticLogger
import io.github.hoons1994.shuttersoundzero.logging.DiscoveryLogState
import io.github.hoons1994.shuttersoundzero.pairing.PairingFailureFeedback
import io.github.hoons1994.shuttersoundzero.ui.notification.PairingNotificationHelper
import io.github.hoons1994.shuttersoundzero.ui.notification.PairingNotificationState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class PairingForegroundService : Service() {
    private val discoveryLog = DiscoveryLogState()
    companion object {
        private const val TAG = "PairingForegroundService"
        private const val ACTION_START = "io.github.hoons1994.shuttersoundzero.action.START_PAIRING"
        private const val ACTION_CANCEL_SEARCH = "io.github.hoons1994.shuttersoundzero.action.CANCEL_SEARCH"
        internal fun cancelSearchIntent(context: Context, token: String): Intent =
            Intent(ACTION_CANCEL_SEARCH).setClass(context, PairingForegroundService::class.java)
                .setIdentifier(token)

        private const val ACTION_STOP = "io.github.hoons1994.shuttersoundzero.action.STOP_PAIRING"
        private const val ACTION_RECOVER_NOTIFICATION = "io.github.hoons1994.shuttersoundzero.action.RECOVER_PAIRING_NOTIFICATION"
        private const val ACTION_DISMISS_NOTIFICATION = "io.github.hoons1994.shuttersoundzero.action.DISMISS_PAIRING_NOTIFICATION"
        // An obsolete start must never replace an earlier success notification.
        private const val REJECTED_START_NOTIFICATION_ID = 2004
        private const val RECOVERY_RETRY_DELAY_MS = 4_000L
        private val liveCodePrompt = MutableStateFlow<PairingCodePrompt?>(null)
        internal val codePrompt = liveCodePrompt.asStateFlow()

        internal fun recoverNotification(context: Context, prompt: PairingCodePrompt) {
            checkNotNull(context.startService(recoverNotificationIntent(context, prompt.sessionId)))
        }

        internal fun recoverNotificationIntent(context: Context, sessionId: String): Intent =
            Intent(ACTION_RECOVER_NOTIFICATION).setClass(context, PairingForegroundService::class.java)
                .setIdentifier(sessionId)

        internal fun dismissNotificationIntent(context: Context, dismissalId: String): Intent =
            Intent(ACTION_DISMISS_NOTIFICATION).setClass(context, PairingForegroundService::class.java)
                .setIdentifier(dismissalId)
        private const val ACTION_SUBMIT_CODE = "io.github.hoons1994.shuttersoundzero.action.SUBMIT_PAIRING_CODE"
        private const val ACTION_RETRY_APPLY = "io.github.hoons1994.shuttersoundzero.action.RETRY_PAIRING_APPLY"
        private const val EXTRA_DEV_OPTIONS_OFF = "dev_options_off"
        private const val EXTRA_DEVELOPER_CONFIRMED = "developer_confirmed"
        private const val EXTRA_PAIRING_CODE = "pairing_code"
        private const val EXTRA_TARGET_MUTED = "target_muted"
        private const val EXTRA_RESET_IDENTITY = "reset_identity"
        private const val EXTRA_SETUP_REVISION = "setup_revision"

        fun start(context: Context, isDevOptionsOff: Boolean, targetMuted: Boolean = true,
                  resetIdentity: Boolean = false, setupRevision: Long? = null,
                  developerConfirmedByUser: Boolean = false): Boolean {
            val intent = Intent(context, PairingForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_DEV_OPTIONS_OFF, isDevOptionsOff)
                putExtra(EXTRA_TARGET_MUTED, targetMuted)
                putExtra(EXTRA_RESET_IDENTITY, resetIdentity)
                if (setupRevision != null) {
                    putExtra(EXTRA_SETUP_REVISION, setupRevision)
                    putExtra(EXTRA_DEVELOPER_CONFIRMED, developerConfirmedByUser)
                }
            }
            return deliverCommand(context) { context.startForegroundService(intent) }
        }

        fun submitCode(context: Context, code: String, sessionId: String): Boolean {
            val intent = Intent(context, PairingForegroundService::class.java).apply {
                action = ACTION_SUBMIT_CODE
                identifier = sessionId
                putExtra(EXTRA_PAIRING_CODE, code)
            }
            return deliverCommand(context) { context.startService(intent) }
        }

        // Android may deny the launch after the settings Activity takes the foreground.
        private inline fun deliverCommand(context: Context, start: () -> android.content.ComponentName?): Boolean = try {
            checkNotNull(start())
            true
        } catch (error: RuntimeException) {
            // The intent may carry a one-time code. Never log it or the exception message.
            Log.w(TAG, "Pairing service unavailable (${error.javaClass.simpleName})")
            DiagnosticLogger.record(context, DiagnosticLogger.Stage.PAIRING_WORKFLOW, DiagnosticLogger.Outcome.FAILURE, error)
            false
        }

        fun stop(context: Context, sessionId: String) {
            try {
                context.startService(stopIntent(context, sessionId))
            } catch (error: Exception) {
                // A stale action must never fall back to stopping a replacement session globally.
                Log.w(TAG, "Unable to deliver pairing cancellation (${error.javaClass.simpleName})")
            }
        }

        fun stopIntent(context: Context, sessionId: String): Intent {
            return Intent(ACTION_STOP)
                .setClass(context, PairingForegroundService::class.java)
                .setIdentifier(sessionId)
        }

        fun retryApplyIntent(context: Context, sessionId: String): Intent =
            Intent(ACTION_RETRY_APPLY).setClass(context, PairingForegroundService::class.java)
                .setIdentifier(sessionId)

    }

    private val adbManager by lazy { StandaloneAdbManager.getInstance(this) }
    private val prefs by lazy { PreferencesRepository.getInstance(this) }
    // ADB operations dispatch their blocking work to IO; service/notification state stays on main.
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pairingGeneration = OperationGeneration()
    private val discoveryNotificationGeneration = OperationGeneration()
    private var pairingJob: Job? = null
    private var isSetupObserverRegistered = false
    private var setupFallback: Job? = null
    private val session = PairingSessionState(liveCodePrompt)
    private var isPairingCompleting = false
    private var setupRevision = -1L
    private var lastStartId = 0
    private lateinit var revisionListener: SharedPreferences.OnSharedPreferenceChangeListener
    private var reconnecting = false

    private var developerConfirmedByUser = false
    private val notificationRefresh = PairingNotificationRefreshState()

    private val setupObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            refreshPairingSetupNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        revisionListener = prefs.registerPairingSetupListener {
            // SharedPreferences may notify inline during beginPairingSetup or finishPairingSetup.
            // Recheck ownership after that transition, including any replacement already admitted.
            if (session.isActive && setupRevision != prefs.pairingSetupRevision) {
                mainHandler.post {
                    if (session.isActive && setupRevision != prefs.pairingSetupRevision) {
                        stopPairing(showSuccess = false, wirelessDebuggingDisabled = false, keepSetup = true)
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            ACTION_START -> {
                if (CameraMuteOperationGate.isRequestActive) {
                    if (pairingJob == null && !isPairingCompleting) showBusy()
                    if (!session.isActive) finishRejectedStart(startId)
                    return START_NOT_STICKY
                }
                val request = if (intent.hasExtra(EXTRA_SETUP_REVISION)) {
                    prefs.pendingPairingSetup()?.takeIf {
                        it.revision == intent.getLongExtra(EXTRA_SETUP_REVISION, -1)
                    }
                } else {
                    prefs.beginPairingSetup(
                        intent.getBooleanExtra(EXTRA_TARGET_MUTED, true),
                        intent.getBooleanExtra(EXTRA_RESET_IDENTITY, false)
                    )
                }
                if (request == null) {
                    if (!session.isActive) finishRejectedStart(startId)
                    return START_NOT_STICKY
                }
                val sameSetup = session.isActive && setupRevision == request.revision
                if (sameSetup && pairingJob?.isActive == true) return START_NOT_STICKY
                developerConfirmedByUser = intent.hasExtra(EXTRA_SETUP_REVISION) &&
                    intent.getBooleanExtra(EXTRA_DEVELOPER_CONFIRMED, false)
                val targetMuted = request.targetMuted
                setupRevision = request.revision
                reconnecting = request.reconnecting
                when {
                    request.resetIdentity -> startPairing(targetMuted)
                    sameSetup && session.hasPaired -> retryApply()
                    request.authenticated -> startApplyRecovery(targetMuted)
                    else -> startPairing(targetMuted)
                }
            }
            ACTION_SUBMIT_CODE -> {
                val accepted = session.dispatchCode(
                    sessionId = intent.identifier,
                    onPair = { submitPairingCode(intent.getStringExtra(EXTRA_PAIRING_CODE).orEmpty().trim()) },
                    onRetryApply = ::retryApply
                )
                if (!accepted && !session.isActive) stopSelf(startId)
            }
            ACTION_RETRY_APPLY -> {
                val accepted = session.dispatchCommand(intent.identifier) {
                    if (session.hasPaired) retryApply()
                }
                if (!accepted && !session.isActive) stopSelf(startId)
            }
            ACTION_CANCEL_SEARCH -> {
                if (session.ownsSearch(intent.identifier) && setupRevision == prefs.pairingSetupRevision) {
                    // Leave the authenticated target intact. A subsequent retry gets a new search token.
                    prefs.lastSetupIssue = SetupIssue.CAMERA_APPLY
                    DiagnosticLogger.record(this, DiagnosticLogger.Stage.ADB_PERMISSION_AND_CSC_APPLY,
                        DiagnosticLogger.Outcome.CANCELLED)
                    stopPairing(showSuccess = false, wirelessDebuggingDisabled = false, keepSetup = true)
                } else if (!session.isActive) stopSelf(startId)
            }
            ACTION_STOP -> {
                val accepted = session.dispatchCommand(intent.identifier) {
                    // An old pairing notification cannot cancel an active authenticated apply.
                    if (!session.canStop(pairingJob != null, isPairingCompleting)) return@dispatchCommand
                    stopPairing(showSuccess = false, wirelessDebuggingDisabled = false)
                }
                if (!accepted && !session.isActive) stopSelf(startId)
            }
            ACTION_DISMISS_NOTIFICATION -> {
                if (!session.ownsDismissal(intent.identifier)) {
                    if (!session.isActive) stopSelf(startId)
                    return START_NOT_STICKY
                }
                session.dismissNotification(session.id)
                if (session.notificationDismissed) PairingNotificationHelper.recordNotificationRemoved(this)
                session.requestDismissalConfirmation(
                    session.id,
                    prefs.pairingSetupRevision,
                    notificationsEnabled = {
                        io.github.hoons1994.shuttersoundzero.core.AppVisibility.canOfferRecovery(this) &&
                            PairingNotificationHelper.areNotificationsEnabled(this)
                    },
                    showConfirmation = {
                        PairingNotificationHelper.showRecoveryConfirmation(this, requireNotNull(session.id))
                    }
                )
                if (!session.isActive) stopSelf(startId)
            }
            ACTION_RECOVER_NOTIFICATION -> {
                session.recoverNotification(intent.identifier, prefs.pairingSetupRevision,
                    notificationsEnabled = { PairingNotificationHelper.areNotificationsEnabled(this) },
                    onBlocked = { Toast.makeText(withAppLanguage(), R.string.setup_notifications_off, Toast.LENGTH_LONG).show() },
                    rediscover = { target -> startPairing(target, recovering = true) })
                if (!session.isActive) stopSelf(startId)
            }
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun finishRejectedStart(startId: Int) {
        try {
            PairingNotificationHelper.createNotificationChannel(this)
            val notification = androidx.core.app.NotificationCompat.Builder(this, PairingNotificationHelper.CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(withAppLanguage().getString(R.string.pairing_channel_name))
                .setSilent(true)
                .build()
            startForeground(REJECTED_START_NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (error: RuntimeException) {
            DiagnosticLogger.record(this, DiagnosticLogger.Stage.PAIRING_WORKFLOW, DiagnosticLogger.Outcome.FAILURE, error)
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
    }

    private fun enterForeground(notification: () -> Notification): Boolean {
        val result = session.enterForeground {
            val posted = notification()
            startForeground(
                PairingNotificationHelper.NOTIFICATION_ID,
                posted,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
            session.updateCodeAction(PairingNotificationHelper.recordPostedActions(this, posted))
        }
        val failure = result.exceptionOrNull() ?: return true
        // Keep the persisted target and any completed authentication for an explicit retry.
        unregisterSetupObserver()
        stopPairingDiscovery()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
        DiagnosticLogger.record(this, DiagnosticLogger.Stage.PAIRING_WORKFLOW, DiagnosticLogger.Outcome.FAILURE, failure)
        Toast.makeText(withAppLanguage(), R.string.pairing_start_failed, Toast.LENGTH_LONG).show()
        return false
    }

    private fun startPairing(targetMuted: Boolean, recovering: Boolean = false) {
        // 새 1회 설정 시작은 이전 코드 제출 작업의 완료보다 우선한다.
        pairingGeneration.invalidate()
        pairingJob?.cancel()
        pairingJob = null
        stopPairingDiscovery()
        adbManager.clearDiscoveredPorts()
        val sessionId = session.begin(targetMuted = targetMuted, revision = setupRevision, recovering = recovering)
        if (recovering) {
            mainHandler.postDelayed({ session.finishNotificationRecovery(sessionId) }, RECOVERY_RETRY_DELAY_MS)
        }
        isPairingCompleting = false
        val setupState = readPairingSetupState()
        notificationRefresh.reset(setupState)

        prefs.lastSetupIssue = null
        DiagnosticLogger.record(
            this,
            DiagnosticLogger.Stage.PAIRING_DISCOVERY,
            DiagnosticLogger.Outcome.STARTED
        )

        val started = enterForeground {
            PairingNotificationHelper.buildPairingNotification(
                this,
                sessionId = sessionId,
                dismissalId = session.nextDismissalId(),
                state = setupState.notificationState,
                targetMuted = targetMuted,
                reconnecting = reconnecting,
                isDevOptionsOff = !setupState.developerReady
            )
        }
        if (!started) return

        registerSetupObserver()

        if (setupState.canDiscover) {
            startPairingDiscovery()
        }
        // Re-read after registration so a change during service startup cannot be missed.
        refreshPairingSetupNotification()
    }

    private fun startApplyRecovery(targetMuted: Boolean) {
        pairingGeneration.invalidate()
        pairingJob?.cancel()
        pairingJob = null
        stopPairingDiscovery()
        session.begin(paired = true, targetMuted = targetMuted)
        isPairingCompleting = false
        notificationRefresh.reset(readPairingSetupState())
        retryApply()
        if (session.isActive) registerSetupObserver()
    }

    private fun startPairingDiscovery(): Boolean {
        notificationRefresh.clearDiscovery()
        discoveryLog.reset()
        val notificationGeneration = discoveryNotificationGeneration.next()
        return try {
            adbManager.startPairingDiscovery(
                onPairingPortDiscovered = {
                    DiagnosticLogger.recordDiscovery(
                        this,
                        DiagnosticLogger.Stage.PAIRING_SERVICE_DISCOVERED,
                        discoveryLog.found(DiagnosticLogger.Stage.PAIRING_SERVICE_DISCOVERED, it)
                    )
                    mainHandler.post {
                        if (session.isActive && !isPairingCompleting &&
                            discoveryNotificationGeneration.isCurrent(notificationGeneration)) {
                            session.cancelDiscoveryRetry()
                            notificationRefresh.portDiscovered()
                            refreshPairingSetupNotification()
                        }
                    }
                },
                onConnectPortDiscovered = {
                    DiagnosticLogger.recordDiscovery(
                        this,
                        DiagnosticLogger.Stage.CONNECT_SERVICE_DISCOVERED,
                        discoveryLog.found(DiagnosticLogger.Stage.CONNECT_SERVICE_DISCOVERED, it)
                    )
                },
                onPairingPortLost = {
                    discoveryLog.lost(DiagnosticLogger.Stage.PAIRING_SERVICE_DISCOVERED)
                    DiagnosticLogger.record(this, DiagnosticLogger.Stage.PAIRING_SERVICE_LOST, DiagnosticLogger.Outcome.INFO)
                    mainHandler.post {
                        if (session.isActive && !isPairingCompleting &&
                            discoveryNotificationGeneration.isCurrent(notificationGeneration)) {
                            notificationRefresh.portLost()
                            refreshPairingSetupNotification()
                        }
                    }
                },
                onConnectPortLost = {
                    discoveryLog.lost(DiagnosticLogger.Stage.CONNECT_SERVICE_DISCOVERED)
                    DiagnosticLogger.record(this, DiagnosticLogger.Stage.CONNECT_SERVICE_LOST, DiagnosticLogger.Outcome.INFO)
                },
                onFailure = { source, errorCode ->
                    mainHandler.post {
                        if (session.isActive && !isPairingCompleting &&
                            discoveryNotificationGeneration.isCurrent(notificationGeneration)) {
                            notificationRefresh.discoveryFailed(errorCode, source)
                            refreshPairingSetupNotification()
                        }
                    }
                }
            )
            session.scheduleDiscoveryRetry(serviceScope, canRetry = {
                discoveryNotificationGeneration.isCurrent(notificationGeneration) &&
                    setupRevision == prefs.pairingSetupRevision && pairingJob == null && !isPairingCompleting &&
                    readPairingSetupState().canDiscover && LocalNetworkAccess.isGranted(this) &&
                    PairingNotificationHelper.areNotificationsEnabled(this) &&
                    adbManager.lastDiscoveredPairingPort == null
            }, restart = { startPairingDiscovery() })
            true
        } catch (e: Exception) {
            stopPairingDiscovery()
            adbManager.clearDiscoveredPorts()
            val localNetworkPermissionMissing = e is LocalNetworkPermissionRequiredException
            prefs.lastSetupIssue = if (localNetworkPermissionMissing) {
                SetupIssue.LOCAL_NETWORK_PERMISSION
            } else {
                SetupIssue.PAIRING_DISCOVERY
            }
            DiagnosticLogger.record(
                this,
                DiagnosticLogger.Stage.PAIRING_DISCOVERY,
                DiagnosticLogger.Outcome.FAILURE,
                e
            )
            Log.w(TAG, "Unable to start pairing discovery (${e.javaClass.simpleName})")
            showDiscoveryNotification(
                sessionId = requireNotNull(session.id),
                state = if (localNetworkPermissionMissing) {
                    PairingNotificationState.LOCAL_NETWORK_PERMISSION_REQUIRED
                } else {
                    PairingNotificationState.DISCOVERY_START_FAILED
                }
            )
            false
        }
    }

    private fun submitPairingCode(code: String) {
        if (!ensureCurrentSetup()) return
        if (pairingJob?.isActive == true || isPairingCompleting) return
        val pairingPort = adbManager.lastDiscoveredPairingPort?.takeIf { it in 1..65535 }

        if (!PairingCode.isValid(code)) {
            prefs.lastSetupIssue = SetupIssue.PAIRING_CODE
            DiagnosticLogger.record(
                this,
                DiagnosticLogger.Stage.PAIRING_CODE_SUBMITTED,
                DiagnosticLogger.Outcome.FAILURE
            )
            enterForeground {
                PairingNotificationHelper.buildPairingNotification(
                    this,
                    sessionId = requireNotNull(session.id),
                    dismissalId = session.nextDismissalId(),
                    pairingPort = pairingPort,
                    state = PairingNotificationState.INVALID_PAIRING_CODE
                )
            }
            return
        }

        if (CameraMuteOperationGate.isRequestActive) return showBusy()
        prefs.lastSetupIssue = null
        DiagnosticLogger.record(
            this,
            DiagnosticLogger.Stage.PAIRING_CODE_SUBMITTED,
            DiagnosticLogger.Outcome.INFO
        )

        launchWorkflow(code)
    }

    private fun retryApply() {
        if (!ensureCurrentSetup()) return
        if (pairingJob != null || isPairingCompleting || !session.hasPaired) return
        launchWorkflow(null)
    }

    private fun showBusy() {
        DiagnosticLogger.record(this, DiagnosticLogger.Stage.CAMERA_REQUEST_BUSY, DiagnosticLogger.Outcome.INFO)
        Toast.makeText(withAppLanguage(), R.string.camera_operation_busy, Toast.LENGTH_SHORT).show()
    }

    private fun launchWorkflow(code: String?) {
        val claim = CameraMuteOperationGate.tryBeginRequest() ?: return showBusy()
        isPairingCompleting = false

        val targetMuted = session.targetMuted
        val started = enterForeground {
            PairingNotificationHelper.buildProgressNotification(this, targetMuted, checkingCode = code != null)
        }
        if (!started) {
            claim.close()
            return
        }

        val generation = pairingGeneration.next()
        val revision = setupRevision
        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                val feedback = PairingWorkflowFeedback(
                    context = this@PairingForegroundService,
                    sessionId = requireNotNull(session.id),
                    targetMuted = targetMuted,
                    nextDismissalId = session::nextDismissalId,
                    stopPairingDiscovery = ::stopPairingDiscovery,
                    stopCodeDiscovery = adbManager::stopCodeDiscovery,
                    restartPairingDiscovery = ::restartPairingDiscovery,
                    onCompleting = { isPairingCompleting = true },
                    onFailed = { isPairingCompleting = false },
                    onCompleted = { postSuccessfulCompletion(generation, it) }
                )
                val workflow = PairingWorkflow(
                    discoveredPort = { adbManager.lastDiscoveredPairingPort },
                    pair = { port, pairingCode ->
                        val result = adbManager.pairLocal(
                            port, pairingCode,
                            resetIdentity = prefs.pendingPairingSetup()?.resetIdentity == true,
                            isCurrent = { prefs.pairingSetupRevision == revision },
                            onIdentityReset = { prefs.pairingIdentityReset(revision) }
                        )
                        if (result.isSuccess) {
                            withContext(Dispatchers.IO) {
                                prefs.recordPairingAuthenticated(revision)
                            }
                        }
                        result
                    },
                    applyCameraMute = { target ->
                        AppDependencies.cameraSettings(this@PairingForegroundService)
                            .applyCameraMuteViaAdb(setupRevision = revision, targetMuted = target) { attempt ->
                                withContext(Dispatchers.Main.immediate) {
                                    commitPairingSideEffect(generation) {
                                        val search = session.updateSearch(attempt)
                                        PairingNotificationHelper.showProgressNotification(
                                            this@PairingForegroundService, target, search
                                        )
                                    }
                                }
                            }
                    },
                    targetMuted = targetMuted
                )
                val handleEvent: (PairingEvent) -> Unit = { event ->
                    commitPairingSideEffect(generation) {
                        if (event == PairingEvent.PairingSucceeded) session.markPaired()
                        val pairedEvent = if (session.hasPaired && event is PairingEvent.Failed) {
                            PairingEvent.ApplyFailed(event.error)
                        } else event
                        feedback.handle(pairedEvent)
                    }
                }
                if (code == null) {
                    // Persist evidence from older installs before replacing their last error.
                    try {
                        withContext(Dispatchers.IO) { prefs.recordPairingAuthenticated(revision) }
                    } catch (error: IOException) {
                        handleEvent(PairingEvent.ApplyFailed(error))
                        return@launch
                    }
                    workflow.retryApply(handleEvent)
                } else {
                    workflow.run(code, handleEvent)
                }
            } finally {
                // 이전 세대의 늦은 finally가 새 pairingJob 참조를 지우지 못하게 한다.
                if (pairingGeneration.isCurrent(generation) && pairingJob === coroutineContext[Job]) {
                    pairingJob = null
                    session.setSubmitting(false)
                    refreshPairingSetupNotification()
                }
            }
        }
        // Completion also runs if a lazy job is cancelled before entering its body.
        job.invokeOnCompletion {
            // postSuccessfulCompletion was enqueued first and must finish before another request starts.
            if (!mainHandler.post { claim.close() }) claim.close()
        }
        pairingJob = job
        session.setSubmitting(true, revision)
        job.start()
    }

    private fun commitPairingSideEffect(generation: Long, block: () -> Unit) {
        if (prefs.pairingSetupRevision != setupRevision || !pairingGeneration.runIfCurrent(generation, block)) {
            throw CancellationException("Stale pairing workflow")
        }
    }

    private fun logFailure(summary: String, error: Throwable) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) {
            Log.w(TAG, "$summary: ${error.message}", error)
        } else {
            Log.w(TAG, "$summary (${error.javaClass.simpleName})")
        }
    }

    private fun restartPairingDiscovery() {
        val state = readPairingSetupState()
        if (!state.canDiscover) return
        if (startPairingDiscovery()) {
            Log.i(TAG, "Restarted pairing discovery after unsuccessful attempt")
        }
    }

    private fun postSuccessfulCompletion(generation: Long, wirelessDebuggingDisabled: Boolean) {
        mainHandler.post {
            if (!pairingGeneration.isCurrent(generation) || !ensureCurrentSetup()) return@post
            val accepted = pairingGeneration.runIfCurrent(generation) {
                prefs.recordCameraMuteSuccess(session.targetMuted)
                Toast.makeText(
                    this,
                    if (!session.targetMuted && wirelessDebuggingDisabled) {
                        withAppLanguage().getString(R.string.pairing_restore_success_wireless_disabled)
                    } else if (!session.targetMuted) {
                        withAppLanguage().getString(R.string.pairing_restore_success_disable_wireless_manually)
                    } else if (wirelessDebuggingDisabled) {
                        withAppLanguage().getString(R.string.foreground_pairing_success_wireless_disabled)
                    } else {
                        withAppLanguage().getString(R.string.foreground_pairing_success_disable_wireless_manually)
                    },
                    Toast.LENGTH_LONG
                ).show()

                try {
                    val launchIntent = Intent(this, MainActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP
                        )
                    }
                    startActivity(launchIntent)
                } catch (e: Exception) {
                    logFailure("Background activity launch restricted", e)
                }

                stopPairing(
                    showSuccess = true,
                    wirelessDebuggingDisabled = wirelessDebuggingDisabled
                )
            }
            if (!accepted) {
                Log.i(TAG, "Ignored stale pairing completion")
            }
        }
    }

    private fun stopPairing(showSuccess: Boolean, wirelessDebuggingDisabled: Boolean, keepSetup: Boolean = false) {
        val targetMuted = session.targetMuted
        if (!keepSetup) prefs.finishPairingSetup(setupRevision)
        session.end()
        unregisterSetupObserver()
        pairingGeneration.invalidate()
        pairingJob?.cancel()
        pairingJob = null
        stopPairingDiscovery()
        PairingNotificationHelper.recordNotificationRemoved(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (showSuccess) {
            PairingNotificationHelper.showSuccessNotification(
                this,
                wirelessDebuggingDisabled = wirelessDebuggingDisabled,
                targetMuted = targetMuted,
                reconnecting = reconnecting
            )
        }
        stopSelf(lastStartId)
    }

    override fun onDestroy() {
        prefs.unregisterPairingSetupListener(revisionListener)
        session.end()
        unregisterSetupObserver()
        pairingGeneration.invalidate()
        pairingJob?.cancel()
        pairingJob = null
        serviceScope.cancel()
        stopPairingDiscovery()
        PairingNotificationHelper.recordNotificationRemoved(this)
        super.onDestroy()
    }

    private fun readPairingSetupState(): PairingSetupState {
        val developerEnabled = DeveloperOptionsManager.isDeveloperOptionsEnabled(this)
        val wirelessEnabled = DeveloperOptionsManager.readWirelessDebuggingEnabled(this)
        // A later off/on cycle must not inherit a manual confirmation.
        if (developerEnabled || wirelessEnabled == false) developerConfirmedByUser = false
        return PairingSetupState(developerEnabled, wirelessEnabled, developerConfirmedByUser)
    }

    private fun refreshPairingSetupNotification() {
        // Apply failures already publish their retry action through the workflow feedback.
        if (!session.isActive || !ensureCurrentSetup() || isPairingCompleting || session.hasPaired) return
        val state = readPairingSetupState()
        notificationRefresh.observeSetup(state)
        val update = notificationRefresh.takeUpdate(blocked = pairingJob != null)
        when (update) {
            null -> return
            is PairingNotificationRefreshState.Update.DiscoveryFailed -> {
                stopPairingDiscovery()
                adbManager.clearDiscoveredPorts()
                prefs.lastSetupIssue = SetupIssue.PAIRING_DISCOVERY
                DiagnosticLogger.record(
                    this,
                    DiagnosticLogger.Stage.PAIRING_DISCOVERY,
                    DiagnosticLogger.Outcome.FAILURE
                )
                Log.w(TAG, "Asynchronous pairing discovery failed (${update.errorCode})")
                showDiscoveryNotification(
                    sessionId = requireNotNull(session.id),
                    state = PairingNotificationState.DISCOVERY_START_FAILED
                )
                return
            }
            is PairingNotificationRefreshState.Update.Setup -> {
                if (!state.canDiscover) {
                    stopPairingDiscovery()
                    adbManager.clearDiscoveredPorts()
                } else {
                    // Restart even after an off/on cycle during a pairing attempt.
                    if (!startPairingDiscovery()) return
                }
            }
            PairingNotificationRefreshState.Update.PortLost,
            PairingNotificationRefreshState.Update.PortDiscovered -> Unit
        }
        if (prefs.lastSetupIssue == SetupIssue.LOCAL_NETWORK_PERMISSION) return

        val port = adbManager.lastDiscoveredPairingPort?.takeIf {
            state.canDiscover && it in 1..65535
        }
        if (port != null && prefs.lastSetupIssue == SetupIssue.PAIRING_DISCOVERY) {
            prefs.lastSetupIssue = null
        }
        showDiscoveryNotification(
            sessionId = requireNotNull(session.id),
            pairingPort = port,
            state = if (!state.canDiscover) {
                state.notificationState
            } else {
                PairingFailureFeedback.notificationStateFor(prefs.lastSetupIssue)
                    ?: when {
                        port != null -> null
                        update == PairingNotificationRefreshState.Update.PortLost -> PairingNotificationState.PORT_LOST
                        else -> state.notificationState
                    }
            },
            isDevOptionsOff = !state.developerReady
        )
    }

    private fun showDiscoveryNotification(sessionId: String, pairingPort: Int? = null,
                                          state: PairingNotificationState?, isDevOptionsOff: Boolean = false) {
        if (!session.notificationDismissed) {
            val hasCodeAction = PairingNotificationHelper.showPairingNotification(
                this, sessionId, pairingPort, state, isDevOptionsOff,
                reconnecting = reconnecting, targetMuted = session.targetMuted,
                dismissalId = session.nextDismissalId()
            )
            session.updateCodeAction(hasCodeAction)
        }
    }

    private fun ensureCurrentSetup(): Boolean {
        if (!session.isActive) return false
        if (setupRevision == prefs.pairingSetupRevision) return true
        stopPairing(showSuccess = false, wirelessDebuggingDisabled = false)
        return false
    }

    private fun stopPairingDiscovery() {
        session.cancelDiscoveryRetry()
        discoveryNotificationGeneration.invalidate()
        notificationRefresh.clearDiscovery()
        adbManager.stopPairingDiscovery()
    }

    private fun registerSetupObserver() {
        if (isSetupObserverRegistered) return
        try {
            // The same observer stays registered for both prerequisites throughout setup.
            setupFallback?.cancel()
            setupFallback = null
            isSetupObserverRegistered = true
            contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
                false,
                setupObserver
            )
            contentResolver.registerContentObserver(
                DeveloperOptionsManager.wirelessDebuggingUri,
                false,
                setupObserver
            )
        } catch (e: Exception) {
            unregisterSetupObserver()
            Log.w(TAG, "Unable to observe pairing settings (${e.javaClass.simpleName})")
            // Without a settings observer, a session started before wireless debugging
            // was enabled would otherwise stay on the first instruction indefinitely.
            setupFallback = serviceScope.launch {
                while (session.isActive && !session.hasPaired && !session.notificationDismissed) {
                    delay(2_000)
                    refreshPairingSetupNotification()
                }
            }
        }
    }

    private fun unregisterSetupObserver() {
        setupFallback?.cancel()
        setupFallback = null
        if (!isSetupObserverRegistered) return
        try {
            contentResolver.unregisterContentObserver(setupObserver)
        } catch (_: Exception) {
        }
        isSetupObserverRegistered = false
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

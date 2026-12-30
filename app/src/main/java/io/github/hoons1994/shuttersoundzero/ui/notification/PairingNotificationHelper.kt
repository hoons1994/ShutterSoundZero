package io.github.hoons1994.shuttersoundzero.ui.notification

import io.github.hoons1994.shuttersoundzero.logging.DiagnosticLogger
import io.github.hoons1994.shuttersoundzero.data.withAppLanguage
import android.app.Notification
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import io.github.hoons1994.shuttersoundzero.MainActivity
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.receiver.PairingNotificationReceiver
import io.github.hoons1994.shuttersoundzero.service.PairingForegroundService
import io.github.hoons1994.shuttersoundzero.service.ConnectionSearch
import io.github.hoons1994.shuttersoundzero.core.adb.AdbConnectionResolver
import io.github.hoons1994.shuttersoundzero.core.SetupSettingsNavigator

object PairingNotificationHelper {
    const val CHANNEL_ID = "adb_pairing_private_v2"
    private const val LEGACY_CHANNEL_ID = "adb_pairing_channel"
    const val NOTIFICATION_ID = 2001

    const val KEY_PAIRING_CODE = "key_pairing_code"
    const val ACTION_SUBMIT_PAIRING_CODE = "io.github.hoons1994.shuttersoundzero.ACTION_SUBMIT_PAIRING_CODE"
    const val ACTION_CANCEL_PAIRING = "io.github.hoons1994.shuttersoundzero.ACTION_CANCEL_PAIRING"

    internal fun codeSubmissionIntent(context: Context, sessionId: String): Intent =
        Intent(ACTION_SUBMIT_PAIRING_CODE)
            .setClass(context, PairingNotificationReceiver::class.java)
            .setIdentifier(sessionId)

    private data class PairingNotificationCopy(
        val title: String,
        val summaryText: String,
        val bigText: String
    )

    fun areNotificationsEnabled(context: Context): Boolean = checkNotificationAccess(context, createChannel = true)

    private fun checkNotificationAccess(context: Context, createChannel: Boolean = false): Boolean = try {
        if (createChannel) createNotificationChannel(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = manager.getNotificationChannel(CHANNEL_ID)
        val blocked = when {
            !appNotificationsEnabled(context) -> DiagnosticLogger.Stage.PAIRING_NOTIFICATIONS_BLOCKED
            channel == null || channel.importance == NotificationManager.IMPORTANCE_NONE ->
                DiagnosticLogger.Stage.PAIRING_CHANNEL_BLOCKED
            else -> null
        }
        if (blocked != null) DiagnosticLogger.record(context, blocked, DiagnosticLogger.Outcome.INFO)
        blocked == null
    } catch (_: RuntimeException) {
        false
    }

    // Track the action on the app's single pairing notification, not what System UI displayed.
    private var codeActionPresent = false

    internal fun recordPostedActions(context: Context, notification: Notification): Boolean {
        val hasCodeAction = notification.actions.orEmpty().any { !it.remoteInputs.isNullOrEmpty() }
        recordCodeAction(context, hasCodeAction)
        return hasCodeAction
    }

    internal fun recordNotificationRemoved(context: Context) = recordCodeAction(context, false)

    @Synchronized
    private fun recordCodeAction(context: Context, present: Boolean) {
        if (codeActionPresent == present) return
        codeActionPresent = present
        val stage = if (present) {
            DiagnosticLogger.Stage.PAIRING_CODE_ACTION_ADDED
        } else {
            DiagnosticLogger.Stage.PAIRING_CODE_ACTION_REMOVED
        }
        DiagnosticLogger.record(context, stage, DiagnosticLogger.Outcome.INFO)
    }

    internal fun recordPermissionDenied(context: Context) {
        DiagnosticLogger.record(context, DiagnosticLogger.Stage.PAIRING_NOTIFICATIONS_BLOCKED, DiagnosticLogger.Outcome.INFO)
    }

    private fun appNotificationsEnabled(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun openNotificationSettings(context: Context): Result<Unit> = SetupSettingsNavigator.launchSettings(
        primary = {
            val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL_ID)
            val channelBlocked = appNotificationsEnabled(context) && channel?.importance == NotificationManager.IMPORTANCE_NONE
            val action = if (channelBlocked) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS
            context.startActivity(Intent(action).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                if (channelBlocked) putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        },
        fallback = { context.startActivity(SetupSettingsNavigator.appPermissionSettingsIntent(context)) }
    )

    fun createNotificationChannel(context: Context) {
        val strings = context.withAppLanguage().resources
        val channel = NotificationChannel(
            CHANNEL_ID,
            strings.getString(R.string.pairing_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = strings.getString(R.string.pairing_channel_description)
            setShowBadge(true)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 200, 100, 200)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)

        // Notification channel behavior is immutable after first creation. Move existing installs
        // away from the legacy PUBLIC channel so pairing details are private by default as well.
        manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
    }

    internal fun showRecoveryConfirmation(context: Context, sessionId: String) {
        if (!io.github.hoons1994.shuttersoundzero.core.AppVisibility.canOfferRecovery(context) || !areNotificationsEnabled(context)) return
        val strings = context.withAppLanguage()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val restore = PendingIntent.getService(
            context, 6, PairingForegroundService.recoverNotificationIntent(context, sessionId), flags
        )
        val cancel = PendingIntent.getService(
            context, 2, PairingForegroundService.stopIntent(context, sessionId), flags
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(strings.getString(R.string.pairing_recovery_question))
            .setContentText(strings.getString(R.string.pairing_recovery_question_detail))
            .setStyle(NotificationCompat.BigTextStyle().bigText(strings.getString(R.string.pairing_recovery_question_detail)))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildRedactedPublicVersion(context, completed = false))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setAutoCancel(false)
            .addAction(R.mipmap.ic_launcher, strings.getString(R.string.pairing_recovery_confirm), restore)
            .addAction(R.mipmap.ic_launcher, strings.getString(R.string.pairing_recovery_cancel), cancel)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Notification permission can be revoked after the availability check.
        }
    }

    /**
     * 기기 연결과 페어링 코드 입력을 안내하는 알림.
     * 서비스는 [PairingNotificationState]만 전달하고, 사용자 문구는 이 계층에서 결정한다.
     */
    fun buildPairingNotification(
        context: Context,
        sessionId: String,
        pairingPort: Int? = null,
        state: PairingNotificationState? = null,
        isDevOptionsOff: Boolean = false,
        canRetryApply: Boolean = false,
        reconnecting: Boolean = false,
        targetMuted: Boolean = true,
        dismissalId: String = java.util.UUID.randomUUID().toString()
    ): Notification {
        val strings = context.withAppLanguage().resources
        createNotificationChannel(context)

        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel(strings.getString(R.string.pairing_code_input_hint))
            .setAllowFreeFormInput(true)
            .build()

        // RemoteInput requires a mutable PendingIntent on modern Android. Keep the authoritative
        // ADB endpoint out of that mutable intent; the service resolves the current port only
        // from app-owned mDNS discovery state. The fixed identifier binds both PendingIntent
        // identity and command admission to this session; no FILL_IN_IDENTIFIER flag is allowed.
        val submitIntent = codeSubmissionIntent(context, sessionId)
        val submitPendingIntent = PendingIntent.getBroadcast(
            context,
            1,
            submitIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        )

        val replyAction = NotificationCompat.Action.Builder(
            R.mipmap.ic_launcher,
            strings.getString(R.string.pairing_action_enter_code),
            submitPendingIntent
        )
            .addRemoteInput(remoteInput)
            .build()

        val cancelPendingIntent = PendingIntent.getService(
            context,
            2,
            PairingForegroundService.stopIntent(context, sessionId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelAction = NotificationCompat.Action.Builder(
            R.mipmap.ic_launcher,
            strings.getString(R.string.action_cancel),
            cancelPendingIntent
        ).build()

        val copy = resolvePairingNotificationCopy(
            context = context,
            pairingPort = pairingPort,
            state = state,
            isDevOptionsOff = isDevOptionsOff,
            reconnecting = reconnecting
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(copy.title)
            .setContentText(copy.summaryText)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildRedactedPublicVersion(context, completed = false))
            .setOngoing(true)
            .setDeleteIntent(PendingIntent.getService(context, 5,
                PairingForegroundService.dismissNotificationIntent(context, dismissalId),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(false)
            .setOnlyAlertOnce(!io.github.hoons1994.shuttersoundzero.core.AppVisibility.canOfferRecovery(context))

        if (state == PairingNotificationState.DEVELOPER_OPTIONS_READY ||
            state == PairingNotificationState.WIRELESS_DEBUGGING_READY ||
            state == PairingNotificationState.WIRELESS_DEBUGGING_STATE_UNKNOWN || isDevOptionsOff
        ) {
            builder.setSubText(strings.getString(when {
                !targetMuted -> R.string.pairing_restore_start
                reconnecting -> R.string.pairing_reconnect_start
                else -> R.string.pairing_first_start
            }))
        }

        // Plain setup notifications intentionally stay on the standard template so One UI can
        // expose the RemoteInput action naturally. State/error messages use expanded text.
        if (state != null) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(copy.bigText))
        }
        if (state == PairingNotificationState.DISCOVERY_START_FAILED ||
            state == PairingNotificationState.PAIRING_IDENTITY_FAILED ||
            state == PairingNotificationState.WIRELESS_DEBUGGING_STATE_UNKNOWN) {
            builder.setContentIntent(
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        }

        if (state == PairingNotificationState.LOCAL_NETWORK_PERMISSION_REQUIRED) {
            val permissionSettings = PendingIntent.getActivity(context, 4,
                SetupSettingsNavigator.appPermissionSettingsIntent(context),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.setContentIntent(permissionSettings)
            builder.addAction(R.mipmap.ic_launcher, strings.getString(R.string.pairing_action_permission_settings), permissionSettings)
        }

        val retryApply = state == PairingNotificationState.CONNECTION_RETRY ||
            state == PairingNotificationState.CAMERA_APPLY_FAILED ||
            (state == PairingNotificationState.LOCAL_NETWORK_PERMISSION_REQUIRED && canRetryApply)
        val offerCode = !retryApply && pairingPort != null &&
            state != PairingNotificationState.PAIRING_IDENTITY_FAILED &&
            state != PairingNotificationState.LOCAL_NETWORK_PERMISSION_REQUIRED &&
            state != PairingNotificationState.PORT_LOST
        if (retryApply) {
            builder.addAction(NotificationCompat.Action.Builder(
                R.mipmap.ic_launcher,
                strings.getString(R.string.pairing_action_retry_apply),
                PendingIntent.getService(context, 3, PairingForegroundService.retryApplyIntent(context, sessionId),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            ).build())
        } else if (offerCode) {
            builder.addAction(replyAction)
        }
        builder.addAction(cancelAction)

        val notification = builder.build()
        notification.flags = notification.flags or
            Notification.FLAG_NO_CLEAR or
            Notification.FLAG_ONGOING_EVENT or
            Notification.FLAG_FOREGROUND_SERVICE

        return notification
    }

    private fun resolvePairingNotificationCopy(
        context: Context,
        pairingPort: Int?,
        state: PairingNotificationState?,
        isDevOptionsOff: Boolean,
        reconnecting: Boolean
    ): PairingNotificationCopy {
        val strings = context.withAppLanguage().resources
        val defaultSummary = when {
            isDevOptionsOff -> strings.getString(R.string.pairing_default_dev_options_summary)
            pairingPort != null -> strings.getString(R.string.pairing_default_code_summary)
            else -> strings.getString(R.string.pairing_default_open_pairing_summary)
        }
        val defaultBigText = when {
            isDevOptionsOff -> strings.getString(R.string.pairing_default_dev_options_detail)
            pairingPort != null -> strings.getString(R.string.pairing_default_code_detail)
            else -> strings.getString(R.string.pairing_default_open_pairing_detail)
        }

        if (state == null) {
            val title = when {
                isDevOptionsOff -> strings.getString(R.string.pairing_title_setup_ready)
                pairingPort != null -> strings.getString(R.string.pairing_notification_code_title)
                else -> strings.getString(R.string.pairing_title_setup_in_progress)
            }
            return PairingNotificationCopy(title, defaultSummary, defaultBigText)
        }

        val stateTitle = when (state) {
            PairingNotificationState.DEVELOPER_OPTIONS_READY -> strings.getString(R.string.pairing_state_developer_options_ready)
            PairingNotificationState.WIRELESS_DEBUGGING_READY -> strings.getString(
                if (reconnecting) R.string.pairing_reconnect_code else R.string.pairing_state_wireless_debugging_ready
            )
            PairingNotificationState.WIRELESS_DEBUGGING_STATE_UNKNOWN -> strings.getString(R.string.wireless_debugging_state_unknown_title)
            PairingNotificationState.LOCAL_NETWORK_PERMISSION_REQUIRED -> strings.getString(R.string.pairing_state_local_network_permission_required)
            PairingNotificationState.DISCOVERY_START_FAILED -> strings.getString(R.string.pairing_state_discovery_start_failed)
            PairingNotificationState.INVALID_PAIRING_CODE -> strings.getString(R.string.pairing_state_invalid_code)
            PairingNotificationState.PORT_LOST -> strings.getString(R.string.pairing_port_lost)
            PairingNotificationState.DISCOVERY_WAITING -> strings.getString(R.string.pairing_state_discovery_waiting)
            PairingNotificationState.CAMERA_APPLY_FAILED -> strings.getString(R.string.pairing_state_camera_apply_failed)
            PairingNotificationState.CONNECTION_RETRY -> strings.getString(R.string.pairing_state_connection_retry)
            PairingNotificationState.PAIRING_FAILED -> strings.getString(R.string.pairing_state_failed)
            PairingNotificationState.PAIRING_IDENTITY_FAILED -> strings.getString(R.string.pairing_state_identity_failed)
            PairingNotificationState.PAIRING_TLS_FAILED -> strings.getString(R.string.pairing_state_tls_failed)
            PairingNotificationState.PAIRING_AUTHENTICATION_FAILED -> strings.getString(R.string.pairing_state_authentication_failed)
            PairingNotificationState.PAIRING_TIMEOUT -> strings.getString(R.string.pairing_state_timeout)
            PairingNotificationState.PAIRING_ERROR -> strings.getString(R.string.pairing_state_error)
        }

        val guidance = when (state) {
            PairingNotificationState.DEVELOPER_OPTIONS_READY -> R.string.pairing_state_next_step
            PairingNotificationState.WIRELESS_DEBUGGING_READY -> R.string.pairing_default_open_pairing_summary
            PairingNotificationState.WIRELESS_DEBUGGING_STATE_UNKNOWN -> R.string.pairing_help_wireless_debugging_state_unknown
            PairingNotificationState.LOCAL_NETWORK_PERMISSION_REQUIRED -> R.string.pairing_help_local_network
            PairingNotificationState.DISCOVERY_START_FAILED -> R.string.pairing_help_discovery_restart
            PairingNotificationState.PORT_LOST -> R.string.pairing_port_lost_help
            PairingNotificationState.DISCOVERY_WAITING -> R.string.pairing_help_discovery
            PairingNotificationState.INVALID_PAIRING_CODE ->
                if (pairingPort == null) R.string.pairing_port_lost_help else R.string.pairing_help_invalid_code
            PairingNotificationState.CAMERA_APPLY_FAILED -> R.string.pairing_help_camera_apply
            PairingNotificationState.CONNECTION_RETRY -> R.string.pairing_help_connection_retry
            PairingNotificationState.PAIRING_FAILED,
            PairingNotificationState.PAIRING_ERROR -> R.string.pairing_help_connection
            PairingNotificationState.PAIRING_TIMEOUT -> R.string.pairing_help_timeout
            PairingNotificationState.PAIRING_IDENTITY_FAILED -> R.string.pairing_help_identity
            PairingNotificationState.PAIRING_TLS_FAILED -> R.string.pairing_help_tls
            PairingNotificationState.PAIRING_AUTHENTICATION_FAILED -> R.string.pairing_help_authentication
        }
        val detail = if (state == PairingNotificationState.DISCOVERY_START_FAILED) {
            strings.getString(
                guidance,
                strings.getString(R.string.pairing_restore_notification),
                strings.getString(R.string.home_restart)
            )
        } else strings.getString(guidance)
        return PairingNotificationCopy(stateTitle, detail, detail)
    }

    /** True only when the posted notification contains the code input action. */
    fun showPairingNotification(
        context: Context,
        sessionId: String,
        pairingPort: Int? = null,
        state: PairingNotificationState? = null,
        isDevOptionsOff: Boolean = false,
        canRetryApply: Boolean = false,
        reconnecting: Boolean = false,
        targetMuted: Boolean = true,
        dismissalId: String
    ): Boolean {
        val notification = buildPairingNotification(
            context = context,
            sessionId = sessionId,
            pairingPort = pairingPort,
            state = state,
            isDevOptionsOff = isDevOptionsOff,
            canRetryApply = canRetryApply,
            dismissalId = dismissalId,
            reconnecting = reconnecting,
            targetMuted = targetMuted
        )
        return try {
            if (!checkNotificationAccess(context)) return false
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            recordPostedActions(context, notification)
        } catch (_: SecurityException) {
            DiagnosticLogger.record(context, DiagnosticLogger.Stage.PAIRING_NOTIFICATION_POST_DENIED, DiagnosticLogger.Outcome.INFO)
            false
        }
    }

    internal fun buildProgressNotification(
        context: Context,
        targetMuted: Boolean = true,
        checkingCode: Boolean = false,
        search: ConnectionSearch? = null
    ): Notification {
        val strings = context.withAppLanguage().resources
        createNotificationChannel(context)

        val contentIntent = Intent().setClass(context, MainActivity::class.java)
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            0,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(strings.getString(when {
                checkingCode -> R.string.pairing_checking_code_title
                targetMuted -> R.string.pairing_progress_title
                else -> R.string.pairing_restore_progress_title
            }))
            .setContentText(when {
                search != null -> strings.getString(R.string.connection_search_progress,
                    search.attempt, AdbConnectionResolver.MAX_SEARCHES)
                checkingCode -> strings.getString(R.string.pairing_checking_code_text)
                else -> strings.getString(R.string.pairing_progress_text)
            })
            .apply {
                if (search != null) {
                    val cancel = PendingIntent.getService(context, 4,
                        PairingForegroundService.cancelSearchIntent(context, search.id),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    addAction(R.mipmap.ic_launcher, strings.getString(R.string.cancel_connection_search), cancel)
                }
            }
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildRedactedPublicVersion(context, completed = false))
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(contentPendingIntent)
            .build()
            .also {
                it.flags = it.flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT
            }
    }

    internal fun showProgressNotification(context: Context, targetMuted: Boolean, search: ConnectionSearch? = null) {
        try {
            NotificationManagerCompat.from(context).notify(
                NOTIFICATION_ID,
                buildProgressNotification(context, targetMuted, search = search)
            )
            recordCodeAction(context, false)
        } catch (_: SecurityException) {
        }
    }

    fun showSuccessNotification(
        context: Context,
        wirelessDebuggingDisabled: Boolean = false,
        targetMuted: Boolean = true,
        reconnecting: Boolean = false
    ) {
        val notification = buildSuccessNotification(context, wirelessDebuggingDisabled, targetMuted, reconnecting)
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    internal fun buildSuccessNotification(
        context: Context,
        wirelessDebuggingDisabled: Boolean,
        targetMuted: Boolean,
        reconnecting: Boolean = false
    ): Notification {
        val strings = context.withAppLanguage().resources
        createNotificationChannel(context)

        val contentIntent = Intent().setClass(context, MainActivity::class.java)
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            0,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(
                strings.getString(when {
                    !targetMuted -> R.string.pairing_restore_success_title
                    reconnecting -> R.string.pairing_reconnect_success
                    else -> R.string.pairing_success_title
                })
            )
            .setContentText(
                if (!targetMuted && wirelessDebuggingDisabled) {
                    strings.getString(R.string.pairing_restore_success_wireless_disabled)
                } else if (!targetMuted) {
                    strings.getString(R.string.pairing_restore_success_disable_wireless_manually)
                } else if (wirelessDebuggingDisabled) {
                    strings.getString(R.string.pairing_success_wireless_disabled)
                } else {
                    strings.getString(R.string.pairing_success_disable_wireless_manually)
                }
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildRedactedPublicVersion(context, completed = true))
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .build()
    }

    private fun buildRedactedPublicVersion(context: Context, completed: Boolean): Notification {
        val strings = context.withAppLanguage().resources
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(
                strings.getString(
                    if (completed) R.string.pairing_public_title_completed
                    else R.string.pairing_public_title_in_progress
                )
            )
            .setContentText(
                strings.getString(
                    if (completed) R.string.pairing_public_text_completed
                    else R.string.pairing_public_text_in_progress
                )
            )
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(!completed)
            .build()
    }

    fun cancelNotification(context: Context) {
        recordCodeAction(context, false)
        try {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        } catch (_: Exception) {
        }
    }
}

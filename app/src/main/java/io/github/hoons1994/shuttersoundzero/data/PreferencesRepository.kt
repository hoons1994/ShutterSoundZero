package io.github.hoons1994.shuttersoundzero.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.hoons1994.shuttersoundzero.data.model.AppThemeMode
import java.io.IOException
import kotlinx.coroutines.CancellationException

/**
 * 앱 환경설정 저장소.
 */
class PreferencesRepository(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    internal var appUpdateNotificationsEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_UPDATE_NOTIFICATIONS, true)
        set(value) = prefs.edit { putBoolean(KEY_APP_UPDATE_NOTIFICATIONS, value) }

    internal var lastNotifiedUpdateTag: String?
        get() = prefs.getString(KEY_NOTIFIED_UPDATE, null)
        set(value) = prefs.edit { putString(KEY_NOTIFIED_UPDATE, value) }

    internal var dismissedUpdateTag: String?
        get() = prefs.getString(KEY_DISMISSED_UPDATE, null)
        set(value) = prefs.edit { putString(KEY_DISMISSED_UPDATE, value) }

    var appThemeMode: AppThemeMode
        get() = AppThemeMode.fromStoredValue(prefs.getString(KEY_APP_THEME_MODE, null))
        set(value) = prefs.edit { putString(KEY_APP_THEME_MODE, value.name) }

    fun registerThemeChangeListener(
        onChanged: (AppThemeMode) -> Unit
    ): SharedPreferences.OnSharedPreferenceChangeListener {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            // A cleared preferences file also restores the system default.
            if (key == KEY_APP_THEME_MODE || key == null) onChanged(appThemeMode)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return listener
    }

    fun unregisterThemeChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    /**
     * 최초 설치 사용자에게만 첫 실행 중요 안내를 보여주기 위한 상태.
     */
    var hasSeenInitialNotice: Boolean
        get() = prefs.getBoolean(KEY_INITIAL_NOTICE_SEEN, false)
        set(value) = prefs.edit { putBoolean(KEY_INITIAL_NOTICE_SEEN, value) }

    /**
     * 이 기능이 추가되기 전부터 사용하던 설치본에는 기존 환경설정 값이 남아 있다.
     * 기존 값이 하나라도 있으면 새 설치가 아닌 것으로 보고 안내를 다시 띄우지 않는다.
     * 아직 한 번도 실행하지 않은 설치본은 기존 값이 없으므로 첫 실행 안내를 정상 표시한다.
     */
    fun ensureInitialNoticeMigration() {
        if (prefs.contains(KEY_INITIAL_NOTICE_SEEN)) return
        val isExistingInstall = prefs.all.isNotEmpty()
        prefs.edit { putBoolean(KEY_INITIAL_NOTICE_SEEN, isExistingInstall) }
    }

    /** An absent preference is not evidence that the user intentionally restored the default. */
    internal val lastVerifiedMuteTarget: Boolean?
        get() = if (prefs.contains(KEY_SHOULD_MUTE_ON_BOOT)) shouldMuteOnBoot else null

    var showSetupGuide: Boolean
        get() = prefs.getBoolean(KEY_SHOW_SETUP_GUIDE, true)
        set(value) = prefs.edit { putBoolean(KEY_SHOW_SETUP_GUIDE, value) }

    var shouldMuteOnBoot: Boolean
        get() = prefs.getBoolean(KEY_SHOULD_MUTE_ON_BOOT, false)
        set(value) = prefs.edit { putBoolean(KEY_SHOULD_MUTE_ON_BOOT, value) }

    /** Only a verified operation can queue this optional, once-per-installation invitation. */
    internal fun recordCameraMuteSuccess(muted: Boolean) = synchronized(DONATION_PROMPT_LOCK) {
        val state = prefs.getString(KEY_DONATION_PROMPT_STATE, null)
        if (state != DONATION_PROMPT_SHOWN) {
            prefs.edit {
                if (muted) putString(KEY_DONATION_PROMPT_STATE, DONATION_PROMPT_PENDING)
                else remove(KEY_DONATION_PROMPT_STATE)
            }
        }
    }

    // Persist the claim before displaying it, so a new Activity/process cannot claim it again.
    // The KTX edit block discards the commit result required here.
    @SuppressLint("ApplySharedPref", "UseKtx")
    internal fun claimDonationPrompt(): Boolean = synchronized(DONATION_PROMPT_LOCK) {
        if (prefs.getString(KEY_DONATION_PROMPT_STATE, null) != DONATION_PROMPT_PENDING) false
        else prefs.edit().putString(KEY_DONATION_PROMPT_STATE, DONATION_PROMPT_SHOWN).commit()
    }

    internal fun registerDonationPromptListener(onChanged: () -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_DONATION_PROMPT_STATE || key == KEY_INITIAL_NOTICE_SEEN || key == null) onChanged()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return listener
    }

    internal fun unregisterDonationPromptListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    /**
     * 사용자 화면에서는 "소프트웨어 업데이트 후 상태 확인"으로 노출한다.
     * 기존 설치 사용자의 설정을 보존하기 위해 저장 키 이름은 그대로 유지한다.
     */
    var isSoftwareUpdateCheckEnabled: Boolean
        get() = prefs.getBoolean(KEY_SOFTWARE_UPDATE_CHECK, true)
        set(value) = prefs.edit { putBoolean(KEY_SOFTWARE_UPDATE_CHECK, value) }

    /**
     * 기존 설치 사용자의 기준값을 보존하기 위해 저장 키 이름은 그대로 유지한다.
     */
    var lastSoftwareFingerprint: String?
        get() = prefs.getString(KEY_LAST_SOFTWARE_FINGERPRINT, null)
        set(value) = prefs.edit { putString(KEY_LAST_SOFTWARE_FINGERPRINT, value) }

    /**
     * 업데이트 감지가 켜져 있는데 아직 기준값이 없다면 현재 빌드를 기준으로 저장한다.
     * 앱을 정상 실행한 시점에 호출해 다음 OS/One UI 업데이트부터 확실히 감지한다.
     */
    fun ensureSoftwareUpdateBaseline(currentFingerprint: String) {
        if (isSoftwareUpdateCheckEnabled && lastSoftwareFingerprint == null) {
            lastSoftwareFingerprint = currentFingerprint
        }
    }

    /**
     * 과거 버전은 성공한 ADB connect 포트 자체를 연동 이력의 간접 증거로 사용했다.
     * 이제 포트는 업데이트 때 안전하게 버릴 수 있도록 영구 연동 이력을 별도 키로 이전한다.
     */
    fun ensureAdbLinkageHistoryMigration(hasWritePermission: Boolean) {
        if (prefs.contains(KEY_HAS_ADB_LINKAGE_HISTORY)) return
        val explicitlyRevoked = prefs.getBoolean(KEY_PERMISSION_REVOKED_BY_USER, false)
        val legacyEvidence = !explicitlyRevoked && (
            prefs.getInt(KEY_LAST_CONNECT_PORT, -1) > 0 ||
                prefs.getBoolean(KEY_SHOULD_MUTE_ON_BOOT, false) ||
                hasWritePermission
            )
        prefs.edit { putBoolean(KEY_HAS_ADB_LINKAGE_HISTORY, legacyEvidence) }
    }

    var hasAdbLinkageHistory: Boolean
        get() = prefs.getBoolean(KEY_HAS_ADB_LINKAGE_HISTORY, false)
        set(value) = prefs.edit { putBoolean(KEY_HAS_ADB_LINKAGE_HISTORY, value) }

    var lastConnectPort: Int
        get() = prefs.getInt(KEY_LAST_CONNECT_PORT, -1)
        set(value) = prefs.edit {
            putInt(KEY_LAST_CONNECT_PORT, value)
            if (value in 1..65535) {
                putBoolean(KEY_HAS_ADB_LINKAGE_HISTORY, true)
            }
        }

    /**
     * 무선 ADB connect 포트는 무선 디버깅 재시작·재부팅·소프트웨어 업데이트 뒤 바뀔 수 있는
     * 임시 값이다. 사용자 설정과 권한 연동 이력은 유지하면서 현재 세션의 연결 흔적만 폐기한다.
     */
    fun clearTransientAdbConnectionState() {
        prefs.edit { remove(KEY_LAST_CONNECT_PORT) }
    }

    var isPermissionRevokedByUser: Boolean
        get() = prefs.getBoolean(KEY_PERMISSION_REVOKED_BY_USER, false)
        set(value) = prefs.edit {
            putBoolean(KEY_PERMISSION_REVOKED_BY_USER, value)
            if (value) {
                putBoolean(KEY_HAS_ADB_LINKAGE_HISTORY, false)
            }
        }

    /**
     * 마지막 1회 설정 실패 안내 상태. 성공하거나 사용자가 다시 시작하면 비운다.
     */
    var lastSetupIssue: SetupIssue?
        get() = prefs.getString(KEY_LAST_SETUP_ISSUE, null)?.let { stored ->
            runCatching { SetupIssue.valueOf(stored) }.getOrNull()
        }
        set(value) = synchronized(PAIRING_SETUP_LOCK) {
            val legacyAuthenticated = lastSetupIssue == SetupIssue.CAMERA_APPLY &&
                !prefs.contains(KEY_PAIRING_AUTHENTICATED) &&
                pendingPairingSetup()?.authenticated == true
            prefs.edit {
                // Older installs kept successful code authentication in the error field.
                // Preserve it in the same edit that replaces or clears that error.
                if (legacyAuthenticated) putBoolean(KEY_PAIRING_AUTHENTICATED, true)
                if (value == null) remove(KEY_LAST_SETUP_ISSUE)
                else putString(KEY_LAST_SETUP_ISSUE, value.name)
            }
        }

    internal fun registerPairingSetupListener(
        onChanged: () -> Unit
    ): SharedPreferences.OnSharedPreferenceChangeListener {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                KEY_PAIRING_SETUP_REVISION, KEY_PAIRING_RESET_IDENTITY, KEY_PAIRING_AUTHENTICATED,
                KEY_LAST_SETUP_ISSUE, KEY_SHOULD_MUTE_ON_BOOT, null -> onChanged()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return listener
    }

    internal fun unregisterPairingSetupListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    internal data class PairingSetupRequest(
        val revision: Long,
        val targetMuted: Boolean,
        val resetIdentity: Boolean,
        val authenticated: Boolean = false,
        val reconnecting: Boolean = false
    )

    internal val pairingSetupRevision: Long
        get() = prefs.getLong(KEY_PAIRING_SETUP_REVISION, 0)

    /** A replacement request and a local write from its predecessor must never interleave. */
    internal fun withCurrentPairingSetup(revision: Long, action: () -> Unit = {}) {
        synchronized(PAIRING_SETUP_LOCK) {
            if (pairingSetupRevision != revision) {
                throw CancellationException("Setup request superseded")
            }
            action()
        }
    }

    // Capture the wording before this session can write its own connection history.
    internal val hasPreviousPairing: Boolean
        get() = hasAdbLinkageHistory || lastVerifiedMuteTarget != null || lastConnectPort > 0

    internal fun pendingPairingSetup(): PairingSetupRequest? = synchronized(PAIRING_SETUP_LOCK) {
        pendingPairingTarget?.let {
            val resetIdentity = prefs.getBoolean(KEY_PAIRING_RESET_IDENTITY, false)
            // v1.6.3 and earlier stored apply failure as the only evidence of completed pairing.
            val authenticated = !resetIdentity && prefs.getBoolean(
                KEY_PAIRING_AUTHENTICATED, lastSetupIssue == SetupIssue.CAMERA_APPLY
            )
            val reconnecting = prefs.getBoolean(KEY_PAIRING_RECONNECTING, hasPreviousPairing)
            PairingSetupRequest(pairingSetupRevision, it, resetIdentity, authenticated, reconnecting)
        }
    }

    internal fun beginPairingSetup(
        targetMuted: Boolean,
        resetIdentity: Boolean = false,
        alreadyLinked: Boolean = false
    ): PairingSetupRequest =
        synchronized(PAIRING_SETUP_LOCK) {
            val revision = pairingSetupRevision + 1
            val reconnecting = alreadyLinked || hasPreviousPairing || pendingPairingSetup()?.authenticated == true
            prefs.edit {
                putLong(KEY_PAIRING_SETUP_REVISION, revision)
                putBoolean(KEY_PENDING_PAIRING_TARGET, targetMuted)
                putBoolean(KEY_PAIRING_RESET_IDENTITY, resetIdentity)
                putBoolean(KEY_PAIRING_RECONNECTING, reconnecting)
                putBoolean(KEY_PAIRING_AUTHENTICATED, false)
                remove(KEY_LAST_SETUP_ISSUE)
            }
            PairingSetupRequest(revision, targetMuted, resetIdentity, reconnecting = reconnecting)
        }

    internal fun pairingIdentityReset(revision: Long) = synchronized(PAIRING_SETUP_LOCK) {
        if (pairingSetupRevision == revision) prefs.edit { remove(KEY_PAIRING_RESET_IDENTITY) }
    }

    /** Called on IO before starting apply, so a killed process can recover the same request. */
    // The KTX edit block discards the commit result required here.
    @SuppressLint("ApplySharedPref", "UseKtx")
    internal fun recordPairingAuthenticated(revision: Long) = withCurrentPairingSetup(revision) {
        if (pendingPairingTarget == null || prefs.getBoolean(KEY_PAIRING_RESET_IDENTITY, false)) {
            throw CancellationException("No current setup eligible for apply")
        }
        if (prefs.getBoolean(KEY_PAIRING_AUTHENTICATED, false)) return@withCurrentPairingSetup
        val hadSavedState = prefs.contains(KEY_PAIRING_AUTHENTICATED)
        if (!prefs.edit().putBoolean(KEY_PAIRING_AUTHENTICATED, true).commit()) {
            // A failed commit may still have changed the in-memory preferences.
            prefs.edit {
                if (hadSavedState) putBoolean(KEY_PAIRING_AUTHENTICATED, false)
                else remove(KEY_PAIRING_AUTHENTICATED)
            }
            throw IOException("Unable to persist successful pairing")
        }
    }

    internal fun invalidatePairingAuthentication() = synchronized(PAIRING_SETUP_LOCK) {
        prefs.edit {
            putLong(KEY_PAIRING_SETUP_REVISION, pairingSetupRevision + 1)
            putBoolean(KEY_PAIRING_AUTHENTICATED, false)
            if (lastSetupIssue == SetupIssue.CAMERA_APPLY) remove(KEY_LAST_SETUP_ISSUE)
        }
    }

    internal fun finishPairingSetup(revision: Long) = synchronized(PAIRING_SETUP_LOCK) {
        if (pairingSetupRevision == revision) prefs.edit { clearPairingSetup(revision) }
    }

    /** Persist verified camera state and retire only the setup request this operation superseded. */
    internal fun recordVerifiedCameraTarget(muted: Boolean, supersededRevision: Long) =
        synchronized(PAIRING_SETUP_LOCK) {
            prefs.edit {
                putBoolean(KEY_SHOULD_MUTE_ON_BOOT, muted)
                if (pairingSetupRevision == supersededRevision) clearPairingSetup(supersededRevision)
            }
        }

    private fun SharedPreferences.Editor.clearPairingSetup(revision: Long) {
        putLong(KEY_PAIRING_SETUP_REVISION, revision + 1)
        remove(KEY_PENDING_PAIRING_TARGET)
        remove(KEY_PAIRING_RESET_IDENTITY)
        remove(KEY_PAIRING_RECONNECTING)
        remove(KEY_PAIRING_AUTHENTICATED)
        remove(KEY_LAST_SETUP_ISSUE)
    }

    /** Pending setup intent survives permission/settings round trips and apply recovery. */
    var pendingPairingTarget: Boolean?
        get() = if (prefs.contains(KEY_PENDING_PAIRING_TARGET)) prefs.getBoolean(KEY_PENDING_PAIRING_TARGET, true) else null
        set(value) {
            if (value == null) finishPairingSetup(pairingSetupRevision)
            else beginPairingSetup(value)
        }

    var isAppLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_LOCK_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_APP_LOCK_ENABLED, value) }

    fun registerAppLockChangeListener(
        onChanged: (Boolean) -> Unit
    ): SharedPreferences.OnSharedPreferenceChangeListener {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_APP_LOCK_ENABLED) {
                onChanged(isAppLockEnabled)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return listener
    }

    fun unregisterAppLockChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener
    ) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        private const val PREF_NAME = "galaxy_camera_mute_prefs"
        private const val KEY_SHOULD_MUTE_ON_BOOT = "should_mute_on_boot"
        private const val KEY_INITIAL_NOTICE_SEEN = "initial_notice_seen"
        private const val KEY_DONATION_PROMPT_STATE = "donation_prompt_state"
        private const val DONATION_PROMPT_PENDING = "pending"
        private const val DONATION_PROMPT_SHOWN = "shown"
        private val DONATION_PROMPT_LOCK = Any()

        // Legacy key strings intentionally kept for migration compatibility.
        private const val KEY_SHOW_SETUP_GUIDE = "show_setup_guide"
        private const val KEY_SOFTWARE_UPDATE_CHECK = "firmware_update_check"
        private const val KEY_LAST_SOFTWARE_FINGERPRINT = "last_firmware_fingerprint"

        private const val KEY_LAST_CONNECT_PORT = "last_connect_port"
        private const val KEY_HAS_ADB_LINKAGE_HISTORY = "has_adb_linkage_history"
        private const val KEY_PERMISSION_REVOKED_BY_USER = "permission_revoked_by_user"
        private const val KEY_LAST_SETUP_ISSUE = "last_setup_issue"
        private const val KEY_PENDING_PAIRING_TARGET = "pending_pairing_target"
        private const val KEY_PAIRING_SETUP_REVISION = "pairing_setup_revision"
        private const val KEY_PAIRING_RECONNECTING = "pairing_reconnecting"
        private const val KEY_PAIRING_RESET_IDENTITY = "pairing_reset_identity"
        private const val KEY_PAIRING_AUTHENTICATED = "pairing_authenticated"
        private val PAIRING_SETUP_LOCK = Any()
        private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
        private const val KEY_APP_UPDATE_NOTIFICATIONS = "app_update_notifications"
        private const val KEY_NOTIFIED_UPDATE = "notified_update_tag"
        private const val KEY_DISMISSED_UPDATE = "dismissed_update_tag"
        private const val KEY_APP_THEME_MODE = "app_theme_mode"
        @Volatile
        private var INSTANCE: PreferencesRepository? = null

        fun getInstance(context: Context): PreferencesRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PreferencesRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}

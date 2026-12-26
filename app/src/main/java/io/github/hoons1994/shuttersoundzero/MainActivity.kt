package io.github.hoons1994.shuttersoundzero

import android.content.Context
import io.github.hoons1994.shuttersoundzero.data.applyLegacyLanguage
import android.Manifest
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import io.github.hoons1994.shuttersoundzero.core.CscMuteManager
import io.github.hoons1994.shuttersoundzero.core.adb.LocalNetworkAccess
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.security.AppLockAuthenticator
import io.github.hoons1994.shuttersoundzero.security.AppLockSession
import io.github.hoons1994.shuttersoundzero.ui.AppTheme
import io.github.hoons1994.shuttersoundzero.ui.lock.AppLockScreen
import io.github.hoons1994.shuttersoundzero.ui.onboarding.FirstRunNoticeDialog
import io.github.hoons1994.shuttersoundzero.ui.main.MainScreenViewModel
import io.github.hoons1994.shuttersoundzero.ui.settings.CameraSettingsOperationViewModel
import io.github.hoons1994.shuttersoundzero.update.AppUpdateNotifications

class MainActivity : ComponentActivity() {

    companion object {
        const val ACTION_SETUP_GUIDE = "io.github.hoons1994.shuttersoundzero.action.SETUP_GUIDE"
    }

    private val mainScreenViewModel: MainScreenViewModel by viewModels()
    private val cameraSettingsViewModel: CameraSettingsOperationViewModel by viewModels()

    // This exported launcher accepts no ViewModel defaults from external Intents.
    // Keep framework-restored saved state while excluding caller-supplied extras.
    private val activityViewModelFactory by lazy { SavedStateViewModelFactory(application, this, null) }
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = activityViewModelFactory
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras(super.defaultViewModelCreationExtras).apply {
            this[DEFAULT_ARGS_KEY] = Bundle.EMPTY
        }

    private lateinit var prefs: PreferencesRepository
    private var appLockPreferenceListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var isAppUnlocked by mutableStateOf(true)
    private var authenticationInProgress = false
    private var authenticationRequest: AppLockAuthenticator.AuthenticationRequest? = null
    private var autoPromptPending = false
    private var pendingRuntimePermission: String? = null
    private var localNetworkPermissionRequestedThisSession = false
    private var unlockErrorMessage by mutableStateOf<String?>(null)
    private var showInitialNotice by mutableStateOf(false)
    private var setupGuideRequested by mutableStateOf(false)

    private val runtimePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val permission = pendingRuntimePermission
            pendingRuntimePermission = null
            if (permission == Manifest.permission.POST_NOTIFICATIONS) {
                requestLocalNetworkPermissionForExistingLinkageIfNeeded()
            } else if (permission == LocalNetworkAccess.PERMISSION &&
                result[permission] == false && !LocalNetworkAccess.isGranted(this)
            ) {
                android.widget.Toast.makeText(
                    this,
                    getString(R.string.main_local_network_reapply_prompt),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        applyLegacyLanguage()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupGuideRequested = savedInstanceState?.getBoolean("setupGuideRequested") ?:
            (intent?.action == ACTION_SETUP_GUIDE)
        pendingRuntimePermission = savedInstanceState?.getString("pendingRuntimePermission")
        localNetworkPermissionRequestedThisSession =
            savedInstanceState?.getBoolean("localNetworkPermissionRequestedThisSession") ?: false

        prefs = PreferencesRepository.getInstance(this)
        appLockPreferenceListener = prefs.registerAppLockChangeListener {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    updateWindowSecurity()
                }
            }
        }
        prefs.ensureInitialNoticeMigration()
        AppUpdateNotifications.scheduleIfEnabled(this)
        showInitialNotice = !prefs.hasSeenInitialNotice
        prefs.ensureSoftwareUpdateBaseline(Build.FINGERPRINT)
        isAppUnlocked = !prefs.isAppLockEnabled || AppLockSession.isUnlocked
        autoPromptPending = prefs.isAppLockEnabled && !isAppUnlocked
        updateWindowSecurity()

        // 삼성 갤럭시 기기 여부 확인 - 갤럭시가 아닌 기기일 경우 안내 토스트 표시
        if (!CscMuteManager.isSamsungDevice()) {
            android.widget.Toast.makeText(
                this,
                getString(R.string.main_non_samsung_device_warning),
                android.widget.Toast.LENGTH_LONG
            ).show()
        }

        if (!prefs.isAppLockEnabled && !showInitialNotice) {
            requestRuntimePermissionsIfNeeded()
        }

        enableEdgeToEdge()
        setContent {
            AppTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (prefs.isAppLockEnabled && !isAppUnlocked) {
                        AppLockScreen(
                            onUnlockClick = ::requestAppUnlock,
                            onExitClick = ::finishAndRemoveTask,
                            errorMessage = unlockErrorMessage
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxSize()) {
                            MainNavigation(
                                mainScreenViewModel, cameraSettingsViewModel,
                                setupGuideRequested = setupGuideRequested && !showInitialNotice,
                                onSetupGuideHandled = { setupGuideRequested = false }
                            )
                            if (showInitialNotice) {
                                FirstRunNoticeDialog(
                                    onConfirm = { finishInitialNotice(startSetup = true) },
                                    onLater = { finishInitialNotice(startSetup = false) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun finishInitialNotice(startSetup: Boolean) {
        prefs.hasSeenInitialNotice = true
        showInitialNotice = false
        // The pairing flow requests permissions when needed, after the prerequisites.
        setupGuideRequested = startSetup
    }

    override fun onResume() {
        super.onResume()
        updateWindowSecurity()
        if (::prefs.isInitialized && prefs.isAppLockEnabled &&
            !AppLockSession.isUnlocked && !AppLockAuthenticator.isAuthenticating(this)
        ) {
            isAppUnlocked = false
            autoPromptPending = true
        }
        if (
            ::prefs.isInitialized &&
            autoPromptPending &&
            prefs.isAppLockEnabled &&
            !isAppUnlocked &&
            !authenticationInProgress &&
            !AppLockAuthenticator.isAuthenticating(this)
        ) {
            autoPromptPending = false
            window.decorView.post {
                if (!isFinishing && !isDestroyed &&
                    lifecycle.currentState == Lifecycle.State.RESUMED &&
                    prefs.isAppLockEnabled && !isAppUnlocked
                ) {
                    requestAppUnlock()
                }
            }
        }

        if (
            ::prefs.isInitialized &&
            (!prefs.isAppLockEnabled || isAppUnlocked) &&
            !authenticationInProgress &&
            !AppLockAuthenticator.isAuthenticating(this)
        ) {
            mainScreenViewModel.resumeCameraMuteAfterWirelessSettings()
            mainScreenViewModel.resumeAfterPermissionSettings(this)
            cameraSettingsViewModel.resumePermissionRecovery()
            requestLocalNetworkPermissionForExistingLinkageIfNeeded()
        }
    }

    override fun onPause() {
        // 앱 잠금이 방금 켜진 경우에도 최근 앱 스냅샷을 만들기 전에 FLAG_SECURE를 반영한다.
        updateWindowSecurity()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("setupGuideRequested", setupGuideRequested)
        outState.putString("pendingRuntimePermission", pendingRuntimePermission)
        outState.putBoolean("localNetworkPermissionRequestedThisSession", localNetworkPermissionRequestedThisSession)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        if (
            ::prefs.isInitialized &&
            prefs.isAppLockEnabled &&
            !isChangingConfigurations
        ) {
            AppLockSession.lock()
            // Keep a settings prompt's owner composed while the system credential UI is open.
            // Its success callback is deferred until RESUMED; the global session stays locked.
            if (!AppLockAuthenticator.isAuthenticating(this)) {
                isAppUnlocked = false
                autoPromptPending = true
                unlockErrorMessage = null
            }
        }
        super.onStop()
    }

    override fun onDestroy() {
        authenticationRequest?.cancel()
        authenticationRequest = null
        if (::prefs.isInitialized) {
            appLockPreferenceListener?.let(prefs::unregisterAppLockChangeListener)
        }
        appLockPreferenceListener = null
        super.onDestroy()
    }

    private fun requestAppUnlock() {
        if (isFinishing || isDestroyed || lifecycle.currentState != Lifecycle.State.RESUMED) return
        if (!prefs.isAppLockEnabled) {
            AppLockSession.unlock()
            isAppUnlocked = true
            return
        }
        if (authenticationInProgress || AppLockAuthenticator.isAuthenticating(this)) return

        unlockErrorMessage = null
        if (!AppLockAuthenticator.canAuthenticate(this)) {
            unlockErrorMessage = getString(R.string.app_lock_unconfigured_message)
            return
        }

        authenticationInProgress = true
        authenticationRequest = AppLockAuthenticator.authenticate(
            activity = this,
            title = getString(R.string.app_lock_prompt_title),
            subtitle = getString(R.string.app_lock_prompt_subtitle),
            onSuccess = {
                authenticationInProgress = false
                autoPromptPending = false
                unlockErrorMessage = null
                AppLockSession.unlock()
                isAppUnlocked = true
                mainScreenViewModel.resumeCameraMuteAfterWirelessSettings()
                mainScreenViewModel.resumeAfterPermissionSettings(this)
                cameraSettingsViewModel.resumePermissionRecovery()
                if (!showInitialNotice) {
                    requestRuntimePermissionsIfNeeded()
                }
            },
            onCancelled = {
                authenticationInProgress = false
            },
            onError = {
                authenticationInProgress = false
                unlockErrorMessage = getString(R.string.app_lock_authentication_unavailable)
            }
        )
    }

    private fun requestRuntimePermissionsIfNeeded() {
        if (pendingRuntimePermission != null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            launchRuntimePermission(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            requestLocalNetworkPermissionForExistingLinkageIfNeeded()
        }
    }

    private fun requestLocalNetworkPermissionForExistingLinkageIfNeeded() {
        if (
            !::prefs.isInitialized ||
            showInitialNotice ||
            (prefs.isAppLockEnabled && !isAppUnlocked) ||
            pendingRuntimePermission != null ||
            localNetworkPermissionRequestedThisSession
        ) {
            return
        }

        val permissionGranted = LocalNetworkAccess.isGranted(this)
        val shouldRequest = LocalNetworkAccess.shouldRequestForExistingLinkage(
            sdkInt = Build.VERSION.SDK_INT,
            linkageExpected = CscMuteManager.hasWritePermission(this),
            permissionRevokedByUser = prefs.isPermissionRevokedByUser,
            permissionGranted = permissionGranted
        )
        if (!shouldRequest) return

        localNetworkPermissionRequestedThisSession = true
        launchRuntimePermission(LocalNetworkAccess.PERMISSION)
    }

    private fun launchRuntimePermission(permission: String) {
        pendingRuntimePermission = permission
        runtimePermissionLauncher.launch(arrayOf(permission))
    }

    private fun updateWindowSecurity() {
        if (!::prefs.isInitialized) return
        if (prefs.isAppLockEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

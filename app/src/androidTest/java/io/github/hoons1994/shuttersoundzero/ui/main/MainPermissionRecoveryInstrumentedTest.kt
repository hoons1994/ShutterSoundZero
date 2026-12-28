package io.github.hoons1994.shuttersoundzero.ui.main

import io.github.hoons1994.shuttersoundzero.testing.targetString
import io.github.hoons1994.shuttersoundzero.R
import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hoons1994.shuttersoundzero.camera.CameraSettingsRepository
import io.github.hoons1994.shuttersoundzero.camera.ChangeCameraMute
import io.github.hoons1994.shuttersoundzero.core.CscMuteManager
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Real home/VM callbacks with simulated OS results; never starts pairing or system Settings. */
class MainPermissionRecoveryInstrumentedTest {
    @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val application: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: PreferencesRepository
    private lateinit var viewModel: MainScreenViewModel
    private lateinit var registry: RecordingRegistry
    private lateinit var context: RecordingContext
    private val setupGuideRequested = androidx.compose.runtime.mutableStateOf(false)

    private var permissionGranted = false
    private var notificationsEnabled = true
    private var wirelessEnabled: Boolean? = true
    private var developerEnabled = true
    private val appliedTargets = mutableListOf<Boolean>()
    private var originalCsc: String? = null
    private var originalPreferences: Map<String, *> = emptyMap<String, Any>()
    private var hadWritePermission = false
    private var prepared = false

    @Before fun prepareExistingLinkage() {
        assumeTrue("System settings changes are limited to an emulator",
            Build.FINGERPRINT.startsWith("generic") || Build.FINGERPRINT.startsWith("google/sdk_gphone") ||
                Build.MODEL.contains("sdk_gphone"))
        hadWritePermission = CscMuteManager.hasWritePermission(application)
        originalCsc = Settings.System.getString(application.contentResolver, CscMuteManager.CSC_KEY)
        assumeTrue("Original CSC must be restorable", originalCsc == null || originalCsc?.toIntOrNull() != null)
        originalPreferences = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).all.toMap()
        prepared = true
        shell("pm grant ${application.packageName} android.permission.WRITE_SECURE_SETTINGS")
        shell("settings put system ${CscMuteManager.CSC_KEY} 1")
        assertTrue(CscMuteManager.hasWritePermission(application))
        prefs = PreferencesRepository.getInstance(application)
        prefs.isPermissionRevokedByUser = false
        prefs.lastConnectPort = 43210
        prefs.lastSetupIssue = SetupIssue.CAMERA_APPLY
        context = RecordingContext(composeTestRule.activity)
        registry = RecordingRegistry(composeTestRule.activity)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            viewModel = MainScreenViewModel(
                application,
                ChangeCameraMute(
                    apply = { it, _ -> appliedTargets += it; Result.success(Unit) },
                    verify = { true },
                    disableWirelessDebugging = { Result.success(Unit) }
                ),
                CameraSettingsRepository(application) { _, _ -> error("Must not start a new ADB/pairing flow") },
                isSamsungDevice = { true },
                localNetworkGranted = { permissionGranted },
                notificationsEnabled = { notificationsEnabled },
                wirelessDebuggingState = { wirelessEnabled },
                developerOptionsState = { developerEnabled },
                wifiConnected = { true },
                savedStateHandle = SavedStateHandle()
            )
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalContext provides context,
                LocalActivityResultRegistryOwner provides owner
            ) {
                MainScreen(
                    viewModel = viewModel,
                    setupGuideRequested = setupGuideRequested.value,
                    onSetupGuideHandled = { setupGuideRequested.value = false }
                )
            }
        }
    }

    @After fun restoreOriginalState() {
        if (!prepared) return
        if (originalCsc == null) shell("settings delete system ${CscMuteManager.CSC_KEY}")
        else shell("settings put system ${CscMuteManager.CSC_KEY} ${originalCsc!!.toInt()}")
        val editor = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear()
        originalPreferences.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        assertTrue(editor.commit())
        if (!hadWritePermission) shell("pm revoke ${application.packageName} android.permission.WRITE_SECURE_SETTINGS")
    }

    @Test fun verifiedRestoreUpdatesHomeWithoutRestartingOrChangingTheCamera() {
        composeTestRule.runOnIdle {
            prefs.shouldMuteOnBoot = true
            viewModel.refreshState()
        }
        composeTestRule.onNodeWithText(targetString(R.string.home_reapply_needed)).assertExists()
        composeTestRule.runOnIdle {
            prefs.recordVerifiedCameraTarget(false, prefs.pairingSetupRevision)
        }
        composeTestRule.onNodeWithText(targetString(R.string.home_restored)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.home_reapply_needed)).assertDoesNotExist()
        composeTestRule.runOnIdle {
            prefs.shouldMuteOnBoot = true
            assertTrue(appliedTargets.isEmpty())
        }
        composeTestRule.onNodeWithText(targetString(R.string.home_reapply_needed)).assertExists()
    }

    @Test fun failedPairingRestoreKeepsItsIssueUntilTheRestoreTargetIsObserved() {
        shell("settings put system ${CscMuteManager.CSC_KEY} 0")
        composeTestRule.runOnIdle {
            prefs.pendingPairingTarget = false
            prefs.lastSetupIssue = SetupIssue.CAMERA_APPLY
            viewModel.refreshState()
            assertEquals(SetupIssue.CAMERA_APPLY, prefs.lastSetupIssue)
            assertEquals(SetupIssue.CAMERA_APPLY, viewModel.uiState.value.setupIssue)
            assertTrue(appliedTargets.isEmpty())
        }

        shell("settings put system ${CscMuteManager.CSC_KEY} 1")
        composeTestRule.runOnIdle {
            viewModel.refreshState()
            assertNull(prefs.lastSetupIssue)
            assertNull(viewModel.uiState.value.setupIssue)
            assertEquals(false, prefs.pendingPairingTarget)
            assertTrue(appliedTargets.isEmpty())
        }
    }

    @Test fun existingPermissionReapplyOpensAppSettingsAndResumesWithoutAnotherCode() {
        beginReapply()
        assertPermissionRepairAvailable()
        openPermissionSettings()
        assertEquals(43210, prefs.lastConnectPort)
        assertEquals(SetupIssue.CAMERA_APPLY, prefs.lastSetupIssue)
        assertTrue(appliedTargets.isEmpty())

        permissionGranted = true
        returnFromPermissionSettings()
        composeTestRule.runOnIdle {
            assertEquals(listOf(true), appliedTargets)
            assertEquals(43210, prefs.lastConnectPort)
            assertEquals(0, context.serviceStarts)
            assertFalse(viewModel.uiState.value.infoMessage?.let(::targetString).orEmpty().contains(targetString(R.string.pairing_action_enter_code)))
        }
    }

    @Test fun permanentDenialCanReopenSettingsAndResumeTheOriginalRestoreOnlyOnce() {
        beginRestore()
        openPermissionSettings()
        returnFromPermissionSettings()
        assertPermissionRepairAvailable()
        composeTestRule.runOnIdle {
            assertEquals(false, viewModel.uiState.value.pendingCameraMuteTarget)
            assertTrue(appliedTargets.isEmpty())
        }

        openPermissionSettings()
        assertEquals(2, registry.intents.size)
        permissionGranted = true
        returnFromPermissionSettings()
        returnFromPermissionSettings() // An already-consumed result must not repeat the operation.
        composeTestRule.runOnIdle {
            assertEquals(listOf(false), appliedTargets)
            assertEquals(43210, prefs.lastConnectPort)
            assertEquals(0, context.serviceStarts)
        }
    }

    @Test fun restoreGoalSurvivesPermissionRepairWhenWirelessDebuggingAlsoNeedsEnabling() {
        beginRestore()
        openPermissionSettings()
        permissionGranted = true
        wirelessEnabled = false
        returnFromPermissionSettings()
        composeTestRule.onNodeWithText(targetString(R.string.guide_wireless_title)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.wireless_enable)).performClick()
        assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, context.settingsIntents.single().action)
        wirelessEnabled = true
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeTestRule.runOnIdle { assertTrue(appliedTargets.isEmpty()) }
        confirmGuide(R.string.restore_action)
        composeTestRule.runOnIdle {
            assertEquals(listOf(false), appliedTargets)
            assertEquals(0, context.serviceStarts)
        }
    }

    @Test fun unavailablePermissionSettingsKeepsTheRestoreRecoveryAction() {
        beginRestore()
        registry.failNextLaunch = true
        composeTestRule.onNodeWithText(targetString(R.string.pairing_action_permission_settings)).performClick()
        assertPermissionRepairAvailable()
        composeTestRule.runOnIdle {
            assertEquals(false, viewModel.uiState.value.pendingCameraMuteTarget)
            assertTrue(appliedTargets.isEmpty())
        }
        openPermissionSettings()
        permissionGranted = true
        returnFromPermissionSettings()
        composeTestRule.runOnIdle { assertEquals(listOf(false), appliedTargets) }
    }

    @Test fun revokedLinkageDoesNotResumeSavedCameraActionEvenWithOsPermission() {
        composeTestRule.runOnIdle {
            permissionGranted = true
            viewModel.prepareAfterPermissionSettings(cameraTarget = true)
            prefs.isPermissionRevokedByUser = true
            assertTrue(CscMuteManager.hasWritePermission(application))
            viewModel.resumeAfterPermissionSettings(context)
            assertTrue(appliedTargets.isEmpty())
            assertEquals(R.string.main_write_secure_settings_required, viewModel.uiState.value.errorMessage)
            prefs.isPermissionRevokedByUser = false
            viewModel.resumeAfterPermissionSettings(context)
            assertTrue(appliedTargets.isEmpty())
        }
    }

    @Test fun newManualRequestCancelsTheOlderPermissionSettingsRequest() {
        beginReapply()
        openPermissionSettings()
        permissionGranted = true
        composeTestRule.runOnIdle { viewModel.toggleCscMute(false) }
        returnFromPermissionSettings()
        composeTestRule.runOnIdle { assertEquals(listOf(false), appliedTargets) }
    }

    @Test fun blockedNotificationsOnNetworkReturnOpenSettingsOnceWithoutStartingPairing() {
        composeTestRule.runOnIdle {
            val pending = prefs.beginPairingSetup(false, resetIdentity = true)
            prefs.lastSetupIssue = SetupIssue.LOCAL_NETWORK_PERMISSION
            viewModel.prepareAfterPermissionSettings(resumePairing = true)
            permissionGranted = true
            notificationsEnabled = false
            viewModel.resumeAfterPermissionSettings(context)
            notificationsEnabled = true
            viewModel.resumeAfterPermissionSettings(context)
            assertEquals(0, context.serviceStarts)
            assertEquals(pending, prefs.pendingPairingSetup())
            assertNull(prefs.lastSetupIssue)
            assertTrue(context.settingsIntents.single().action in setOf(
                Settings.ACTION_APP_NOTIFICATION_SETTINGS, Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
            ))
        }
    }

    @Test fun pairingPermissionReturnKeepsItsOriginalRestoreTargetAndRunsOnce() {
        composeTestRule.runOnIdle {
            prefs.beginPairingSetup(false, resetIdentity = true)
            viewModel.prepareAfterPermissionSettings(resumePairing = true)
            permissionGranted = true
            viewModel.resumeAfterPermissionSettings(context)
            viewModel.resumeAfterPermissionSettings(context)
            assertEquals(false, prefs.pendingPairingTarget)
            assertEquals(1, context.serviceStarts)
            assertEquals(1, context.settingsIntents.size)
            assertTrue(requireNotNull(context.lastServiceIntent).getBooleanExtra("reset_identity", false))
        }
    }

    @Test fun supersededPermissionReturnCannotStartAnOlderIdentityReset() {
        composeTestRule.runOnIdle {
            prefs.beginPairingSetup(false, resetIdentity = true)
            viewModel.prepareAfterPermissionSettings(resumePairing = true)
            prefs.beginPairingSetup(true)
            permissionGranted = true
            viewModel.resumeAfterPermissionSettings(context)
            assertEquals(0, context.serviceStarts)
            assertEquals(true, prefs.pendingPairingTarget)
        }
    }

    @Test fun pairingPermissionDenialConsumesTheRequestWithoutStartingPairing() {
        composeTestRule.runOnIdle {
            prefs.pendingPairingTarget = false
            viewModel.prepareAfterPermissionSettings(resumePairing = true)
            viewModel.resumeAfterPermissionSettings(context)
            assertEquals(SetupIssue.LOCAL_NETWORK_PERMISSION, viewModel.uiState.value.setupIssue)
            permissionGranted = true
            viewModel.resumeAfterPermissionSettings(context)
            assertEquals(0, context.serviceStarts)
            assertEquals(false, prefs.pendingPairingTarget)
        }
    }

    @Test fun legacyRestoreShowsApplyFailureLiveAndResumesAfterPermissionDenial() {
        composeTestRule.runOnIdle {
            // Model a restored v1.6.3 request with no explicit authentication key.
            val stored = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            assertTrue(stored.edit()
                .putBoolean("pending_pairing_target", false)
                .putString("last_setup_issue", SetupIssue.PAIRING_CONNECTION.name)
                .remove("pairing_authenticated")
                .remove("pairing_reset_identity")
                .commit())
            prefs.lastSetupIssue = SetupIssue.CAMERA_APPLY
            assertEquals(SetupIssue.CAMERA_APPLY, viewModel.uiState.value.setupIssue)
            assertFalse(stored.contains("pairing_authenticated"))

            viewModel.prepareAfterPermissionSettings(resumePairing = true)
            viewModel.resumeAfterPermissionSettings(context)
            assertEquals(SetupIssue.LOCAL_NETWORK_PERMISSION, viewModel.uiState.value.setupIssue)
            assertTrue(viewModel.uiState.value.pendingPairingAuthenticated)
            assertEquals(0, context.serviceStarts)
            notificationsEnabled = false
        }
        composeTestRule.onNodeWithText(targetString(R.string.pairing_action_retry_apply)).assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.setup_allow_network)).assertExists()

        composeTestRule.runOnIdle {
            viewModel.prepareAfterPermissionSettings(resumePairing = true)
            permissionGranted = true
            viewModel.resumeAfterPermissionSettings(context)
            assertEquals(1, context.serviceStarts)
            val intent = requireNotNull(context.lastServiceIntent)
            assertFalse(intent.getBooleanExtra("target_muted", true))
            assertFalse(intent.getBooleanExtra("reset_identity", true))
            assertEquals(R.string.pairing_help_connection_retry, viewModel.uiState.value.infoMessage)
        }
    }

    @Test fun explicitRestoreCanProbeAnUnreadableWirelessSetting() {
        permissionGranted = true
        wirelessEnabled = null
        composeTestRule.runOnIdle { viewModel.toggleCscMute(false) }
        composeTestRule.runOnIdle { assertEquals(listOf(false), appliedTargets) }
    }

    @Test fun confirmedIdentityRecoveryKeepsRestoreTargetAndDoesNotResumeOldApply() {
        composeTestRule.runOnIdle {
            prefs.lastSetupIssue = SetupIssue.CAMERA_APPLY
            viewModel.startNotificationPairing(context, targetMuted = false, resetIdentity = true)
            assertEquals(1, context.serviceStarts)
            val intent = requireNotNull(context.lastServiceIntent)
            assertTrue(intent.getBooleanExtra("reset_identity", false))
            assertFalse(intent.getBooleanExtra("target_muted", true))
            assertFalse(requireNotNull(prefs.pendingPairingSetup()).authenticated)
            assertEquals(false, prefs.pendingPairingTarget)
        }
    }

    @Test fun ordinaryApplyRetryNeverRequestsIdentityReset() {
        composeTestRule.runOnIdle {
            val request = prefs.beginPairingSetup(false)
            prefs.recordPairingAuthenticated(request.revision)
            prefs.lastSetupIssue = SetupIssue.LOCAL_NETWORK_PERMISSION
            viewModel.startNotificationPairing(context, targetMuted = false)
            val intent = requireNotNull(context.lastServiceIntent)
            assertFalse(intent.getBooleanExtra("reset_identity", true))
            assertEquals(request.revision, intent.getLongExtra("setup_revision", -1L))
            assertTrue(requireNotNull(prefs.pendingPairingSetup()).authenticated)
            assertEquals(R.string.pairing_help_connection_retry, viewModel.uiState.value.infoMessage)
        }
    }

    @Test fun invalidatedAuthenticationRequiresCodeWithoutChangingTheRestoreGoal() {
        composeTestRule.runOnIdle {
            val request = prefs.beginPairingSetup(false)
            prefs.recordPairingAuthenticated(request.revision)
            prefs.lastSetupIssue = SetupIssue.CAMERA_APPLY
            prefs.invalidatePairingAuthentication()

            viewModel.startNotificationPairing(context)

            val intent = requireNotNull(context.lastServiceIntent)
            assertFalse(intent.getBooleanExtra("target_muted", true))
            assertFalse(requireNotNull(prefs.pendingPairingSetup()).authenticated)
            assertEquals(R.string.main_pairing_code_entry_guidance, viewModel.uiState.value.infoMessage)
            assertFalse(intent.getBooleanExtra("reset_identity", true))
        }
    }

    @Test fun updateNotificationKeepsPendingRestoreAfterPermissionLoss() {
        val pending = composeTestRule.runOnIdle {
            val request = prefs.beginPairingSetup(false)
            prefs.recordPairingAuthenticated(request.revision)
            prefs.invalidatePairingAuthentication()
            context.writePermissionLost = true
            setupGuideRequested.value = true
            requireNotNull(prefs.pendingPairingSetup())
        }
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle {
            assertFalse(setupGuideRequested.value)
            assertEquals(pending, prefs.pendingPairingSetup())
            assertEquals(pending.revision, viewModel.pairingGuideRevision.value)
            assertNull(viewModel.cameraGuideTarget.value)
            assertEquals(0, context.serviceStarts)
            viewModel.startNotificationPairing(context)
            val intent = requireNotNull(context.lastServiceIntent)
            assertFalse(intent.getBooleanExtra("target_muted", true))
            assertEquals(pending.revision, intent.getLongExtra("setup_revision", -1L))
            assertFalse(intent.getBooleanExtra("reset_identity", true))
        }
    }

    @Test fun updateReapplyShowsBuildNumberThenWirelessGuideWithExistingPermission() {
        permissionGranted = true
        developerEnabled = false
        wirelessEnabled = false
        composeTestRule.runOnIdle { viewModel.refreshState() }
        beginReapply()
        composeTestRule.onNodeWithText(targetString(R.string.guide_developer_body)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.setup_open_device_info)).performClick()
        assertEquals(Settings.ACTION_DEVICE_INFO_SETTINGS, context.settingsIntents.single().action)
        composeTestRule.runOnIdle {
            developerEnabled = true
            viewModel.refreshState()
        }
        composeTestRule.onNodeWithText(targetString(R.string.guide_wireless_title)).assertExists()
        composeTestRule.runOnIdle {
            wirelessEnabled = true
            viewModel.refreshState()
            assertTrue(appliedTargets.isEmpty())
        }
        composeTestRule.onNodeWithText(targetString(R.string.guide_apply_title)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.guide_pairing_title)).assertDoesNotExist()
        confirmGuide(R.string.home_reapply)
        composeTestRule.runOnIdle {
            assertEquals(listOf(true), appliedTargets)
            assertEquals(0, context.serviceStarts)
            assertEquals(43210, prefs.lastConnectPort)
        }
    }

    @Test fun unavailableWirelessSettingsDoesNotLeaveAnAutomaticApplyQueued() {
        permissionGranted = true
        wirelessEnabled = false
        beginReapply()
        context.failSettingsLaunch = true
        composeTestRule.onNodeWithText(targetString(R.string.wireless_enable)).performClick()
        wirelessEnabled = true
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeTestRule.runOnIdle { assertTrue(appliedTargets.isEmpty()) }
    }

    @Test fun manualDeveloperConfirmationSurvivesSettingsReturnAndResetsForTheNextReapply() {
        permissionGranted = true
        developerEnabled = false
        wirelessEnabled = false
        composeTestRule.runOnIdle { viewModel.refreshState() }
        beginReapply()

        val confirmDeveloper = composeTestRule.onNodeWithText(targetString(R.string.guide_developer_confirmed))
        val confirmWireless = composeTestRule.onNodeWithText(targetString(R.string.guide_wireless_confirmed))
        confirmDeveloper.performScrollTo().performClick()
        composeTestRule.onNodeWithText(targetString(R.string.guide_wireless_title)).assertExists()
        confirmWireless.assertDoesNotExist()
        confirmGuide(R.string.wireless_enable)
        assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, context.settingsIntents.single().action)

        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        wirelessEnabled = true
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeTestRule.onNodeWithText(targetString(R.string.guide_wireless_title)).assertExists()
        composeTestRule.runOnIdle {
            assertFalse(viewModel.uiState.value.isDeveloperOptionsEnabled)
            assertTrue(appliedTargets.isEmpty())
        }
        confirmWireless.performScrollTo().performClick()
        composeTestRule.onNodeWithText(targetString(R.string.guide_apply_title)).assertExists()

        // Model the setting changing just before the user taps apply, before the UI refreshes.
        composeTestRule.runOnIdle { wirelessEnabled = false }
        confirmGuide(R.string.home_reapply)
        composeTestRule.onNodeWithText(targetString(R.string.guide_wireless_title)).assertExists()
        confirmWireless.assertDoesNotExist()
        composeTestRule.runOnIdle {
            assertTrue(appliedTargets.isEmpty())
            wirelessEnabled = true
            viewModel.refreshState()
        }

        confirmGuide(R.string.action_later)
        beginReapply()
        composeTestRule.onNodeWithText(targetString(R.string.guide_developer_title)).assertExists()
        confirmDeveloper.performScrollTo().performClick()
        confirmWireless.performScrollTo().performClick()
        confirmGuide(R.string.home_reapply)
        composeTestRule.runOnIdle {
            assertEquals(listOf(true), appliedTargets)
            assertEquals(0, context.serviceStarts)
            viewModel.showCameraGuide(true)
        }
        composeTestRule.onNodeWithText(targetString(R.string.guide_developer_title)).assertExists()
    }

    @Test fun shortcutRequiresBothSettingsAndNeverInventsManualConfirmation() {
        composeTestRule.runOnIdle {
            prefs.showSetupGuide = false
            assertFalse(PreferencesRepository(application).showSetupGuide)
            val request = prefs.beginPairingSetup(true)
            viewModel.showPairingGuide()
            developerEnabled = false
            assertFalse(viewModel.skipReadyPairingGuide())
            developerEnabled = true
            wirelessEnabled = null
            assertFalse(viewModel.skipReadyPairingGuide())
            wirelessEnabled = false
            assertFalse(viewModel.skipReadyPairingGuide())
            assertEquals(request.revision, viewModel.pairingGuideRevision.value)
            wirelessEnabled = true
            assertTrue(viewModel.skipReadyPairingGuide())
            assertNull(viewModel.confirmedPairingRevision.value)
            assertNull(viewModel.pairingGuideRevision.value)
            assertFalse(viewModel.skipReadyPairingGuide())
            prefs.showSetupGuide = true
            assertTrue(PreferencesRepository(application).showSetupGuide)
        }
    }

    @Test fun manualPairingConfirmationCannotStartASupersedingSetup() {
        composeTestRule.runOnIdle {
            developerEnabled = false
            wirelessEnabled = null
            permissionGranted = true
            val original = prefs.beginPairingSetup(false)
            viewModel.refreshState()
            viewModel.showPairingGuide()
            assertFalse(viewModel.continuePairingGuide(original.revision, true, false))
            assertTrue(viewModel.continuePairingGuide(original.revision, true, true))
            viewModel.startNotificationPairing(context)
            val intent = requireNotNull(context.lastServiceIntent)
            assertTrue(intent.getBooleanExtra("developer_confirmed", false))
            assertEquals(original.revision, intent.getLongExtra("setup_revision", -1))
            assertFalse(intent.getBooleanExtra("target_muted", true))
            assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, context.settingsIntents.single().action)

            val next = prefs.beginPairingSetup(true)
            viewModel.startNotificationPairing(context)
            assertEquals(next.revision, viewModel.pairingGuideRevision.value)
            assertFalse(viewModel.continuePairingGuide(original.revision, true, true))
            assertTrue(viewModel.continuePairingGuide(next.revision, true, true))
            wirelessEnabled = false
            viewModel.startNotificationPairing(context)
            assertEquals(1, context.serviceStarts)
            assertEquals(next.revision, viewModel.pairingGuideRevision.value)
        }
    }

    @Test fun manuallyConfirmedRestoreSurvivesPermissionRepairAndIsConsumedOnce() {
        composeTestRule.runOnIdle {
            developerEnabled = false
            wirelessEnabled = null
            viewModel.refreshState()
            viewModel.showCameraGuide(false)
        }
        composeTestRule.onNodeWithText(targetString(R.string.guide_developer_confirmed)).performScrollTo().performClick()
        composeTestRule.onNodeWithText(targetString(R.string.guide_wireless_confirmed)).performScrollTo().performClick()
        confirmGuide(R.string.restore_action)
        openPermissionSettings()
        permissionGranted = true
        returnFromPermissionSettings()
        composeTestRule.runOnIdle {
            viewModel.resumeAfterPermissionSettings(context)
            assertEquals(listOf(false), appliedTargets)
            assertEquals(null, viewModel.developerConfirmedTarget.value)
            assertEquals(0, context.serviceStarts)
        }
    }

    @Test fun returningWithWirelessStillOffCanRetryTheSameGoalOnce() {
        permissionGranted = true
        developerEnabled = true
        wirelessEnabled = false
        composeTestRule.runOnIdle { viewModel.refreshState() }
        composeTestRule.onNodeWithText(targetString(R.string.home_reapply)).performScrollTo().performClick()
        composeTestRule.onNodeWithText(targetString(R.string.guide_wireless_title)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.guide_developer_title)).assertDoesNotExist()
        confirmGuide(R.string.wireless_enable)
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeTestRule.runOnIdle { assertTrue(appliedTargets.isEmpty()) }
        composeTestRule.onNodeWithText(targetString(R.string.wireless_enable)).performClick()
        wirelessEnabled = true
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        composeTestRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeTestRule.runOnIdle { assertTrue(appliedTargets.isEmpty()) }
        confirmGuide(R.string.home_reapply)
        composeTestRule.runOnIdle { assertEquals(listOf(true), appliedTargets) }
    }

    private fun beginReapply() {
        composeTestRule.onNodeWithText(targetString(R.string.home_reapply)).performScrollTo().performClick()
        if (composeTestRule.onAllNodesWithText(targetString(R.string.guide_apply_title))
                .fetchSemanticsNodes().isNotEmpty()) {
            confirmGuide(R.string.home_reapply)
        }
    }

    private fun confirmGuide(label: Int) {
        composeTestRule.onNode(hasText(targetString(label)) and hasAnyAncestor(isDialog())).performClick()
    }

    private fun beginRestore() {
        shell("settings put system ${CscMuteManager.CSC_KEY} 0")
        composeTestRule.runOnIdle {
            viewModel.refreshState()
            viewModel.toggleCscMute(false)
        }
    }

    private fun assertPermissionRepairAvailable() {
        composeTestRule.onNodeWithText(targetString(R.string.failure_permission_title)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_action_permission_settings)).assertHasClickAction()
    }

    private fun openPermissionSettings() {
        composeTestRule.onNodeWithText(targetString(R.string.pairing_action_permission_settings)).performClick()
        val intent = registry.intents.last()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("com.android.settings", intent.`package`)
        assertEquals("package:${application.packageName}", intent.data.toString())
    }

    private fun returnFromPermissionSettings() {
        composeTestRule.runOnIdle { registry.dispatchResult(registry.lastRequestCode, Activity.RESULT_OK, null) }
    }

    private class RecordingRegistry(private val context: Context) : ActivityResultRegistry() {
        val intents = mutableListOf<Intent>()
        var lastRequestCode = 0
        var failNextLaunch = false
        override fun <I, O> onLaunch(
            requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
        ) {
            lastRequestCode = requestCode
            intents += contract.createIntent(context, input)
            if (failNextLaunch) {
                failNextLaunch = false
                throw ActivityNotFoundException("Injected settings launch failure")
            }
        }
    }

    private class RecordingContext(base: Context) : ContextWrapper(base) {
        val settingsIntents = mutableListOf<Intent>()
        var serviceStarts = 0
        var lastServiceIntent: Intent? = null
        var failSettingsLaunch = false
        var writePermissionLost = false
        override fun checkSelfPermission(permission: String): Int {
            if (writePermissionLost && permission == "android.permission.WRITE_SECURE_SETTINGS") {
                return android.content.pm.PackageManager.PERMISSION_DENIED
            }
            return super.checkSelfPermission(permission)
        }

        override fun startActivity(intent: Intent) {
            settingsIntents += intent
            if (failSettingsLaunch) throw ActivityNotFoundException("Injected settings launch failure")
        }
        override fun startForegroundService(intent: Intent): ComponentName? {
            serviceStarts++
            lastServiceIntent = intent
            return intent.component
        }
        override fun startService(intent: Intent): ComponentName? = startForegroundService(intent)
    }

    private fun shell(command: String): String = InstrumentationRegistry.getInstrumentation().uiAutomation
        .executeShellCommand(command).let { descriptor ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
        }

    private companion object { const val PREFS_NAME = "galaxy_camera_mute_prefs" }
}

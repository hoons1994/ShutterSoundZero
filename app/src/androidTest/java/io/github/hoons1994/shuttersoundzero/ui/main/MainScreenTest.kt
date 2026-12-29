package io.github.hoons1994.shuttersoundzero.ui.main

import io.github.hoons1994.shuttersoundzero.testing.targetString
import io.github.hoons1994.shuttersoundzero.R
import androidx.activity.ComponentActivity
import android.content.ContextWrapper
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.hoons1994.shuttersoundzero.AppDependencies
import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import java.util.concurrent.atomic.AtomicInteger
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import io.github.hoons1994.shuttersoundzero.data.SetupIssue
import io.github.hoons1994.shuttersoundzero.service.PairingCodePrompt
import io.github.hoons1994.shuttersoundzero.service.ConnectionSearch
import io.github.hoons1994.shuttersoundzero.service.PairingPromptStage
import androidx.compose.runtime.mutableStateOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** UI smoke tests for the state-focused home flow. */
class MainScreenTest {
    @Test fun pairingStartFailureWaitsForResumedHome() {
        val app = composeTestRule.activity.application
        val prefs = PreferencesRepository.getInstance(app)
        val request = prefs.beginPairingSetup(false)
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        try {
            val model = composeTestRule.runOnUiThread {
                owner.lifecycle.currentState = Lifecycle.State.STARTED
                MainScreenViewModel(app, AppDependencies.changeCameraMute(app), AppDependencies.cameraSettings(app),
                    developerOptionsState = { true }, wifiConnected = { true },
                    wirelessDebuggingState = { true }, savedStateHandle = SavedStateHandle())
            }
            composeTestRule.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    MainScreen(onItemClick = {}, viewModel = model)
                }
            }
            val context = object : ContextWrapper(composeTestRule.activity) {
                override fun startActivity(intent: Intent) = Unit
                override fun startForegroundService(service: Intent): android.content.ComponentName? = null
            }
            composeTestRule.runOnIdle { model.startNotificationPairing(context) }
            val message = targetString(R.string.pairing_start_failed)
            composeTestRule.onNodeWithText(message).assertDoesNotExist()
            composeTestRule.runOnIdle {
                assertEquals(R.string.pairing_start_failed, model.uiState.value.errorMessage)
                owner.lifecycle.currentState = Lifecycle.State.RESUMED
            }
            composeTestRule.onNodeWithText(message).assertExists()
        } finally {
            composeTestRule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
            prefs.finishPairingSetup(request.revision)
        }
    }

    @Test fun volumeChangesCoalesceAndDisposalCancelsPendingRead() {
        val calls = AtomicInteger()
        val handler = Handler(Looper.getMainLooper())
        val observer = VolumeRefreshObserver(handler) { calls.incrementAndGet() }
        composeTestRule.runOnUiThread { repeat(10) { observer.onChange(false) } }
        composeTestRule.waitUntil(2_000) { calls.get() > 0 }
        val idle = java.util.concurrent.CountDownLatch(1)
        composeTestRule.runOnUiThread {
            observer.onChange(false)
            observer.dispose()
            observer.onChange(false)
            handler.postDelayed({ idle.countDown() }, 150)
        }
        assertTrue(idle.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, calls.get())
    }

    @Test fun pairingRecoveryAllowsOurSettingsTaskButStopsAfterHome() {
        val activity = composeTestRule.activity
        val visibility = io.github.hoons1994.shuttersoundzero.core.AppVisibility
        val automation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        fun recoveryState(): Pair<Boolean, Boolean> {
            var state = false to false
            composeTestRule.runOnUiThread {
                state = visibility.isVisible to visibility.canOfferRecovery(activity)
            }
            return state
        }
        try {
            composeTestRule.runOnUiThread {
                io.github.hoons1994.shuttersoundzero.core.SetupSettingsNavigator
                    .openWirelessDebuggingOrDevOptions(activity).getOrThrow()
            }
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                recoveryState() == (false to true)
            }
            assertTrue(automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME))
            composeTestRule.waitUntil(timeoutMillis = 5_000) { !recoveryState().second }
        } catch (failure: Throwable) {
            var details = ""
            composeTestRule.runOnUiThread {
                @Suppress("DEPRECATION")
                val tasks = activity.getSystemService(android.app.ActivityManager::class.java)
                    .getRunningTasks(5).map { "${it.baseActivity} -> ${it.topActivity}" }
                details = "visible=${visibility.isVisible}, navigationAllows=${visibility.canOfferRecovery { true }}, tasks=$tasks"
            }
            val activePackage = automation.rootInActiveWindow?.packageName
            throw AssertionError("Recovery visibility after Settings/Home: $details, activePackage=$activePackage", failure)
        } finally {
            composeTestRule.activityRule.scenario.close()
        }
    }

    @Test fun compactHomeKeepsRecoveryActionsWithoutTheStepList() {
        val issue = mutableStateOf<SetupIssue?>(null)
        val guide = mutableStateOf(false)
        var retries = 0
        var permissions = 0
        composeTestRule.setContent {
            HomeContent(
                uiState = MainUiState(
                    setupIssue = issue.value,
                    pendingPairingTarget = true,
                    isDeveloperOptionsEnabled = false,
                    isWirelessDebuggingEnabled = true
                ),
                showSetupGuide = guide.value,
                onSetup = { retries++ },
                onOpenAppSettings = { permissions++ },
                codePrompt = if (issue.value == SetupIssue.PAIRING_CODE) PairingCodePrompt("active", 3) else null
            )
        }
        val steps = composeTestRule.onNodeWithText(targetString(R.string.setup_enable_developer))
        composeTestRule.onNodeWithText(targetString(R.string.quick_connect)).assertExists()
        steps.assertDoesNotExist()
        composeTestRule.runOnIdle { issue.value = SetupIssue.PAIRING_CODE }
        composeTestRule.onNodeWithText(targetString(R.string.quick_code_title)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.quick_code_hint)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_restore_notification)).performClick()
        steps.assertDoesNotExist()
        composeTestRule.runOnIdle { issue.value = SetupIssue.LOCAL_NETWORK_PERMISSION }
        composeTestRule.onNodeWithText(targetString(R.string.setup_permissions_open)).performScrollTo().performClick()
        steps.assertDoesNotExist()
        composeTestRule.runOnIdle { issue.value = SetupIssue.CAMERA_APPLY }
        composeTestRule.onNodeWithText(targetString(R.string.pairing_action_retry_apply)).performClick()
        composeTestRule.runOnIdle {
            assertEquals(2, retries)
            assertEquals(1, permissions)
            guide.value = true
        }
        steps.assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.setup_code_accepted)).assertExists()
    }

    @Test fun existingSetupButtonRestoresOnlyWhileWaitingForCode() {
        val prompt = mutableStateOf<PairingCodePrompt?>(null)
        var clicks = 0
        var cancelled: String? = null
        composeTestRule.setContent {
            HomeContent(
                uiState = MainUiState(isDeveloperOptionsEnabled = true, isWirelessDebuggingEnabled = true),
                codePrompt = prompt.value, onSetup = { clicks++ }, onCancelSearch = { cancelled = it }
            )
        }
        val restore = composeTestRule.onNodeWithText(targetString(R.string.pairing_restore_notification))
        restore.assertDoesNotExist()
        composeTestRule.runOnIdle { prompt.value = PairingCodePrompt("current", 3) }
        composeTestRule.onNodeWithText(targetString(R.string.home_get_code)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_restore_code_available)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.setup_use_code)).assertDoesNotExist()
        restore.assertIsEnabled().performClick()
        composeTestRule.onNodeWithText(targetString(R.string.home_start)).assertDoesNotExist()
        composeTestRule.runOnIdle { prompt.value = prompt.value!!.copy(recovering = true) }
        restore.assertIsNotEnabled()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_restore_searching)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_restore_code_available)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.setup_use_code)).assertDoesNotExist()
        composeTestRule.runOnIdle { prompt.value = prompt.value!!.copy(stage = PairingPromptStage.CODE_AVAILABLE) }
        restore.assertIsNotEnabled()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_restore_code_available)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.setup_use_code)).assertExists()
        composeTestRule.runOnIdle { prompt.value = prompt.value!!.copy(recovering = false) }
        restore.assertIsEnabled()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_restore_code_available)).assertExists()
        composeTestRule.runOnIdle { prompt.value = prompt.value!!.copy(stage = PairingPromptStage.WAITING) }
        composeTestRule.onNodeWithText(targetString(R.string.home_get_code)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.setup_use_code)).assertDoesNotExist()
        composeTestRule.runOnIdle { prompt.value = prompt.value!!.copy(stage = PairingPromptStage.DISMISSED) }
        composeTestRule.onNodeWithText(targetString(R.string.home_notification_dismissed)).assertExists()
        restore.assertIsEnabled()
        composeTestRule.runOnIdle { prompt.value = prompt.value!!.copy(stage = PairingPromptStage.CHECKING) }
        restore.assertDoesNotExist()
        composeTestRule.onNode(hasText(targetString(R.string.home_busy)) and hasClickAction()).assertIsNotEnabled()
        composeTestRule.onNodeWithText(targetString(R.string.home_verifying_code)).assertExists()
        composeTestRule.runOnIdle { prompt.value = prompt.value!!.copy(stage = PairingPromptStage.APPLYING) }
        composeTestRule.onNodeWithText(targetString(R.string.home_applying)).assertExists()
        composeTestRule.onNodeWithText(composeTestRule.activity.getString(R.string.setup_step_number, 4)).assertExists()
        val cancel = composeTestRule.onNodeWithText(targetString(R.string.cancel_connection_search))
        cancel.assertDoesNotExist()
        composeTestRule.runOnIdle { prompt.value = prompt.value!!.copy(search = ConnectionSearch("active", 3)) }
        composeTestRule.onNodeWithText(composeTestRule.activity.getString(R.string.connection_search_progress, 3, 5)).assertExists()
        cancel.performScrollTo().performClick()
        composeTestRule.runOnIdle {
            assertEquals("active", cancelled)
            prompt.value = null
        }
        cancel.assertDoesNotExist()
        restore.assertDoesNotExist()
        composeTestRule.runOnIdle { assertEquals(1, clicks) }
    }

    @Test fun activeCodePromptKeepsFailureDetailsAndPermissionRecoveryReachable() {
        val issue = mutableStateOf(SetupIssue.PAIRING_DISCOVERY)
        val recovering = mutableStateOf(false)
        var permissions = 0
        var resumes = 0
        composeTestRule.setContent {
            HomeContent(
                uiState = MainUiState(isDeveloperOptionsEnabled = true, isWirelessDebuggingEnabled = true,
                    pendingPairingTarget = true, setupIssue = issue.value),
                codePrompt = PairingCodePrompt("session", 3, recovering = recovering.value),
                onSetup = { resumes++ },
                onOpenAppSettings = { permissions++ }
            )
        }
        val resume = composeTestRule.onNodeWithText(targetString(R.string.pairing_restore_notification))
        composeTestRule.onNodeWithText(targetString(R.string.step_discovery_failed)).assertExists()
        resume.performScrollTo().performClick()
        composeTestRule.runOnIdle { recovering.value = true }
        resume.assertIsNotEnabled()
        composeTestRule.onNodeWithText(targetString(R.string.step_discovery_failed)).assertExists()
        composeTestRule.runOnIdle { issue.value = SetupIssue.LOCAL_NETWORK_PERMISSION }
        composeTestRule.onNodeWithText(targetString(R.string.setup_allow_network)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.setup_permissions_open)).performScrollTo().performClick()
        composeTestRule.runOnIdle {
            assertEquals(1, permissions)
            assertEquals(1, resumes)
        }
    }

    @Test fun previousPermissionDoesNotCompleteFreshPairingOrItsCameraStep() {
        showHome(MainUiState(
            isDeveloperOptionsEnabled = true, isWirelessDebuggingEnabled = true,
            hasCscPermission = true, isCscMuted = true,
            pendingPairingTarget = true, pendingPairingIdentityReset = true
        ))
        assertEquals(2, composeTestRule.onAllNodesWithText(targetString(R.string.status_done)).fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText(targetString(R.string.setup_get_code)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.setup_open_popup)).assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.setup_apply_automatic)).assertExists()
    }

    @Test fun earlierConnectionFailureDoesNotMarkDisabledWirelessDebuggingComplete() {
        showHome(MainUiState(
            isDeveloperOptionsEnabled = true, isWirelessDebuggingEnabled = false,
            pendingPairingTarget = true, setupIssue = SetupIssue.PAIRING_CONNECTION
        ))
        assertEquals(1, composeTestRule.onAllNodesWithText(targetString(R.string.status_done)).fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText(targetString(R.string.setup_open_wireless)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.setup_open_popup)).assertDoesNotExist()
    }

    @Test fun interruptedAuthenticatedRestoreOffersRetryEvenWithoutAnError() {
        showHome(MainUiState(
            isDeveloperOptionsEnabled = true, isWirelessDebuggingEnabled = true,
            hasCscPermission = true, isCscMuted = true,
            pendingPairingTarget = false, pendingPairingAuthenticated = true
        ))
        composeTestRule.onNodeWithText(targetString(R.string.home_first_setup)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_action_retry_apply)).assertIsEnabled()
        composeTestRule.onNodeWithText(targetString(R.string.setup_use_code)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.settings_restore)).assertExists()
    }

    @Test fun reconnectWithExistingPermissionStillShowsCodeEntryAndNotificationHelp() {
        showHome(MainUiState(
            isDeveloperOptionsEnabled = true,
            isWirelessDebuggingEnabled = true,
            hasCscPermission = true,
            isCscMuted = false,
            pendingPairingTarget = true
        ))
        composeTestRule.onNodeWithText(targetString(R.string.setup_get_code)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.setup_open_popup)).assertHasClickAction()
    }

    @Test fun manualPairingConfirmationShowsCodeHelpUntilWirelessIsTurnedOff() {
        val wireless = mutableStateOf<Boolean?>(null)
        composeTestRule.setContent {
            HomeContent(
                uiState = MainUiState(
                    isDeveloperOptionsEnabled = false,
                    isWirelessDebuggingEnabled = wireless.value,
                    hasCscPermission = true,
                    isCscMuted = false,
                    pendingPairingTarget = true
                ),
                pairingGuideConfirmed = true
            )
        }
        val help = composeTestRule.onNodeWithText(targetString(R.string.setup_open_popup))
        val firstStep = composeTestRule.onNodeWithText(targetString(R.string.setup_open_device_info))
        firstStep.assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.setup_get_code)).assertExists()
        help.assertHasClickAction()
        composeTestRule.runOnIdle { wireless.value = false }
        help.assertDoesNotExist()
        firstStep.assertHasClickAction()
    }

    @Test fun pendingRestoreShowsRestoreAsUnfinishedWhileCameraIsMuted() {
        showHome(MainUiState(
            isDeveloperOptionsEnabled = true,
            isWirelessDebuggingEnabled = true,
            hasCscPermission = true,
            isCscMuted = true,
            pendingPairingTarget = false
        ))
        composeTestRule.onNodeWithText(targetString(R.string.settings_restore)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.setup_apply_camera)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.setup_apply_automatic)).assertExists()
    }

    @Test fun restoredDefaultIsNeutralAndReapplyRemainsOptional() {
        val state = mutableStateOf(MainUiState(hasCscPermission = true, isCscMuted = false, lastVerifiedMuteTarget = false))
        var reapplied = 0
        composeTestRule.setContent {
            HomeContent(uiState = state.value, onReapply = { reapplied++ })
        }
        composeTestRule.onNodeWithText(targetString(R.string.home_restored)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.home_action_needed)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.home_reapply_needed)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.home_reapply)).performScrollTo().performClick()
        composeTestRule.runOnIdle {
            assertEquals(1, reapplied)
            state.value = state.value.copy(lastVerifiedMuteTarget = true)
        }
        composeTestRule.onNodeWithText(targetString(R.string.home_restored)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.home_reapply_needed)).assertExists()
    }

    @Test fun unfinishedSetupOffersResumeAndShowsTheCurrentStep() {
        val state = mutableStateOf(MainUiState(pendingPairingTarget = true))
        var resumes = 0
        composeTestRule.setContent {
            HomeContent(uiState = state.value, onSetup = { resumes++ })
        }
        fun step(number: Int) {
            composeTestRule.onNodeWithText(composeTestRule.activity.getString(R.string.setup_step_number, number)).assertExists()
        }
        step(1)
        composeTestRule.onNodeWithText(targetString(R.string.home_start)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.home_resume)).performScrollTo().performClick()
        composeTestRule.runOnIdle {
            assertEquals(1, resumes)
            state.value = state.value.copy(isDeveloperOptionsEnabled = true, isWirelessDebuggingEnabled = false)
        }
        step(2)
        composeTestRule.runOnIdle { state.value = state.value.copy(isWirelessDebuggingEnabled = true) }
        step(3)
        composeTestRule.onNodeWithText(targetString(R.string.setup_apply_automatic)).assertExists()
        // The marker exposes the localized step label to accessibility services.
        composeTestRule.onNodeWithContentDescription(
            composeTestRule.activity.getString(R.string.setup_step_number, 4)
        ).assertExists()
        composeTestRule.onNodeWithText("4", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithText("V").assertDoesNotExist()
    }

    @Test fun unreadableWirelessStateDoesNotAskToTurnItOnAgain() {
        showHome(MainUiState(
            isCscMuted = false,
            hasCscPermission = true,
            isWirelessDebuggingEnabled = null
        ))
        composeTestRule.onNodeWithText(targetString(R.string.main_reenable_wireless_debugging)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.main_open_wireless_debugging_settings)).assertHasClickAction()
        composeTestRule.onNodeWithText(
            targetString(R.string.wireless_debugging_state_unknown_guidance)
        ).assertExists()
    }

    @Test fun pendingCameraChangeNeverShowsCompletionOrAllowsAnotherAction() {
        showHome(MainUiState(
            isCscMuted = true,
            hasCscPermission = true,
            isCscChangeInProgress = true
        ))
        composeTestRule.onNodeWithText(targetString(R.string.home_applied)).assertDoesNotExist()
        composeTestRule.onNodeWithText(targetString(R.string.home_open_camera)).assertDoesNotExist()
        composeTestRule.onNode(hasText(targetString(R.string.camera_settings_applying)) and hasClickAction()).assertIsNotEnabled()
    }


    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private fun showHome(uiState: MainUiState) {
        composeTestRule.setContent {
            HomeContent(uiState = uiState)
        }
    }

    @Test
    fun setupRequiredHome_focusesOnCurrentAction() {
        showHome(MainUiState(isWirelessDebuggingEnabled = false))

        composeTestRule.onNodeWithText(targetString(R.string.app_name)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.home_first_setup)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.home_start)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_title_setup_in_progress)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.setup_enable_developer)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.setup_open_device_info)).assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.wireless_enable)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_title_code_entry)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.setup_apply_camera)).fetchSemanticsNode()
        assertTrue(
            composeTestRule.onAllNodesWithText(targetString(R.string.setup_open_popup)).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun developerOptionsStep_opensDeviceInfo() {
        var opened = false
        composeTestRule.setContent {
            HomeContent(
                uiState = MainUiState(),
                onOpenSoftwareInfo = { opened = true }
            )
        }

        composeTestRule.onNodeWithText(targetString(R.string.setup_open_device_info)).performScrollTo().performClick()
        assertTrue(opened)
    }

    @Test
    fun developerOptionsStep_isMarkedCompleteWhenEnabled() {
        showHome(MainUiState(isDeveloperOptionsEnabled = true))

        composeTestRule.onNodeWithText(targetString(R.string.setup_enable_developer)).fetchSemanticsNode()
        assertTrue(
            composeTestRule.onAllNodesWithText(targetString(R.string.setup_open_device_info)).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun readyHome_keepsCameraCheckAsSecondaryAction() {
        showHome(
            MainUiState(
                isCscMuted = true,
                hasCscPermission = true
            )
        )

        composeTestRule.onNodeWithText(targetString(R.string.home_verified)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.home_applied)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.home_open_camera)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.home_ready_description)).assertExists()
        assertTrue(
            composeTestRule.onAllNodesWithText(targetString(R.string.home_reapply)).fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            composeTestRule.onAllNodesWithText(targetString(R.string.home_start)).fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            composeTestRule.onAllNodesWithText(targetString(R.string.main_reenable_wireless_debugging)).fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            composeTestRule.onAllNodesWithText(targetString(R.string.setup_open_popup)).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun reapplyHomeOpensWirelessDebuggingWithoutStartingPairingAgain() {
        var opened = false
        var pairingStarted = false
        composeTestRule.setContent {
            HomeContent(
                uiState = MainUiState(isCscMuted = false, hasCscPermission = true, isWirelessDebuggingEnabled = false),
                onSetup = { pairingStarted = true },
                onOpenWirelessDebugging = { opened = true }
            )
        }

        composeTestRule.onNodeWithText(targetString(R.string.home_action_needed)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.home_reapply_needed)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.main_reenable_wireless_debugging)).performScrollTo().performClick()
        assertTrue(opened)
        assertTrue(!pairingStarted)
        assertEquals(
            1,
            composeTestRule.onAllNodesWithText(targetString(R.string.home_reapply)).fetchSemanticsNodes().size
        )
        assertTrue(
            composeTestRule.onAllNodesWithText("복구 안내").fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun pairingFailure_isShownInlineAtCodeStep() {
        showHome(
            MainUiState(
                isDeveloperOptionsEnabled = true,
                isWirelessDebuggingEnabled = true,
                setupIssue = SetupIssue.PAIRING_CODE
            )
        )

        composeTestRule.onNodeWithText(targetString(R.string.home_check_needed)).fetchSemanticsNode()
        composeTestRule.onNode(hasText(targetString(R.string.home_restart_setup)) and !hasClickAction()).assertExists()
        composeTestRule.onNode(hasText(targetString(R.string.home_restart)) and hasClickAction()).assertIsEnabled()
        composeTestRule.onNodeWithText(
            targetString(R.string.step_code_invalid)
        ).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.setup_open_popup)).assertHasClickAction()
    }

    @Test
    fun readyHomeHidesWirelessDebuggingSettingsActionWhenEnabled() {
        showHome(
            MainUiState(
                isCscMuted = true,
                hasCscPermission = true,
                isWirelessDebuggingEnabled = true
            )
        )

        assertTrue(
            composeTestRule.onAllNodesWithText(targetString(R.string.main_open_wireless_debugging_settings)).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun unreadableCscStateShowsRetryWithoutClaimingSuccessOrReset() {
        var retried = false
        composeTestRule.setContent {
            HomeContent(
                uiState = MainUiState(hasCscPermission = true, isCscMuted = null),
                onRefreshCscState = { retried = true }
            )
        }

        composeTestRule.onNodeWithText(targetString(R.string.csc_state_unknown_title)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.csc_state_retry)).performClick()
        assertTrue(retried)
        for (claim in listOf(targetString(R.string.home_verified), targetString(R.string.home_applied), targetString(R.string.home_reapply_needed), targetString(R.string.home_reapply))) {
            assertTrue(composeTestRule.onAllNodesWithText(claim).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun reapplyInProgressDoesNotShowPrematureSuccessOrAllowRepeatedRequests() {
        showHome(MainUiState(hasCscPermission = true, isCscChangeInProgress = true, isWirelessDebuggingEnabled = false))
        composeTestRule.onNode(hasText(targetString(R.string.camera_settings_applying)) and hasClickAction()).assertIsNotEnabled()
        composeTestRule.onNodeWithText(targetString(R.string.main_reenable_wireless_debugging)).assertIsNotEnabled()
        assertTrue(
            composeTestRule.onAllNodesWithText(targetString(R.string.home_applied)).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun discoveryFailure_showsWirelessDebuggingRecovery() {
        showHome(MainUiState(
            isDeveloperOptionsEnabled = true,
            setupIssue = SetupIssue.PAIRING_DISCOVERY
        ))

        composeTestRule.onNodeWithText(
            targetString(R.string.step_discovery_failed)
        ).fetchSemanticsNode()
    }

    @Test
    fun connectionFailure_explainsChangedPairingPort() {
        showHome(MainUiState(
            isDeveloperOptionsEnabled = true,
            setupIssue = SetupIssue.PAIRING_CONNECTION
        ))

        composeTestRule.onNodeWithText(
            targetString(R.string.step_connection_failed)
        ).fetchSemanticsNode()
    }

    @Test
    fun localNetworkPermissionFailure_opensAppSettings() {
        var opened = false
        composeTestRule.setContent {
            HomeContent(
                uiState = MainUiState(setupIssue = SetupIssue.LOCAL_NETWORK_PERMISSION),
                onOpenAppSettings = { opened = true }
            )
        }

        composeTestRule.onNodeWithText(
            targetString(R.string.setup_allow_network)
        ).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.setup_permissions_open)).performScrollTo().performClick()
        assertTrue(opened)
    }

    @Test
    fun localNetworkPermissionFailureAfterAuthenticationMarksCodeEntryComplete() {
        showHome(MainUiState(
            isDeveloperOptionsEnabled = true,
            isWirelessDebuggingEnabled = true,
            setupIssue = SetupIssue.LOCAL_NETWORK_PERMISSION,
            pendingPairingTarget = false,
            pendingPairingAuthenticated = true
        ))

        composeTestRule.onNodeWithText(targetString(R.string.setup_allow_network)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.setup_permissions_open)).assertIsEnabled()
        composeTestRule.onNodeWithText(targetString(R.string.pairing_action_retry_apply)).assertIsEnabled()
        assertEquals(3,
            composeTestRule.onAllNodesWithText(targetString(R.string.status_done)).fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText(targetString(R.string.setup_use_code)).assertDoesNotExist()
    }

    @Test
    fun cameraApplyFailure_isShownInlineAtApplyStep() {
        showHome(
            MainUiState(
                isDeveloperOptionsEnabled = true,
                setupIssue = SetupIssue.CAMERA_APPLY
            )
        )

        composeTestRule.onNodeWithText(
            targetString(R.string.setup_code_accepted)
        ).fetchSemanticsNode()
        assertTrue(
            composeTestRule.onAllNodesWithText(targetString(R.string.setup_open_popup)).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun home_doesNotShowDetailedLegalNotice() {
        showHome(MainUiState())

        assertTrue(
            composeTestRule
                .onAllNodesWithText("주의사항 및 법적 고지")
                .fetchSemanticsNodes()
                .isEmpty()
        )
    }

    @Test
    fun ringerMutedVolumeExplainsRestrictionAndOpensPhoneSettings() {
        var opened = false
        composeTestRule.setContent {
            HomeContent(
                uiState = MainUiState(systemVolume = SystemVolumeUiState(current = 0, max = 15, isRingerMuted = true)),
                onOpenSoundSettings = { opened = true }
            )
        }

        composeTestRule.onNodeWithContentDescription(targetString(R.string.volume_slider)).performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithText(
            targetString(R.string.system_volume_ringer_muted)
        ).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.system_volume_open_settings)).performScrollTo().performClick()
        assertTrue(opened)
    }

    @Test
    fun zeroVolumeInSoundModeCanStillBeRaised() {
        val requests = mutableListOf<Int>()
        composeTestRule.setContent {
            HomeContent(
                uiState = MainUiState(systemVolume = SystemVolumeUiState(current = 0, max = 15, isStreamMuted = true)),
                onSystemVolumeChange = { index ->
                    requests.add(index)
                    index
                }
            )
        }
        composeTestRule.onNodeWithContentDescription(targetString(R.string.volume_slider)).performScrollTo().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.SetProgress) { setProgress -> setProgress(4f) }
        composeTestRule.runOnIdle { assertEquals(listOf(4), requests) }
    }

    @Test
    fun pendingVolumeChangeKeepsRequestedValueWithoutReportingCompletion() {
        showHome(MainUiState(systemVolume = SystemVolumeUiState(current = 2, max = 15, requested = 5)))

        composeTestRule.onNodeWithContentDescription(targetString(R.string.volume_slider)).performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithText("5 / 15").fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.system_volume_applying)).fetchSemanticsNode()
    }

    @Test
    fun rejectedVolumeChangeOffersNativeSettings() {
        showHome(MainUiState(systemVolume = SystemVolumeUiState(
            current = 2,
            max = 15,
            error = R.string.system_volume_not_applied
        )))

        composeTestRule.onNodeWithText(targetString(R.string.system_volume_open_settings)).performScrollTo().assertHasClickAction()
        composeTestRule.onNodeWithText("2 / 15").fetchSemanticsNode()
    }
}

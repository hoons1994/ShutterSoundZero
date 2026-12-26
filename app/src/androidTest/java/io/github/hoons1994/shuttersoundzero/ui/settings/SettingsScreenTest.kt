package io.github.hoons1994.shuttersoundzero.ui.settings

import io.github.hoons1994.shuttersoundzero.data.PreferencesRepository
import io.github.hoons1994.shuttersoundzero.testing.targetString
import io.github.hoons1994.shuttersoundzero.R
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityOptionsCompat
import io.github.hoons1994.shuttersoundzero.core.adb.LocalNetworkPermissionRequiredException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.hoons1994.shuttersoundzero.camera.ChangeCameraMute
import java.util.Locale
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test

/** UI smoke tests for the purpose-based settings structure. */
class SettingsScreenTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private fun showSettings() {
        composeTestRule.setContent {
            SettingsScreen(onBackClick = {})
        }
    }

    @Test
    fun settings_areGroupedByUserGoal() {
        showSettings()
        composeTestRule.onNodeWithText(targetString(R.string.settings_camera)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.settings_security)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.settings_status_updates)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.settings_check_update)).assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.update_notifications_title)).assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.support_popup_title)).assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.settings_advanced)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.recovery_reset)).assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.settings_disable_developer)).assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.faq_title)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.support_title)).fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.settings_about)).fetchSemanticsNode()
    }

    @Test fun tappingASwitchLabelChangesItsStateExactlyOnce() {
        val checked = mutableStateOf(false)
        var changes = 0
        composeTestRule.setContent {
            SwitchRow("테스트 스위치", "테스트 설명", checked.value) {
                changes++
                checked.value = it
            }
        }
        composeTestRule.onNodeWithText("테스트 스위치").performClick()
        composeTestRule.runOnIdle {
            assertEquals(true, checked.value)
            assertEquals(1, changes)
        }
        composeTestRule.onNodeWithText("테스트 설명").performClick()
        composeTestRule.runOnIdle {
            assertEquals(false, checked.value)
            assertEquals(2, changes)
        }
    }

    @Test
    fun reconnectIsAvailableWithoutAnErrorAndDoesNotResetIdentity() {
        val prefs = PreferencesRepository.getInstance(composeTestRule.activity)
        val previous = prefs.hasAdbLinkageHistory
        try {
            prefs.hasAdbLinkageHistory = true
            var requested = false
            composeTestRule.setContent {
                SettingsScreen(
                    onBackClick = {},
                    onPairingRecoveryRequested = { requested = true },
                    onIdentityRecoveryRequested = { error("Unexpected identity reset") }
                )
            }
            composeTestRule.onNodeWithText(targetString(R.string.settings_pair_again)).performScrollTo().performClick()
            composeTestRule.runOnIdle { check(requested) }
        } finally {
            prefs.hasAdbLinkageHistory = previous
        }
    }

    @Test
    fun detailedPopupSetting_isAvailableFromDeviceSettings() {
        showSettings()
        composeTestRule.onNodeWithText(targetString(R.string.support_popup_title))
            .assertHasClickAction()
    }

    @Test
    fun developerLinks_areAvailableFromHelpSection() {
        showSettings()
        composeTestRule.onNodeWithText(targetString(R.string.support_contact))
            .performScrollTo()
            .assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.support_contact_chat))
            .fetchSemanticsNode()
        composeTestRule.onNodeWithText(targetString(R.string.support_donate))
            .performScrollTo()
            .assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.support_donate_body))
            .fetchSemanticsNode()
    }

    @Test
    fun deviceReportEntry_isNotAvailable() {
        showSettings()
        composeTestRule.onNodeWithText("호환성 데이터 제출")
            .assertDoesNotExist()
        composeTestRule.onNodeWithText("호환성 데이터를 제출하시겠습니까?")
            .assertDoesNotExist()
    }

    @Test
    fun errorReporting_isStillAvailable() {
        showSettings()
        composeTestRule.onNodeWithText(targetString(R.string.support_unresolved))
            .performScrollTo()
            .assertHasClickAction()
            .performClick()

        composeTestRule.waitUntil(timeoutMillis = 10000) {
            composeTestRule.onAllNodesWithText(targetString(R.string.report_preview)).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText(targetString(R.string.report_error)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.report_preview)).assertExists()
        composeTestRule.onNodeWithText(targetString(R.string.report_send)).assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.camera_routine_close)).performClick()
        composeTestRule.onNodeWithText(targetString(R.string.report_error)).assertDoesNotExist()
    }

    @Test fun cancellingConnectionSearchDoesNotApplyOrReportFailure() {
        val activity = composeTestRule.activity
        val factory = viewModelFactory {
            initializer {
                CameraSettingsOperationViewModel(
                    activity.application,
                    ChangeCameraMute(
                        apply = { _, progress ->
                            progress(2)
                            kotlinx.coroutines.awaitCancellation()
                        },
                        verify = { error("Must not verify") },
                        disableWirelessDebugging = { error("Must not clean up") }
                    ),
                    SavedStateHandle()
                )
            }
        }
        val model = composeTestRule.runOnUiThread {
            ViewModelProvider(activity, factory)[CameraSettingsOperationViewModel::class.java]
        }
        showSettings()
        for (target in listOf(false, true)) {
            composeTestRule.runOnIdle { model.setCameraMute(target) }
            composeTestRule.onNodeWithText(activity.getString(R.string.connection_search_progress, 2, 5)).assertExists()
            composeTestRule.onNodeWithText(targetString(R.string.cancel_connection_search)).performClick()
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                !model.uiState.value.isRestoreInProgress && !model.uiState.value.isReapplyInProgress
            }
            assertNull(model.cameraSearch.search.value)
            assertNull(model.uiState.value.resultMessage)
            assertNull(model.uiState.value.failure)
        }
    }

    @Test fun restoreConfirmationRechecksPermissionBeforeApplying() {
        val activity = composeTestRule.activity
        val context = object : ContextWrapper(activity) {
            override fun checkSelfPermission(permission: String): Int =
                if (permission == "android.permission.WRITE_SECURE_SETTINGS") PackageManager.PERMISSION_DENIED
                else super.checkSelfPermission(permission)
        }
        var calls = 0
        val factory = viewModelFactory {
            initializer {
                CameraSettingsOperationViewModel(
                    activity.application,
                    ChangeCameraMute({ _, _ -> calls++; Result.success(Unit) }, { true }, { Result.success(Unit) }),
                    SavedStateHandle(), localNetworkGranted = { true }, wirelessDebuggingState = { true }
                )
            }
        }
        val model = composeTestRule.runOnUiThread {
            ViewModelProvider(activity, factory)[CameraSettingsOperationViewModel::class.java].apply {
                requireRestoreConfirmation()
            }
        }
        composeTestRule.setContent {
            CompositionLocalProvider(LocalContext provides context) { SettingsScreen(onBackClick = {}) }
        }
        composeTestRule.onNodeWithText(targetString(R.string.restore_action)).performClick()
        composeTestRule.onNodeWithText(targetString(R.string.require_first_setup)).assertExists()
        composeTestRule.runOnIdle {
            assertNull(model.permissionRecovery.value)
            assertEquals(0, calls)
        }
    }

    @Test fun networkPermissionLostDuringRestoreCanReopenSettingsForThatRestore() {
        val activity = composeTestRule.activity
        val context = object : ContextWrapper(activity) {
            override fun startActivity(intent: Intent) {
                throw ActivityNotFoundException("No external activity")
            }
        }
        val launches = mutableListOf<Intent>()
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
                ) {
                    launches += contract.createIntent(activity, input)
                    if (launches.size == 1) throw ActivityNotFoundException("First launch blocked")
                }
            }
        }
        val factory = viewModelFactory {
            initializer {
                CameraSettingsOperationViewModel(
                    activity.application,
                    ChangeCameraMute({ _, _ -> Result.failure(LocalNetworkPermissionRequiredException()) },
                        { error("Must not verify") }, { error("Must not clean up") }),
                    SavedStateHandle()
                )
            }
        }
        val model = composeTestRule.runOnUiThread {
            ViewModelProvider(activity, factory)[CameraSettingsOperationViewModel::class.java].apply {
                setCameraMute(false)
            }
        }
        composeTestRule.setContent {
            CompositionLocalProvider(LocalContext provides context, LocalActivityResultRegistryOwner provides owner) {
                SettingsScreen(onBackClick = {})
            }
        }
        val repair = composeTestRule.onNodeWithText(targetString(R.string.pairing_action_permission_settings))
        repair.performClick()
        composeTestRule.runOnIdle { assertNull(model.permissionRecovery.value) }
        repair.performClick()
        composeTestRule.runOnIdle {
            assertEquals(2, launches.size)
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, launches.last().action)
            assertEquals(SettingsPermissionRecovery.WAITING_RESTORE, model.permissionRecovery.value)
        }
    }

    @Test fun restoredResultUsesTheCurrentLanguageAfterRecreation() {
        val activity = composeTestRule.activity
        val factory = viewModelFactory {
            initializer {
                CameraSettingsOperationViewModel(
                    activity.application,
                    ChangeCameraMute({ _, _ -> Result.success(Unit) }, { true }, { Result.success(Unit) }),
                    SavedStateHandle()
                )
            }
        }
        composeTestRule.runOnUiThread {
            ViewModelProvider(activity, factory)[CameraSettingsOperationViewModel::class.java].setCameraMute(false)
        }
        fun strings(locale: Locale) = activity.createConfigurationContext(
            Configuration().apply { setLocale(locale) }
        ).resources
        val korean = strings(Locale.KOREAN)
        val japanese = strings(Locale.JAPANESE)
        val resources = mutableStateOf(korean)
        val restoration = StateRestorationTester(composeTestRule)
        restoration.setContent {
            CompositionLocalProvider(LocalResources provides resources.value) {
                SettingsScreen(onBackClick = {})
            }
        }
        composeTestRule.onNodeWithText(korean.getString(R.string.change_restored)).assertExists()
        composeTestRule.runOnIdle { resources.value = japanese }
        restoration.emulateSavedInstanceStateRestore()
        composeTestRule.onNodeWithText(japanese.getString(R.string.change_restored)).assertExists()
        composeTestRule.onNodeWithText(korean.getString(R.string.change_restored)).assertDoesNotExist()
    }
}

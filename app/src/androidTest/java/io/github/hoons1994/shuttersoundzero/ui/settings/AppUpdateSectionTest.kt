package io.github.hoons1994.shuttersoundzero.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import io.github.hoons1994.shuttersoundzero.ui.main.HomeContent
import io.github.hoons1994.shuttersoundzero.ui.main.MainUiState
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.update.AppVersion
import io.github.hoons1994.shuttersoundzero.update.LatestRelease
import io.github.hoons1994.shuttersoundzero.update.RELEASES_PAGE
import io.github.hoons1994.shuttersoundzero.update.UpdateCheckFailure
import io.github.hoons1994.shuttersoundzero.update.UpdateCheckResult
import io.github.hoons1994.shuttersoundzero.update.UpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AppUpdateSectionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun availableReleaseDisplaysVersionAndOpensThatRelease() {
        val release = LatestRelease("v1.5.14", AppVersion(1, 5, 14))
        var opened: String? = null
        show(AppUpdateUiState(result = UpdateCheckResult(UpdateStatus.AVAILABLE, release)),
            onOpen = { opened = it })
        compose.onNodeWithText(text(R.string.app_update_new)).assertExists()
        compose.onNodeWithText("v1.5.13-debug").assertExists()
        compose.onNodeWithText(release.tag).assertExists()
        compose.onNodeWithText(text(R.string.app_update_check)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.app_update_view_release)).performClick()
        assertEquals(release.pageUrl, opened)
    }

    @Test fun latestReleaseShowsOneInstalledVersionAndCheckAction() {
        val release = LatestRelease("v1.5.13", AppVersion(1, 5, 13))
        var checks = 0
        show(AppUpdateUiState(result = UpdateCheckResult(UpdateStatus.UP_TO_DATE, release)), onCheck = { checks++ })
        compose.onNodeWithText("1.5.13", substring = true).assertExists()
        compose.onNodeWithText(text(R.string.app_update_latest)).assertExists()
        compose.onNodeWithText(text(R.string.app_update_view_release)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.app_update_check)).performClick()
        assertEquals(1, checks)
    }

    @Test fun homeNoticePrecedesStatusAndDismissalOnlyHidesThatVersion() {
        val release = mutableStateOf(LatestRelease("v1.5.14", AppVersion(1, 5, 14)))
        val dismissed = mutableStateOf<String?>(null)
        compose.setContent {
            MaterialTheme {
                HomeContent(
                    uiState = MainUiState(hasCscPermission = true, isCscMuted = true),
                    updateAvailable = true,
                    updateNotice = {
                        AvailableUpdateNotice(release.value, dismissed.value) {
                            dismissed.value = release.value.tag
                        }
                    }
                )
            }
        }
        val title = compose.onNodeWithText(text(R.string.app_update_available, "v1.5.14"))
        val hero = compose.onNodeWithText(text(R.string.home_applied))
        assertTrue(title.fetchSemanticsNode().boundsInRoot.top < hero.fetchSemanticsNode().boundsInRoot.top)
        compose.onNodeWithContentDescription(text(R.string.app_update_dismiss)).performClick()
        title.assertDoesNotExist()
        compose.onNode(hasStateDescription(text(R.string.app_update_new))).assertExists()
        compose.runOnIdle { release.value = LatestRelease("v1.5.15", AppVersion(1, 5, 15)) }
        compose.onNodeWithText(text(R.string.app_update_available, "v1.5.15")).assertExists()
    }

    @Test fun checkingPreventsDuplicateTap() {
        show(AppUpdateUiState(isChecking = true))
        compose.onNodeWithText(text(R.string.app_update_checking)).assertIsNotEnabled()
    }

    @Test fun failedLookupKeepsManualReleaseLinkAndRetryAvailable() {
        var checks = 0
        var opened: String? = null
        show(AppUpdateUiState(failure = UpdateCheckFailure.NETWORK),
            onCheck = { checks++ }, onOpen = { opened = it })
        compose.onNodeWithText(text(R.string.app_update_network_failed)).assertExists()
        compose.onNodeWithText(text(R.string.app_update_check)).performClick()
        compose.onNodeWithText(text(R.string.app_update_open_releases)).performClick()
        assertEquals(1, checks)
        assertEquals(RELEASES_PAGE, opened)
    }

    private fun text(id: Int, vararg args: Any) = compose.activity.getString(id, *args)

    private fun show(state: AppUpdateUiState, onCheck: () -> Unit = {}, onOpen: (String) -> Unit = {}) {
        compose.setContent {
            MaterialTheme { AppUpdateContent("1.5.13-debug", state, onCheck, onOpen) }
        }
    }
}

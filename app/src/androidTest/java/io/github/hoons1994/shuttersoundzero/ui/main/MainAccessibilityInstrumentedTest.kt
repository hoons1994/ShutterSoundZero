package io.github.hoons1994.shuttersoundzero.ui.main

import io.github.hoons1994.shuttersoundzero.testing.targetString
import io.github.hoons1994.shuttersoundzero.R
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.hoons1994.shuttersoundzero.ui.AppTheme
import io.github.hoons1994.shuttersoundzero.ui.onboarding.FirstRunNoticeDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MainAccessibilityInstrumentedTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun compactScreenAt200PercentFont_keepsPrimaryFlowReachable() {
        composeTestRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = 2f)
            ) {
                AppTheme(darkTheme = false) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .height(640.dp)
                    ) {
                        HomeContent(uiState = MainUiState())
                    }
                }
            }
        }

        composeTestRule.onNodeWithText("ShutterSoundZero")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getLayout ->
                val results = mutableListOf<TextLayoutResult>()
                assertTrue(getLayout(results))
                val layout = results.single()
                assertEquals(1, layout.lineCount)
                assertFalse(layout.hasVisualOverflow)
            }
        composeTestRule.onNodeWithContentDescription(targetString(R.string.action_settings))
            .assertHasClickAction()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText(targetString(R.string.home_start))
            .performScrollTo()
            .assertHasClickAction()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText(targetString(R.string.setup_apply_camera))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun largeFontFirstRunNoticeScrollsToTheEndAndKeepsConfirmationAccessible() {
        var confirmations = 0
        var deferrals = 0
        composeTestRule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                AppTheme(darkTheme = true) {
                    FirstRunNoticeDialog(onConfirm = { confirmations++ }, onLater = { deferrals++ })
                }
            }
        }
        for (id in listOf(R.string.first_run_purpose, R.string.first_run_notifications)) {
            composeTestRule.onNodeWithText(targetString(id)).performScrollTo().assertIsDisplayed()
        }
        composeTestRule.onNodeWithText(targetString(R.string.action_later)).assertIsDisplayed().performClick()
        composeTestRule.runOnIdle {
            assertEquals(1, deferrals)
            assertEquals(0, confirmations)
        }
        composeTestRule.onNodeWithText(targetString(R.string.first_run_confirm)).assertIsDisplayed().performClick()
        composeTestRule.runOnIdle { assertEquals(1, confirmations) }
    }

    @Test
    fun importantHomeActions_exposeTalkBackLabelsAndActions() {
        composeTestRule.setContent {
            AppTheme(darkTheme = false) {
                HomeContent(uiState = MainUiState())
            }
        }

        composeTestRule.onNodeWithContentDescription(targetString(R.string.action_settings))
            .assertHasClickAction()
        composeTestRule.onNodeWithText(targetString(R.string.home_start))
            .assertHasClickAction()
    }
}

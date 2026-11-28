package io.stamethyst.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.R
import io.stamethyst.config.PerformanceMetric
import io.stamethyst.config.PerformanceOverlayPosition
import io.stamethyst.config.PerformanceOverlayPreset
import io.stamethyst.ui.settings.core.SettingsPerformanceOverlayScreenContent
import io.stamethyst.ui.settings.core.SettingsScreenViewModel
import io.stamethyst.ui.settings.sections.PerformanceSettingsActions
import io.stamethyst.ui.settings.sections.SettingsPerformanceSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** UI-only state. Compiling does not substitute for authorized device execution. */
@RunWith(AndroidJUnit4::class)
class PerformanceOverlaySettingsInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun existingPerformanceSettingNowOpensTheConfigurationPage() {
        var opened = 0
        compose.setContent {
            MaterialTheme {
                SettingsPerformanceSection(
                    SettingsScreenViewModel.UiState(),
                    PerformanceSettingsActions(onGameResolutionSaved = {}, onTargetFpsSelected = {},
                        onFramePacingModeChanged = {}, onRamSaverEnabledChanged = {}, onMtsPatchCacheEnabledChanged = {},
                        onOpenPerformanceOverlay = { opened++ }),
                    settingTitleResId = R.string.settings_performance_overlay_enabled,
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.settings_performance_overlay_enabled)).performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun presetsAndCustomMetricsUseTheSameSavedStateAndPreview() {
        var state by mutableStateOf(SettingsScreenViewModel.UiState(showGamePerformanceOverlay = true))
        compose.setContent {
            MaterialTheme {
                SettingsPerformanceOverlayScreenContent(state,
                    onSettingsChanged = { state = state.copy(performanceOverlaySettings = it) })
            }
        }
        compose.onNodeWithTag("performance_overlay_preset_FULL").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(PerformanceOverlayPreset.FULL.metrics, state.performanceOverlaySettings.metrics) }
        compose.onNodeWithTag("performance_overlay_custom").performScrollTo().performClick()
        compose.onNodeWithTag("performance_overlay_metric_jvm").performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.runOnIdle { assertTrue(PerformanceMetric.JVM in state.performanceOverlaySettings.metrics) }
        compose.onNodeWithTag("performance_overlay_custom").performScrollTo().performClick()
        compose.onNodeWithTag("performance_overlay_preset_FPS").performScrollTo().performClick()
        compose.onNodeWithTag("performance_overlay_custom").performScrollTo().performClick()
        compose.onNodeWithTag("performance_overlay_metric_fps").performScrollTo().assertIsOn().assertIsNotEnabled()
    }

    @Test fun disablingOverlayHidesPreviewAndDisablesOptionsWithoutDiscardingSelection() {
        var state by mutableStateOf(SettingsScreenViewModel.UiState(showGamePerformanceOverlay = true))
        compose.setContent {
            MaterialTheme {
                SettingsPerformanceOverlayScreenContent(state,
                    onEnabledChanged = { state = state.copy(showGamePerformanceOverlay = it) },
                    onSettingsChanged = { state = state.copy(performanceOverlaySettings = it) })
            }
        }
        compose.onNodeWithTag("performance_overlay_preset_FULL").performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.performance_overlay_enable)).performScrollTo().performClick()
        compose.onNodeWithTag("performance_overlay_preview_hud").assertDoesNotExist()
        compose.onNodeWithTag("performance_overlay_preset_FULL").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { assertEquals(PerformanceOverlayPreset.FULL.metrics, state.performanceOverlaySettings.metrics) }
        compose.onNodeWithText(context.getString(R.string.performance_overlay_enable)).performScrollTo().performClick()
        compose.onNodeWithTag("performance_overlay_preview_hud").performScrollTo().assertIsDisplayed()
    }

    @Test fun previewTouchesTheEntireWindowBottomLeftAndPresetsNeverChangeItsHeight() {
        var state by mutableStateOf(SettingsScreenViewModel.UiState(showGamePerformanceOverlay = true))
        compose.setContent {
            MaterialTheme {
                SettingsPerformanceOverlayScreenContent(state,
                    onSettingsChanged = { state = state.copy(performanceOverlaySettings = it) })
            }
        }
        var expectedHeight: Float? = null
        PerformanceOverlayPreset.entries.forEach { preset ->
            compose.onNodeWithTag("performance_overlay_preset_${preset.name}").performScrollTo().performClick()
            compose.onNodeWithTag("performance_overlay_preview_screen").performScrollTo()
            val screen = compose.onNodeWithTag("performance_overlay_preview_screen").fetchSemanticsNode().boundsInRoot
            val hud = compose.onNodeWithTag("performance_overlay_preview_hud").fetchSemanticsNode().boundsInRoot
            assertTrue(abs(screen.left - hud.left) <= 1f)
            assertTrue(abs(screen.bottom - hud.bottom) <= 1f)
            expectedHeight?.let { assertEquals(it, hud.height, 1f) } ?: run { expectedHeight = hud.height }
        }
        compose.runOnIdle { assertEquals(PerformanceOverlayPosition.BOTTOM_LEFT, state.performanceOverlaySettings.position) }
    }
}

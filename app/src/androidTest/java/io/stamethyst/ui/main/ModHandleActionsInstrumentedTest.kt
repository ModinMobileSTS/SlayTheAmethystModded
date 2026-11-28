package io.stamethyst.ui.main

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.R
import io.stamethyst.config.ModPageLayout
import io.stamethyst.model.ModItemUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModHandleActionsInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val item = ModItemUi("test", "test", "/handle-test.jar", "Handle Test", "1.0",
        description = "", dependencies = emptyList(), required = false, installed = true, enabled = false,
        explicitPriority = null, effectivePriority = null)

    @Test fun touchingHandleOpensMoveAndDeleteWithoutOpeningDetailsInBothLayouts() {
        val layout = mutableStateOf(ModPageLayout.COMPACT)
        var moved = 0
        var deleted = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalModPageLayout provides layout.value) {
                    ModCard(item, isDraggedInOverlay = false, showModFileName = false,
                        selectionEnabled = true, fileActionsEnabled = true, dragEnabled = true,
                        callbacks = ModCardCallbacks(onMoveFolderPickerRequest = { moved++ }, onDeleteMod = { deleted++ }))
                }
            }
        }
        for (current in ModPageLayout.entries) {
            compose.runOnIdle { layout.value = current }
            compose.onNodeWithTag("mod_card_drag_handle").performTouchInput { click() }
            compose.onNodeWithTag("mod_details_dialog").assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.main_mod_delete)).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.main_batch_action_move)).assertIsDisplayed().performClick()
            compose.onNodeWithText(context.getString(R.string.main_batch_action_move)).assertDoesNotExist()
            compose.onNodeWithTag("mod_card_drag_handle").performClick()
            compose.onNodeWithText(context.getString(R.string.main_mod_delete)).performClick()
        }
        compose.runOnIdle {
            assertEquals(2, moved)
            assertEquals(2, deleted)
        }
    }

    @Test fun draggingAndLongPressingDoNotOpenMenu() {
        var drags = 0
        compose.setContent {
            MaterialTheme {
                ModCard(item, isDraggedInOverlay = false, showModFileName = false,
                    selectionEnabled = true, fileActionsEnabled = true, dragEnabled = true,
                    callbacks = ModCardCallbacks(onDragStart = { drags++ }))
            }
        }
        compose.onNodeWithTag("mod_card_drag_handle").performTouchInput {
            down(center)
            moveBy(Offset(40f, 0f), delayMillis = 30)
            up()
        }
        compose.runOnIdle { assertEquals(1, drags) }
        compose.onNodeWithText(context.getString(R.string.main_batch_action_move)).assertDoesNotExist()
        compose.onNodeWithTag("mod_card_drag_handle").performTouchInput {
            down(center)
            advanceEventTime(1000)
            up()
        }
        compose.onNodeWithText(context.getString(R.string.main_batch_action_move)).assertDoesNotExist()
        compose.onNodeWithTag("mod_details_dialog").assertDoesNotExist()
    }

    @Test fun disabledHandleDoesNotExposeFileActions() {
        compose.setContent {
            MaterialTheme {
                ModCard(item, isDraggedInOverlay = false, showModFileName = false,
                    selectionEnabled = false, fileActionsEnabled = false, dragEnabled = false,
                    callbacks = ModCardCallbacks(onMoveFolderPickerRequest = { error("Disabled") },
                        onDeleteMod = { error("Disabled") }))
            }
        }
        compose.onNodeWithTag("mod_card_drag_handle").performTouchInput { click() }
        compose.onNodeWithText(context.getString(R.string.main_batch_action_move)).assertDoesNotExist()
    }

    @Test fun requiredAndBatchModeCardsCannotUseTheMenu() {
        val required = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                ModCard(item.copy(required = required.value), isDraggedInOverlay = false,
                    showModFileName = false, selectionEnabled = true, fileActionsEnabled = true,
                    dragEnabled = true, batchSelectionMode = !required.value,
                    callbacks = ModCardCallbacks(onMoveFolderPickerRequest = { error("Restricted") },
                        onDeleteMod = { error("Restricted") }))
            }
        }
        compose.onNodeWithTag("mod_card_drag_handle").performTouchInput { click() }
        compose.onNodeWithText(context.getString(R.string.main_mod_delete)).assertDoesNotExist()
        compose.runOnIdle { required.value = false }
        compose.onNodeWithTag("mod_card_drag_handle").performTouchInput { click() }
        compose.onNodeWithText(context.getString(R.string.main_mod_delete)).assertDoesNotExist()
    }

    @Test fun lockingDragDismissesAnOpenMenuAndPreventsReopening() {
        val enabled = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                ModCard(item, isDraggedInOverlay = false, showModFileName = false,
                    selectionEnabled = true, fileActionsEnabled = true,
                    dragEnabled = true, dragEnabledState = enabled, callbacks = ModCardCallbacks())
            }
        }
        compose.onNodeWithTag("mod_card_drag_handle").performTouchInput { click() }
        compose.onNodeWithText(context.getString(R.string.main_mod_delete)).assertIsDisplayed()
        compose.runOnIdle { enabled.value = false }
        compose.onNodeWithText(context.getString(R.string.main_mod_delete)).assertDoesNotExist()
        compose.onNodeWithTag("mod_card_drag_handle").performTouchInput { click() }
        compose.onNodeWithText(context.getString(R.string.main_mod_delete)).assertDoesNotExist()
    }
}

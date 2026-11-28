package io.stamethyst.ui.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import dev.chrisbanes.haze.rememberHazeState
import io.stamethyst.R
import io.stamethyst.backend.mods.WorkshopLegacyMigration
import io.stamethyst.backend.mods.WorkshopMigrationQueue
import io.stamethyst.ui.LauncherBannerHost
import io.stamethyst.ui.LauncherBannerPage
import io.stamethyst.ui.LauncherBannerState
import io.stamethyst.ui.LocalLauncherBannerState
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LegacyModMigrationInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun openingAndClosingTheListDoesNotStartMigration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var submitted = 0
        val queue = WorkshopMigrationQueue(scope) { _, _, _, _ -> submitted++ }
        compose.setContent {
            MaterialTheme {
                var dialog by remember { mutableStateOf(false) }
                ModsActionsMenu(
                    canEditFolders = true,
                    dragLocked = false,
                    showEnabledModsOnly = false,
                    showUpdateAvailableModsOnly = false,
                    feedbackUnreadCount = 0,
                    checkingUpdates = false,
                    onToggleDragLocked = {},
                    onShowEnabledModsOnlyChange = {},
                    onShowUpdateAvailableModsOnlyChange = {},
                    onAddFolderClick = {},
                    onCheckWorkshopUpdates = {},
                    onOpenFeedbackUpdates = {},
                    migrationEnabled = true,
                    onMigrateLegacyMods = { dialog = true },
                )
                if (dialog) LegacyModMigrationDialog(
                    onDismiss = { dialog = false },
                    queueOverride = queue,
                    entryLoader = { listOf(entry(1uL)) },
                )
            }
        }
        val menu = compose.onNodeWithContentDescription(context.getString(R.string.main_mod_actions_menu))
        val migrateItem = compose.onNodeWithText(context.getString(R.string.main_mod_migration_title))
        val description = compose.onNodeWithText(context.getString(R.string.main_mod_migration_description, 5))
        migrateItem.assertDoesNotExist()
        menu.performClick()
        migrateItem.performClick()
        description.assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.common_action_close)).performClick()
        description.assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, submitted) }
        menu.performClick()
        migrateItem.performClick()
        compose.onNodeWithText(context.getString(R.string.main_mod_migration_confirm)).performClick()
        description.assertExists()
        compose.runOnIdle { assertEquals(1, submitted) }
        scope.cancel()
    }

    @Test fun migrateAllHidesSkippedItemsExpandsPathsOnClickAndSchedulesEligibleItems() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val eligible = entry(1uL)
        val local = WorkshopLegacyMigration.Entry("local", "Local", listOf(File("/sts/mods_library/Local.jar")),
            skip = WorkshopLegacyMigration.Skip.NoWorkshopId)
        val submitted = mutableListOf<WorkshopLegacyMigration.Entry>()
        val queue = WorkshopMigrationQueue(scope) { entry, _, _, _ -> submitted.add(entry) }
        compose.setContent {
            MaterialTheme {
                LegacyModMigrationDialog(onDismiss = {}, queueOverride = queue, entryLoader = { listOf(eligible, local) })
            }
        }
        compose.onNodeWithText(local.title).assertDoesNotExist()
        compose.onNodeWithText(eligible.jars.single().absolutePath).assertDoesNotExist()
        compose.onNodeWithText(eligible.title).performClick()
        compose.onNodeWithText(eligible.jars.single().absolutePath).assertExists()
        compose.onNodeWithText(eligible.destination!!.absolutePath).assertExists()
        compose.runOnIdle { assertEquals(emptyList<WorkshopLegacyMigration.Entry>(), submitted) }
        compose.onNodeWithText(context.getString(R.string.main_mod_migration_all)).performClick()
        compose.runOnIdle { assertEquals(listOf(eligible), submitted) }
        compose.onNodeWithText(context.getString(R.string.main_mod_migration_installed)).assertExists()
        scope.cancel()
    }

    @Test fun activeTaskRemainsVisibleEvenWhenMissingFromReloadedEntryList() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val running = entry(2uL)
        val release = CompletableDeferred<Unit>()
        val queue = WorkshopMigrationQueue(scope) { _, _, _, _ -> release.await() }
        queue.enqueue(listOf(running))
        compose.setContent {
            MaterialTheme {
                LegacyModMigrationDialog(
                    onDismiss = {},
                    queueOverride = queue,
                    entryLoader = { emptyList() },
                )
            }
        }
        compose.onNodeWithText(running.title).assertExists()
        compose.onNodeWithText(context.getString(R.string.main_mod_migration_active_summary, 1)).assertExists()
        compose.onNodeWithText(context.getString(R.string.main_mod_migration_empty)).assertDoesNotExist()
        release.complete(Unit)
        scope.cancel()
    }

    @Test fun bannerMenuTracksMinimalMigrationPreconditionsWithoutModChanges() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val state = mutableStateOf(
            MainScreenViewModel.UiState(
                initializing = true,
                busy = true,
                controlsEnabled = false,
            ),
        )
        compose.setContent {
            MaterialTheme {
                val banner = remember { LauncherBannerState() }
                val haze = rememberHazeState()
                val pager = rememberPagerState { 1 }
                CompositionLocalProvider(LocalLauncherBannerState provides banner) {
                    Box(Modifier.fillMaxSize()) {
                        LauncherBannerPage("mods") {
                            LauncherModsScreenContent(
                                uiState = state.value,
                                actions = MainScreenActions(isHostAvailable = true),
                            )
                        }
                        LauncherBannerHost(
                            state = banner,
                            hazeState = haze,
                            activeKey = "mods",
                            dockKeys = listOf("mods"),
                            pagerState = pager,
                        )
                    }
                }
            }
        }
        val menu = compose.onNodeWithContentDescription(context.getString(R.string.main_mod_actions_menu))
        val migrateItem = compose.onNodeWithText(context.getString(R.string.main_mod_migration_title))
        menu.performClick()
        migrateItem.assertIsEnabled()

        compose.runOnIdle { state.value = state.value.copy(gameProcessRunning = true) }
        migrateItem.assertIsNotEnabled()

        compose.runOnIdle { state.value = state.value.copy(gameProcessRunning = false) }
        migrateItem.assertIsEnabled()

        compose.runOnIdle { state.value = state.value.copy(launchInFlight = true) }
        migrateItem.assertIsNotEnabled()

        compose.runOnIdle { state.value = state.value.copy(launchInFlight = false) }
        migrateItem.assertIsEnabled()

        compose.runOnIdle {
            state.value = state.value.copy(
                storageIssue = MainScreenViewModel.StorageIssueUi("Title", "Message", "Recovery"),
            )
        }
        migrateItem.assertIsNotEnabled()

        compose.runOnIdle { state.value = state.value.copy(storageIssue = null) }
        migrateItem.assertIsEnabled()
    }

    private fun entry(id: ULong) = WorkshopLegacyMigration.Entry(
        "$id", "Example", listOf(File("/sts/mods_library/Example.jar")),
        WorkshopLegacyMigration.WorkshopKey(646570u, id), File("/sts/steamapps/workshop/content/646570/$id"),
    )
}

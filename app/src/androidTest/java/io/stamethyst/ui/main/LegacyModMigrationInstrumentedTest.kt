package io.stamethyst.ui.main

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.R
import io.stamethyst.backend.mods.LegacyModLibraryMigration
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LegacyModMigrationInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun confirmationIsRequiredAndCancelDoesNotMigrate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var confirmed = 0
        compose.setContent {
            MaterialTheme {
                var dialog by remember { mutableStateOf(false) }
                LegacyModMigrationAction(enabled = true) { dialog = true }
                if (dialog) LegacyModMigrationDialog(
                    onDismiss = { dialog = false },
                    onConfirm = { confirmed++; dialog = false },
                )
            }
        }
        val icon = compose.onNodeWithContentDescription(context.getString(R.string.main_mod_migration_title))
        val description = compose.onNodeWithText(context.getString(R.string.main_mod_migration_description))
        icon.performClick()
        description.assertExists()
        compose.onNodeWithText(context.getString(android.R.string.cancel)).performClick()
        description.assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, confirmed) }
        icon.performClick()
        compose.onNodeWithText(context.getString(R.string.main_mod_migration_confirm)).performClick()
        description.assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, confirmed) }
    }

    @Test fun detailsShowBothPathsAndPassThePreviewOnConfirmationOnly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File("/sts/mods_library/Example.jar")
        val destination = File("/sts/mod_packages/migrated/batch/0/content/Example.jar")
        val plan = LegacyModLibraryMigration.Plan(UUID.randomUUID(), listOf(
            LegacyModLibraryMigration.PlannedFile(source, destination, null),
            LegacyModLibraryMigration.PlannedFile(File("/sts/mods_library/Invalid.jar"), null, null),
        ))
        var confirmed: LegacyModLibraryMigration.Plan? = null
        compose.setContent {
            MaterialTheme {
                LegacyModMigrationDialog(onDismiss = {}, onConfirm = { confirmed = it }, previewLoader = { plan })
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.main_mod_migration_view_details)).performClick()
        compose.onNodeWithText(source.absolutePath).assertExists()
        compose.onNodeWithText(destination.absolutePath).assertExists()
        compose.onNodeWithText(context.getString(R.string.main_mod_migration_keep_in_place)).assertExists()
        compose.runOnIdle { assertEquals(null, confirmed) }
        compose.onNodeWithText(context.getString(R.string.common_content_desc_back)).performClick()
        compose.onNodeWithText(context.getString(R.string.main_mod_migration_confirm)).performClick()
        compose.runOnIdle { assertEquals(plan, confirmed) }
    }
}

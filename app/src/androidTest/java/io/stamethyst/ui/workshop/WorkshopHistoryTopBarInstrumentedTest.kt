package io.stamethyst.ui.workshop

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compile offline; device execution needs separate authorization. No downloads or data mutation. */
@RunWith(AndroidJUnit4::class)
class WorkshopHistoryTopBarInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun historyKeepsOneTitleBackAndClearButNoSubtitleOrDownloadCenter() {
        var back = 0
        var cleared = 0
        compose.setContent {
            MaterialTheme {
                WorkshopStandardTopBar(
                    showBackButton = true, activeDownloadTaskCount = 3,
                    title = context.getString(R.string.workshop_history_title), subtitle = "",
                    onBack = { back++ }, onOpenDownloadCenter = null, onClearHistory = { cleared++ },
                )
            }
        }
        compose.onAllNodesWithText(context.getString(R.string.workshop_history_title)).assertCountEquals(1)
        compose.onNodeWithText(context.getString(R.string.workshop_history_subtitle)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.workshop_download_center_title)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.workshop_download_center_with_active_tasks, 3)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.workshop_history_clear)).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.common_content_desc_back)).performClick()
        compose.runOnIdle {
            assertEquals(1, back)
            assertEquals(1, cleared)
        }
    }

    @Test fun subscriptionsKeepTheirSubtitleAndActiveDownloadButton() {
        var downloads = 0
        compose.setContent {
            MaterialTheme {
                WorkshopStandardTopBar(
                    showBackButton = true, activeDownloadTaskCount = 2,
                    title = context.getString(R.string.workshop_subscriptions_title),
                    subtitle = context.getString(R.string.workshop_subscriptions_subtitle),
                    onBack = {}, onOpenDownloadCenter = { downloads++ },
                )
            }
        }
        compose.onNodeWithText(context.getString(R.string.workshop_subscriptions_subtitle)).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.workshop_download_center_with_active_tasks, 2))
            .assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.workshop_history_clear)).assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, downloads) }
    }
}

package io.stamethyst.ui.workshop

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wiring guards supplement the actual top-bar UI tests, not a claim of visual/device acceptance. */
class WorkshopHistoryPresentationTest {
    @Test fun historyRouteDoesNotSupplyASubtitleAndOmitsTheRepeatedListSummary() {
        val screen = source()
        val history = screen.substringAfter("internal fun WorkshopBrowseHistoryScreen(")
            .substringBefore("internal fun WorkshopHeaderPinnedContent(")
        assertFalse(history.contains("subtitle ="))
        assertTrue(screen.contains("if (initialListMode != WorkshopListMode.History) item(key = \"workshop-section-title\")"))
        assertTrue(screen.contains("onOpenDownloadCenter = if (initialListMode == WorkshopListMode.History) null else onOpenDownloadCenter"))
    }

    @Test fun subscriptionSubtitleAndCardDownloadActionsRemainWired() {
        val screen = source()
        val subscriptions = screen.substringAfter("internal fun WorkshopSubscriptionsScreen(")
            .substringBefore("internal fun WorkshopBrowseHistoryScreen(")
        assertTrue(subscriptions.contains("subtitle = stringResource(R.string.workshop_subscriptions_subtitle)"))
        assertTrue(screen.contains("viewModel.download(context.applicationContext, item)"))
        assertTrue(screen.contains("viewModel.clearBrowseHistory(context.applicationContext)"))
    }

    private fun source(): String {
        val root = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .first { File(it, "app/src/main/java").isDirectory }
        return File(root, "app/src/main/java/io/stamethyst/ui/workshop/WorkshopScreen.kt").readText()
    }
}

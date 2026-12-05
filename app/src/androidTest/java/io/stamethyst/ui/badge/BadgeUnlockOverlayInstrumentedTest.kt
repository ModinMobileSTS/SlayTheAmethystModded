package io.stamethyst.ui.badge

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.R
import io.stamethyst.navigation.Route
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BadgeUnlockOverlayInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun unlockBannerDisplaysUnlockAndUpgradeStatesAndHandlesTap() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var tapCount = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            BadgeUnlockCelebrationBanner(
                event = BadgeUnlockEvent(
                    eventId = 1L,
                    badgeId = BadgeCatalog.StarGate.id,
                    tier = BadgeTier.TIER_3,
                    previousTier = BadgeTier.TIER_2,
                    source = BadgeUnlockSource.EARNED,
                ),
                isOnCurrentBadgeDetail = false,
                onTap = { tapCount += 1 },
                onDismiss = {},
            )
        }

        compose.mainClock.advanceTimeBy(420L)
        compose.onNodeWithTag(BADGE_UNLOCK_OVERLAY_TAG).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.badge_upgrade_eyebrow)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.badge_gate_name)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.badge_tier_3_short)).assertDoesNotExist()

        compose.onNodeWithTag(BADGE_UNLOCK_OVERLAY_TAG).performClick()
        compose.mainClock.advanceTimeBy(400L)
        assertEquals(1, tapCount)
    }

    @Test
    fun adjustingManualTierTriggersOverlayHost() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previousState = BadgeStateStore.ensureLoaded(context)
        val previousEditing = previousState.tierEditingEnabled
        val previousOverride = previousState.tierOverrides[BadgeCatalog.ModArchive.id]

        try {
            compose.mainClock.autoAdvance = false
            compose.setContent {
                BadgeUnlockOverlayHost(
                    currentRoute = Route.BadgeDetail(BadgeCatalog.ModArchive.id),
                    suppressed = false,
                    onInspectBadge = {},
                )
            }

            BadgeStateStore.setTierEditingEnabled(context, true)
            BadgeStateStore.setTierOverride(context, BadgeCatalog.ModArchive, 0)
            BadgeStateStore.setTierOverride(context, BadgeCatalog.ModArchive, 2)

            compose.mainClock.advanceTimeBy(420L)
            compose.onNodeWithTag(BADGE_UNLOCK_OVERLAY_TAG).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.badge_unlock_eyebrow)).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.badge_archive_name)).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.badge_tier_2_short)).assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.badge_unlock_showcase_updated)).assertIsDisplayed()
        } finally {
            BadgeStateStore.setTierEditingEnabled(context, true)
            BadgeStateStore.setTierOverride(context, BadgeCatalog.ModArchive, previousOverride)
            BadgeStateStore.setTierEditingEnabled(context, previousEditing)
            BadgeStateStore.pendingUnlocks.value.forEach {
                BadgeStateStore.consumeUnlockEvent(context, it.eventId)
            }
        }
    }
}

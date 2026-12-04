package io.stamethyst.ui.badge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BadgeProgressTest {
    private val initial = BadgeUserState()
    private val today = "2026-12-04"

    @Test
    fun growthBadgesUpgradeAtEachDesignedBoundary() {
        for ((badge, thresholds) in listOf(
            BadgeCatalog.StarGate to listOf(1, 10, 50, 100),
            BadgeCatalog.ModArchive to listOf(1, 5, 20, 50),
            BadgeCatalog.RuneCompiler to listOf(1, 1_000_000, 100_000_000, 1_000_000_000),
        )) {
            assertNull(badge.earnedTier(0))
            for ((i, threshold) in thresholds.withIndex()) {
                assertEquals(BadgeTier.entries.getOrNull(i - 1), badge.earnedTier(threshold - 1L))
                assertEquals(BadgeTier.entries[i], badge.earnedTier(threshold.toLong()))
            }
            assertEquals(BadgeTier.TIER_4, badge.earnedTier(3_000_000_000L))
        }
    }

    @Test
    fun eachLaunchCountsOnceAndKeepsItsFirstAwardDate() {
        val first = initial.withLaunch("one", today)
        val next = first.withLaunch("one", today).withLaunch("two", "2026-12-05")
        assertEquals(2L, next.count(BadgeCatalog.StarGate))
        assertEquals(today, next.date(BadgeCatalog.StarGate))
        assertEquals("", next.date(BadgeCatalog.RuneCompiler))
    }

    @Test
    fun manualTiersOnlyAffectDisplayWhileEditingIsEnabled() {
        val gate = BadgeCatalog.StarGate
        val archive = BadgeCatalog.ModArchive
        val ember = BadgeCatalog.LastEmber
        val edited = initial.withLaunch("one", today).copy(
            tierEditingEnabled = true,
            tierOverrides = mapOf(gate.id to 0, archive.id to 4, ember.id to 2),
        ).withLaunch("two", today)

        assertNull(edited.tier(gate))
        assertEquals(BadgeTier.TIER_4, edited.tier(archive))
        assertNull(edited.tier(ember))
        assertEquals(1, edited.collectedCount)
        assertEquals(2L, edited.count(gate))
        assertEquals(today, edited.date(gate))
        assertEquals(0L, edited.count(archive))

        val disabled = edited.copy(tierEditingEnabled = false)
        assertEquals(BadgeTier.TIER_1, disabled.tier(gate))
        assertNull(disabled.tier(archive))
        assertEquals(edited.tier(archive), disabled.copy(tierEditingEnabled = true).tier(archive))
    }

    @Test
    fun historyAndRepeatDownloadsMergeByItemAcrossUpdates() {
        val state = initial.withDownloads(setOf("42"), today)
            .withDownloads(setOf("42", "72"), "2026-11-12")
            .withDownloads(setOf("42"), today)
        assertEquals(2L, state.count(BadgeCatalog.ModArchive))
        assertEquals("2026-11-12", state.date(BadgeCatalog.ModArchive))
        assertEquals(1, state.collectedCount)
    }

    @Test
    fun emberIsVisibleBeforeTheFirstCrashAndKeepsItsAwardDate() {
        val ember = BadgeCatalog.LastEmber
        assertEquals(0, initial.collectedCount)
        assertEquals(4, initial.visibleBadges.size)
        assertTrue(ember in initial.visibleBadges)
        assertEquals("", initial.date(ember))
        assertEquals("badges/last_ember_locked.webp", ember.previewAsset(ember.earnedTier(initial.count(ember))))
        val state = initial.withCrash(today).withCrash("2026-12-05")
        assertEquals(initial.visibleBadges, state.visibleBadges)
        assertEquals(1, state.collectedCount)
        assertEquals(today, state.date(ember))
        assertEquals("badges/last_ember_1.webp", ember.previewAsset(ember.earnedTier(state.count(ember))))
    }

    @Test
    fun segmentedProgressAndCompactLabelAlignWithMilestones() {
        val gate = BadgeCatalog.StarGate
        assertEquals(0f, gate.segmentedProgress(0L), 1e-4f)
        assertEquals(0.25f, gate.segmentedProgress(1L), 1e-4f)
        assertEquals(0.50f, gate.segmentedProgress(10L), 1e-4f)
        assertEquals(0.75f, gate.segmentedProgress(50L), 1e-4f)
        assertEquals(1.0f, gate.segmentedProgress(100L), 1e-4f)
        assertEquals(1.0f, gate.segmentedProgress(250L), 1e-4f)
        assertEquals("0 / 1", gate.compactProgressLabel(0L))
        assertEquals("12 / 50", gate.compactProgressLabel(12L))
        assertEquals("120", gate.compactProgressLabel(120L))

        val compiler = BadgeCatalog.RuneCompiler
        assertEquals("0 / 1", compiler.compactProgressLabel(0L))
        assertEquals("12,345 / 1M", compiler.compactProgressLabel(12_345L))
        assertEquals("1,500,000,000", compiler.compactProgressLabel(1_500_000_000L))
    }

    @Test
    fun earnedUnlockDetectsFirstUnlockAndUpgradesWithoutDuplicateNoise() {
        val gate = BadgeCatalog.StarGate
        val launch1 = initial.withLaunch("l1", today)
        val firstEvent = detectEarnedUnlock(gate, initial, launch1, eventId = 1L)
        assertNotNull(firstEvent)
        assertEquals(BadgeTier.TIER_1, firstEvent!!.tier)
        assertNull(firstEvent.previousTier)
        assertFalse(firstEvent.isUpgrade)
        assertEquals(BadgeUnlockSource.EARNED, firstEvent.source)

        val launch2 = launch1.withLaunch("l2", today)
        assertNull(detectEarnedUnlock(gate, launch1, launch2, eventId = 2L))

        val launch10 = launch2.copy(launchCount = 10)
        val upgradeEvent = detectEarnedUnlock(gate, launch2, launch10, eventId = 3L)
        assertNotNull(upgradeEvent)
        assertEquals(BadgeTier.TIER_2, upgradeEvent!!.tier)
        assertEquals(BadgeTier.TIER_1, upgradeEvent.previousTier)
        assertTrue(upgradeEvent.isUpgrade)
    }

    @Test
    fun manualTierAdjustmentTriggersUnlockWhenTierEditingIsEnabled() {
        val gate = BadgeCatalog.StarGate
        val editable = initial.copy(tierEditingEnabled = true)

        // Disabled mode never emits manual unlock
        assertNull(
            detectManualTierUnlock(
                badge = gate,
                previousState = initial,
                nextState = initial.copy(tierOverrides = mapOf(gate.id to 1)),
                selectedLevel = 1,
                eventId = 1L,
            ),
        )

        // Locked -> Tier I unlocks
        val tier1State = editable.copy(tierOverrides = mapOf(gate.id to 1))
        val tier1Event = detectManualTierUnlock(gate, editable, tier1State, selectedLevel = 1, eventId = 2L)
        assertNotNull(tier1Event)
        assertEquals(BadgeTier.TIER_1, tier1Event!!.tier)
        assertFalse(tier1Event.isUpgrade)
        assertEquals(BadgeUnlockSource.MANUAL_TIER_EDIT, tier1Event.source)

        // Selecting the exact same manual tier again is a no-op
        assertNull(detectManualTierUnlock(gate, tier1State, tier1State, selectedLevel = 1, eventId = 3L))

        // Tier I -> Tier III triggers upgrade
        val tier3State = editable.copy(tierOverrides = mapOf(gate.id to 3))
        val tier3Event = detectManualTierUnlock(gate, tier1State, tier3State, selectedLevel = 3, eventId = 4L)
        assertNotNull(tier3Event)
        assertEquals(BadgeTier.TIER_3, tier3Event!!.tier)
        assertEquals(BadgeTier.TIER_1, tier3Event.previousTier)
        assertTrue(tier3Event.isUpgrade)

        // Tier III -> Tier II still plays obtain effect (non-upgrade)
        val tier2State = editable.copy(tierOverrides = mapOf(gate.id to 2))
        val tier2Event = detectManualTierUnlock(gate, tier3State, tier2State, selectedLevel = 2, eventId = 5L)
        assertNotNull(tier2Event)
        assertEquals(BadgeTier.TIER_2, tier2Event!!.tier)
        assertFalse(tier2Event.isUpgrade)

        // Selecting Locked (0) does NOT trigger unlock
        val lockedState = editable.copy(tierOverrides = mapOf(gate.id to 0))
        assertNull(detectManualTierUnlock(gate, tier2State, lockedState, selectedLevel = 0, eventId = 6L))

        // Restoring automatic progression from locked when actually earned triggers unlock
        val earnedButLocked = editable.withLaunch("l1", today).copy(tierOverrides = mapOf(gate.id to 0))
        val restoredAuto = earnedButLocked.copy(tierOverrides = emptyMap())
        val autoEvent = detectManualTierUnlock(gate, earnedButLocked, restoredAuto, selectedLevel = null, eventId = 7L)
        assertNotNull(autoEvent)
        assertEquals(BadgeTier.TIER_1, autoEvent!!.tier)
        assertFalse(autoEvent.isUpgrade)
    }

    @Test
    fun unlockQueueMergesEarnedEventsAndPrioritizesLatestManualEdit() {
        val earned1 = BadgeUnlockEvent(1L, BadgeCatalog.StarGate.id, BadgeTier.TIER_1, null, BadgeUnlockSource.EARNED)
        val earned2 = BadgeUnlockEvent(2L, BadgeCatalog.ModArchive.id, BadgeTier.TIER_1, null, BadgeUnlockSource.EARNED)
        val earned1Up = BadgeUnlockEvent(3L, BadgeCatalog.StarGate.id, BadgeTier.TIER_2, BadgeTier.TIER_1, BadgeUnlockSource.EARNED)

        var queue = enqueueBadgeUnlockEvent(emptyList(), earned1)
        queue = enqueueBadgeUnlockEvent(queue, earned2)
        queue = enqueueBadgeUnlockEvent(queue, earned1Up)
        assertEquals(2, queue.size)
        assertEquals(BadgeCatalog.StarGate.id, queue[0].badgeId)
        assertEquals(BadgeTier.TIER_2, queue[0].tier)
        assertNull(queue[0].previousTier)

        val manual1 = BadgeUnlockEvent(4L, BadgeCatalog.LastEmber.id, BadgeTier.TIER_1, null, BadgeUnlockSource.MANUAL_TIER_EDIT)
        val manual2 = BadgeUnlockEvent(5L, BadgeCatalog.RuneCompiler.id, BadgeTier.TIER_4, BadgeTier.TIER_3, BadgeUnlockSource.MANUAL_TIER_EDIT)
        queue = enqueueBadgeUnlockEvent(queue, manual1)
        queue = enqueueBadgeUnlockEvent(queue, manual2)
        assertEquals(3, queue.size)
        assertEquals(5L, queue[0].eventId)
        assertEquals(BadgeUnlockSource.MANUAL_TIER_EDIT, queue[0].source)
        assertEquals(BadgeCatalog.StarGate.id, queue[1].badgeId)
        assertEquals(BadgeCatalog.ModArchive.id, queue[2].badgeId)

        // Only earned unlocks persist across serialization
        val serialized = serializePendingEarnedUnlocks(queue)
        var nextId = 100L
        val restored = deserializePendingEarnedUnlocks(serialized) { nextId++ }
        assertEquals(2, restored.size)
        assertEquals(BadgeCatalog.StarGate.id, restored[0].badgeId)
        assertEquals(BadgeTier.TIER_2, restored[0].tier)
        assertEquals(BadgeCatalog.ModArchive.id, restored[1].badgeId)
        assertEquals(BadgeTier.TIER_1, restored[1].tier)
    }
}

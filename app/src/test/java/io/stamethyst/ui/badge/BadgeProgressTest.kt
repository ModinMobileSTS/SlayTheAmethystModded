package io.stamethyst.ui.badge

import org.junit.Assert.assertEquals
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
}

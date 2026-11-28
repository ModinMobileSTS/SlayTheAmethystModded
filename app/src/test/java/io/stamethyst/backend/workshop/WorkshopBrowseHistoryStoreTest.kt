package io.stamethyst.backend.workshop

import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkshopBrowseHistoryStoreTest {
    @get:Rule
    val temporary = TemporaryFolder(
        generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
            .resolve("agent-tmp/workshop-history-tests").apply { mkdirs() },
    )

    @Test
    fun newStoreIsEmptyAndReadDoesNotRecordVisits() {
        val file = file()
        assertTrue(WorkshopBrowseHistoryStore(file).list().isEmpty())
        assertTrue(WorkshopBrowseHistoryStore(file).list().isEmpty())
    }

    @Test
    fun visitsSurviveReopeningWithAllMarketCardFieldsAndUnsignedIds() {
        val file = file()
        val item = item(ULong.MAX_VALUE).copy(
            appId = UInt.MAX_VALUE,
            authorName = "作者",
            previewUrl = "https://example.com/preview.jpg",
            description = "简介",
            fileSizeBytes = 123_456L,
            updatedAtMillis = 123L,
            downloadCount = 987L,
            rating = WorkshopItemRating(4),
            author = WorkshopAuthor("作者", "https://steamcommunity.com/id/test", "76561198000000000", "https://example.com/avatar"),
        )
        WorkshopBrowseHistoryStore(file).recordVisit(item.appId, item.publishedFileId, item)
        assertEquals(listOf(item), WorkshopBrowseHistoryStore(file).list())
    }

    @Test
    fun repeatVisitMovesToFrontWithoutDuplicatesAndUpdatesSummary() {
        val store = WorkshopBrowseHistoryStore(file())
        store.visit(item(1uL))
        store.visit(item(2uL))
        store.visit(item(1uL).copy(title = "Updated"))
        assertEquals(listOf(1uL, 2uL), store.list().map { it.publishedFileId })
        assertEquals("Updated", store.list().first().title)
    }

    @Test
    fun identityIncludesAppId() {
        val store = WorkshopBrowseHistoryStore(file())
        store.visit(item(1uL))
        store.visit(item(1uL).copy(appId = 123u))
        assertEquals(listOf(123u, 646570u), store.list().map { it.appId })
    }

    @Test
    fun onlyMostRecentTwoHundredVisitsAreKept() {
        val store = WorkshopBrowseHistoryStore(file())
        (1..205).forEach { store.visit(item(it.toULong())) }
        assertEquals(200, store.list().size)
        assertEquals((205 downTo 6).map(Int::toULong), store.list().map { it.publishedFileId })
    }

    @Test
    fun visitingByIdKeepsExistingRichSummaryAndBoundsDescription() {
        val store = WorkshopBrowseHistoryStore(file())
        store.visit(item(1uL).copy(description = "a".repeat(2000), rating = WorkshopItemRating(5)))
        store.recordVisit(646570u, 1uL)
        assertEquals("Mod 1", store.list().single().title)
        assertEquals(1000, store.list().single().description.length)
        assertEquals(WorkshopItemRating(5), store.list().single().rating)
    }

    @Test
    fun metadataEnrichmentDoesNotChangeOrderOrAddUnvisitedItems() {
        val store = WorkshopBrowseHistoryStore(file())
        store.visit(item(1uL))
        store.visit(item(2uL))
        store.updateSummary(item(1uL).copy(title = "Enriched", downloadCount = 42))
        store.updateSummary(item(3uL))
        assertEquals(listOf(2uL, 1uL), store.list().map { it.publishedFileId })
        assertEquals("Enriched", store.list().last().title)
        assertEquals(42L, store.list().last().downloadCount)
    }

    @Test
    fun partialUpdatesDoNotEraseKnownCardMetadata() {
        val store = WorkshopBrowseHistoryStore(file())
        val rich = item(1uL).copy(previewUrl = "https://example.com/a.jpg", authorName = "Author",
            fileSizeBytes = 456, updatedAtMillis = 789, downloadCount = 123, rating = WorkshopItemRating(4))
        store.visit(rich)
        store.updateSummary(item(1uL).copy(title = "", description = ""))
        assertEquals(rich, store.list().single())
    }

    @Test
    fun clearSurvivesReopeningAndRecoveryAndLateMetadataUpdates() {
        val file = file()
        val store = WorkshopBrowseHistoryStore(file)
        store.visit(item(1uL))
        store.visit(item(2uL))
        store.clear()
        store.updateSummary(item(1uL))
        file.writeText("damaged")
        assertTrue(WorkshopBrowseHistoryStore(file).list().isEmpty())
        store.visit(item(3uL))
        assertEquals(listOf(3uL), store.list().map { it.publishedFileId })
    }

    @Test
    fun malformedRowsAreSkippedWithoutLosingValidRows() {
        val file = file()
        file.writeText("""[null,{},{"publishedFileId":"0","appId":"646570"},{"publishedFileId":"12","appId":"646570","title":"Valid"}]""")
        assertEquals(listOf(12uL), WorkshopBrowseHistoryStore(file).list().map { it.publishedFileId })
    }

    @Test
    fun invalidOptionalRatingDoesNotDiscardTheWholeHistory() {
        val file = file()
        file.writeText("""[{"publishedFileId":"12","appId":"646570","title":"Valid","rating":{"score":"bad"}}]""")
        assertEquals("Valid", WorkshopBrowseHistoryStore(file).list().single().title)
        assertNull(WorkshopBrowseHistoryStore(file).list().single().rating)
    }

    @Test
    fun clearReportsFailureWhenRecoveryCopyCannotBeRemoved() {
        val file = file()
        val store = WorkshopBrowseHistoryStore(file)
        store.visit(item(1uL))
        val backup = File(file.parentFile, "${file.name}.bak").apply { mkdirs() }
        File(backup, "unexpected").writeText("blocked")
        assertThrows(IOException::class.java) { store.clear() }
    }

    @Test
    fun unreadablePrimaryIsNotOverwrittenAsAnEmptyHistory() {
        val file = file()
        file.mkdirs()
        assertThrows(IOException::class.java) { WorkshopBrowseHistoryStore(file).visit(item(1uL)) }
        assertTrue(file.isDirectory)
    }

    @Test
    fun simultaneousStoreInstancesDoNotLoseVisits() {
        val file = file()
        val executor = Executors.newFixedThreadPool(4)
        try {
            val tasks = (1..20).map { id ->
                executor.submit { WorkshopBrowseHistoryStore(file).visit(item(id.toULong())) }
            }
            tasks.forEach { it.get(10, TimeUnit.SECONDS) }
            assertEquals((1..20).map(Int::toULong).toSet(),
                WorkshopBrowseHistoryStore(file).list().map { it.publishedFileId }.toSet())
        } finally {
            executor.shutdownNow()
        }
    }

    private fun file() = File(temporary.root, "browse-history.json")
    private fun item(id: ULong) = WorkshopItemSummary(id, 646570u, "Mod $id", "", "")
    private fun WorkshopBrowseHistoryStore.visit(item: WorkshopItemSummary) =
        recordVisit(item.appId, item.publishedFileId, item)
}

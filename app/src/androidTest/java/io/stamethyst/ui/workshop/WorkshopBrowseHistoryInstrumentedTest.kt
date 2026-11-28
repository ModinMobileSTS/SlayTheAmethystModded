package io.stamethyst.ui.workshop

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.backend.workshop.WorkshopBrowseHistoryStore
import io.stamethyst.backend.workshop.WorkshopItemRating
import io.stamethyst.backend.workshop.WorkshopItemSummary
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkshopBrowseHistoryInstrumentedTest {
    @Test
    fun aiCardSummaryIsRecordedWithoutNeedingABrowseResultAndLoadedLocally() = runBlocking {
        withHistoryContext { context ->
            val model = withContext(Dispatchers.Main) { WorkshopViewModel() }
            try {
                val item = WorkshopItemSummary(987uL, 646570u, "AI result", "", "", rating = WorkshopItemRating(4))
                withContext(Dispatchers.Main) {
                    model.rememberDetailSummary(item)
                    model.recordBrowseVisit(context, item.appId, item.publishedFileId, null)
                }
                awaitStored(context) { it == listOf(item) }
                withContext(Dispatchers.Main) {
                    assertTrue(model.uiState.items.isEmpty())
                    model.showBrowseHistory(context)
                    val state = withTimeout(5000) {
                        snapshotFlow { model.uiState }
                            .first { !it.browseLoading && it.listMode == WorkshopListMode.History }
                    }
                    assertEquals(listOf(item), state.items)
                    assertFalse(state.hasMorePages)
                    assertNull(state.errorMessage)
                }
            } finally {
                withContext(Dispatchers.Main) { model.viewModelScope.cancel() }
            }
        }
    }

    @Test
    fun enrichmentDoesNotCreateUnvisitedItemsAndClearDoesNotReinsertLateMetadata() = runBlocking {
        withHistoryContext { context ->
            val model = withContext(Dispatchers.Main) { WorkshopViewModel() }
            val first = WorkshopItemSummary(1uL, 646570u, "First", "", "")
            val second = first.copy(publishedFileId = 2uL, title = "Second")
            try {
                withContext(Dispatchers.Main) {
                    model.recordBrowseVisit(context, first.appId, first.publishedFileId, first)
                    model.recordBrowseVisit(context, second.appId, second.publishedFileId, second)
                    model.updateBrowseHistorySummary(context, first.copy(title = "Enriched"))
                }
                awaitStored(context) { it.map { item -> item.title } == listOf("Second", "Enriched") }
                withContext(Dispatchers.Main) {
                    model.clearBrowseHistory(context)
                    model.updateBrowseHistorySummary(context, first)
                }
                awaitStored(context, List<WorkshopItemSummary>::isEmpty)
                withContext(Dispatchers.Main) {
                    val state = withTimeout(5000) {
                        snapshotFlow { model.uiState }
                            .first { it.listMode == WorkshopListMode.History && !it.browseLoading }
                    }
                    assertTrue(state.items.isEmpty())
                }
            } finally {
                withContext(Dispatchers.Main) { model.viewModelScope.cancel() }
            }
        }
    }

    private suspend fun awaitStored(context: Context, predicate: (List<WorkshopItemSummary>) -> Boolean) {
        withTimeout(5000) {
            while (!withContext(Dispatchers.IO) { predicate(WorkshopBrowseHistoryStore(context).list()) }) delay(10)
        }
    }

    private suspend fun withHistoryContext(block: suspend (Context) -> Unit) {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(target.cacheDir, "history-test-${System.nanoTime()}").apply { mkdirs() }
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
        }
        try {
            block(context)
        } finally {
            withContext(Dispatchers.IO) { root.deleteRecursively() }
        }
    }
}

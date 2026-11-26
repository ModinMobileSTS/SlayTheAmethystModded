package top.apricityx.workshop.workshop

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.toList
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DirectTransferCountersTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun singleJarReportsPartialWritesBeforeFileCompletion() = runBlocking {
        val body = ByteArray(131072)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).code(200).protocol(Protocol.HTTP_1_1)
                .message("OK").body(body.toResponseBody()).build()
        }.build()
        val progress = mutableListOf<DownloadEvent.Progress>()
        DirectWorkshopDownloader(client).download(
            WorkshopDownloadRequest(646570u, 1uL, tmp.newFolder()),
            ResolvedWorkshopItem.DirectUrlItem("mod.jar", "https://example.invalid/mod", body.size.toLong(), "Mod", "{}"),
            { if (it is DownloadEvent.Progress) progress += it }, {},
        )
        assertTrue(progress.any { it.completedFiles == 0 && it.writeProgressBytes in 1L until body.size.toLong() })
        assertTrue(progress.all { it.writeTotalBytes == body.size.toLong() })
        assertTrue(progress.zipWithNext().all { (a, b) -> a.writeProgressBytes <= b.writeProgressBytes })
        assertEquals(body.size.toLong(), progress.last().writeProgressBytes)
    }

    @Test fun resumeCountsOnlyNewPayloadAndCompletedCacheCountsNoTraffic() = runBlocking {
        val dir = tmp.newFolder()
        dir.resolve("example.jar.part").writeBytes(ByteArray(80))
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            assertEquals("bytes=80-", chain.request().header("Range"))
            Response.Builder().request(chain.request()).code(206).protocol(Protocol.HTTP_1_1)
                .message("Partial Content").body(ByteArray(20).toResponseBody()).build()
        }.build()
        val request = WorkshopDownloadRequest(646570u, 1uL, dir)
        val item = ResolvedWorkshopItem.DirectUrlItem("example.jar", "https://example.invalid/content", 100, "Example", "{}")
        val progress = mutableListOf<DownloadEvent.Progress>()
        val downloader = DirectWorkshopDownloader(client)
        suspend fun collect() = downloader.download(request, item, { if (it is DownloadEvent.Progress) progress += it }, {})
        collect()
        assertEquals(100L, progress.last().writtenBytes)
        assertEquals(20L, progress.last().receivedBytes)
        assertEquals(20L, progress.last().diskWriteBytes)
        assertEquals(80L, progress.first().writeProgressBytes)
        assertEquals(100L, progress.last().writeProgressBytes)
        progress.clear()
        collect()
        assertEquals(100L, progress.single().writtenBytes)
        assertEquals(0L, progress.single().receivedBytes)
        assertEquals(0L, progress.single().diskWriteBytes)
        assertEquals(1, calls)
    }

    @Test fun isolatedDownloadKeepsPublisherFilenameAndExcludesDownloaderFiles() = runBlocking {
        val payload = tmp.newFolder("payload")
        val work = tmp.newFolder("work")
        val body = "steam package".toByteArray()
        val metadata = """{"response":{"publishedfiledetails":[{"publishedfileid":"123","result":1,"title":"Example","filename":"Folder/Case ? Mod.jar","file_url":"https://example.invalid/mod","file_size":${body.size},"consumer_app_id":646570,"time_updated":12345}]}}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val bytes = if (chain.request().url.host == "example.invalid") body else metadata.toByteArray()
            Response.Builder().request(chain.request()).code(200).protocol(Protocol.HTTP_1_1)
                .message("OK").body(bytes.toResponseBody()).build()
        }.build()
        val events = WorkshopDownloadEngine.createDefault(client)
            .download(WorkshopDownloadRequest(646570u, 123uL, payload, work)).toList()
        val completed = events.filterIsInstance<DownloadEvent.Completed>().single()
        assertEquals("Case ? Mod.jar", completed.files.single().relativePath)
        assertEquals(emptyList<String>(), completed.originalDirectories)
        assertEquals(listOf("Case ? Mod.jar"), payload.list()?.toList())
        assertEquals(setOf("download.log", "metadata.json"), work.list()?.toSet())
        assertFalse(payload.resolve("metadata.json").exists())
    }

    @Test fun sharedTransferStillResolvesThatItemsLatestPayloadOnEveryRun() = runBlocking {
        var resolves = 0
        val body = ByteArray(10)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val bytes = if (chain.request().url.host == "example.invalid") {
                body
            } else {
                val version = ++resolves
                """{"response":{"publishedfiledetails":[{"publishedfileid":"123","result":1,"filename":"Version $version.jar","file_url":"https://example.invalid/mod","file_size":${body.size},"consumer_app_id":646570,"time_updated":$version}]}}""".toByteArray()
            }
            Response.Builder().request(chain.request()).code(200).protocol(Protocol.HTTP_1_1)
                .message("OK").body(bytes.toResponseBody()).build()
        }.build()
        val engine = WorkshopDownloadEngine.createDefault(client, batchTransfer = WorkshopBatchTransfer(8))
        for (version in 1..2) {
            val events = engine.download(WorkshopDownloadRequest(646570u, 123uL,
                tmp.newFolder("payload-$version"), tmp.newFolder("work-$version"))).toList()
            assertEquals("Version $version.jar", events.filterIsInstance<DownloadEvent.Completed>().single().files.single().relativePath)
        }
        assertEquals(2, resolves)
    }
}

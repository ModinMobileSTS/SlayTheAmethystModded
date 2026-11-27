package top.apricityx.workshop.workshop

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okio.Timeout
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.reflect.KClass

class WorkshopHttpCancellationTest {
    @Test
    fun publishedFileResolverCancelsUnderlyingHttpCallOnCoroutineCancellation() = runBlocking {
        withTimeout(5_000) {
            val call = BlockingCall()
            val resolver = PublishedFileResolver(Call.Factory { call })
            val job = launch(Dispatchers.IO) {
                resolver.resolve(appId = 646570u, publishedFileId = 12345uL, exact = true)
            }
            assertTrue("Expected execute() to start", call.started.await(2, TimeUnit.SECONDS))
            job.cancel()
            job.join()
            assertTrue("Expected OkHttp call.cancel() on coroutine cancellation", call.cancelled.get())
        }
    }

    @Test
    fun directWorkshopDownloaderCancelsUnderlyingHttpCallOnCoroutineCancellation() = runBlocking {
        withTimeout(5_000) {
            val call = BlockingCall()
            val downloader = DirectWorkshopDownloader(Call.Factory { call })
            val root = Files.createTempDirectory("direct-cancel-test").toFile()
            try {
                val request = WorkshopDownloadRequest(
                    appId = 646570u,
                    publishedFileId = 12345uL,
                    outputDir = File(root, "payload").apply { mkdirs() },
                    workDir = File(root, "work").apply { mkdirs() },
                )
                val item = ResolvedWorkshopItem.DirectUrlItem(
                    fileName = "mod.jar",
                    fileUrl = "https://example.invalid/mod.jar",
                    size = 1024L,
                    title = "Example",
                    metadataJson = "{}",
                )
                val job = launch(Dispatchers.IO) {
                    downloader.download(request, item, emit = {}, log = {})
                }
                assertTrue("Expected execute() to start", call.started.await(2, TimeUnit.SECONDS))
                job.cancel()
                job.join()
                assertTrue("Expected OkHttp call.cancel() on coroutine cancellation", call.cancelled.get())
            } finally {
                root.deleteRecursively()
            }
        }
    }

    private class BlockingCall : Call {
        val started = CountDownLatch(1)
        private val release = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        private val executed = AtomicBoolean(false)

        override fun request(): Request = Request.Builder().url("https://example.invalid/").build()

        override fun execute(): Response {
            executed.set(true)
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            throw IOException("cancelled")
        }

        override fun enqueue(responseCallback: Callback) = throw UnsupportedOperationException()

        override fun cancel() {
            cancelled.set(true)
            release.countDown()
        }

        override fun isExecuted(): Boolean = executed.get()
        override fun isCanceled(): Boolean = cancelled.get()
        override fun timeout(): Timeout = Timeout.NONE
        override fun clone(): Call = BlockingCall()
        override fun <T : Any> tag(type: KClass<T>): T? = null
        override fun <T> tag(type: Class<out T>): T? = null
        override fun <T : Any> tag(type: KClass<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        override fun <T : Any> tag(type: Class<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
    }
}

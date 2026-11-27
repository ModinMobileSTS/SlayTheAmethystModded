package top.apricityx.workshop.steam.protocol

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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

class SteamDirectoryClientCancellationTest {
    @Test
    fun loadServersCancelsUnderlyingHttpCallOnCoroutineCancellation() = runBlocking {
        withTimeout(5_000) {
            val call = BlockingCall()
            val client = SteamDirectoryClient(Call.Factory { call })
            val job = launch(Dispatchers.IO) { client.loadServers() }
            assertTrue("Expected execute() to start", call.started.await(2, TimeUnit.SECONDS))
            job.cancel()
            job.join()
            assertTrue("Expected OkHttp call.cancel() on coroutine cancellation", call.cancelled.get())
        }
    }

    @Test
    fun loadContentServersCancelsUnderlyingHttpCallOnCoroutineCancellation() = runBlocking {
        withTimeout(5_000) {
            val call = BlockingCall()
            val client = SteamDirectoryClient(Call.Factory { call })
            val job = launch(Dispatchers.IO) { client.loadContentServers() }
            assertTrue("Expected execute() to start", call.started.await(2, TimeUnit.SECONDS))
            job.cancel()
            job.join()
            assertTrue("Expected OkHttp call.cancel() on coroutine cancellation", call.cancelled.get())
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

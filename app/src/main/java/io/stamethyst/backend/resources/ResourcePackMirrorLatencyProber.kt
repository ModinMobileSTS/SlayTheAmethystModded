package io.stamethyst.backend.resources

import android.content.Context
import io.stamethyst.BuildConfig
import io.stamethyst.backend.github.HttpRequestControl
import io.stamethyst.backend.github.WattToolkitAcceleratedHttp
import io.stamethyst.backend.github.withHttpOptions
import io.stamethyst.backend.update.UpdateSource
import io.stamethyst.backend.update.toGithubMirrorHttpException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request

internal enum class MirrorProbeStatus {
    PROBING,
    REACHABLE,
    UNREACHABLE,
}

internal enum class MirrorLatencyTier {
    FAST,
    MEDIUM,
    SLOW,
    UNAVAILABLE,
}

internal data class MirrorLatencySample(
    val source: UpdateSource,
    val status: MirrorProbeStatus = MirrorProbeStatus.PROBING,
    val latencyMs: Long? = null,
    val errorHint: String? = null,
) {
    val isReachable: Boolean
        get() = status == MirrorProbeStatus.REACHABLE && latencyMs != null
}

internal object ResourcePackMirrorLatencyProber {
    private const val PROBE_CONNECT_TIMEOUT_MS = 3_500
    private const val PROBE_READ_TIMEOUT_MS = 4_500
    private const val PROBE_CALL_TIMEOUT_MS = 5_000L
    private const val USER_AGENT = "SlayTheAmethyst-MirrorProbe"
    private const val FALLBACK_PROBE_URL = "https://github.com/ModinMobileSTS/SlayTheAmethystModded"
    private const val FAST_THRESHOLD_MS = 450L
    private const val MEDIUM_THRESHOLD_MS = 1_200L
    private const val RECOMMEND_MIN_DELTA_MS = 250L
    private const val RECOMMEND_MIN_RATIO = 1.35

    fun classifyTier(sample: MirrorLatencySample?): MirrorLatencyTier {
        if (sample == null || sample.status != MirrorProbeStatus.REACHABLE) {
            return MirrorLatencyTier.UNAVAILABLE
        }
        val latency = sample.latencyMs ?: return MirrorLatencyTier.UNAVAILABLE
        return when {
            latency <= FAST_THRESHOLD_MS -> MirrorLatencyTier.FAST
            latency <= MEDIUM_THRESHOLD_MS -> MirrorLatencyTier.MEDIUM
            else -> MirrorLatencyTier.SLOW
        }
    }

    fun resolveProbeTargetUrl(
        configuredUrls: Array<String> = BuildConfig.RESOURCE_PACK_DOWNLOAD_URLS,
    ): String {
        val normalized = configuredUrls
            .asSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toList()
        return normalized.firstOrNull { UpdateSource.isMirrorableGithubUrl(it) }
            ?: normalized.firstOrNull()
            ?: FALLBACK_PROBE_URL
    }

    fun findFastestReachable(
        samples: Map<UpdateSource, MirrorLatencySample>,
    ): MirrorLatencySample? = samples.values
        .asSequence()
        .filter { it.isReachable }
        .minByOrNull { it.latencyMs ?: Long.MAX_VALUE }

    fun findRecommendedFasterMirror(
        selectedMirror: UpdateSource,
        samples: Map<UpdateSource, MirrorLatencySample>,
    ): MirrorLatencySample? {
        val fastest = findFastestReachable(samples) ?: return null
        if (fastest.source == selectedMirror) return null
        val current = samples[selectedMirror] ?: return null
        if (current.status == MirrorProbeStatus.PROBING) return null
        if (current.status == MirrorProbeStatus.UNREACHABLE) return fastest
        val currentMs = current.latencyMs ?: return fastest
        val fastestMs = fastest.latencyMs ?: return null
        val delta = currentMs - fastestMs
        return if (delta >= RECOMMEND_MIN_DELTA_MS && currentMs >= fastestMs * RECOMMEND_MIN_RATIO) {
            fastest
        } else {
            null
        }
    }

    suspend fun probeAll(
        context: Context,
        sources: List<UpdateSource>,
        targetUrl: String = resolveProbeTargetUrl(),
        onResult: (MirrorLatencySample) -> Unit,
    ) = coroutineScope {
        if (sources.isEmpty()) return@coroutineScope
        val appContext = context.applicationContext
        val clientPair = withContext(Dispatchers.IO) {
            val base = WattToolkitAcceleratedHttp.createClientPair(
                context = appContext,
                connectTimeoutMs = PROBE_CONNECT_TIMEOUT_MS,
                readTimeoutMs = PROBE_READ_TIMEOUT_MS,
                followRedirects = true,
            )
            base.copy(
                plainClient = withProbeTimeouts(base.plainClient),
                acceleratedClient = withProbeTimeouts(base.acceleratedClient),
            )
        }
        val jobs = sources.map { source ->
            async(Dispatchers.IO) {
                val sample = probeSingle(
                    client = clientPair.pick(source.usesGithubAcceleration),
                    source = source,
                    requestUrl = source.buildUrl(targetUrl),
                )
                onResult(sample)
            }
        }
        jobs.awaitAll()
    }

    private fun withProbeTimeouts(client: Call.Factory): Call.Factory = client.withHttpOptions {
        connectTimeout(PROBE_CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        readTimeout(PROBE_READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        writeTimeout(PROBE_READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        callTimeout(PROBE_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    private fun probeSingle(
        client: Call.Factory,
        source: UpdateSource,
        requestUrl: String,
    ): MirrorLatencySample {
        val control = HttpRequestControl(PROBE_CALL_TIMEOUT_MS)
        val startedNanos = System.nanoTime()
        return try {
            try {
                executeProbeRequest(client, requestUrl, control, useRangeGet = false)
            } catch (headError: IOException) {
                control.checkActive()
                executeProbeRequest(client, requestUrl, control, useRangeGet = true)
            }
            val elapsedMs = TimeUnit.NANOSECONDS
                .toMillis(System.nanoTime() - startedNanos)
                .coerceAtLeast(1L)
            MirrorLatencySample(
                source = source,
                status = MirrorProbeStatus.REACHABLE,
                latencyMs = elapsedMs,
            )
        } catch (cancelled: CancellationException) {
            control.cancel()
            throw cancelled
        } catch (error: Throwable) {
            MirrorLatencySample(
                source = source,
                status = MirrorProbeStatus.UNREACHABLE,
                latencyMs = null,
                errorHint = error.message?.trim()?.takeIf(String::isNotEmpty) ?: error.javaClass.simpleName,
            )
        } finally {
            control.cancel()
        }
    }

    private fun executeProbeRequest(
        client: Call.Factory,
        requestUrl: String,
        control: HttpRequestControl,
        useRangeGet: Boolean,
    ) {
        control.checkActive()
        val request = Request.Builder()
            .url(requestUrl)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Encoding", "identity")
            .tag(HttpRequestControl::class.java, control)
            .apply {
                if (useRangeGet) {
                    get().header("Range", "bytes=0-0")
                } else {
                    head()
                }
            }
            .build()
        val call = client.newCall(request)
        control.register(call)
        call.execute().use { response ->
            if (!response.isSuccessful) {
                throw response.toGithubMirrorHttpException()
            }
        }
    }
}

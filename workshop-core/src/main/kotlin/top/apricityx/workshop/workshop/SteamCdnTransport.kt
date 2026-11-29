package top.apricityx.workshop.workshop

import top.apricityx.workshop.steam.protocol.CdnRequestEndpoint
import top.apricityx.workshop.steam.protocol.CdnServer
import top.apricityx.workshop.steam.protocol.SteamDeclaredCdnHosts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.HttpUrl
import okhttp3.Call
import okhttp3.Request

internal data class SteamCdnServerPool(
    val proxyServer: CdnServer?,
    val downloadServers: List<CdnServer>,
)

internal class SteamCdnTransport(
    private val client: Call.Factory,
) {
    private val preferHttpFallbackHosts = ConcurrentHashMap<String, Boolean>()
    /**
     * Builds the ordered download pool for a depot request.
     *
     * @param preferSteamChinaServers keeps Steam-China-only edges at the head of
     * the pool. Steam returns a globally weighted list, so without this a
     * mainland client is pushed onto overseas edges that it can barely reach.
     */
    fun buildServerPool(
        appId: UInt,
        contentServers: List<CdnServer>,
        preferSteamChinaServers: Boolean = false,
    ): SteamCdnServerPool {
        // Remember every host Steam handed us so the app's HTTPS-only guard can accept
        // cleartext depot traffic on these edges, including China CDN hosts that were not
        // in the launcher's static allowlist.
        contentServers.forEach { server ->
            SteamDeclaredCdnHosts.register(server.host)
            SteamDeclaredCdnHosts.register(server.vHost)
        }
        val proxyServer = contentServers.firstOrNull(CdnServer::useAsProxy)
        val eligibleServers = contentServers
            .asSequence()
            .filter { it.allowedAppIds.isEmpty() || appId in it.allowedAppIds }
            .filter { it.type == "SteamCache" || it.type == "CDN" }
            .sortedWith(
                if (preferSteamChinaServers) {
                    compareByDescending<CdnServer> { it.steamChinaOnly }
                        .thenBy(CdnServer::weightedLoad)
                } else {
                    compareBy(CdnServer::weightedLoad)
                },
            )
            .toList()
        return SteamCdnServerPool(
            proxyServer = proxyServer,
            downloadServers = spreadByClientListWeight(eligibleServers),
        )
    }

    /**
     * Expands client-list weights round-robin instead of in consecutive runs.
     *
     * Concurrent chunk workers all start from the head of this pool, so
     * consecutive duplicates made every worker hammer the same edge and made a
     * single dead host absorb as many retries as its weight.
     */
    private fun spreadByClientListWeight(servers: List<CdnServer>): List<CdnServer> {
        if (servers.isEmpty()) {
            return emptyList()
        }
        val remaining = servers.map { it.numEntriesInClientList.coerceAtLeast(0) }.toIntArray()
        val total = remaining.sum()
        if (total <= 0) {
            return servers
        }
        val ordered = ArrayList<CdnServer>(total)
        while (ordered.size < total) {
            servers.forEachIndexed { index, server ->
                if (remaining[index] > 0) {
                    ordered += server
                    remaining[index]--
                }
            }
        }
        return ordered
    }

    suspend fun requestBytes(
        server: CdnServer,
        path: String,
        query: String?,
        proxyServer: CdnServer?,
        resolveAuthToken: (suspend (String) -> String)? = null,
        requestTimeoutMillis: Long? = null,
    ): ByteArray {
        val endpoints = orderedEndpoints(server)
        var lastError: Throwable? = null
        for ((index, endpoint) in endpoints.withIndex()) {
            try {
                currentCoroutineContext().ensureActive()
                val bytes = requestBytesFromEndpoint(
                    server = server,
                    endpoint = endpoint,
                    path = path,
                    query = query,
                    proxyServer = proxyServer,
                    resolveAuthToken = resolveAuthToken,
                    requestTimeoutMillis = requestTimeoutMillis,
                )
                if (endpoints.size > 1 && index > 0 && endpoint.scheme == "http") {
                    // Remember working HTTP fallback for optional-HTTPS edges within this download.
                    preferHttpFallbackHosts[server.vHost] = true
                }
                return bytes
            } catch (error: Throwable) {
                if (error is Error || error is CancellationException || error is InterruptedException) throw error
                lastError = error
            }
        }
        val detail = lastError?.message?.takeIf(String::isNotBlank)
        throw WorkshopDownloadException(
            detail?.let { "Steam CDN request exhausted retries: $it" } ?: "Steam CDN request exhausted retries",
            lastError,
        )
    }

    private fun orderedEndpoints(server: CdnServer): List<CdnRequestEndpoint> {
        val endpoints = server.requestEndpoints()
        if (endpoints.size <= 1 || preferHttpFallbackHosts[server.vHost] != true) {
            return endpoints
        }
        return endpoints.sortedBy { if (it.scheme == "http") 0 else 1 }
    }

    internal fun buildRequestUrl(
        server: CdnServer,
        endpoint: CdnRequestEndpoint,
        path: String,
        query: String?,
        proxyServer: CdnServer?,
    ): HttpUrl {
        val normalizedQuery = query
            ?.trim()
            ?.removePrefix("?")
            ?.takeIf(String::isNotBlank)
        val originPath = "/${path.trimStart('/')}"
        val originHost = server.vHost
        val targetEndpoint = if (proxyServer != null && proxyServer.useAsProxy && !proxyServer.proxyRequestPathTemplate.isNullOrBlank()) {
            proxyServer.requestEndpoints().first()
        } else {
            endpoint
        }
        val targetHost = if (targetEndpoint == endpoint) {
            server.vHost
        } else {
            proxyServer!!.vHost
        }
        val targetPath = if (targetEndpoint == endpoint) {
            originPath
        } else {
            proxyServer!!.proxyRequestPathTemplate!!
                .replace("%host%", originHost)
                .replace("%path%", originPath)
                .let { rewritten ->
                    if (rewritten.startsWith("/")) {
                        rewritten
                    } else {
                        "/$rewritten"
                    }
                }
        }

        return HttpUrl.Builder()
            .scheme(targetEndpoint.scheme)
            .host(targetHost)
            .port(targetEndpoint.port)
            .encodedPath(targetPath)
            .apply {
                if (!normalizedQuery.isNullOrBlank()) {
                    encodedQuery(normalizedQuery)
                }
            }
            .build()
    }

    private suspend fun requestBytesFromEndpoint(
        server: CdnServer,
        endpoint: CdnRequestEndpoint,
        path: String,
        query: String?,
        proxyServer: CdnServer?,
        resolveAuthToken: (suspend (String) -> String)?,
        requestTimeoutMillis: Long?,
    ): ByteArray {
        var currentQuery = query
        repeat(2) { attempt ->
            currentCoroutineContext().ensureActive()
            val request = Request.Builder()
                .url(buildRequestUrl(server, endpoint, path, currentQuery, proxyServer))
                .build()
            val response = executeRequest(request, requestTimeoutMillis)
            when {
                response.code in 200..299 -> return response.bytes
                response.code == 403 && attempt == 0 && resolveAuthToken != null -> {
                    currentQuery = resolveAuthToken(server.host)
                }

                else -> throw WorkshopDownloadException("Steam CDN request failed: ${response.code}")
            }
        }
        throw WorkshopDownloadException("Steam CDN request exhausted retries")
    }

    private data class Payload(val code: Int, val bytes: ByteArray)

    private suspend fun executeRequest(request: Request, timeoutMillis: Long?): Payload = withContext(Dispatchers.IO) {
        val control = SteamCdnRequestControl(timeoutMillis)
        val call = client.newCall(request.newBuilder().tag(SteamCdnRequestControl::class.java, control).build())
        control.register(call)
        // Deliberately keep execute(): enqueue() would add OkHttp's five-per-host cap on
        // top of the configurable chunk semaphore. The continuation still cancels sockets.
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { control.cancel() }
            try {
                control.checkActive()
                val payload = call.execute().use { response ->
                    Payload(response.code, if (response.isSuccessful) response.body.bytes() else ByteArray(0))
                }
                continuation.resume(payload)
            } catch (error: Exception) {
                continuation.resumeWithException(error)
            } finally {
                control.cancel()
            }
        }
    }
}

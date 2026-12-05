package io.stamethyst.backend.steamcloud

import android.content.Context
import android.util.Log
import com.google.protobuf.ByteString
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserver2
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverFriends
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverLbs
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverUserstats
import io.stamethyst.backend.steam.SteamLoginGate
import io.stamethyst.backend.workshop.SharedSteamCmSessions
import io.stamethyst.config.LauncherConfig
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SharedSteamCmSession
import top.apricityx.workshop.steam.protocol.SteamAuthenticationException
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import top.apricityx.workshop.steam.protocol.SteamPacket
import top.apricityx.workshop.steam.protocol.SteamPacketCodec
import top.apricityx.workshop.steam.protocol.SteamProtocolException
import top.apricityx.workshop.steam.protocol.SteamServiceMethodException
import top.apricityx.workshop.steam.protocol.SteamSessionRevokedException

/**
 * Android-side Steam CM responder for `SteamUserStats` IPC requests from the game JVM:
 * - Leaderboards (`findLeaderboard` / `findOrCreateLeaderboard` / `downloadLeaderboardEntries*`
 *   and opt-in `uploadLeaderboardScore`), including automatic EMsg 815 persona-name prefetch
 *   for non-friend leaderboard players.
 * - Per-user numeric stats read (`CMsgClientGetUserStats` 818/819) and opt-in write
 *   (`CMsgClientStoreUserStats2` 5466/821), strictly excluding achievement bitfield stats.
 * - Global stats (`requestGlobalStats` with binary VDF `UserGameStatsSchema` `stat_id <-> name` resolution).
 * - Current player count (`getNumberOfCurrentPlayers`).
 */
internal object SteamUserStatsSyncService {
    private const val TAG = "SteamUserStatsSync"
    private const val PERSONA_STATE_FLAG_PLAYER_NAME = 2
    private const val CM_DIRECTORY_CONNECT_TIMEOUT_MS = 8_000L
    private const val CM_DIRECTORY_CALL_TIMEOUT_MS = 12_000L
    private const val CM_CONNECT_TIMEOUT_FIRST_MS = 12_000L
    private const val CM_CONNECT_TIMEOUT_RETRY_MS = 10_000L
    private const val CM_PREWARM_TIMEOUT_MS = 16_000L
    private const val CM_PREWARM_COOLDOWN_MS = 15_000L
    private const val CM_RPC_TIMEOUT_MS = 8_500L
    private const val READ_RETRY_DELAY_MS = 350L
    private const val PERSONA_RESOLVE_TIMEOUT_MS = 1_800L
    private const val LEADERBOARD_META_CACHE_TTL_MS = 24L * 60L * 60L * 1000L
    private const val DAILY_LEADERBOARD_META_CACHE_TTL_MS = 30L * 60L * 1000L
    private const val SERVER_MEMORY_CACHE_TTL_MS = 10L * 60L * 1000L
    private const val SERVER_DISK_CACHE_TTL_MS = 24L * 60L * 60L * 1000L
    private const val MAX_HANDLED_REQUEST_IDS = 512
    private const val MAX_PERSONA_CACHE_SIZE = 2048
    private const val MAX_PERSONA_BATCH_SIZE = 100

    internal sealed interface ReadAttemptResult<out T> {
        data class Success<T>(val value: T) : ReadAttemptResult<T>
        data class TerminalFailure(val reason: String) : ReadAttemptResult<Nothing>
        data class RetryableTimeout(val staleSession: SessionContext?, val reason: String) : ReadAttemptResult<Nothing>
    }

    internal data class CachedUserStatsSnapshot(
        val steamId64: Long,
        val crcStats: Int,
        val schema: Map<Int, SteamUserStatsIpcStore.StatSchemaEntry>,
        val valuesByStatId: Map<Int, Int>,
    )

    internal data class UploadLeaderboardScoreOutcome(
        val ok: Boolean,
        val leaderboardId: Long,
        val score: Int,
        val scoreChanged: Boolean = false,
        val globalRankNew: Int = 0,
        val globalRankPrevious: Int = 0,
        val entryCount: Int = -1,
    )

    private val interactiveWorkerSeq = AtomicInteger(1)
    private val interactiveExecutor = Executors.newFixedThreadPool(3) { runnable ->
        Thread(runnable, "STS-SteamStatsLb-${interactiveWorkerSeq.getAndIncrement()}").apply { isDaemon = true }
    }
    private val backgroundWorkerSeq = AtomicInteger(1)
    private val backgroundExecutor = Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "STS-SteamStatsBg-${backgroundWorkerSeq.getAndIncrement()}").apply { isDaemon = true }
    }

    private val handledLock = Any()
    private val handledRequestIds = object : LinkedHashMap<Long, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Long>?): Boolean =
            size > MAX_HANDLED_REQUEST_IDS
    }

    private val personaLock = Any()
    private val resolvedPersonaCache = object : LinkedHashMap<Long, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>?): Boolean =
            size > MAX_PERSONA_CACHE_SIZE
    }
    private val personaWaiters = ConcurrentHashMap<Long, CopyOnWriteArrayList<CompletableDeferred<String>>>()
    private val leaderboardMetaCache = ConcurrentHashMap<String, SteamUserStatsIpcStore.CachedLeaderboardMetaRecord>()
    private val loadedLeaderboardDiskApps = ConcurrentHashMap.newKeySet<Int>()
    private val leaderboardCachePersistLock = Any()
    private val statSchemaCache = ConcurrentHashMap<Int, Map<Int, SteamUserStatsIpcStore.StatSchemaEntry>>()
    private val userStatsSnapshotByAppId = ConcurrentHashMap<Int, CachedUserStatsSnapshot>()
    private val userStatsWriteLock = Any()

    private val serverCacheLock = Any()
    private var cachedCmServers: List<CmServer> = emptyList()
    private var cachedCmServersAtMs: Long = 0L
    private var inFlightCmServerFetch: CompletableDeferred<List<CmServer>?>? = null
    private val cmRefreshInFlight = AtomicBoolean(false)
    private val prewarmInFlight = AtomicBoolean(false)
    private val lastPrewarmAttemptMs = AtomicLong(0L)

    /**
     * Passive CM packet listener registered on [SharedSteamCmSessions] so incoming
     * `EMsg.ClientPersonaState` (766) replies immediately wake waiting leaderboard name lookups.
     */
    fun onCmPacket(
        sessionContext: SessionContext?,
        packet: SteamPacket,
    ) {
        if (packet.emsg != SteamPacketCodec.emsgClientPersonaState) return
        val message = runCatching {
            SteammessagesClientserverFriends.CMsgClientPersonaState.parseFrom(packet.body)
        }.getOrNull() ?: return
        onPersonaStateMessage(message)
    }

    internal fun onPersonaStateMessage(message: SteammessagesClientserverFriends.CMsgClientPersonaState) {
        for (friend in message.friendsList) {
            val steamId = friend.friendid
            if (!SteamFriendsStore.isIndividualSteamId(steamId)) continue
            if (!friend.hasPlayerName()) continue
            val name = friend.playerName.trim()
            if (name.isEmpty()) continue
            synchronized(personaLock) {
                resolvedPersonaCache[steamId] = name
            }
            val waiters = personaWaiters.remove(steamId) ?: continue
            for (waiter in waiters) {
                waiter.complete(name)
            }
        }
    }

    /**
     * Proactively warms the `:game` process's shared Steam CM connection and CM directory cache
     * right when the game runtime finishes starting, so subsequent interactive leaderboard clicks
     * hit an already-logged-on WebSocket instead of paying cold CM discovery + logon latency.
     */
    @JvmStatic
    fun prewarmSessionAsync(context: Context) {
        val now = System.currentTimeMillis()
        val lastAttempt = lastPrewarmAttemptMs.get()
        if (lastAttempt > 0L && now - lastAttempt < CM_PREWARM_COOLDOWN_MS) return
        val appContext = context.applicationContext
        if (SteamLoginGate.isBlockedForCurrentAccount(appContext)) return
        if (!prewarmInFlight.compareAndSet(false, true)) return
        lastPrewarmAttemptMs.set(now)
        backgroundExecutor.execute {
            val startedAt = System.currentTimeMillis()
            try {
                val sharedSession = SharedSteamCmSessions.forProcess(appContext)
                if (sharedSession.currentSession.value != null) {
                    return@execute
                }
                val session = runBlocking {
                    sharedSession.asCmSession().use { borrowed ->
                        connectBorrowedSession(
                            appContext = appContext,
                            sharedSession = sharedSession,
                            borrowed = borrowed,
                            connectTimeoutMs = CM_PREWARM_TIMEOUT_MS,
                        )
                    }
                }
                logInfo(
                    "prewarmSession ok steamId=${session.steamId} elapsedMs=${System.currentTimeMillis() - startedAt}"
                )
            } catch (error: Throwable) {
                logWarn(
                    "prewarmSession failed elapsedMs=${System.currentTimeMillis() - startedAt}: ${error.javaClass.simpleName}: ${error.message}"
                )
            } finally {
                prewarmInFlight.set(false)
            }
        }
    }

    @JvmStatic
    fun fulfillRequestsAsync(context: Context, requestPayload: String) {
        val requests = SteamUserStatsIpcStore.parseRequests(requestPayload)
        if (requests.isEmpty()) return
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        for (request in requests) {
            val shouldDispatch = synchronized(handledLock) {
                if (handledRequestIds.containsKey(request.requestId)) {
                    false
                } else {
                    handledRequestIds[request.requestId] = now
                    true
                }
            }
            if (!shouldDispatch) continue
            val executor = when (request) {
                is SteamUserStatsIpcStore.FindLeaderboardRequest,
                is SteamUserStatsIpcStore.GetLeaderboardEntriesRequest,
                is SteamUserStatsIpcStore.UploadLeaderboardScoreRequest -> interactiveExecutor

                is SteamUserStatsIpcStore.GetGlobalStatsRequest,
                is SteamUserStatsIpcStore.GetCurrentPlayersRequest,
                is SteamUserStatsIpcStore.GetUserStatsRequest,
                is SteamUserStatsIpcStore.StoreUserStatsRequest -> backgroundExecutor
            }
            executor.execute {
                dispatchRequestSafely(appContext, request)
            }
        }
    }

    @JvmStatic
    fun clearSessionMemoryState() {
        synchronized(handledLock) {
            handledRequestIds.clear()
        }
        synchronized(personaLock) {
            resolvedPersonaCache.clear()
        }
        leaderboardMetaCache.clear()
        loadedLeaderboardDiskApps.clear()
        statSchemaCache.clear()
        userStatsSnapshotByAppId.clear()
        synchronized(serverCacheLock) {
            cachedCmServers = emptyList()
            cachedCmServersAtMs = 0L
            inFlightCmServerFetch = null
        }
        lastPrewarmAttemptMs.set(0L)
        val snapshot = ArrayList(personaWaiters.values)
        personaWaiters.clear()
        for (list in snapshot) {
            for (waiter in list) {
                waiter.cancel()
            }
        }
    }

    private fun dispatchRequestSafely(
        appContext: Context,
        request: SteamUserStatsIpcStore.UserStatsRequest,
    ) {
        when (request) {
            is SteamUserStatsIpcStore.FindLeaderboardRequest -> handleFindLeaderboard(appContext, request)
            is SteamUserStatsIpcStore.GetLeaderboardEntriesRequest -> handleGetLeaderboardEntries(appContext, request)
            is SteamUserStatsIpcStore.UploadLeaderboardScoreRequest -> handleUploadLeaderboardScore(appContext, request)
            is SteamUserStatsIpcStore.GetGlobalStatsRequest -> handleGetGlobalStats(appContext, request)
            is SteamUserStatsIpcStore.GetCurrentPlayersRequest -> handleGetCurrentPlayers(appContext, request)
            is SteamUserStatsIpcStore.GetUserStatsRequest -> handleGetUserStats(appContext, request)
            is SteamUserStatsIpcStore.StoreUserStatsRequest -> handleStoreUserStats(appContext, request)
        }
    }

    private fun handleFindLeaderboard(
        appContext: Context,
        request: SteamUserStatsIpcStore.FindLeaderboardRequest,
    ) {
        val startedAt = System.currentTimeMillis()
        ensureLeaderboardMetaLoadedFromDisk(appContext, request.appId)
        val cacheKey = "${request.appId}:${request.name}"
        val cached = leaderboardMetaCache[cacheKey]
        if (cached != null && startedAt - cached.fetchedAtMs < ttlForLeaderboard(cached.name)) {
            logInfo(
                "findLeaderboard cache_hit req=${request.requestId} name=${request.name} lb=${cached.leaderboardId}"
            )
            SteamUserStatsIpcStore.writeFindLeaderboardResponse(
                context = appContext,
                requestId = request.requestId,
                ok = true,
                leaderboardId = cached.leaderboardId,
                entryCount = cached.entryCount,
                sortMethod = cached.sortMethod,
                displayType = cached.displayType,
                name = cached.name,
            )
            return
        }
        try {
            val sharedSession = SharedSteamCmSessions.forProcess(appContext)
            val protoReq = SteammessagesClientserverLbs.CMsgClientLBSFindOrCreateLB.newBuilder()
                .setAppId(request.appId)
                .setLeaderboardName(request.name)
                .setCreateIfNotFound(request.createIfNotFound)
                .setLeaderboardSortMethod(request.sortMethod)
                .setLeaderboardDisplayType(request.displayType)
                .build()
            val response = runBlocking {
                executeReadOnlyWithRetry(
                    operationName = "findLeaderboard(${request.name})",
                    onTimeoutStaleSession = { sharedSession.resetStaleTransport(it) },
                ) { attempt ->
                    sharedSession.asCmSession().use { borrowed ->
                        val sessionContext = connectBorrowedSession(
                            appContext = appContext,
                            sharedSession = sharedSession,
                            borrowed = borrowed,
                            connectTimeoutMs = if (attempt == 0) CM_CONNECT_TIMEOUT_FIRST_MS else CM_CONNECT_TIMEOUT_RETRY_MS,
                        )
                        val resp = withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
                            borrowed.sendClientMessage(
                                emsg = SteamPacketCodec.emsgClientLBSFindOrCreateLB,
                                request = protoReq,
                                responseEmsg = SteamPacketCodec.emsgClientLBSFindOrCreateLBResponse,
                                parser = SteammessagesClientserverLbs.CMsgClientLBSFindOrCreateLBResponse.parser(),
                                routingAppId = request.appId.toUInt(),
                            )
                        } ?: return@use ReadAttemptResult.RetryableTimeout(sessionContext, "rpc_timeout")
                        if (resp.eresult != EResult.OK.code() || resp.leaderboardId <= 0) {
                            ReadAttemptResult.TerminalFailure("eresult=${resp.eresult} lb=${resp.leaderboardId}")
                        } else {
                            ReadAttemptResult.Success(resp)
                        }
                    }
                }
            }
            if (response != null) {
                val resolvedName = response.leaderboardName.takeIf { it.isNotBlank() } ?: request.name
                val meta = SteamUserStatsIpcStore.CachedLeaderboardMetaRecord(
                    leaderboardId = response.leaderboardId.toLong(),
                    entryCount = response.leaderboardEntryCount.coerceAtLeast(0),
                    sortMethod = response.leaderboardSortMethod,
                    displayType = response.leaderboardDisplayType,
                    name = resolvedName,
                    fetchedAtMs = System.currentTimeMillis(),
                )
                cacheLeaderboardMeta(appContext, request.appId, meta)
                logInfo(
                    "findLeaderboard ok req=${request.requestId} name=${meta.name} lb=${meta.leaderboardId} " +
                        "entries=${meta.entryCount} elapsedMs=${System.currentTimeMillis() - startedAt}"
                )
                SteamUserStatsIpcStore.writeFindLeaderboardResponse(
                    context = appContext,
                    requestId = request.requestId,
                    ok = true,
                    leaderboardId = meta.leaderboardId,
                    entryCount = meta.entryCount,
                    sortMethod = meta.sortMethod,
                    displayType = meta.displayType,
                    name = meta.name,
                )
                return
            }
        } catch (error: Throwable) {
            logWarn("findLeaderboard error req=${request.requestId} name=${request.name}", error)
        }
        SteamUserStatsIpcStore.writeFindLeaderboardResponse(
            context = appContext,
            requestId = request.requestId,
            ok = false,
            leaderboardId = 0L,
            entryCount = 0,
            sortMethod = request.sortMethod,
            displayType = request.displayType,
            name = request.name,
        )
    }

    private fun handleGetLeaderboardEntries(
        appContext: Context,
        request: SteamUserStatsIpcStore.GetLeaderboardEntriesRequest,
    ) {
        val startedAt = System.currentTimeMillis()
        try {
            val sharedSession = SharedSteamCmSessions.forProcess(appContext)
            val protoReqBuilder = SteammessagesClientserverLbs.CMsgClientLBSGetLBEntries.newBuilder()
                .setAppId(request.appId)
                .setLeaderboardId(request.leaderboardId.toInt())
                .setRangeStart(request.rangeStart)
                .setRangeEnd(request.rangeEnd)
                .setLeaderboardDataRequest(request.dataRequest)
            if (request.steamIds.isNotEmpty()) {
                protoReqBuilder.addAllSteamids(request.steamIds)
            }
            val protoReq = protoReqBuilder.build()
            val result = runBlocking {
                val cmResult = executeReadOnlyWithRetry(
                    operationName = "getLeaderboardEntries(lb=${request.leaderboardId},type=${request.dataRequest})",
                    onTimeoutStaleSession = { sharedSession.resetStaleTransport(it) },
                ) { attempt ->
                    sharedSession.asCmSession().use { borrowed ->
                        val ctx = connectBorrowedSession(
                            appContext = appContext,
                            sharedSession = sharedSession,
                            borrowed = borrowed,
                            connectTimeoutMs = if (attempt == 0) CM_CONNECT_TIMEOUT_FIRST_MS else CM_CONNECT_TIMEOUT_RETRY_MS,
                        )
                        val resp = withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
                            borrowed.sendClientMessage(
                                emsg = SteamPacketCodec.emsgClientLBSGetLBEntries,
                                request = protoReq,
                                responseEmsg = SteamPacketCodec.emsgClientLBSGetLBEntriesResponse,
                                parser = SteammessagesClientserverLbs.CMsgClientLBSGetLBEntriesResponse.parser(),
                                routingAppId = request.appId.toUInt(),
                            )
                        } ?: return@use ReadAttemptResult.RetryableTimeout(ctx, "rpc_timeout")
                        if (resp.eresult != EResult.OK.code()) {
                            if (resp.eresult == EResult.FileNotFound.code() || resp.eresult == EResult.InvalidParam.code()) {
                                evictCachedLeaderboardById(appContext, request.appId, request.leaderboardId)
                            }
                            ReadAttemptResult.TerminalFailure("eresult=${resp.eresult}")
                        } else {
                            ReadAttemptResult.Success(ctx to resp)
                        }
                    }
                } ?: return@runBlocking null

                val (sessionContext, response) = cmResult
                val rawEntries = response.entriesList
                val steamIds = rawEntries.map { it.steamIdUser }.distinct()
                val resolvedNames = resolveLeaderboardPersonaNames(
                    appContext = appContext,
                    sharedSession = sharedSession,
                    sessionSteamId = sessionContext.steamId,
                    steamIds = steamIds,
                )

                val records = rawEntries.map { entry ->
                    SteamUserStatsIpcStore.LeaderboardEntryRecord(
                        steamId64 = entry.steamIdUser,
                        globalRank = entry.globalRank,
                        score = entry.score,
                        detailsBytes = if (entry.hasDetails()) entry.details.toByteArray() else ByteArray(0),
                        personaName = resolvedNames[entry.steamIdUser].orEmpty(),
                    )
                }
                if (response.leaderboardEntryCount >= 0) {
                    updateCachedLeaderboardEntryCount(request.appId, request.leaderboardId, response.leaderboardEntryCount)
                }
                response.leaderboardEntryCount to records
            }
            if (result != null) {
                logInfo(
                    "getLeaderboardEntries ok req=${request.requestId} lb=${request.leaderboardId} " +
                        "type=${request.dataRequest} range=${request.rangeStart}..${request.rangeEnd} " +
                        "rows=${result.second.size} total=${result.first} elapsedMs=${System.currentTimeMillis() - startedAt}"
                )
                SteamUserStatsIpcStore.writeLeaderboardEntriesResponse(
                    context = appContext,
                    requestId = request.requestId,
                    ok = true,
                    leaderboardId = request.leaderboardId,
                    entryCount = result.first,
                    entries = result.second,
                )
                return
            }
        } catch (error: Throwable) {
            logWarn("getLeaderboardEntries error req=${request.requestId} lb=${request.leaderboardId}", error)
        }
        SteamUserStatsIpcStore.writeLeaderboardEntriesResponse(
            context = appContext,
            requestId = request.requestId,
            ok = false,
            leaderboardId = request.leaderboardId,
            entryCount = 0,
            entries = emptyList(),
        )
    }

    private fun handleGetGlobalStats(
        appContext: Context,
        request: SteamUserStatsIpcStore.GetGlobalStatsRequest,
    ) {
        val startedAt = System.currentTimeMillis()
        try {
            val sharedSession = SharedSteamCmSessions.forProcess(appContext)
            val protoReq = SteammessagesClientserver2.CMsgClientUGSGetGlobalStats.newBuilder()
                .setGameid(request.appId.toLong())
                .setHistoryDaysRequested(request.historyDays)
                .build()
            val records = runBlocking {
                executeReadOnlyWithRetry(
                    operationName = "getGlobalStats(appId=${request.appId})",
                    onTimeoutStaleSession = { sharedSession.resetStaleTransport(it) },
                ) { attempt ->
                    sharedSession.asCmSession().use { borrowed ->
                        val sessionContext = connectBorrowedSession(
                            appContext = appContext,
                            sharedSession = sharedSession,
                            borrowed = borrowed,
                            connectTimeoutMs = if (attempt == 0) CM_CONNECT_TIMEOUT_FIRST_MS else CM_CONNECT_TIMEOUT_RETRY_MS,
                        )
                        val schema = ensureStatSchemaLoaded(
                            appContext = appContext,
                            borrowed = borrowed,
                            appId = request.appId,
                            sessionSteamId = sessionContext.steamId,
                        )
                        val response = withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
                            borrowed.sendClientMessage(
                                emsg = SteamPacketCodec.emsgClientUGSGetGlobalStats,
                                request = protoReq,
                                responseEmsg = SteamPacketCodec.emsgClientUGSGetGlobalStatsResponse,
                                parser = SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.parser(),
                                routingAppId = request.appId.toUInt(),
                            )
                        } ?: return@use ReadAttemptResult.RetryableTimeout(sessionContext, "rpc_timeout")

                        if (response.eresult != EResult.OK.code()) {
                            ReadAttemptResult.TerminalFailure("eresult=${response.eresult}")
                        } else {
                            ReadAttemptResult.Success(SteamUserStatsIpcStore.aggregateGlobalStats(response, schema))
                        }
                    }
                }
            }
            if (records != null) {
                logInfo(
                    "getGlobalStats ok req=${request.requestId} appId=${request.appId} stats=${records.size} " +
                        "elapsedMs=${System.currentTimeMillis() - startedAt}"
                )
                SteamUserStatsIpcStore.writeGlobalStatsResponse(
                    context = appContext,
                    requestId = request.requestId,
                    ok = true,
                    gameId = request.appId.toLong(),
                    stats = records,
                )
                return
            }
        } catch (error: Throwable) {
            logWarn("getGlobalStats error req=${request.requestId} appId=${request.appId}", error)
        }
        SteamUserStatsIpcStore.writeGlobalStatsResponse(
            context = appContext,
            requestId = request.requestId,
            ok = false,
            gameId = request.appId.toLong(),
            stats = emptyList(),
        )
    }

    private fun handleGetCurrentPlayers(
        appContext: Context,
        request: SteamUserStatsIpcStore.GetCurrentPlayersRequest,
    ) {
        try {
            val sharedSession = SharedSteamCmSessions.forProcess(appContext)
            val protoReq = SteammessagesClientserver2.CMsgDPGetNumberOfCurrentPlayers.newBuilder()
                .setAppid(request.appId)
                .build()
            val response = runBlocking {
                executeReadOnlyWithRetry(
                    operationName = "getCurrentPlayers(appId=${request.appId})",
                    onTimeoutStaleSession = { sharedSession.resetStaleTransport(it) },
                ) { attempt ->
                    sharedSession.asCmSession().use { borrowed ->
                        val sessionContext = connectBorrowedSession(
                            appContext = appContext,
                            sharedSession = sharedSession,
                            borrowed = borrowed,
                            connectTimeoutMs = if (attempt == 0) CM_CONNECT_TIMEOUT_FIRST_MS else CM_CONNECT_TIMEOUT_RETRY_MS,
                        )
                        val resp = withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
                            borrowed.sendClientMessage(
                                emsg = SteamPacketCodec.emsgClientGetNumberOfCurrentPlayersDP,
                                request = protoReq,
                                responseEmsg = SteamPacketCodec.emsgClientGetNumberOfCurrentPlayersDPResponse,
                                parser = SteammessagesClientserver2.CMsgDPGetNumberOfCurrentPlayersResponse.parser(),
                            )
                        } ?: return@use ReadAttemptResult.RetryableTimeout(sessionContext, "rpc_timeout")
                        if (resp.eresult != EResult.OK.code()) {
                            ReadAttemptResult.TerminalFailure("eresult=${resp.eresult}")
                        } else {
                            ReadAttemptResult.Success(resp)
                        }
                    }
                }
            }
            if (response != null) {
                SteamUserStatsIpcStore.writeCurrentPlayersResponse(
                    context = appContext,
                    requestId = request.requestId,
                    ok = true,
                    playerCount = response.playerCount.coerceAtLeast(0),
                )
                return
            }
        } catch (error: Throwable) {
            logWarn("getCurrentPlayers error req=${request.requestId} appId=${request.appId}", error)
        }
        SteamUserStatsIpcStore.writeCurrentPlayersResponse(
            context = appContext,
            requestId = request.requestId,
            ok = false,
            playerCount = 0,
        )
    }

    private fun handleUploadLeaderboardScore(
        appContext: Context,
        request: SteamUserStatsIpcStore.UploadLeaderboardScoreRequest,
    ) {
        val uploadEnabled = LauncherConfig.isSteamLeaderboardUploadEnabled(appContext)
        if (!uploadEnabled) {
            logWarn("uploadLeaderboardScore rejected: launcher upload toggle is disabled lb=${request.leaderboardId}")
            SteamUserStatsIpcStore.writeUploadLeaderboardScoreResponse(
                context = appContext,
                requestId = request.requestId,
                ok = false,
                leaderboardId = request.leaderboardId,
                score = request.score,
                scoreChanged = false,
                globalRankNew = 0,
                globalRankPrevious = 0,
                entryCount = -1,
            )
            return
        }
        val outcome = try {
            val sharedSession = SharedSteamCmSessions.forProcess(appContext)
            runBlocking {
                sharedSession.asCmSession().use { borrowed ->
                    val sessionContext = connectBorrowedSession(appContext, sharedSession, borrowed)
                    executeUploadLeaderboardScore(
                        borrowed = borrowed,
                        sessionSteamId = sessionContext.steamId,
                        request = request,
                        uploadEnabled = true,
                    )
                }
            }
        } catch (error: Throwable) {
            logWarn("uploadLeaderboardScore error lb=${request.leaderboardId}", error)
            UploadLeaderboardScoreOutcome(
                ok = false,
                leaderboardId = request.leaderboardId,
                score = request.score,
            )
        }
        SteamUserStatsIpcStore.writeUploadLeaderboardScoreResponse(
            context = appContext,
            requestId = request.requestId,
            ok = outcome.ok,
            leaderboardId = outcome.leaderboardId,
            score = outcome.score,
            scoreChanged = outcome.scoreChanged,
            globalRankNew = outcome.globalRankNew,
            globalRankPrevious = outcome.globalRankPrevious,
            entryCount = outcome.entryCount,
        )
    }

    internal suspend fun executeUploadLeaderboardScore(
        borrowed: SteamCmSession,
        sessionSteamId: Long,
        request: SteamUserStatsIpcStore.UploadLeaderboardScoreRequest,
        uploadEnabled: Boolean,
    ): UploadLeaderboardScoreOutcome {
        if (!uploadEnabled) {
            logWarn("uploadLeaderboardScore rejected: upload toggle disabled lb=${request.leaderboardId}")
            return UploadLeaderboardScoreOutcome(ok = false, leaderboardId = request.leaderboardId, score = request.score)
        }
        if (!SteamFriendsStore.isIndividualSteamId(sessionSteamId)) {
            logWarn("uploadLeaderboardScore rejected: authenticated individual Steam account required")
            return UploadLeaderboardScoreOutcome(ok = false, leaderboardId = request.leaderboardId, score = request.score)
        }
        if (request.leaderboardId <= 0L || request.leaderboardId > Int.MAX_VALUE.toLong()) {
            logWarn("uploadLeaderboardScore rejected: invalid leaderboardId=${request.leaderboardId}")
            return UploadLeaderboardScoreOutcome(ok = false, leaderboardId = request.leaderboardId, score = request.score)
        }
        val protoBuilder = SteammessagesClientserverLbs.CMsgClientLBSSetScore.newBuilder()
            .setAppId(request.appId)
            .setLeaderboardId(request.leaderboardId.toInt())
            .setScore(request.score)
            .setUploadScoreMethod(request.uploadMethod)
        if (request.detailsBytes.isNotEmpty()) {
            protoBuilder.setDetails(ByteString.copyFrom(request.detailsBytes))
        }
        val response = withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
            borrowed.sendClientMessage(
                emsg = SteamPacketCodec.emsgClientLBSSetScore,
                request = protoBuilder.build(),
                responseEmsg = SteamPacketCodec.emsgClientLBSSetScoreResponse,
                parser = SteammessagesClientserverLbs.CMsgClientLBSSetScoreResponse.parser(),
                routingAppId = request.appId.toUInt(),
            )
        }
        if (response != null && response.eresult == EResult.OK.code()) {
            val entryCount = if (response.hasLeaderboardEntryCount()) {
                response.leaderboardEntryCount.coerceAtLeast(0)
            } else {
                -1
            }
            if (entryCount >= 0) {
                val prefix = "${request.appId}:"
                for ((key, meta) in leaderboardMetaCache) {
                    if (key.startsWith(prefix) && meta.leaderboardId == request.leaderboardId) {
                        leaderboardMetaCache[key] = meta.copy(
                            entryCount = entryCount,
                            fetchedAtMs = System.currentTimeMillis(),
                        )
                    }
                }
            }
            return UploadLeaderboardScoreOutcome(
                ok = true,
                leaderboardId = request.leaderboardId,
                score = request.score,
                scoreChanged = response.scoreChanged,
                globalRankNew = response.globalRankNew.coerceAtLeast(0),
                globalRankPrevious = response.globalRankPrevious.coerceAtLeast(0),
                entryCount = entryCount,
            )
        }
        logWarn("uploadLeaderboardScore failed lb=${request.leaderboardId} eresult=${response?.eresult}")
        return UploadLeaderboardScoreOutcome(ok = false, leaderboardId = request.leaderboardId, score = request.score)
    }

    private fun handleGetUserStats(
        appContext: Context,
        request: SteamUserStatsIpcStore.GetUserStatsRequest,
    ) {
        val startedAt = System.currentTimeMillis()
        try {
            val sharedSession = SharedSteamCmSessions.forProcess(appContext)
            val snapshot = runBlocking {
                executeReadOnlyWithRetry(
                    operationName = "getUserStats(appId=${request.appId})",
                    onTimeoutStaleSession = { sharedSession.resetStaleTransport(it) },
                ) { attempt ->
                    sharedSession.asCmSession().use { borrowed ->
                        val sessionContext = connectBorrowedSession(
                            appContext = appContext,
                            sharedSession = sharedSession,
                            borrowed = borrowed,
                            connectTimeoutMs = if (attempt == 0) CM_CONNECT_TIMEOUT_FIRST_MS else CM_CONNECT_TIMEOUT_RETRY_MS,
                        )
                        if (!SteamFriendsStore.isIndividualSteamId(sessionContext.steamId)) {
                            return@use ReadAttemptResult.TerminalFailure("anonymous_session")
                        }
                        val snap = fetchUserStatsSnapshotFromCm(
                            appContext = appContext,
                            borrowed = borrowed,
                            appId = request.appId,
                            sessionSteamId = sessionContext.steamId,
                        )
                        if (snap != null) {
                            ReadAttemptResult.Success(snap)
                        } else {
                            ReadAttemptResult.RetryableTimeout(sessionContext, "empty_or_timeout")
                        }
                    }
                }
            }
            if (snapshot != null) {
                val records = buildUserStatRecords(snapshot)
                logInfo(
                    "getUserStats ok req=${request.requestId} appId=${request.appId} stats=${records.size} " +
                        "elapsedMs=${System.currentTimeMillis() - startedAt}"
                )
                SteamUserStatsIpcStore.writeGetUserStatsResponse(
                    context = appContext,
                    requestId = request.requestId,
                    ok = true,
                    gameId = request.appId.toLong(),
                    steamId64 = snapshot.steamId64,
                    stats = records,
                )
                return
            }
        } catch (error: Throwable) {
            logWarn("getUserStats error req=${request.requestId} appId=${request.appId}", error)
        }
        SteamUserStatsIpcStore.writeGetUserStatsResponse(
            context = appContext,
            requestId = request.requestId,
            ok = false,
            gameId = request.appId.toLong(),
            steamId64 = 0L,
            stats = emptyList(),
        )
    }

    private fun handleStoreUserStats(
        appContext: Context,
        request: SteamUserStatsIpcStore.StoreUserStatsRequest,
    ) {
        val uploadEnabled = LauncherConfig.isSteamLeaderboardUploadEnabled(appContext)
        if (!uploadEnabled) {
            logWarn("storeUserStats rejected: launcher upload toggle is disabled appId=${request.appId}")
            SteamUserStatsIpcStore.writeStoreUserStatsResponse(
                context = appContext,
                requestId = request.requestId,
                ok = false,
                gameId = request.appId.toLong(),
            )
            return
        }
        val ok = synchronized(userStatsWriteLock) {
            try {
                val sharedSession = SharedSteamCmSessions.forProcess(appContext)
                runBlocking {
                    sharedSession.asCmSession().use { borrowed ->
                        val sessionContext = connectBorrowedSession(appContext, sharedSession, borrowed)
                        executeStoreUserStats(
                            appContext = appContext,
                            borrowed = borrowed,
                            sessionSteamId = sessionContext.steamId,
                            request = request,
                            uploadEnabled = true,
                        )
                    }
                }
            } catch (error: Throwable) {
                logWarn("storeUserStats error appId=${request.appId}", error)
                false
            }
        }
        SteamUserStatsIpcStore.writeStoreUserStatsResponse(
            context = appContext,
            requestId = request.requestId,
            ok = ok,
            gameId = request.appId.toLong(),
        )
    }

    internal suspend fun executeStoreUserStats(
        appContext: Context,
        borrowed: SteamCmSession,
        sessionSteamId: Long,
        request: SteamUserStatsIpcStore.StoreUserStatsRequest,
        uploadEnabled: Boolean,
    ): Boolean {
        if (!uploadEnabled) {
            logWarn("storeUserStats rejected: upload toggle disabled appId=${request.appId}")
            return false
        }
        if (!SteamFriendsStore.isIndividualSteamId(sessionSteamId)) {
            logWarn("storeUserStats rejected: authenticated individual Steam account required")
            return false
        }
        if (request.mutations.isEmpty()) {
            return true
        }
        var snapshot = userStatsSnapshotByAppId[request.appId]
            ?.takeIf { it.steamId64 == sessionSteamId && it.schema.isNotEmpty() }
            ?: fetchUserStatsSnapshotFromCm(appContext, borrowed, request.appId, sessionSteamId)
            ?: return false

        for (attempt in 0..1) {
            val effective = resolveEffectiveMutations(snapshot, request.mutations)
            if (effective.isEmpty()) {
                return true
            }
            val protoBuilder = SteammessagesClientserverUserstats.CMsgClientStoreUserStats2.newBuilder()
                .setGameId(request.appId.toLong())
                .setSettorSteamId(sessionSteamId)
                .setSetteeSteamId(sessionSteamId)
                .setCrcStats(snapshot.crcStats)
                .setExplicitReset(false)
            for ((def, rawBits) in effective) {
                protoBuilder.addStats(
                    SteammessagesClientserverUserstats.CMsgClientStoreUserStats2.Stats.newBuilder()
                        .setStatId(def.statId)
                        .setStatValue(rawBits)
                )
            }
            val response = withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
                borrowed.sendClientMessage(
                    emsg = SteamPacketCodec.emsgClientStoreUserStats2,
                    request = protoBuilder.build(),
                    responseEmsg = SteamPacketCodec.emsgClientStoreUserStatsResponse,
                    parser = SteammessagesClientserverUserstats.CMsgClientStoreUserStatsResponse.parser(),
                    routingAppId = request.appId.toUInt(),
                )
            }
            if (response == null) {
                logWarn("storeUserStats timed out appId=${request.appId}")
                return false
            }
            if (response.statsOutOfDate && attempt == 0) {
                logWarn("storeUserStats stats_out_of_date appId=${request.appId}; refreshing CRC and retrying once")
                snapshot = fetchUserStatsSnapshotFromCm(appContext, borrowed, request.appId, sessionSteamId)
                    ?: return false
                continue
            }
            if (response.eresult == EResult.OK.code()
                && !response.statsOutOfDate
                && response.statsFailedValidationCount == 0
            ) {
                val updatedValues = LinkedHashMap(snapshot.valuesByStatId)
                for ((def, rawBits) in effective) {
                    updatedValues[def.statId] = rawBits
                }
                val nextCrc = if (response.hasCrcStats()) response.crcStats else snapshot.crcStats
                userStatsSnapshotByAppId[request.appId] = snapshot.copy(
                    crcStats = nextCrc,
                    valuesByStatId = updatedValues,
                )
                return true
            }
            logWarn(
                "storeUserStats rejected appId=${request.appId} eresult=${response.eresult} " +
                    "outOfDate=${response.statsOutOfDate} failedValidation=${response.statsFailedValidationCount}"
            )
            userStatsSnapshotByAppId.remove(request.appId)
            return false
        }
        return false
    }

    private fun resolveEffectiveMutations(
        snapshot: CachedUserStatsSnapshot,
        mutations: List<SteamUserStatsIpcStore.UserStatMutation>,
    ): List<Pair<SteamUserStatsIpcStore.StatSchemaEntry, Int>> {
        if (snapshot.schema.isEmpty() || mutations.isEmpty()) return emptyList()
        val exactByName = HashMap<String, SteamUserStatsIpcStore.StatSchemaEntry>(snapshot.schema.size * 2)
        val lowerByName = HashMap<String, SteamUserStatsIpcStore.StatSchemaEntry>(snapshot.schema.size * 2)
        for (entry in snapshot.schema.values) {
            exactByName[entry.name] = entry
            lowerByName[entry.name.lowercase(Locale.ROOT)] = entry
        }
        // Preserve order and let later mutations in the same batch override earlier ones for the same stat_id.
        val dedupedById = LinkedHashMap<Int, Pair<SteamUserStatsIpcStore.StatSchemaEntry, Int>>()
        for (mutation in mutations) {
            val def = exactByName[mutation.name]
                ?: lowerByName[mutation.name.lowercase(Locale.ROOT)]
                ?: continue
            if (def.isDouble != mutation.isFloat) {
                logWarn("Skipping stat type mismatch for ${def.name}: schemaFloat=${def.isDouble} mutationFloat=${mutation.isFloat}")
                continue
            }
            val currentRaw = snapshot.valuesByStatId[def.statId] ?: 0
            if (def.incrementOnly) {
                val isDecrement = if (def.isDouble) {
                    Float.fromBits(mutation.rawInt32Bits) < Float.fromBits(currentRaw)
                } else {
                    mutation.rawInt32Bits < currentRaw
                }
                if (isDecrement) {
                    logWarn("Skipping decrement on increment-only stat ${def.name}: current=$currentRaw requested=${mutation.rawInt32Bits}")
                    continue
                }
            }
            if (currentRaw == mutation.rawInt32Bits) {
                dedupedById.remove(def.statId)
                continue
            }
            dedupedById[def.statId] = def to mutation.rawInt32Bits
        }
        return ArrayList(dedupedById.values)
    }

    private fun buildUserStatRecords(
        snapshot: CachedUserStatsSnapshot,
    ): List<SteamUserStatsIpcStore.UserStatRecord> =
        snapshot.schema.values
            .sortedBy(SteamUserStatsIpcStore.StatSchemaEntry::statId)
            .map { def ->
                SteamUserStatsIpcStore.UserStatRecord(
                    name = def.name,
                    isFloat = def.isDouble,
                    rawInt32Bits = snapshot.valuesByStatId[def.statId] ?: 0,
                )
            }

    internal suspend fun fetchUserStatsSnapshotFromCm(
        appContext: Context,
        borrowed: SteamCmSession,
        appId: Int,
        sessionSteamId: Long,
    ): CachedUserStatsSnapshot? {
        if (!SteamFriendsStore.isIndividualSteamId(sessionSteamId)) {
            return null
        }
        val protoReq = SteammessagesClientserverUserstats.CMsgClientGetUserStats.newBuilder()
            .setGameId(appId.toLong())
            .setSteamIdForUser(sessionSteamId)
            .setSchemaLocalVersion(0)
            .setCrcStats(0)
            .build()
        val response = withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
            borrowed.sendClientMessage(
                emsg = SteamPacketCodec.emsgClientGetUserStats,
                request = protoReq,
                responseEmsg = SteamPacketCodec.emsgClientGetUserStatsResponse,
                parser = SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse.parser(),
                routingAppId = appId.toUInt(),
            )
        }
        if (response == null || response.eresult != EResult.OK.code()) {
            logWarn("getUserStats CM failed appId=$appId eresult=${response?.eresult}")
            return null
        }
        var schema: Map<Int, SteamUserStatsIpcStore.StatSchemaEntry> = emptyMap()
        if (response.hasSchema()) {
            val parsed = SteamUserStatsIpcStore.parseStatDefinitionsFromSchema(response.schema.toByteArray())
            if (parsed.isNotEmpty()) {
                schema = parsed
                statSchemaCache[appId] = parsed
                SteamUserStatsIpcStore.writeSchemaCache(appContext, appId, parsed)
            }
        }
        if (schema.isEmpty()) {
            schema = statSchemaCache[appId]?.takeIf { it.isNotEmpty() }
                ?: SteamUserStatsIpcStore.readSchemaCache(appContext, appId).also { disk ->
                    if (disk.isNotEmpty()) statSchemaCache[appId] = disk
                }
        }
        val valuesByStatId = LinkedHashMap<Int, Int>(response.statsCount)
        for (stat in response.statsList) {
            valuesByStatId[stat.statId] = stat.statValue
        }
        val snapshot = CachedUserStatsSnapshot(
            steamId64 = sessionSteamId,
            crcStats = response.crcStats,
            schema = schema,
            valuesByStatId = valuesByStatId,
        )
        userStatsSnapshotByAppId[appId] = snapshot
        return snapshot
    }

    private suspend fun connectBorrowedSession(
        appContext: Context,
        sharedSession: SharedSteamCmSession,
        borrowed: SteamCmSession,
        connectTimeoutMs: Long = CM_CONNECT_TIMEOUT_FIRST_MS,
    ): SessionContext {
        val alreadyLoggedOn = sharedSession.currentSession.value != null
        val servers = loadCmServers(appContext, allowEmptyIfConnected = alreadyLoggedOn)
        return withTimeoutOrNull(connectTimeoutMs) {
            borrowed.connect(servers)
            borrowed.currentSession.value
        } ?: throw SteamProtocolException("Timed out connecting to Steam CM after ${connectTimeoutMs}ms")
    }

    private suspend fun loadCmServers(
        appContext: Context,
        allowEmptyIfConnected: Boolean,
    ): List<CmServer> = resolveCmServersWithFallbacks(
        appContext = appContext,
        allowEmptyIfConnected = allowEmptyIfConnected,
    )

    internal suspend fun resolveCmServersWithFallbacks(
        appContext: Context,
        allowEmptyIfConnected: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        fetchLive: suspend () -> List<CmServer> = { fetchCmServersFromDirectory(appContext) },
        scheduleBackgroundRefresh: (() -> Unit)? = { refreshCmServersInBackground(appContext) },
    ): List<CmServer> {
        synchronized(serverCacheLock) {
            if (cachedCmServers.isNotEmpty() && nowMs - cachedCmServersAtMs < SERVER_MEMORY_CACHE_TTL_MS) {
                return cachedCmServers
            }
        }
        val freshDisk = SteamUserStatsIpcStore.readCmServersCache(
            context = appContext,
            maxAgeMs = SERVER_DISK_CACHE_TTL_MS,
            nowMs = nowMs,
        )
        if (freshDisk != null && freshDisk.servers.isNotEmpty()) {
            synchronized(serverCacheLock) {
                if (cachedCmServers.isEmpty() || freshDisk.savedAtMs >= cachedCmServersAtMs) {
                    cachedCmServers = freshDisk.servers
                    cachedCmServersAtMs = freshDisk.savedAtMs
                }
            }
            if (nowMs - freshDisk.savedAtMs >= SERVER_MEMORY_CACHE_TTL_MS) {
                scheduleBackgroundRefresh?.invoke()
            }
            return freshDisk.servers
        }

        var fetched: List<CmServer> = emptyList()
        for (attempt in 0 until 2) {
            var leaderDeferred: CompletableDeferred<List<CmServer>?>? = null
            val waiterDeferred = synchronized(serverCacheLock) {
                val existing = inFlightCmServerFetch
                if (existing != null) {
                    existing
                } else {
                    CompletableDeferred<List<CmServer>?>().also {
                        inFlightCmServerFetch = it
                        leaderDeferred = it
                    }
                }
            }
            if (leaderDeferred != null) {
                var liveResult: List<CmServer>? = null
                try {
                    liveResult = try {
                        fetchLive()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    if (liveResult.isNotEmpty()) {
                        synchronized(serverCacheLock) {
                            cachedCmServers = liveResult
                            cachedCmServersAtMs = nowMs
                        }
                        SteamUserStatsIpcStore.writeCmServersCache(appContext, liveResult, savedAtMs = nowMs)
                    }
                    fetched = liveResult
                    break
                } finally {
                    synchronized(serverCacheLock) {
                        if (inFlightCmServerFetch === leaderDeferred) {
                            inFlightCmServerFetch = null
                        }
                    }
                    leaderDeferred!!.complete(liveResult)
                }
            } else {
                val waited = try {
                    waiterDeferred.await()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    emptyList()
                }
                if (waited != null) {
                    fetched = waited
                    break
                }
            }
        }
        if (fetched.isNotEmpty()) {
            return fetched
        }
        synchronized(serverCacheLock) {
            if (cachedCmServers.isNotEmpty()) {
                return cachedCmServers
            }
        }
        val staleDisk = SteamUserStatsIpcStore.readCmServersCache(
            context = appContext,
            maxAgeMs = Long.MAX_VALUE,
            nowMs = nowMs,
        )
        if (staleDisk != null && staleDisk.servers.isNotEmpty()) {
            logWarn("CM directory fetch failed; using stale disk CM cache (${staleDisk.servers.size} servers)")
            return staleDisk.servers
        }
        if (allowEmptyIfConnected) {
            return emptyList()
        }
        val builtInFallback = SteamUserStatsIpcStore.defaultFallbackCmServers()
        if (builtInFallback.isNotEmpty()) {
            logWarn("CM directory fetch failed with no disk cache; using built-in default CM ${builtInFallback.first().endpoint}")
            return builtInFallback
        }
        throw SteamProtocolException("No Steam CM servers available")
    }

    private suspend fun fetchCmServersFromDirectory(appContext: Context): List<CmServer> {
        val httpClient = SteamCloudAcceleratedHttp.createClient(
            context = appContext,
            connectTimeoutMs = CM_DIRECTORY_CONNECT_TIMEOUT_MS,
            readTimeoutMs = CM_DIRECTORY_CONNECT_TIMEOUT_MS,
            callTimeoutMs = CM_DIRECTORY_CALL_TIMEOUT_MS,
        )
        return SteamDirectoryClient(httpClient).loadServers()
    }

    private fun refreshCmServersInBackground(appContext: Context) {
        if (!cmRefreshInFlight.compareAndSet(false, true)) return
        backgroundExecutor.execute {
            try {
                val refreshed = runBlocking {
                    runCatching { fetchCmServersFromDirectory(appContext) }.getOrNull()
                }
                if (!refreshed.isNullOrEmpty()) {
                    val now = System.currentTimeMillis()
                    synchronized(serverCacheLock) {
                        cachedCmServers = refreshed
                        cachedCmServersAtMs = now
                    }
                    SteamUserStatsIpcStore.writeCmServersCache(appContext, refreshed, savedAtMs = now)
                }
            } finally {
                cmRefreshInFlight.set(false)
            }
        }
    }

    internal suspend fun <T> executeReadOnlyWithRetry(
        operationName: String,
        maxAttempts: Int = 2,
        retryDelayMs: Long = READ_RETRY_DELAY_MS,
        onTimeoutStaleSession: ((SessionContext?) -> Unit)? = null,
        block: suspend (attempt: Int) -> ReadAttemptResult<T>,
    ): T? {
        val attempts = maxAttempts.coerceAtLeast(1)
        for (attempt in 0 until attempts) {
            try {
                when (val outcome = block(attempt)) {
                    is ReadAttemptResult.Success -> return outcome.value
                    is ReadAttemptResult.TerminalFailure -> {
                        logWarn("$operationName terminal failure: ${outcome.reason}")
                        return null
                    }

                    is ReadAttemptResult.RetryableTimeout -> {
                        if (attempt + 1 < attempts) {
                            logWarn("$operationName attempt ${attempt + 1} timed out (${outcome.reason}); resetting stale transport and retrying")
                            onTimeoutStaleSession?.invoke(outcome.staleSession)
                            if (retryDelayMs > 0L) delay(retryDelayMs)
                            continue
                        }
                        logWarn("$operationName failed after $attempts attempts (${outcome.reason})")
                        return null
                    }
                }
            } catch (error: Throwable) {
                if (error is Error || error is CancellationException) {
                    throw error
                }
                if (!isRetryableReadError(error) || attempt + 1 >= attempts) {
                    throw error
                }
                logWarn(
                    "$operationName attempt ${attempt + 1} failed (${error.javaClass.simpleName}: ${error.message}); retrying once"
                )
                if (retryDelayMs > 0L) delay(retryDelayMs)
            }
        }
        return null
    }

    internal fun isRetryableReadError(error: Throwable): Boolean =
        when (error) {
            is CancellationException -> false
            is SteamSessionRevokedException -> false
            is SteamAuthenticationException -> false
            is SteamServiceMethodException -> false
            is IOException -> true
            is SteamProtocolException -> true
            else -> false
        }

    private fun ttlForLeaderboard(name: String): Long =
        if (name.contains("DAILY", ignoreCase = true)) {
            DAILY_LEADERBOARD_META_CACHE_TTL_MS
        } else {
            LEADERBOARD_META_CACHE_TTL_MS
        }

    private fun ensureLeaderboardMetaLoadedFromDisk(appContext: Context, appId: Int) {
        if (!loadedLeaderboardDiskApps.add(appId)) return
        val fromDisk = SteamUserStatsIpcStore.readLeaderboardMetaCache(appContext, appId)
        for ((name, record) in fromDisk) {
            leaderboardMetaCache.putIfAbsent("$appId:$name", record)
        }
    }

    private fun cacheLeaderboardMeta(
        appContext: Context,
        appId: Int,
        meta: SteamUserStatsIpcStore.CachedLeaderboardMetaRecord,
    ) {
        leaderboardMetaCache["$appId:${meta.name}"] = meta
        persistLeaderboardMetaCacheForApp(appContext, appId)
    }

    private fun updateCachedLeaderboardEntryCount(appId: Int, leaderboardId: Long, entryCount: Int) {
        val prefix = "$appId:"
        for ((key, meta) in leaderboardMetaCache) {
            if (key.startsWith(prefix) && meta.leaderboardId == leaderboardId) {
                leaderboardMetaCache[key] = meta.copy(entryCount = entryCount.coerceAtLeast(0))
            }
        }
    }

    private fun evictCachedLeaderboardById(appContext: Context, appId: Int, leaderboardId: Long) {
        val prefix = "$appId:"
        var removedAny = false
        for ((key, meta) in leaderboardMetaCache) {
            if (key.startsWith(prefix) && meta.leaderboardId == leaderboardId) {
                if (leaderboardMetaCache.remove(key, meta)) {
                    removedAny = true
                }
            }
        }
        if (removedAny) {
            persistLeaderboardMetaCacheForApp(appContext, appId)
        }
    }

    private fun persistLeaderboardMetaCacheForApp(appContext: Context, appId: Int) {
        synchronized(leaderboardCachePersistLock) {
            val prefix = "$appId:"
            val forApp = LinkedHashMap<String, SteamUserStatsIpcStore.CachedLeaderboardMetaRecord>()
            for ((key, meta) in leaderboardMetaCache) {
                if (key.startsWith(prefix)) {
                    forApp[meta.name] = meta
                }
            }
            if (forApp.isNotEmpty()) {
                SteamUserStatsIpcStore.writeLeaderboardMetaCache(appContext, appId, forApp)
            } else {
                runCatching { SteamUserStatsIpcStore.leaderboardMetaCacheFile(appContext, appId).delete() }
            }
        }
    }

    private suspend fun ensureStatSchemaLoaded(
        appContext: Context,
        borrowed: SteamCmSession,
        appId: Int,
        sessionSteamId: Long,
    ): Map<Int, SteamUserStatsIpcStore.StatSchemaEntry> {
        statSchemaCache[appId]?.takeIf { it.isNotEmpty() }?.let { return it }

        val fetchedSchema = runCatching {
            fetchUserStatsSnapshotFromCm(appContext, borrowed, appId, sessionSteamId)?.schema
        }.getOrNull()
        if (!fetchedSchema.isNullOrEmpty()) {
            return fetchedSchema
        }

        val diskCached = SteamUserStatsIpcStore.readSchemaCache(appContext, appId)
        if (diskCached.isNotEmpty()) {
            statSchemaCache[appId] = diskCached
            return diskCached
        }
        return emptyMap()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal suspend fun resolveLeaderboardPersonaNames(
        appContext: Context,
        sharedSession: SharedSteamCmSession,
        sessionSteamId: Long,
        steamIds: List<Long>,
    ): Map<Long, String> {
        if (steamIds.isEmpty()) return emptyMap()
        val resolved = LinkedHashMap<Long, String>()

        // 1. Seed from local friends catalog & self auth snapshot
        val friendsCatalog = runCatching { SteamFriendsStore.read(appContext) }.getOrNull()
            ?.takeIf { !SteamFriendsStore.isIndividualSteamId(sessionSteamId) || it.ownerSteamId64 == sessionSteamId }
        friendsCatalog?.friends?.forEach { entry ->
            if (entry.personaName.isNotBlank()) {
                resolved[entry.steamId64] = entry.personaName
            }
        }
        val authSnapshot = runCatching { SteamCloudAuthStore.readSnapshot(appContext) }.getOrNull()
        val selfSteamId = authSnapshot?.steamId64?.trim()?.toLongOrNull() ?: 0L
        if (SteamFriendsStore.isIndividualSteamId(selfSteamId) && !resolved.containsKey(selfSteamId)) {
            val selfName = authSnapshot?.personaName?.trim()?.takeIf(String::isNotEmpty)
                ?: authSnapshot?.accountName?.trim().orEmpty()
            if (selfName.isNotEmpty()) {
                resolved[selfSteamId] = selfName
            }
        }

        // 2. Seed from in-memory session persona cache
        synchronized(personaLock) {
            for (id in steamIds) {
                if (!resolved.containsKey(id)) {
                    resolvedPersonaCache[id]?.takeIf(String::isNotBlank)?.let { resolved[id] = it }
                }
            }
        }

        // 3. Batch-request remaining non-friend SteamIDs via EMsg 815 (ClientRequestFriendData)
        val missing = steamIds.filter { SteamFriendsStore.isIndividualSteamId(it) && !resolved.containsKey(it) }
        if (missing.isEmpty() || !SteamFriendsStore.isIndividualSteamId(sessionSteamId)) {
            return resolved
        }

        val registeredWaiters = LinkedHashMap<Long, CompletableDeferred<String>>(missing.size)
        for (id in missing) {
            val deferred = CompletableDeferred<String>()
            registeredWaiters[id] = deferred
            personaWaiters.computeIfAbsent(id) { CopyOnWriteArrayList() }.add(deferred)
        }
        try {
            var offset = 0
            while (offset < missing.size) {
                val end = minOf(offset + MAX_PERSONA_BATCH_SIZE, missing.size)
                val batchBuilder = SteammessagesClientserverFriends.CMsgClientRequestFriendData.newBuilder()
                    .setPersonaStateRequested(PERSONA_STATE_FLAG_PLAYER_NAME)
                for (i in offset until end) {
                    batchBuilder.addFriends(missing[i])
                }
                val sent = sharedSession.sendClientMessageIfLoggedOn(
                    expectedSteamId = sessionSteamId,
                    emsg = SteamPacketCodec.emsgClientRequestFriendData,
                    request = batchBuilder.build(),
                )
                if (!sent) break
                offset = end
            }

            withTimeoutOrNull(PERSONA_RESOLVE_TIMEOUT_MS) {
                for ((id, deferred) in registeredWaiters) {
                    val name = runCatching { deferred.await() }.getOrNull()
                    if (!name.isNullOrBlank()) {
                        resolved[id] = name
                    }
                }
            }
        } finally {
            for ((id, deferred) in registeredWaiters) {
                personaWaiters[id]?.remove(deferred)
                if (deferred.isCompleted && !deferred.isCancelled) {
                    runCatching { deferred.getCompleted() }.getOrNull()?.takeIf(String::isNotBlank)?.let {
                        resolved[id] = it
                    }
                }
            }
        }

        synchronized(personaLock) {
            for (id in missing) {
                if (!resolved.containsKey(id)) {
                    resolvedPersonaCache[id]?.takeIf(String::isNotBlank)?.let { resolved[id] = it }
                }
            }
        }
        return resolved
    }

    private fun logInfo(message: String) {
        runCatching {
            Log.i(TAG, message)
        }
    }

    private fun logWarn(message: String, error: Throwable? = null) {
        runCatching {
            if (error != null) {
                Log.w(TAG, message, error)
            } else {
                Log.w(TAG, message)
            }
        }
    }
}

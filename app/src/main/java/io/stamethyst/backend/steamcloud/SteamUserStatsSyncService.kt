package io.stamethyst.backend.steamcloud

import android.content.Context
import android.util.Log
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserver2
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverFriends
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverLbs
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverUserstats
import io.stamethyst.backend.workshop.SharedSteamCmSessions
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SharedSteamCmSession
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import top.apricityx.workshop.steam.protocol.SteamPacket
import top.apricityx.workshop.steam.protocol.SteamPacketCodec
import top.apricityx.workshop.steam.protocol.SteamProtocolException

/**
 * Android-side Steam CM responder for `SteamUserStats` IPC requests from the game JVM:
 * - Read-only leaderboards (`findLeaderboard` / `findOrCreateLeaderboard` / `downloadLeaderboardEntries*`)
 *   including automatic EMsg 815 persona-name prefetch for non-friend leaderboard players.
 * - Global stats (`requestGlobalStats` with binary VDF `UserGameStatsSchema` `stat_id <-> name` resolution).
 * - Current player count (`getNumberOfCurrentPlayers`).
 */
internal object SteamUserStatsSyncService {
    private const val TAG = "SteamUserStatsSync"
    private const val PERSONA_STATE_FLAG_PLAYER_NAME = 2
    private const val CM_CONNECT_TIMEOUT_MS = 12_000L
    private const val CM_RPC_TIMEOUT_MS = 10_000L
    private const val PERSONA_RESOLVE_TIMEOUT_MS = 1_800L
    private const val LEADERBOARD_META_CACHE_TTL_MS = 5L * 60L * 1000L
    private const val SERVER_CACHE_TTL_MS = 10L * 60L * 1000L
    private const val MAX_HANDLED_REQUEST_IDS = 512
    private const val MAX_PERSONA_CACHE_SIZE = 2048
    private const val MAX_PERSONA_BATCH_SIZE = 100

    private data class CachedLeaderboardMeta(
        val leaderboardId: Long,
        val entryCount: Int,
        val sortMethod: Int,
        val displayType: Int,
        val name: String,
        val fetchedAtMs: Long,
    )

    private val workerSeq = AtomicInteger(1)
    private val workerExecutor = Executors.newFixedThreadPool(3) { runnable ->
        Thread(runnable, "STS-SteamStatsIpc-${workerSeq.getAndIncrement()}").apply { isDaemon = true }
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
    private val leaderboardMetaCache = ConcurrentHashMap<String, CachedLeaderboardMeta>()
    private val statSchemaCache = ConcurrentHashMap<Int, Map<Int, SteamUserStatsIpcStore.StatSchemaEntry>>()

    private val serverCacheLock = Any()
    private var cachedCmServers: List<CmServer> = emptyList()
    private var cachedCmServersAtMs: Long = 0L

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
            workerExecutor.execute {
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
        statSchemaCache.clear()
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
            is SteamUserStatsIpcStore.GetGlobalStatsRequest -> handleGetGlobalStats(appContext, request)
            is SteamUserStatsIpcStore.GetCurrentPlayersRequest -> handleGetCurrentPlayers(appContext, request)
        }
    }

    private fun handleFindLeaderboard(
        appContext: Context,
        request: SteamUserStatsIpcStore.FindLeaderboardRequest,
    ) {
        val cacheKey = "${request.appId}:${request.name}"
        val cached = leaderboardMetaCache[cacheKey]
        if (cached != null && System.currentTimeMillis() - cached.fetchedAtMs < LEADERBOARD_META_CACHE_TTL_MS) {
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
            val response = runBlocking {
                val protoReq = SteammessagesClientserverLbs.CMsgClientLBSFindOrCreateLB.newBuilder()
                    .setAppId(request.appId)
                    .setLeaderboardName(request.name)
                    .setCreateIfNotFound(request.createIfNotFound)
                    .setLeaderboardSortMethod(request.sortMethod)
                    .setLeaderboardDisplayType(request.displayType)
                    .build()
                sharedSession.asCmSession().use { borrowed ->
                    connectBorrowedSession(appContext, sharedSession, borrowed)
                    withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
                        borrowed.sendClientMessage(
                            emsg = SteamPacketCodec.emsgClientLBSFindOrCreateLB,
                            request = protoReq,
                            responseEmsg = SteamPacketCodec.emsgClientLBSFindOrCreateLBResponse,
                            parser = SteammessagesClientserverLbs.CMsgClientLBSFindOrCreateLBResponse.parser(),
                            routingAppId = request.appId.toUInt(),
                        )
                    }
                }
            }
            if (response != null && response.eresult == EResult.OK.code() && response.leaderboardId > 0) {
                val resolvedName = response.leaderboardName.takeIf { it.isNotBlank() } ?: request.name
                val meta = CachedLeaderboardMeta(
                    leaderboardId = response.leaderboardId.toLong(),
                    entryCount = response.leaderboardEntryCount.coerceAtLeast(0),
                    sortMethod = response.leaderboardSortMethod,
                    displayType = response.leaderboardDisplayType,
                    name = resolvedName,
                    fetchedAtMs = System.currentTimeMillis(),
                )
                leaderboardMetaCache[cacheKey] = meta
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
            logWarn("findLeaderboard failed name=${request.name} eresult=${response?.eresult}")
        } catch (error: Throwable) {
            logWarn("findLeaderboard error name=${request.name}", error)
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
        try {
            val sharedSession = SharedSteamCmSessions.forProcess(appContext)
            val result = runBlocking {
                val protoReqBuilder = SteammessagesClientserverLbs.CMsgClientLBSGetLBEntries.newBuilder()
                    .setAppId(request.appId)
                    .setLeaderboardId(request.leaderboardId.toInt())
                    .setRangeStart(request.rangeStart)
                    .setRangeEnd(request.rangeEnd)
                    .setLeaderboardDataRequest(request.dataRequest)
                if (request.steamIds.isNotEmpty()) {
                    protoReqBuilder.addAllSteamids(request.steamIds)
                }
                val (sessionContext, response) = sharedSession.asCmSession().use { borrowed ->
                    val ctx = connectBorrowedSession(appContext, sharedSession, borrowed)
                    val resp = withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
                        borrowed.sendClientMessage(
                            emsg = SteamPacketCodec.emsgClientLBSGetLBEntries,
                            request = protoReqBuilder.build(),
                            responseEmsg = SteamPacketCodec.emsgClientLBSGetLBEntriesResponse,
                            parser = SteammessagesClientserverLbs.CMsgClientLBSGetLBEntriesResponse.parser(),
                            routingAppId = request.appId.toUInt(),
                        )
                    }
                    ctx to resp
                }
                if (response == null) {
                    logWarn("getLeaderboardEntries timed out lb=${request.leaderboardId} type=${request.dataRequest}")
                    return@runBlocking null
                }
                if (response.eresult != EResult.OK.code()) {
                    logWarn("getLeaderboardEntries failed lb=${request.leaderboardId} eresult=${response.eresult}")
                    return@runBlocking null
                }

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
                response.leaderboardEntryCount to records
            }
            if (result != null) {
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
            logWarn("getLeaderboardEntries error lb=${request.leaderboardId}", error)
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
        try {
            val sharedSession = SharedSteamCmSessions.forProcess(appContext)
            val records = runBlocking {
                sharedSession.asCmSession().use { borrowed ->
                    val sessionContext = connectBorrowedSession(appContext, sharedSession, borrowed)
                    val schema = ensureStatSchemaLoaded(
                        appContext = appContext,
                        borrowed = borrowed,
                        appId = request.appId,
                        sessionSteamId = sessionContext.steamId,
                    )
                    val protoReq = SteammessagesClientserver2.CMsgClientUGSGetGlobalStats.newBuilder()
                        .setGameid(request.appId.toLong())
                        .setHistoryDaysRequested(request.historyDays)
                        .build()
                    val response = withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
                        borrowed.sendClientMessage(
                            emsg = SteamPacketCodec.emsgClientUGSGetGlobalStats,
                            request = protoReq,
                            responseEmsg = SteamPacketCodec.emsgClientUGSGetGlobalStatsResponse,
                            parser = SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.parser(),
                            routingAppId = request.appId.toUInt(),
                        )
                    } ?: run {
                        logWarn("getGlobalStats timed out appId=${request.appId}")
                        return@use null
                    }

                    if (response.eresult != EResult.OK.code()) {
                        logWarn("getGlobalStats failed appId=${request.appId} eresult=${response.eresult}")
                        return@use null
                    }
                    SteamUserStatsIpcStore.aggregateGlobalStats(response, schema)
                }
            }
            if (records != null) {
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
            logWarn("getGlobalStats error appId=${request.appId}", error)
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
            val response = runBlocking {
                val protoReq = SteammessagesClientserver2.CMsgDPGetNumberOfCurrentPlayers.newBuilder()
                    .setAppid(request.appId)
                    .build()
                sharedSession.asCmSession().use { borrowed ->
                    connectBorrowedSession(appContext, sharedSession, borrowed)
                    withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
                        borrowed.sendClientMessage(
                            emsg = SteamPacketCodec.emsgClientGetNumberOfCurrentPlayersDP,
                            request = protoReq,
                            responseEmsg = SteamPacketCodec.emsgClientGetNumberOfCurrentPlayersDPResponse,
                            parser = SteammessagesClientserver2.CMsgDPGetNumberOfCurrentPlayersResponse.parser(),
                        )
                    }
                }
            }
            if (response != null && response.eresult == EResult.OK.code()) {
                SteamUserStatsIpcStore.writeCurrentPlayersResponse(
                    context = appContext,
                    requestId = request.requestId,
                    ok = true,
                    playerCount = response.playerCount.coerceAtLeast(0),
                )
                return
            }
            logWarn("getCurrentPlayers failed appId=${request.appId} eresult=${response?.eresult}")
        } catch (error: Throwable) {
            logWarn("getCurrentPlayers error appId=${request.appId}", error)
        }
        SteamUserStatsIpcStore.writeCurrentPlayersResponse(
            context = appContext,
            requestId = request.requestId,
            ok = false,
            playerCount = 0,
        )
    }

    private suspend fun connectBorrowedSession(
        appContext: Context,
        sharedSession: SharedSteamCmSession,
        borrowed: SteamCmSession,
    ): SessionContext {
        val alreadyLoggedOn = sharedSession.currentSession.value != null
        val servers = loadCmServers(appContext, allowEmptyIfConnected = alreadyLoggedOn)
        borrowed.connect(servers)
        return borrowed.currentSession.value
            ?: throw SteamProtocolException("Steam CM session is not logged on")
    }

    private suspend fun loadCmServers(
        appContext: Context,
        allowEmptyIfConnected: Boolean,
    ): List<CmServer> {
        val now = System.currentTimeMillis()
        synchronized(serverCacheLock) {
            if (cachedCmServers.isNotEmpty() && now - cachedCmServersAtMs < SERVER_CACHE_TTL_MS) {
                return cachedCmServers
            }
        }
        val fetched = runCatching {
            val httpClient = SteamCloudAcceleratedHttp.createClient(
                context = appContext,
                connectTimeoutMs = CM_CONNECT_TIMEOUT_MS,
                readTimeoutMs = CM_CONNECT_TIMEOUT_MS,
                callTimeoutMs = CM_CONNECT_TIMEOUT_MS + 5_000L,
            )
            SteamDirectoryClient(httpClient).loadServers()
        }.getOrNull()
        if (!fetched.isNullOrEmpty()) {
            synchronized(serverCacheLock) {
                cachedCmServers = fetched
                cachedCmServersAtMs = System.currentTimeMillis()
            }
            return fetched
        }
        synchronized(serverCacheLock) {
            if (cachedCmServers.isNotEmpty()) {
                return cachedCmServers
            }
        }
        if (allowEmptyIfConnected) {
            return emptyList()
        }
        throw SteamProtocolException("No Steam CM servers available")
    }

    private suspend fun ensureStatSchemaLoaded(
        appContext: Context,
        borrowed: SteamCmSession,
        appId: Int,
        sessionSteamId: Long,
    ): Map<Int, SteamUserStatsIpcStore.StatSchemaEntry> {
        statSchemaCache[appId]?.takeIf { it.isNotEmpty() }?.let { return it }

        if (SteamFriendsStore.isIndividualSteamId(sessionSteamId)) {
            val response = runCatching {
                val protoReq = SteammessagesClientserverUserstats.CMsgClientGetUserStats.newBuilder()
                    .setGameId(appId.toLong())
                    .setSteamIdForUser(sessionSteamId)
                    .setSchemaLocalVersion(0)
                    .setCrcStats(0)
                    .build()
                withTimeoutOrNull(CM_RPC_TIMEOUT_MS) {
                    borrowed.sendClientMessage(
                        emsg = SteamPacketCodec.emsgClientGetUserStats,
                        request = protoReq,
                        responseEmsg = SteamPacketCodec.emsgClientGetUserStatsResponse,
                        parser = SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse.parser(),
                        routingAppId = appId.toUInt(),
                    )
                }
            }.getOrNull()
            if (response != null && response.hasSchema()) {
                val parsed = SteamUserStatsIpcStore.parseStatDefinitionsFromSchema(response.schema.toByteArray())
                if (parsed.isNotEmpty()) {
                    statSchemaCache[appId] = parsed
                    SteamUserStatsIpcStore.writeSchemaCache(appContext, appId, parsed)
                    return parsed
                }
            }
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

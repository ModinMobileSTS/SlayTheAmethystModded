package io.stamethyst.backend.steamcloud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverFriends
import io.stamethyst.backend.steam.SteamCmDirectoryCache
import io.stamethyst.backend.steam.SteamLoginGate
import io.stamethyst.backend.workshop.SharedSteamCmSessions
import io.stamethyst.backend.workshop.WorkshopSteamClientIdentity
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SharedSteamCmSession
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamDirectoryClient
import top.apricityx.workshop.steam.protocol.SteamPacket
import top.apricityx.workshop.steam.protocol.SteamPacketCodec

internal object SteamFriendsSyncService {
    private const val PERSONA_STATE_FLAG_STATUS = 1
    private const val PERSONA_STATE_FLAG_PLAYER_NAME = 2
    private const val PERSONA_STATE_FLAG_PRESENCE = 16
    internal const val REQUEST_FRIEND_DATA_FLAGS =
        PERSONA_STATE_FLAG_STATUS or PERSONA_STATE_FLAG_PLAYER_NAME or PERSONA_STATE_FLAG_PRESENCE
    internal const val MAX_FRIEND_DATA_BATCH_SIZE = 100

    private const val CATALOG_FRESH_TTL_MS = 6L * 60L * 60L * 1000L
    private const val ACTIVE_SYNC_COOLDOWN_MS = 30_000L
    private const val PERSONA_FOLLOWUP_DELAY_MS = 700L
    private const val AVATAR_FAILURE_COOLDOWN_MS = 60_000L
    private const val AVATAR_CONNECT_TIMEOUT_MS = 8_000L
    private const val AVATAR_READ_TIMEOUT_MS = 15_000L
    private const val AVATAR_CALL_TIMEOUT_MS = 20_000L
    private const val MAX_AVATAR_DOWNLOAD_BYTES = 2 * 1024 * 1024
    private const val FALLBACK_SCALE_DIMENSION = 184

    private val packetExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "STS-SteamFriendsPacket").apply { isDaemon = true }
    }
    private val avatarThreadSeq = AtomicInteger(1)
    private val avatarExecutor = Executors.newFixedThreadPool(3) { runnable ->
        Thread(runnable, "STS-SteamAvatar-${avatarThreadSeq.getAndIncrement()}").apply { isDaemon = true }
    }
    private val activeSyncInFlight = AtomicBoolean(false)
    private val lastActiveSyncAttemptMs = AtomicLong(0L)
    private val inFlightAvatars = ConcurrentHashMap.newKeySet<String>()
    private val failedAvatarAtMs = ConcurrentHashMap<String, Long>()
    private val lastFriendsListReceivedAtMs = ConcurrentHashMap<Long, Long>()

    /**
     * Passive CM push packet hook attached to [SharedSteamCmSession].
     * Captures unsolicited EMsg.ClientFriendsList (767) and EMsg.ClientPersonaState (766)
     * whenever any feature (Workshop, Steam Cloud, Presence, or Friends Sync) logs onto CM.
     */
    fun onCmPacket(
        context: Context,
        sharedSession: SharedSteamCmSession,
        sessionContext: SessionContext?,
        packet: SteamPacket,
    ) {
        val emsg = packet.emsg
        if (emsg != SteamPacketCodec.emsgClientFriendsList && emsg != SteamPacketCodec.emsgClientPersonaState) {
            return
        }
        val appContext = context.applicationContext
        val packetSteamId = sessionContext?.steamId?.takeIf { it > 0L }
            ?: packet.header.steamid.takeIf { it > 0L }
            ?: 0L
        val bodyBytes = packet.body.copyOf()
        packetExecutor.execute {
            runCatching {
                val auth = SteamCloudAuthStore.readCmAuthMaterial(appContext) ?: return@runCatching
                val ownerSteamId64 = auth.steamId64.trim().toLongOrNull() ?: return@runCatching
                if (!SteamFriendsStore.isIndividualSteamId(ownerSteamId64)) return@runCatching
                if (packetSteamId > 0L && packetSteamId != ownerSteamId64) return@runCatching

                val selfAvatarHash = SteamFriendsStore.extractAvatarHashFromUrl(
                    SteamCloudAuthStore.readSnapshot(appContext).avatarUrl
                )
                val updated = processPacketLocked(
                    context = appContext,
                    ownerSteamId64 = ownerSteamId64,
                    emsg = emsg,
                    bodyBytes = bodyBytes,
                    fallbackSelfAvatarHash = selfAvatarHash,
                )
                if (emsg == SteamPacketCodec.emsgClientFriendsList && updated != null) {
                    lastFriendsListReceivedAtMs[ownerSteamId64] = System.currentTimeMillis()
                    scheduleMissingFriendDataRequest(appContext, sharedSession, ownerSteamId64)
                }
            }
        }
    }

    /**
     * Lightweight hook for remote processes receiving forwarded CM push packets from
     * `:steamcloud`. Disk persistence and missing-persona follow-ups are already handled
     * authoritatively by `:steamcloud`; remote processes only mark in-memory freshness.
     */
    fun onRemoteCmPacket(
        context: Context,
        sessionContext: SessionContext?,
        packet: SteamPacket,
    ) {
        if (packet.emsg != SteamPacketCodec.emsgClientFriendsList) return
        val packetSteamId = sessionContext?.steamId?.takeIf { it > 0L }
            ?: packet.header.steamid.takeIf { it > 0L }
            ?: runCatching {
                SteamCloudAuthStore.readCmAuthMaterial(context.applicationContext)
                    ?.steamId64?.trim()?.toLongOrNull()
            }.getOrNull()
            ?: return
        if (SteamFriendsStore.isIndividualSteamId(packetSteamId)) {
            lastFriendsListReceivedAtMs[packetSteamId] = System.currentTimeMillis()
        }
    }

    /**
     * Ensures the local friends catalog exists and is reasonably fresh for the currently
     * authenticated Steam account without blocking the caller.
     */
    @JvmStatic
    fun syncIfStaleAsync(context: Context, force: Boolean = false) {
        val appContext = context.applicationContext
        val auth = runCatching { SteamCloudAuthStore.readCmAuthMaterial(appContext) }.getOrNull()
        val ownerSteamId64 = auth?.steamId64?.trim()?.toLongOrNull()
            ?.takeIf(SteamFriendsStore::isIndividualSteamId)
        if (auth == null || auth.refreshToken.isBlank() || ownerSteamId64 == null) {
            runCatching { SteamFriendsStore.ensureOwnerOrClear(appContext, null) }
            return
        }
        runCatching { SteamFriendsStore.ensureOwnerOrClear(appContext, ownerSteamId64) }

        val now = System.currentTimeMillis()
        val existing = runCatching { SteamFriendsStore.read(appContext) }.getOrNull()
            ?.takeIf { it.ownerSteamId64 == ownerSteamId64 }
        if (!force && existing != null) {
            val isFresh = now - existing.updatedAtMs < CATALOG_FRESH_TTL_MS
            val missingPersona = existing.friends.any { it.relationship > 0 && it.personaName.isBlank() }
            if (isFresh && !missingPersona) {
                return
            }
        }
        val lastAttempt = lastActiveSyncAttemptMs.get()
        if (!force && now - lastAttempt < ACTIVE_SYNC_COOLDOWN_MS) {
            return
        }
        if (SteamLoginGate.isBlockedForCurrentAccount(appContext)) {
            return
        }
        if (!activeSyncInFlight.compareAndSet(false, true)) {
            return
        }
        lastActiveSyncAttemptMs.set(now)
        Thread(
            {
                try {
                    performActiveSync(appContext, ownerSteamId64)
                } catch (_: Throwable) {
                } finally {
                    activeSyncInFlight.set(false)
                }
            },
            "STS-SteamFriendsSync",
        ).apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Fulfills on-demand avatar requests written by the game JVM (`AmethystSteamRuntime`).
     * Downloads Steam's public avatar CDN images via [SteamCloudAcceleratedHttp], decodes
     * them via Android [BitmapFactory], and writes atomic raw RGBA8888 cache files.
     */
    @JvmStatic
    fun fulfillAvatarRequestsAsync(context: Context, requestPayload: String) {
        val requests = SteamFriendsStore.parseAvatarRequests(requestPayload)
        if (requests.isEmpty()) return
        val appContext = context.applicationContext
        val authSnapshot = runCatching { SteamCloudAuthStore.readSnapshot(appContext) }.getOrNull()
        val ownerSteamId64 = authSnapshot?.steamId64?.trim()?.toLongOrNull()
            ?.takeIf(SteamFriendsStore::isIndividualSteamId)
            ?: return
        val catalog = runCatching { SteamFriendsStore.read(appContext) }.getOrNull()
            ?.takeIf { it.ownerSteamId64 == ownerSteamId64 }
        val knownHashBySteamId = HashMap<Long, String>()
        catalog?.friends?.forEach { entry ->
            if (entry.avatarHashHex.isNotEmpty()) {
                knownHashBySteamId[entry.steamId64] = entry.avatarHashHex
            }
        }
        val selfAvatarHash = SteamFriendsStore.extractAvatarHashFromUrl(authSnapshot.avatarUrl)
        if (selfAvatarHash.isNotEmpty()) {
            knownHashBySteamId.putIfAbsent(ownerSteamId64, selfAvatarHash)
        }

        val now = System.currentTimeMillis()
        for (request in requests) {
            val expectedHash = knownHashBySteamId[request.steamId64]
            if (expectedHash.isNullOrEmpty() || expectedHash != request.avatarHashHex) {
                continue
            }
            val targetFile = SteamFriendsStore.avatarRgbaFile(appContext, request.avatarHashHex, request.size)
                ?: continue
            if (SteamFriendsStore.isValidAvatarRgbaFile(targetFile)) {
                continue
            }
            val dedupeKey = "${request.avatarHashHex}_${request.size.wireName}"
            val failedAt = failedAvatarAtMs[dedupeKey]
            if (failedAt != null && now - failedAt < AVATAR_FAILURE_COOLDOWN_MS) {
                continue
            }
            if (!inFlightAvatars.add(dedupeKey)) {
                continue
            }
            avatarExecutor.execute {
                try {
                    val ok = downloadAndWriteAvatar(appContext, request.avatarHashHex, request.size, targetFile)
                    if (ok) {
                        failedAvatarAtMs.remove(dedupeKey)
                    } else {
                        failedAvatarAtMs[dedupeKey] = System.currentTimeMillis()
                    }
                } catch (_: Throwable) {
                    failedAvatarAtMs[dedupeKey] = System.currentTimeMillis()
                } finally {
                    inFlightAvatars.remove(dedupeKey)
                }
            }
        }
    }

    internal fun clearSessionMemoryState() {
        inFlightAvatars.clear()
        failedAvatarAtMs.clear()
        lastFriendsListReceivedAtMs.clear()
        lastActiveSyncAttemptMs.set(0L)
    }

    internal fun processPacketLocked(
        context: Context,
        ownerSteamId64: Long,
        emsg: Int,
        bodyBytes: ByteArray,
        fallbackSelfAvatarHash: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): SteamFriendsStore.FriendsCatalogSnapshot? {
        return when (emsg) {
            SteamPacketCodec.emsgClientFriendsList -> {
                val message = SteammessagesClientserverFriends.CMsgClientFriendsList.parseFrom(bodyBytes)
                SteamFriendsStore.updateForOwner(context, ownerSteamId64, nowMs) { existing ->
                    val merged = LinkedHashMap(mergeFriendsList(existing, message, ownerSteamId64))
                    seedSelfAvatarHashIfMissing(merged, ownerSteamId64, fallbackSelfAvatarHash)
                    merged
                }
            }

            SteamPacketCodec.emsgClientPersonaState -> {
                val message = SteammessagesClientserverFriends.CMsgClientPersonaState.parseFrom(bodyBytes)
                SteamFriendsStore.updateForOwner(context, ownerSteamId64, nowMs) { existing ->
                    mergePersonaState(existing, message, ownerSteamId64)
                }
            }

            else -> null
        }
    }

    internal fun mergeFriendsList(
        existing: Map<Long, SteamFriendsStore.FriendEntry>,
        message: SteammessagesClientserverFriends.CMsgClientFriendsList,
        ownerSteamId64: Long,
    ): Map<Long, SteamFriendsStore.FriendEntry> {
        val result = LinkedHashMap<Long, SteamFriendsStore.FriendEntry>()
        if (message.bincremental) {
            result.putAll(existing)
        } else {
            existing[ownerSteamId64]?.let { selfEntry ->
                result[ownerSteamId64] = selfEntry.copy(relationship = 0)
            }
        }
        for (friend in message.friendsList) {
            val friendId = friend.ulfriendid
            if (!SteamFriendsStore.isIndividualSteamId(friendId) || friendId == ownerSteamId64) {
                continue
            }
            val relationship = friend.efriendrelationship
            if (relationship <= 0) {
                if (message.bincremental) {
                    result.remove(friendId)
                }
                continue
            }
            val previous = existing[friendId]
            result[friendId] = SteamFriendsStore.FriendEntry(
                steamId64 = friendId,
                relationship = relationship,
                personaName = previous?.personaName.orEmpty(),
                personaState = previous?.personaState ?: 0,
                avatarHashHex = previous?.avatarHashHex.orEmpty(),
            )
        }
        return result
    }

    internal fun mergePersonaState(
        existing: Map<Long, SteamFriendsStore.FriendEntry>,
        message: SteammessagesClientserverFriends.CMsgClientPersonaState,
        ownerSteamId64: Long,
    ): Map<Long, SteamFriendsStore.FriendEntry>? {
        var result: LinkedHashMap<Long, SteamFriendsStore.FriendEntry>? = null
        for (friend in message.friendsList) {
            val friendId = friend.friendid
            if (!SteamFriendsStore.isIndividualSteamId(friendId)) continue
            val current = (result ?: existing)[friendId]
            val base = current ?: if (friendId == ownerSteamId64) {
                SteamFriendsStore.FriendEntry(
                    steamId64 = ownerSteamId64,
                    relationship = 0,
                    personaName = "",
                    personaState = 1,
                    avatarHashHex = "",
                )
            } else {
                continue
            }

            var nextName = base.personaName
            if (friend.hasPlayerName()) {
                val candidate = friend.playerName.trim()
                if (candidate.isNotEmpty()) {
                    nextName = candidate
                }
            }
            var nextState = base.personaState
            if (friend.hasPersonaState() && friend.personaState >= 0) {
                nextState = friend.personaState
            }
            var nextAvatarHash = base.avatarHashHex
            if (friend.hasAvatarHash()) {
                val rawBytes = friend.avatarHash.toByteArray()
                if (rawBytes.size == 20) {
                    nextAvatarHash = SteamFriendsStore.avatarHashBytesToHex(rawBytes)
                }
            }

            val updated = base.copy(
                personaName = nextName,
                personaState = nextState,
                avatarHashHex = nextAvatarHash,
            )
            if (updated != current) {
                val target = result ?: LinkedHashMap(existing).also { result = it }
                target[friendId] = updated
            }
        }
        return result
    }

    internal fun buildRequestFriendDataBatches(
        friends: Collection<SteamFriendsStore.FriendEntry>,
        ownerSteamId64: Long,
    ): List<SteammessagesClientserverFriends.CMsgClientRequestFriendData> {
        val missingIds = ArrayList<Long>()
        var hasSelfWithAvatar = false
        for (friend in friends) {
            if (friend.steamId64 == ownerSteamId64) {
                if (friend.avatarHashHex.isNotEmpty()) {
                    hasSelfWithAvatar = true
                }
                continue
            }
            if (friend.relationship > 0 && (friend.personaName.isBlank() || friend.avatarHashHex.isBlank())) {
                missingIds += friend.steamId64
            }
        }
        if (!hasSelfWithAvatar && SteamFriendsStore.isIndividualSteamId(ownerSteamId64)) {
            missingIds += ownerSteamId64
        }
        if (missingIds.isEmpty()) {
            return emptyList()
        }
        val batches = ArrayList<SteammessagesClientserverFriends.CMsgClientRequestFriendData>()
        var offset = 0
        while (offset < missingIds.size) {
            val end = minOf(offset + MAX_FRIEND_DATA_BATCH_SIZE, missingIds.size)
            val builder = SteammessagesClientserverFriends.CMsgClientRequestFriendData.newBuilder()
                .setPersonaStateRequested(REQUEST_FRIEND_DATA_FLAGS)
            for (i in offset until end) {
                builder.addFriends(missingIds[i])
            }
            batches += builder.build()
            offset = end
        }
        return batches
    }

    private fun seedSelfAvatarHashIfMissing(
        entries: MutableMap<Long, SteamFriendsStore.FriendEntry>,
        ownerSteamId64: Long,
        fallbackSelfAvatarHash: String,
    ) {
        val normalized = SteamFriendsStore.normalizeAvatarHashHex(fallbackSelfAvatarHash)
        if (normalized.isEmpty()) return
        val existing = entries[ownerSteamId64]
        if (existing == null) {
            entries[ownerSteamId64] = SteamFriendsStore.FriendEntry(
                steamId64 = ownerSteamId64,
                relationship = 0,
                personaName = "",
                personaState = 1,
                avatarHashHex = normalized,
            )
        } else if (existing.avatarHashHex.isEmpty()) {
            entries[ownerSteamId64] = existing.copy(avatarHashHex = normalized)
        }
    }

    private fun scheduleMissingFriendDataRequest(
        appContext: Context,
        sharedSession: SharedSteamCmSession,
        ownerSteamId64: Long,
    ) {
        packetExecutor.schedule(
            {
                runCatching {
                    requestMissingFriendDataIfLoggedOn(appContext, sharedSession, ownerSteamId64)
                }
            },
            PERSONA_FOLLOWUP_DELAY_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun requestMissingFriendDataIfLoggedOn(
        appContext: Context,
        sharedSession: SharedSteamCmSession,
        ownerSteamId64: Long,
    ) {
        val snapshot = SteamFriendsStore.read(appContext)
            ?.takeIf { it.ownerSteamId64 == ownerSteamId64 }
            ?: return
        val batches = buildRequestFriendDataBatches(snapshot.friends, ownerSteamId64)
        if (batches.isEmpty()) return
        runBlocking {
            for (batch in batches) {
                val sent = sharedSession.sendClientMessageIfLoggedOn(
                    expectedSteamId = ownerSteamId64,
                    emsg = SteamPacketCodec.emsgClientRequestFriendData,
                    request = batch,
                )
                if (!sent) break
            }
        }
    }

    private fun performActiveSync(appContext: Context, ownerSteamId64: Long) {
        val auth = SteamCloudAuthStore.readCmAuthMaterial(appContext) ?: return
        if (auth.refreshToken.isBlank() || auth.steamId64.trim().toLongOrNull() != ownerSteamId64) {
            return
        }
        val identity = WorkshopSteamClientIdentity(appContext)
        val account = SteamAccountSession(
            accountName = auth.accountName,
            steamId = ownerSteamId64,
            refreshToken = auth.refreshToken,
            machineName = identity.machineName,
        )
        val sharedSession = SharedSteamCmSessions.forProcess(appContext)
        val beforeListTimestamp = lastFriendsListReceivedAtMs[ownerSteamId64] ?: 0L
        if (sharedSession.currentSession.value?.steamId != ownerSteamId64) {
            val httpClient = SteamCloudAcceleratedHttp.createClient(
                context = appContext,
                connectTimeoutMs = 15_000L,
                readTimeoutMs = 20_000L,
                callTimeoutMs = 25_000L,
            )
            runBlocking {
                val servers = SteamCmDirectoryCache.loadServers(appContext, httpClient)
                sharedSession.asCmSession().use { borrowed ->
                    borrowed.connectWithRefreshToken(servers, account)
                }
            }
        }
        // Wait briefly for unsolicited ClientFriendsList pushed right after logon.
        val deadline = System.currentTimeMillis() + 2_500L
        while (System.currentTimeMillis() < deadline) {
            val receivedAt = lastFriendsListReceivedAtMs[ownerSteamId64] ?: 0L
            val current = SteamFriendsStore.read(appContext)?.takeIf { it.ownerSteamId64 == ownerSteamId64 }
            if (receivedAt > beforeListTimestamp || current != null) {
                break
            }
            Thread.sleep(150L)
        }
        requestMissingFriendDataIfLoggedOn(appContext, sharedSession, ownerSteamId64)
    }

    private fun downloadAndWriteAvatar(
        appContext: Context,
        avatarHashHex: String,
        size: SteamFriendsStore.AvatarSize,
        targetFile: java.io.File,
    ): Boolean {
        val client = SteamCloudAcceleratedHttp.createClient(
            context = appContext,
            connectTimeoutMs = AVATAR_CONNECT_TIMEOUT_MS,
            readTimeoutMs = AVATAR_READ_TIMEOUT_MS,
            callTimeoutMs = AVATAR_CALL_TIMEOUT_MS,
        )
        val fallbackSizes = when (size) {
            SteamFriendsStore.AvatarSize.LARGE -> listOf(
                SteamFriendsStore.AvatarSize.LARGE,
                SteamFriendsStore.AvatarSize.MEDIUM,
                SteamFriendsStore.AvatarSize.SMALL,
            )

            SteamFriendsStore.AvatarSize.MEDIUM -> listOf(
                SteamFriendsStore.AvatarSize.MEDIUM,
                SteamFriendsStore.AvatarSize.SMALL,
            )

            SteamFriendsStore.AvatarSize.SMALL -> listOf(SteamFriendsStore.AvatarSize.SMALL)
        }
        var imageBytes: ByteArray? = null
        for (candidateSize in fallbackSizes) {
            val url = SteamFriendsStore.buildAvatarCdnUrl(avatarHashHex, candidateSize) ?: continue
            val downloaded = fetchBoundedBytes(appContext, client, url)
            if (downloaded != null && downloaded.isNotEmpty()) {
                imageBytes = downloaded
                break
            }
        }
        if (imageBytes == null) {
            return false
        }
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = false
        }
        val decoded = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, options) ?: return false
        var workingBitmap = decoded
        try {
            if (workingBitmap.width <= 0 || workingBitmap.height <= 0) {
                return false
            }
            if (workingBitmap.width > SteamFriendsStore.MAX_AVATAR_DIMENSION ||
                workingBitmap.height > SteamFriendsStore.MAX_AVATAR_DIMENSION
            ) {
                val scaled = Bitmap.createScaledBitmap(
                    workingBitmap,
                    FALLBACK_SCALE_DIMENSION,
                    FALLBACK_SCALE_DIMENSION,
                    true,
                )
                if (scaled !== workingBitmap) {
                    workingBitmap.recycle()
                    workingBitmap = scaled
                }
            }
            if (workingBitmap.config != Bitmap.Config.ARGB_8888) {
                val converted = workingBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return false
                if (converted !== workingBitmap) {
                    workingBitmap.recycle()
                    workingBitmap = converted
                }
            }
            val width = workingBitmap.width
            val height = workingBitmap.height
            val argb = IntArray(width * height)
            workingBitmap.getPixels(argb, 0, width, 0, 0, width, height)
            SteamFriendsStore.writeAvatarRgbaAtomically(targetFile, width, height, argb)
            return true
        } finally {
            if (!workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
        }
    }

    private fun fetchBoundedBytes(
        appContext: Context,
        client: okhttp3.Call.Factory,
        url: String,
    ): ByteArray? {
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "SlayTheAmethyst/${appContext.packageName}")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val contentLength = response.body.contentLength()
                if (contentLength > MAX_AVATAR_DOWNLOAD_BYTES) return@runCatching null
                val input = response.body.byteStream()
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_AVATAR_DOWNLOAD_BYTES) {
                        return@runCatching null
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        }.getOrNull()
    }
}

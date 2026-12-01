package io.stamethyst.backend.steamcloud

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.google.protobuf.ByteString
import com.google.protobuf.MessageLite
import com.google.protobuf.Parser
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserver2
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverFriends
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverLbs
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverUserstats
import `in`.dragonbra.javasteam.types.KeyValue
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SharedSteamCmSession
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAppProductInfo
import top.apricityx.workshop.steam.protocol.SteamAuthenticationException
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamPacket
import top.apricityx.workshop.steam.protocol.SteamPacketCodec
import top.apricityx.workshop.steam.protocol.SteamProtocolException

class SteamUserStatsIpcAndSyncTest {
    @Before
    fun setUp() {
        SteamUserStatsSyncService.clearSessionMemoryState()
    }

    @Test
    fun parseRequestsParsesAllFourOperationsAndClampsInvalidFields() {
        val b64Lb = Base64.getEncoder().encodeToString("IRONCLAD_HIGH_SCORE".toByteArray(StandardCharsets.UTF_8))
        val payload = buildString {
            append("#seq=6\n")
            append("1\tfind_lb\t646570\t$b64Lb\t1\t2\t1\n")
            append("2\tget_lb_entries\t646570\t24601\t3\t1\t20\t76561198000000101,invalid,76561198000000202\n")
            append("3\tglobal_stats\t646570\t999\n")
            append("4\tcurrent_players\t646570\n")
            append("5\tget_lb_entries\t646570\t2388383\t0\t1\t20\t\n")
            append("6\tget_lb_entries\t646570\t2388383\t2\t1\t10")
            append("\nbad_line_ignored\n")
            append("0\tcurrent_players\t646570\n")
        }.trim()

        val parsed = SteamUserStatsIpcStore.parseRequests(payload)
        assertEquals(6, parsed.size)

        val findReq = parsed[0] as SteamUserStatsIpcStore.FindLeaderboardRequest
        assertEquals(1L, findReq.requestId)
        assertEquals(646570, findReq.appId)
        assertEquals("IRONCLAD_HIGH_SCORE", findReq.name)
        assertTrue(findReq.createIfNotFound)
        assertEquals(2, findReq.sortMethod)
        assertEquals(1, findReq.displayType)

        val entriesReq = parsed[1] as SteamUserStatsIpcStore.GetLeaderboardEntriesRequest
        assertEquals(2L, entriesReq.requestId)
        assertEquals(24601L, entriesReq.leaderboardId)
        assertEquals(3, entriesReq.dataRequest)
        assertEquals(listOf(76561198000000101L, 76561198000000202L), entriesReq.steamIds)

        val globalReq = parsed[2] as SteamUserStatsIpcStore.GetGlobalStatsRequest
        assertEquals(3L, globalReq.requestId)
        assertEquals(60, globalReq.historyDays)

        val playersReq = parsed[3] as SteamUserStatsIpcStore.GetCurrentPlayersRequest
        assertEquals(4L, playersReq.requestId)
        assertEquals(646570, playersReq.appId)

        val globalEntriesReq = parsed[4] as SteamUserStatsIpcStore.GetLeaderboardEntriesRequest
        assertEquals(5L, globalEntriesReq.requestId)
        assertEquals(2388383L, globalEntriesReq.leaderboardId)
        assertEquals(0, globalEntriesReq.dataRequest)
        assertEquals(1, globalEntriesReq.rangeStart)
        assertEquals(20, globalEntriesReq.rangeEnd)
        assertTrue(globalEntriesReq.steamIds.isEmpty())
    }

    @Test
    fun parseStatDefinitionsFromBinaryVdfSkipsAchievementsAndParsesIntAndFloatStats() {
        val root = KeyValue("646570")
        val stats = KeyValue("stats")

        // Achievement bitfield stat (type 4 with bits) -> must be skipped
        val achStat = KeyValue("1").apply {
            children.add(KeyValue("type", "4"))
            children.add(KeyValue("name", "ACH_STAT_GROUP"))
            children.add(
                KeyValue("bits").apply {
                    children.add(KeyValue("0").apply { children.add(KeyValue("name", "SHRUG_IT_OFF")) })
                }
            )
        }
        // Aggregated INT stat
        val heartDamageStat = KeyValue("2").apply {
            children.add(KeyValue("type", "1"))
            children.add(KeyValue("name", "test_stat"))
            children.add(KeyValue("aggregated", "1"))
        }
        // Aggregated FLOAT stat (string type name)
        val avgWinRateStat = KeyValue("5").apply {
            children.add(KeyValue("type", "FLOAT"))
            children.add(KeyValue("name", "win_rate_avg"))
            children.add(KeyValue("aggregated", "1"))
        }

        stats.children.add(achStat)
        stats.children.add(heartDamageStat)
        stats.children.add(avgWinRateStat)
        root.children.add(stats)

        val out = ByteArrayOutputStream()
        root.saveToStream(out, true)
        val parsed = SteamUserStatsIpcStore.parseStatDefinitionsFromSchema(out.toByteArray())

        assertEquals(2, parsed.size)
        assertFalse(parsed.containsKey(1))
        assertEquals(
            SteamUserStatsIpcStore.StatSchemaEntry(statId = 2, name = "test_stat", isDouble = false, aggregated = true),
            parsed[2],
        )
        assertEquals(
            SteamUserStatsIpcStore.StatSchemaEntry(statId = 5, name = "win_rate_avg", isDouble = true, aggregated = true),
            parsed[5],
        )
    }

    @Test
    fun aggregateGlobalStatsHandlesCumulativeDayZeroFallbackSumAndDescendingHistory() {
        val schema = mapOf(
            2 to SteamUserStatsIpcStore.StatSchemaEntry(2, "test_stat", isDouble = false, aggregated = true),
            5 to SteamUserStatsIpcStore.StatSchemaEntry(5, "float_stat", isDouble = true, aggregated = true),
        )
        val day10Float = java.lang.Double.doubleToRawLongBits(1.5)
        val day11Float = java.lang.Double.doubleToRawLongBits(2.25)

        val response = SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.newBuilder()
            .setEresult(1)
            .addDays(
                SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.Day.newBuilder()
                    .setDayId(0)
                    .addStats(
                        SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.Day.Stat.newBuilder()
                            .setStatId(2)
                            .setData(999_999_999_999L)
                    )
            )
            .addDays(
                SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.Day.newBuilder()
                    .setDayId(10)
                    .addStats(
                        SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.Day.Stat.newBuilder()
                            .setStatId(2)
                            .setData(100L)
                    )
                    .addStats(
                        SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.Day.Stat.newBuilder()
                            .setStatId(5)
                            .setData(day10Float)
                    )
            )
            .addDays(
                SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.Day.newBuilder()
                    .setDayId(11)
                    .addStats(
                        SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.Day.Stat.newBuilder()
                            .setStatId(2)
                            .setData(250L)
                    )
                    .addStats(
                        SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse.Day.Stat.newBuilder()
                            .setStatId(5)
                            .setData(day11Float)
                    )
            )
            .build()

        val records = SteamUserStatsIpcStore.aggregateGlobalStats(response, schema)
        assertEquals(2, records.size)

        val floatRec = records[0]
        assertEquals("float_stat", floatRec.name)
        assertTrue(floatRec.isDouble)
        assertEquals(3.75, java.lang.Double.longBitsToDouble(floatRec.totalRawBits), 0.0001)
        assertEquals(listOf(day11Float, day10Float), floatRec.historyRawBits)

        val intRec = records[1]
        assertEquals("test_stat", intRec.name)
        assertFalse(intRec.isDouble)
        assertEquals(999_999_999_999L, intRec.totalRawBits)
        assertEquals(listOf(250L, 100L), intRec.historyRawBits)
    }

    @Test
    fun schemaCacheAndIpcCleanupPreserveSchemaUnlessRequested() {
        val context = createTestContext("userstats-store")
        val schema = mapOf(
            2 to SteamUserStatsIpcStore.StatSchemaEntry(2, "test_stat", isDouble = false, aggregated = true),
        )
        SteamUserStatsIpcStore.writeSchemaCache(context, 646570, schema)
        SteamUserStatsIpcStore.writeCurrentPlayersResponse(context, 7L, ok = true, playerCount = 12345)

        assertEquals(schema, SteamUserStatsIpcStore.readSchemaCache(context, 646570))
        assertTrue(SteamUserStatsIpcStore.responseFile(context, 7L).isFile)

        SteamUserStatsIpcStore.clearIpcFiles(context, includeSchemaCache = false)
        assertFalse(SteamUserStatsIpcStore.responseFile(context, 7L).exists())
        assertEquals(schema, SteamUserStatsIpcStore.readSchemaCache(context, 646570))

        SteamUserStatsIpcStore.clearIpcFiles(context, includeSchemaCache = true)
        assertTrue(SteamUserStatsIpcStore.readSchemaCache(context, 646570).isEmpty())
    }

    @Test
    fun resolveLeaderboardPersonaNamesCombinesFriendsCatalogAndEm815LookupForStrangers() = runBlocking {
        val context = createTestContext("userstats-persona")
        val ownerId = 76561198000000010L
        val friendId = 76561198000000020L
        val strangerId = 76561198000000030L

        SteamFriendsStore.write(
            context,
            SteamFriendsStore.FriendsCatalogSnapshot(
                ownerSteamId64 = ownerId,
                updatedAtMs = 1_700_000_000_000L,
                friends = listOf(
                    SteamFriendsStore.FriendEntry(ownerId, 0, "SelfName", 1, ""),
                    SteamFriendsStore.FriendEntry(friendId, 3, "KnownFriend", 1, ""),
                ),
            ),
        )

        val account = SteamAccountSession(
            accountName = "owner",
            steamId = ownerId,
            refreshToken = "tok",
            machineName = "test-device",
        )
        val sentFriendDataIds = mutableListOf<Long>()
        val fakeTransport = object : SteamCmSession {
            private val sessionFlow = MutableStateFlow<SessionContext?>(
                SessionContext(sessionId = 42, steamId = ownerId, cellId = 1u, heartbeatSeconds = 30)
            )
            override val currentSession: StateFlow<SessionContext?> = sessionFlow
            override suspend fun connect(servers: List<CmServer>) = Unit
            override suspend fun connectAnonymous(servers: List<CmServer>): SessionContext = sessionFlow.value!!
            override suspend fun connectWithRefreshToken(
                servers: List<CmServer>,
                account: SteamAccountSession,
            ): SessionContext = sessionFlow.value!!

            override suspend fun <T : MessageLite> callServiceMethod(
                methodName: String,
                request: MessageLite,
                parser: Parser<T>,
            ): T = throw UnsupportedOperationException()

            override suspend fun <T : MessageLite> sendClientMessage(
                emsg: Int,
                request: MessageLite,
                responseEmsg: Int,
                parser: Parser<T>,
            ): T = throw UnsupportedOperationException()

            override suspend fun sendClientMessage(emsg: Int, request: MessageLite) {
                if (emsg == SteamPacketCodec.emsgClientRequestFriendData) {
                    val req = request as SteammessagesClientserverFriends.CMsgClientRequestFriendData
                    sentFriendDataIds.addAll(req.friendsList)
                    // Simulate CM pushing EMsg 766 back to SteamUserStatsSyncService
                    val reply = SteammessagesClientserverFriends.CMsgClientPersonaState.newBuilder()
                        .setStatusFlags(2)
                        .addFriends(
                            SteammessagesClientserverFriends.CMsgClientPersonaState.Friend.newBuilder()
                                .setFriendid(strangerId)
                                .setPlayerName("TopRankedStranger")
                                .setAvatarHash(ByteString.EMPTY)
                        )
                        .build()
                    SteamUserStatsSyncService.onPersonaStateMessage(reply)
                }
            }

            override suspend fun sendClientMessage(emsg: Int, request: MessageLite, routingAppId: UInt) =
                sendClientMessage(emsg, request)

            override suspend fun requestDepotDecryptionKey(appId: UInt, depotId: UInt): ByteArray =
                throw UnsupportedOperationException()

            override suspend fun requestAppProductInfo(appId: UInt): SteamAppProductInfo =
                throw UnsupportedOperationException()

            override fun addIncomingPacketListener(listener: (SessionContext?, SteamPacket) -> Unit): Closeable =
                Closeable {}

            override fun close() = Unit
        }
        val shared = SharedSteamCmSession(
            sessionFactory = { fakeTransport },
            accountProvider = { account },
        )
        shared.ensureLoggedOn(listOf(CmServer("127.0.0.1:443", "websockets")), account)

        val resolved = SteamUserStatsSyncService.resolveLeaderboardPersonaNames(
            appContext = context,
            sharedSession = shared,
            sessionSteamId = ownerId,
            steamIds = listOf(ownerId, friendId, strangerId),
        )

        assertEquals("SelfName", resolved[ownerId])
        assertEquals("KnownFriend", resolved[friendId])
        assertEquals("TopRankedStranger", resolved[strangerId])
        // Only the stranger should have triggered an EMsg 815 request.
        assertEquals(listOf(strangerId), sentFriendDataIds)

        // Second lookup hits in-memory cache without sending another EMsg 815.
        sentFriendDataIds.clear()
        val cached = SteamUserStatsSyncService.resolveLeaderboardPersonaNames(
            appContext = context,
            sharedSession = shared,
            sessionSteamId = ownerId,
            steamIds = listOf(strangerId),
        )
        assertEquals("TopRankedStranger", cached[strangerId])
        assertTrue(sentFriendDataIds.isEmpty())
    }

    @Test
    fun parseRequestsSupportsUploadScoreGetUserStatsAndStoreUserStats() {
        val detailsBuf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(10).putInt(-5).array()
        val b64Details = Base64.getEncoder().encodeToString(detailsBuf)
        val b64IntName = Base64.getEncoder().encodeToString("test_stat".toByteArray(StandardCharsets.UTF_8))
        val b64FloatName = Base64.getEncoder().encodeToString("avg_time".toByteArray(StandardCharsets.UTF_8))
        val floatBits = java.lang.Float.floatToRawIntBits(12.5f)
        val payload = buildString {
            append("#seq=10\n")
            append("10\tupload_lb_score\t646570\t2388383\t1\t2500\t$b64Details\n")
            append("11\tupload_lb_score\t646570\t2388383\t2\t1999\n") // 6-col trimmed empty details
            append("12\tupload_lb_score\t646570\t2388383\t0\t100\t\n") // invalid uploadMethod=0 skipped
            append("13\tget_user_stats\t646570\n")
            append("14\tstore_user_stats\t646570\t$b64IntName:I:42,$b64FloatName:F:$floatBits,badtoken\n")
        }.trim()

        val parsed = SteamUserStatsIpcStore.parseRequests(payload)
        assertEquals(4, parsed.size)

        val uploadWithDetails = parsed[0] as SteamUserStatsIpcStore.UploadLeaderboardScoreRequest
        assertEquals(10L, uploadWithDetails.requestId)
        assertEquals(2388383L, uploadWithDetails.leaderboardId)
        assertEquals(1, uploadWithDetails.uploadMethod)
        assertEquals(2500, uploadWithDetails.score)
        assertTrue(detailsBuf.contentEquals(uploadWithDetails.detailsBytes))

        val uploadNoDetails = parsed[1] as SteamUserStatsIpcStore.UploadLeaderboardScoreRequest
        assertEquals(11L, uploadNoDetails.requestId)
        assertEquals(2, uploadNoDetails.uploadMethod)
        assertEquals(1999, uploadNoDetails.score)
        assertEquals(0, uploadNoDetails.detailsBytes.size)

        val getUserStats = parsed[2] as SteamUserStatsIpcStore.GetUserStatsRequest
        assertEquals(13L, getUserStats.requestId)
        assertEquals(646570, getUserStats.appId)

        val storeUserStats = parsed[3] as SteamUserStatsIpcStore.StoreUserStatsRequest
        assertEquals(14L, storeUserStats.requestId)
        assertEquals(2, storeUserStats.mutations.size)
        assertEquals(SteamUserStatsIpcStore.UserStatMutation("test_stat", false, 42), storeUserStats.mutations[0])
        assertEquals(SteamUserStatsIpcStore.UserStatMutation("avg_time", true, floatBits), storeUserStats.mutations[1])
    }

    @Test
    fun schemaParsesIncrementOnlyRoundTripsCacheAndExtractsOnlyNumericUserStats() {
        val context = createTestContext("userstats-schema-inc")
        val schemaBytes = buildTestSchemaBytes()
        val parsed = SteamUserStatsIpcStore.parseStatDefinitionsFromSchema(schemaBytes)

        assertEquals(3, parsed.size)
        assertFalse(parsed.containsKey(1)) // achievement bitfield excluded
        assertTrue(parsed[2]!!.incrementOnly)
        assertFalse(parsed[3]!!.incrementOnly)
        assertTrue(parsed[5]!!.isDouble)

        SteamUserStatsIpcStore.writeSchemaCache(context, 646570, parsed)
        assertEquals(parsed, SteamUserStatsIpcStore.readSchemaCache(context, 646570))

        val floatBits = java.lang.Float.floatToRawIntBits(7.75f)
        val cmResp = SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse.newBuilder()
            .setEresult(EResult.OK.code())
            .addStats(
                SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse.Stats.newBuilder()
                    .setStatId(1).setStatValue(0x7FFFFFFF) // achievement bitfield -> must not leak
            )
            .addStats(
                SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse.Stats.newBuilder()
                    .setStatId(2).setStatValue(900)
            )
            .addStats(
                SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse.Stats.newBuilder()
                    .setStatId(5).setStatValue(floatBits)
            )
            .build()

        val records = SteamUserStatsIpcStore.extractUserStatRecords(cmResp, parsed)
        assertEquals(
            listOf(
                SteamUserStatsIpcStore.UserStatRecord("test_stat", false, 900),
                SteamUserStatsIpcStore.UserStatRecord("win_streak_ironclad", false, 0),
                SteamUserStatsIpcStore.UserStatRecord("avg_run_time", true, floatBits),
            ),
            records,
        )
    }

    @Test
    fun executeUploadLeaderboardScoreEnforcesToggleAndAccountAndMapsCmResponse() = runBlocking {
        val ownerId = 76561198000000010L
        val detailsBytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(77).array()
        val request = SteamUserStatsIpcStore.UploadLeaderboardScoreRequest(
            requestId = 21L,
            appId = 646570,
            leaderboardId = 2388383L,
            uploadMethod = 1,
            score = 1888,
            detailsBytes = detailsBytes,
        )

        val sentRequests = ArrayList<SteammessagesClientserverLbs.CMsgClientLBSSetScore>()
        val fakeCm = createRpcCmSession(ownerId) { emsg, req ->
            assertEquals(SteamPacketCodec.emsgClientLBSSetScore, emsg)
            sentRequests += req as SteammessagesClientserverLbs.CMsgClientLBSSetScore
            SteammessagesClientserverLbs.CMsgClientLBSSetScoreResponse.newBuilder()
                .setEresult(EResult.OK.code())
                .setScoreChanged(true)
                .setGlobalRankPrevious(150)
                .setGlobalRankNew(88)
                .setLeaderboardEntryCount(90001)
                .build()
        }

        // 1. Toggle OFF rejects without any CM traffic
        val gated = SteamUserStatsSyncService.executeUploadLeaderboardScore(fakeCm, ownerId, request, uploadEnabled = false)
        assertFalse(gated.ok)
        assertTrue(sentRequests.isEmpty())

        // 2. Anonymous session rejects without any CM traffic
        val anon = SteamUserStatsSyncService.executeUploadLeaderboardScore(fakeCm, 0L, request, uploadEnabled = true)
        assertFalse(anon.ok)
        assertTrue(sentRequests.isEmpty())

        // 3. Enabled + authenticated sends ClientLBSSetScore and maps response fields
        val ok = SteamUserStatsSyncService.executeUploadLeaderboardScore(fakeCm, ownerId, request, uploadEnabled = true)
        assertTrue(ok.ok)
        assertTrue(ok.scoreChanged)
        assertEquals(88, ok.globalRankNew)
        assertEquals(150, ok.globalRankPrevious)
        assertEquals(90001, ok.entryCount)
        assertEquals(1, sentRequests.size)
        assertEquals(646570, sentRequests[0].appId)
        assertEquals(2388383, sentRequests[0].leaderboardId)
        assertEquals(1, sentRequests[0].uploadScoreMethod)
        assertEquals(1888, sentRequests[0].score)
        assertTrue(detailsBytes.contentEquals(sentRequests[0].details.toByteArray()))
    }

    @Test
    fun executeStoreUserStatsProtectsIncrementOnlyExcludesAchievementsAndRetriesStaleCrc() = runBlocking {
        val context = createTestContext("userstats-store-cm")
        val ownerId = 76561198000000010L
        val schemaBytes = buildTestSchemaBytes()

        var getCount = 0
        val storeRequests = ArrayList<SteammessagesClientserverUserstats.CMsgClientStoreUserStats2>()
        val fakeCm = createRpcCmSession(ownerId) { emsg, req ->
            when (emsg) {
                SteamPacketCodec.emsgClientGetUserStats -> {
                    getCount++
                    val crc = if (getCount == 1) 1111 else 2222
                    SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse.newBuilder()
                        .setEresult(EResult.OK.code())
                        .setCrcStats(crc)
                        .setSchema(ByteString.copyFrom(schemaBytes))
                        .addStats(
                            SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse.Stats.newBuilder()
                                .setStatId(1).setStatValue(5) // achievement bitfield
                        )
                        .addStats(
                            SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse.Stats.newBuilder()
                                .setStatId(2).setStatValue(100) // test_stat (incrementonly)
                        )
                        .addStats(
                            SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse.Stats.newBuilder()
                                .setStatId(3).setStatValue(2) // win_streak_ironclad
                        )
                        .build()
                }

                SteamPacketCodec.emsgClientStoreUserStats2 -> {
                    val storeReq = req as SteammessagesClientserverUserstats.CMsgClientStoreUserStats2
                    storeRequests += storeReq
                    if (storeRequests.size == 1) {
                        // First attempt returns stats_out_of_date -> triggers CRC refresh & single retry
                        SteammessagesClientserverUserstats.CMsgClientStoreUserStatsResponse.newBuilder()
                            .setGameId(646570L)
                            .setEresult(EResult.OK.code())
                            .setStatsOutOfDate(true)
                            .build()
                    } else {
                        SteammessagesClientserverUserstats.CMsgClientStoreUserStatsResponse.newBuilder()
                            .setGameId(646570L)
                            .setEresult(EResult.OK.code())
                            .setCrcStats(3333)
                            .setStatsOutOfDate(false)
                            .build()
                    }
                }

                else -> throw AssertionError("Unexpected emsg=$emsg")
            }
        }

        // Toggle OFF rejects immediately without CM calls
        val disabledReq = SteamUserStatsIpcStore.StoreUserStatsRequest(
            requestId = 1L,
            appId = 646570,
            mutations = listOf(SteamUserStatsIpcStore.UserStatMutation("win_streak_ironclad", false, 3)),
        )
        assertFalse(SteamUserStatsSyncService.executeStoreUserStats(context, fakeCm, ownerId, disabledReq, uploadEnabled = false))
        assertEquals(0, getCount)
        assertTrue(storeRequests.isEmpty())

        // Enabled request mixes:
        // - incrementOnly decrement (test_stat 100 -> 50) -> MUST be skipped
        // - valid streak reset (win_streak_ironclad 2 -> 0) -> MUST be sent
        // - achievement group stat name (ACH_STAT_GROUP) -> MUST be excluded
        // - unknown stat name -> MUST be ignored
        // - type mismatch (avg_run_time as INT) -> MUST be skipped
        val mixedReq = SteamUserStatsIpcStore.StoreUserStatsRequest(
            requestId = 2L,
            appId = 646570,
            mutations = listOf(
                SteamUserStatsIpcStore.UserStatMutation("test_stat", false, 50),
                SteamUserStatsIpcStore.UserStatMutation("win_streak_ironclad", false, 0),
                SteamUserStatsIpcStore.UserStatMutation("ACH_STAT_GROUP", false, 0),
                SteamUserStatsIpcStore.UserStatMutation("unknown_mod_stat", false, 99),
                SteamUserStatsIpcStore.UserStatMutation("avg_run_time", false, 12),
            ),
        )
        assertTrue(SteamUserStatsSyncService.executeStoreUserStats(context, fakeCm, ownerId, mixedReq, uploadEnabled = true))
        assertEquals(2, getCount) // initial fetch + refresh on stats_out_of_date
        assertEquals(2, storeRequests.size)
        assertEquals(1111, storeRequests[0].crcStats)
        assertEquals(2222, storeRequests[1].crcStats)
        // Only stat_id=3 (win_streak_ironclad=0) was ever sent
        assertEquals(1, storeRequests[1].statsCount)
        assertEquals(3, storeRequests[1].getStats(0).statId)
        assertEquals(0, storeRequests[1].getStats(0).statValue)

        // Repeating the same value hits no-op short-circuit without sending another RPC
        assertTrue(SteamUserStatsSyncService.executeStoreUserStats(context, fakeCm, ownerId, mixedReq, uploadEnabled = true))
        assertEquals(2, storeRequests.size)

        // Subsequent increment on test_stat (100 -> 140) uses updated CRC 3333 without refetching
        val incReq = SteamUserStatsIpcStore.StoreUserStatsRequest(
            requestId = 3L,
            appId = 646570,
            mutations = listOf(SteamUserStatsIpcStore.UserStatMutation("test_stat", false, 140)),
        )
        assertTrue(SteamUserStatsSyncService.executeStoreUserStats(context, fakeCm, ownerId, incReq, uploadEnabled = true))
        assertEquals(2, getCount)
        assertEquals(3, storeRequests.size)
        assertEquals(3333, storeRequests[2].crcStats)
        assertEquals(2, storeRequests[2].getStats(0).statId)
        assertEquals(140, storeRequests[2].getStats(0).statValue)
    }

    @Test
    fun cmServersAndLeaderboardMetaCachesPersistAcrossSessionCleanupAndFallbackGracefully() {
        val context = createTestContext("userstats-ha-caches")
        val savedAt = 1_700_000_000_000L
        val servers = listOf(
            CmServer("cmp1-iad1.steamserver.net:27018", "websockets"),
            CmServer("ext1-fra1.steamserver.net:443", "websockets"),
            CmServer("ignored-tcp.steamserver.net:27017", "netfilter"),
        )
        SteamUserStatsIpcStore.writeCmServersCache(context, servers, savedAtMs = savedAt)

        val fresh = SteamUserStatsIpcStore.readCmServersCache(
            context = context,
            maxAgeMs = 60_000L,
            nowMs = savedAt + 30_000L,
        )
        assertNotNull(fresh)
        assertEquals(2, fresh!!.servers.size)
        assertEquals("cmp1-iad1.steamserver.net:27018", fresh.servers[0].endpoint)

        // Expired window returns null unless allow-stale (Long.MAX_VALUE) is requested.
        assertNull(
            SteamUserStatsIpcStore.readCmServersCache(
                context = context,
                maxAgeMs = 60_000L,
                nowMs = savedAt + 120_000L,
            )
        )
        val stale = SteamUserStatsIpcStore.readCmServersCache(
            context = context,
            maxAgeMs = Long.MAX_VALUE,
            nowMs = savedAt + 120_000L,
        )
        assertNotNull(stale)
        assertEquals(2, stale!!.servers.size)

        // Built-in JavaSteam fallback endpoint is normalized and non-empty.
        assertEquals("cm.example:443", SteamUserStatsIpcStore.normalizeWebSocketEndpoint("wss://cm.example/cmsocket/"))
        assertEquals("cm.example:27018", SteamUserStatsIpcStore.normalizeWebSocketEndpoint("cm.example:27018"))
        val fallback = SteamUserStatsIpcStore.defaultFallbackCmServers()
        assertTrue(fallback.isNotEmpty())
        assertEquals("websockets", fallback.first().type)

        // Leaderboard metadata cache round-trip + clearIpcFiles retention.
        val lbMeta = mapOf(
            "IRONCLAD_HIGH_SCORE" to SteamUserStatsIpcStore.CachedLeaderboardMetaRecord(
                leaderboardId = 2388383L,
                entryCount = 91000,
                sortMethod = 2,
                displayType = 1,
                name = "IRONCLAD_HIGH_SCORE",
                fetchedAtMs = savedAt,
            ),
        )
        SteamUserStatsIpcStore.writeLeaderboardMetaCache(context, 646570, lbMeta)
        SteamUserStatsIpcStore.writeCurrentPlayersResponse(context, 99L, ok = true, playerCount = 123)

        assertEquals(lbMeta, SteamUserStatsIpcStore.readLeaderboardMetaCache(context, 646570))

        // Normal per-session cleanup keeps CM & leaderboard caches while removing response files.
        SteamUserStatsIpcStore.clearIpcFiles(context, includeSchemaCache = false)
        assertFalse(SteamUserStatsIpcStore.responseFile(context, 99L).exists())
        assertNotNull(SteamUserStatsIpcStore.readCmServersCache(context))
        assertEquals(lbMeta, SteamUserStatsIpcStore.readLeaderboardMetaCache(context, 646570))

        // Full cleanup wipes persistent caches too.
        SteamUserStatsIpcStore.clearIpcFiles(context, includeSchemaCache = true)
        assertNull(SteamUserStatsIpcStore.readCmServersCache(context))
        assertTrue(SteamUserStatsIpcStore.readLeaderboardMetaCache(context, 646570).isEmpty())
    }

    @Test
    fun resolveCmServersUsesDiskCacheTriggersRefreshDeduplicatesSingleFlightAndFallsBack() = runBlocking {
        val context = createTestContext("userstats-cm-resolve")
        val baseNow = 1_700_000_000_000L
        val diskServers = listOf(CmServer("disk-cm.example:443", "websockets"))
        val liveServers = listOf(CmServer("live-cm.example:443", "websockets"))

        // 1. Warm disk cache older than 10m but < 24h returns immediately AND schedules background refresh.
        SteamUserStatsIpcStore.writeCmServersCache(context, diskServers, savedAtMs = baseNow - 20L * 60L * 1000L)
        var liveCalls = 0
        var refreshScheduled = 0
        val fromDisk = SteamUserStatsSyncService.resolveCmServersWithFallbacks(
            appContext = context,
            allowEmptyIfConnected = false,
            nowMs = baseNow,
            fetchLive = { liveCalls++; liveServers },
            scheduleBackgroundRefresh = { refreshScheduled++ },
        )
        assertEquals(diskServers, fromDisk)
        assertEquals(0, liveCalls)
        assertEquals(1, refreshScheduled)

        // 2. Cold cache with 5 concurrent callers deduplicates into a single live directory fetch.
        SteamUserStatsSyncService.clearSessionMemoryState()
        SteamUserStatsIpcStore.clearIpcFiles(context, includeSchemaCache = true)
        val fetchStarted = CompletableDeferred<Unit>()
        val releaseFetch = CompletableDeferred<Unit>()
        val concurrentFetchCount = AtomicInteger(0)
        val results = (1..5).map {
            async {
                SteamUserStatsSyncService.resolveCmServersWithFallbacks(
                    appContext = context,
                    allowEmptyIfConnected = false,
                    nowMs = baseNow,
                    fetchLive = {
                        if (concurrentFetchCount.incrementAndGet() == 1) {
                            fetchStarted.complete(Unit)
                        }
                        releaseFetch.await()
                        liveServers
                    },
                    scheduleBackgroundRefresh = null,
                )
            }
        }
        fetchStarted.await()
        releaseFetch.complete(Unit)
        val resolvedLists = results.awaitAll()
        assertEquals(1, concurrentFetchCount.get())
        resolvedLists.forEach { assertEquals(liveServers, it) }
        assertEquals(liveServers, SteamUserStatsIpcStore.readCmServersCache(context)?.servers)

        // 3. When live fetch fails and disk cache is expired (>24h), falls back to stale disk cache.
        SteamUserStatsSyncService.clearSessionMemoryState()
        val staleNow = baseNow + 48L * 60L * 60L * 1000L
        val fromStaleDisk = SteamUserStatsSyncService.resolveCmServersWithFallbacks(
            appContext = context,
            allowEmptyIfConnected = false,
            nowMs = staleNow,
            fetchLive = { emptyList() },
            scheduleBackgroundRefresh = null,
        )
        assertEquals(liveServers, fromStaleDisk)

        // 4. When both live fetch and disk cache are unavailable, falls back to built-in JavaSteam CM.
        SteamUserStatsSyncService.clearSessionMemoryState()
        SteamUserStatsIpcStore.clearIpcFiles(context, includeSchemaCache = true)
        val builtIn = SteamUserStatsSyncService.resolveCmServersWithFallbacks(
            appContext = context,
            allowEmptyIfConnected = false,
            nowMs = staleNow,
            fetchLive = { emptyList() },
            scheduleBackgroundRefresh = null,
        )
        assertTrue(builtIn.isNotEmpty())
        assertEquals("websockets", builtIn.first().type)
    }

    @Test
    fun executeReadOnlyWithRetryRecoversFromTransientErrorAndTimeoutWithoutRetryingAuthFailures() = runBlocking {
        // 1. Transient SteamProtocolException recovers on second attempt.
        var attempts = 0
        val recoveredFromError = SteamUserStatsSyncService.executeReadOnlyWithRetry(
            operationName = "test-transient",
            retryDelayMs = 0L,
        ) { attempt ->
            attempts++
            if (attempt == 0) throw SteamProtocolException("broken pipe")
            SteamUserStatsSyncService.ReadAttemptResult.Success("ok-after-error")
        }
        assertEquals("ok-after-error", recoveredFromError)
        assertEquals(2, attempts)

        // 2. RetryableTimeout invokes onTimeoutStaleSession and recovers on second attempt.
        attempts = 0
        val staleSession = SessionContext(sessionId = 77, steamId = 76561198000000010L, cellId = 1u, heartbeatSeconds = 30)
        var resetTarget: SessionContext? = null
        val recoveredFromTimeout = SteamUserStatsSyncService.executeReadOnlyWithRetry(
            operationName = "test-timeout",
            retryDelayMs = 0L,
            onTimeoutStaleSession = { resetTarget = it },
        ) { attempt ->
            attempts++
            if (attempt == 0) {
                SteamUserStatsSyncService.ReadAttemptResult.RetryableTimeout(staleSession, "rpc_timeout")
            } else {
                SteamUserStatsSyncService.ReadAttemptResult.Success("ok-after-timeout")
            }
        }
        assertEquals("ok-after-timeout", recoveredFromTimeout)
        assertEquals(2, attempts)
        assertEquals(staleSession, resetTarget)

        // 3. SteamAuthenticationException is never retried.
        attempts = 0
        val authError = runCatching {
            SteamUserStatsSyncService.executeReadOnlyWithRetry<String>(
                operationName = "test-auth",
                retryDelayMs = 0L,
            ) {
                attempts++
                throw SteamAuthenticationException(5, "invalid refresh token")
            }
        }.exceptionOrNull()
        assertTrue(authError is SteamAuthenticationException)
        assertEquals(1, attempts)

        // 4. TerminalFailure returns null without retrying.
        attempts = 0
        val terminal = SteamUserStatsSyncService.executeReadOnlyWithRetry<String>(
            operationName = "test-terminal",
            retryDelayMs = 0L,
        ) {
            attempts++
            SteamUserStatsSyncService.ReadAttemptResult.TerminalFailure("eresult=8")
        }
        assertNull(terminal)
        assertEquals(1, attempts)
    }

    private fun buildTestSchemaBytes(): ByteArray {
        val root = KeyValue("646570")
        val stats = KeyValue("stats")
        stats.children.add(
            KeyValue("1").apply {
                children.add(KeyValue("type", "4"))
                children.add(KeyValue("name", "ACH_STAT_GROUP"))
                children.add(
                    KeyValue("bits").apply {
                        children.add(KeyValue("0").apply { children.add(KeyValue("name", "SHRUG_IT_OFF")) })
                    }
                )
            }
        )
        stats.children.add(
            KeyValue("2").apply {
                children.add(KeyValue("type", "1"))
                children.add(KeyValue("name", "test_stat"))
                children.add(KeyValue("aggregated", "1"))
                children.add(KeyValue("incrementonly", "1"))
            }
        )
        stats.children.add(
            KeyValue("3").apply {
                children.add(KeyValue("type", "1"))
                children.add(KeyValue("name", "win_streak_ironclad"))
            }
        )
        stats.children.add(
            KeyValue("5").apply {
                children.add(KeyValue("type", "2"))
                children.add(KeyValue("name", "avg_run_time"))
            }
        )
        root.children.add(stats)
        val out = ByteArrayOutputStream()
        root.saveToStream(out, true)
        return out.toByteArray()
    }

    private fun createRpcCmSession(
        steamId: Long,
        handler: (Int, MessageLite) -> MessageLite,
    ): SteamCmSession = object : SteamCmSession {
        private val sessionFlow = MutableStateFlow<SessionContext?>(
            SessionContext(sessionId = 99, steamId = steamId, cellId = 1u, heartbeatSeconds = 30)
        )
        override val currentSession: StateFlow<SessionContext?> = sessionFlow
        override suspend fun connect(servers: List<CmServer>) = Unit
        override suspend fun connectAnonymous(servers: List<CmServer>): SessionContext = sessionFlow.value!!
        override suspend fun connectWithRefreshToken(servers: List<CmServer>, account: SteamAccountSession): SessionContext =
            sessionFlow.value!!
        override suspend fun <T : MessageLite> callServiceMethod(methodName: String, request: MessageLite, parser: Parser<T>): T =
            throw UnsupportedOperationException()

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T : MessageLite> sendClientMessage(
            emsg: Int,
            request: MessageLite,
            responseEmsg: Int,
            parser: Parser<T>,
        ): T = handler(emsg, request) as T

        override suspend fun sendClientMessage(emsg: Int, request: MessageLite) = Unit
        override suspend fun sendClientMessage(emsg: Int, request: MessageLite, routingAppId: UInt) = Unit
        override suspend fun requestDepotDecryptionKey(appId: UInt, depotId: UInt): ByteArray =
            throw UnsupportedOperationException()
        override suspend fun requestAppProductInfo(appId: UInt): SteamAppProductInfo =
            throw UnsupportedOperationException()
        override fun close() = Unit
    }

    private fun createTestContext(prefix: String): Context {
        val rootDir = Files.createTempDirectory(prefix).toFile()
        val filesDir = File(rootDir, "internal-files").apply { mkdirs() }
        val externalFilesDir = File(rootDir, "external-files").apply { mkdirs() }
        val prefs = LinkedHashMap<String, SharedPreferences>()
        return object : ContextWrapper(Application()) {
            override fun getFilesDir(): File = filesDir
            override fun getExternalFilesDir(type: String?): File = externalFilesDir
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "io.stamethyst.test"
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                prefs.getOrPut(name) { EmptySharedPreferences() }
        }
    }

    private class EmptySharedPreferences : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = LinkedHashMap<String, Any>()
        override fun getString(key: String?, defValue: String?): String? = defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
        override fun contains(key: String?): Boolean = false
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?): SharedPreferences.Editor = this
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = this
            override fun remove(key: String?): SharedPreferences.Editor = this
            override fun clear(): SharedPreferences.Editor = this
            override fun commit(): Boolean = true
            override fun apply() = Unit
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}

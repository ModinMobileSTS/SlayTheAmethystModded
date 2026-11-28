package io.stamethyst.backend.steamcloud

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.google.protobuf.ByteString
import com.google.protobuf.MessageLite
import com.google.protobuf.Parser
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserver2
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverFriends
import `in`.dragonbra.javasteam.types.KeyValue
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SharedSteamCmSession
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAppProductInfo
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamPacket
import top.apricityx.workshop.steam.protocol.SteamPacketCodec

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

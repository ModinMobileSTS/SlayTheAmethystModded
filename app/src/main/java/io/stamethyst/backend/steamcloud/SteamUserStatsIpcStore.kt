package io.stamethyst.backend.steamcloud

import android.content.Context
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserver2
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverUserstats
import `in`.dragonbra.javasteam.steam.discovery.SmartCMServerList
import `in`.dragonbra.javasteam.types.KeyValue
import io.stamethyst.config.RuntimePaths
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import top.apricityx.workshop.steam.protocol.CmServer

internal object SteamUserStatsIpcStore {
    const val IPC_SCHEMA = "schema=1"
    const val OP_FIND_LB = "find_lb"
    const val OP_GET_LB_ENTRIES = "get_lb_entries"
    const val OP_UPLOAD_LB_SCORE = "upload_lb_score"
    const val OP_GLOBAL_STATS = "global_stats"
    const val OP_CURRENT_PLAYERS = "current_players"
    const val OP_GET_USER_STATS = "get_user_stats"
    const val OP_STORE_USER_STATS = "store_user_stats"

    private const val MAX_HISTORY_DAYS = 60
    private const val MAX_USERS_PER_QUERY = 100
    private const val MAX_LEADERBOARD_DETAILS_BYTES = 256
    private const val MAX_USER_STAT_MUTATIONS = 128
    private const val MAX_CACHED_CM_SERVERS = 64
    private const val MAX_CACHED_LEADERBOARDS_PER_APP = 256
    private const val SCHEMA_CACHE_PREFIX = "steam-userstats-schema-"
    private const val LEADERBOARD_META_CACHE_PREFIX = "steam-leaderboards-"
    private const val CM_SERVERS_CACHE_FILE = "steam-cm-servers.tsv"
    private val tempFileSeq = AtomicLong(0L)

    sealed interface UserStatsRequest {
        val requestId: Long
        val appId: Int
    }

    data class FindLeaderboardRequest(
        override val requestId: Long,
        override val appId: Int,
        val name: String,
        val createIfNotFound: Boolean,
        val sortMethod: Int,
        val displayType: Int,
    ) : UserStatsRequest

    data class GetLeaderboardEntriesRequest(
        override val requestId: Long,
        override val appId: Int,
        val leaderboardId: Long,
        val dataRequest: Int,
        val rangeStart: Int,
        val rangeEnd: Int,
        val steamIds: List<Long>,
    ) : UserStatsRequest

    data class UploadLeaderboardScoreRequest(
        override val requestId: Long,
        override val appId: Int,
        val leaderboardId: Long,
        val uploadMethod: Int,
        val score: Int,
        val detailsBytes: ByteArray,
    ) : UserStatsRequest {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is UploadLeaderboardScoreRequest) return false
            return requestId == other.requestId &&
                appId == other.appId &&
                leaderboardId == other.leaderboardId &&
                uploadMethod == other.uploadMethod &&
                score == other.score &&
                detailsBytes.contentEquals(other.detailsBytes)
        }

        override fun hashCode(): Int {
            var result = requestId.hashCode()
            result = 31 * result + appId
            result = 31 * result + leaderboardId.hashCode()
            result = 31 * result + uploadMethod
            result = 31 * result + score
            result = 31 * result + detailsBytes.contentHashCode()
            return result
        }
    }

    data class GetGlobalStatsRequest(
        override val requestId: Long,
        override val appId: Int,
        val historyDays: Int,
    ) : UserStatsRequest

    data class GetCurrentPlayersRequest(
        override val requestId: Long,
        override val appId: Int,
    ) : UserStatsRequest

    data class GetUserStatsRequest(
        override val requestId: Long,
        override val appId: Int,
    ) : UserStatsRequest

    data class UserStatMutation(
        val name: String,
        val isFloat: Boolean,
        val rawInt32Bits: Int,
    )

    data class StoreUserStatsRequest(
        override val requestId: Long,
        override val appId: Int,
        val mutations: List<UserStatMutation>,
    ) : UserStatsRequest

    data class LeaderboardEntryRecord(
        val steamId64: Long,
        val globalRank: Int,
        val score: Int,
        val detailsBytes: ByteArray,
        val personaName: String,
    )

    data class StatSchemaEntry(
        val statId: Int,
        val name: String,
        val isDouble: Boolean,
        val aggregated: Boolean,
        val incrementOnly: Boolean = false,
    )

    data class GlobalStatRecord(
        val name: String,
        val isDouble: Boolean,
        val totalRawBits: Long,
        val historyRawBits: List<Long>,
    )

    data class UserStatRecord(
        val name: String,
        val isFloat: Boolean,
        val rawInt32Bits: Int,
    )

    data class CachedCmServers(
        val savedAtMs: Long,
        val servers: List<CmServer>,
    )

    data class CachedLeaderboardMetaRecord(
        val leaderboardId: Long,
        val entryCount: Int,
        val sortMethod: Int,
        val displayType: Int,
        val name: String,
        val fetchedAtMs: Long,
    )

    fun parseRequests(payload: String?): List<UserStatsRequest> {
        if (payload.isNullOrBlank()) return emptyList()
        val result = ArrayList<UserStatsRequest>()
        val decoder = Base64.getDecoder()
        for (rawLine in payload.lineSequence()) {
            val line = rawLine.trimEnd('\r', '\n')
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val cols = line.split('\t')
            if (cols.size < 3) continue
            val reqId = cols[0].trim().toLongOrNull() ?: continue
            if (reqId <= 0L) continue
            val op = cols[1].trim()
            val appId = cols[2].trim().toIntOrNull()?.takeIf { it > 0 } ?: continue
            when (op) {
                OP_FIND_LB -> {
                    if (cols.size < 7) continue
                    val name = runCatching {
                        String(decoder.decode(cols[3].trim()), StandardCharsets.UTF_8)
                    }.getOrNull()?.trim().orEmpty()
                    if (name.isEmpty()) continue
                    val createIfNotFound = cols[4].trim() == "1"
                    val sortMethod = cols[5].trim().toIntOrNull() ?: 0
                    val displayType = cols[6].trim().toIntOrNull() ?: 0
                    result += FindLeaderboardRequest(
                        requestId = reqId,
                        appId = appId,
                        name = name,
                        createIfNotFound = createIfNotFound,
                        sortMethod = sortMethod,
                        displayType = displayType,
                    )
                }

                OP_GET_LB_ENTRIES -> {
                    if (cols.size < 7) continue
                    val lbId = cols[3].trim().toLongOrNull()?.takeIf { it > 0L } ?: continue
                    val dataRequest = cols[4].trim().toIntOrNull() ?: 0
                    val rangeStart = cols[5].trim().toIntOrNull() ?: 1
                    val rangeEnd = cols[6].trim().toIntOrNull() ?: 20
                    val rawSteamIds = cols.getOrNull(7).orEmpty()
                    val steamIds = if (rawSteamIds.isBlank()) {
                        emptyList()
                    } else {
                        rawSteamIds.split(',')
                            .asSequence()
                            .mapNotNull { it.trim().toLongOrNull() }
                            .filter(SteamFriendsStore::isIndividualSteamId)
                            .take(MAX_USERS_PER_QUERY)
                            .toList()
                    }
                    result += GetLeaderboardEntriesRequest(
                        requestId = reqId,
                        appId = appId,
                        leaderboardId = lbId,
                        dataRequest = dataRequest,
                        rangeStart = rangeStart,
                        rangeEnd = rangeEnd,
                        steamIds = steamIds,
                    )
                }

                OP_GLOBAL_STATS -> {
                    val historyDays = cols.getOrNull(3)?.toIntOrNull()?.coerceIn(0, MAX_HISTORY_DAYS) ?: 0
                    result += GetGlobalStatsRequest(
                        requestId = reqId,
                        appId = appId,
                        historyDays = historyDays,
                    )
                }

                OP_CURRENT_PLAYERS -> {
                    result += GetCurrentPlayersRequest(
                        requestId = reqId,
                        appId = appId,
                    )
                }

                OP_UPLOAD_LB_SCORE -> {
                    if (cols.size < 6) continue
                    val lbId = cols[3].trim().toLongOrNull()?.takeIf { it > 0L } ?: continue
                    val uploadMethod = cols[4].trim().toIntOrNull()?.takeIf { it in 1..2 } ?: continue
                    val score = cols[5].trim().toIntOrNull() ?: continue
                    val rawDetailsB64 = cols.getOrNull(6)?.trim().orEmpty()
                    val detailsBytes = if (rawDetailsB64.isEmpty()) {
                        ByteArray(0)
                    } else {
                        runCatching { decoder.decode(rawDetailsB64) }.getOrNull()
                            ?.let { decoded ->
                                val alignedLen = minOf(decoded.size, MAX_LEADERBOARD_DETAILS_BYTES) and 0x7FFFFFFC
                                if (alignedLen == decoded.size) decoded else decoded.copyOf(alignedLen)
                            }
                            ?: ByteArray(0)
                    }
                    result += UploadLeaderboardScoreRequest(
                        requestId = reqId,
                        appId = appId,
                        leaderboardId = lbId,
                        uploadMethod = uploadMethod,
                        score = score,
                        detailsBytes = detailsBytes,
                    )
                }

                OP_GET_USER_STATS -> {
                    result += GetUserStatsRequest(
                        requestId = reqId,
                        appId = appId,
                    )
                }

                OP_STORE_USER_STATS -> {
                    val rawCsv = cols.getOrNull(3)?.trim().orEmpty()
                    if (rawCsv.isEmpty()) continue
                    val mutations = ArrayList<UserStatMutation>()
                    for (token in rawCsv.split(',')) {
                        if (mutations.size >= MAX_USER_STAT_MUTATIONS) break
                        val parts = token.trim().split(':')
                        if (parts.size != 3) continue
                        val name = runCatching {
                            String(decoder.decode(parts[0]), StandardCharsets.UTF_8)
                        }.getOrNull()?.trim().orEmpty()
                        if (name.isEmpty()) continue
                        val kind = parts[1].trim()
                        if (kind != "I" && kind != "F") continue
                        val rawBits = parts[2].trim().toIntOrNull() ?: continue
                        mutations += UserStatMutation(
                            name = name,
                            isFloat = kind == "F",
                            rawInt32Bits = rawBits,
                        )
                    }
                    if (mutations.isEmpty()) continue
                    result += StoreUserStatsRequest(
                        requestId = reqId,
                        appId = appId,
                        mutations = mutations,
                    )
                }
            }
        }
        return result
    }

    fun responseFile(context: Context, requestId: Long): File =
        File(RuntimePaths.steamUserStatsResponseDir(context), "resp_$requestId.tsv")

    fun schemaCacheFile(context: Context, appId: Int): File =
        File(RuntimePaths.steamUserStatsResponseDir(context), "$SCHEMA_CACHE_PREFIX$appId.tsv")

    fun cmServersCacheFile(context: Context): File =
        File(RuntimePaths.steamUserStatsResponseDir(context), CM_SERVERS_CACHE_FILE)

    fun leaderboardMetaCacheFile(context: Context, appId: Int): File =
        File(RuntimePaths.steamUserStatsResponseDir(context), "$LEADERBOARD_META_CACHE_PREFIX$appId.tsv")

    fun writeFindLeaderboardResponse(
        context: Context,
        requestId: Long,
        ok: Boolean,
        leaderboardId: Long,
        entryCount: Int,
        sortMethod: Int,
        displayType: Int,
        name: String,
    ) {
        val text = formatFindLeaderboardResponse(
            requestId = requestId,
            ok = ok,
            leaderboardId = leaderboardId,
            entryCount = entryCount,
            sortMethod = sortMethod,
            displayType = displayType,
            name = name,
        )
        writeAtomically(responseFile(context, requestId), text)
    }

    fun formatFindLeaderboardResponse(
        requestId: Long,
        ok: Boolean,
        leaderboardId: Long,
        entryCount: Int,
        sortMethod: Int,
        displayType: Int,
        name: String,
    ): String {
        val b64Name = Base64.getEncoder().encodeToString(name.toByteArray(StandardCharsets.UTF_8))
        return "$IPC_SCHEMA\t$requestId\t$OP_FIND_LB\t${if (ok) "1" else "0"}\t$leaderboardId\t${entryCount.coerceAtLeast(0)}\t$sortMethod\t$displayType\t$b64Name\n"
    }

    fun writeLeaderboardEntriesResponse(
        context: Context,
        requestId: Long,
        ok: Boolean,
        leaderboardId: Long,
        entryCount: Int,
        entries: List<LeaderboardEntryRecord>,
    ) {
        val text = formatLeaderboardEntriesResponse(
            requestId = requestId,
            ok = ok,
            leaderboardId = leaderboardId,
            entryCount = entryCount,
            entries = entries,
        )
        writeAtomically(responseFile(context, requestId), text)
    }

    fun formatLeaderboardEntriesResponse(
        requestId: Long,
        ok: Boolean,
        leaderboardId: Long,
        entryCount: Int,
        entries: List<LeaderboardEntryRecord>,
    ): String {
        val encoder = Base64.getEncoder()
        return buildString {
            append(IPC_SCHEMA).append('\t')
                .append(requestId).append('\t')
                .append(OP_GET_LB_ENTRIES).append('\t')
                .append(if (ok) "1" else "0").append('\t')
                .append(leaderboardId).append('\t')
                .append(entryCount).append('\n')
            if (ok) {
                for (entry in entries) {
                    val b64Details = if (entry.detailsBytes.isEmpty()) "" else encoder.encodeToString(entry.detailsBytes)
                    val b64Name = if (entry.personaName.isEmpty()) "" else encoder.encodeToString(
                        entry.personaName.toByteArray(StandardCharsets.UTF_8)
                    )
                    append(entry.steamId64).append('\t')
                        .append(entry.globalRank).append('\t')
                        .append(entry.score).append('\t')
                        .append(b64Details).append('\t')
                        .append(b64Name).append('\n')
                }
            }
        }
    }

    fun writeGlobalStatsResponse(
        context: Context,
        requestId: Long,
        ok: Boolean,
        gameId: Long,
        stats: List<GlobalStatRecord>,
    ) {
        val text = formatGlobalStatsResponse(requestId, ok, gameId, stats)
        writeAtomically(responseFile(context, requestId), text)
    }

    fun formatGlobalStatsResponse(
        requestId: Long,
        ok: Boolean,
        gameId: Long,
        stats: List<GlobalStatRecord>,
    ): String {
        val encoder = Base64.getEncoder()
        return buildString {
            append(IPC_SCHEMA).append('\t')
                .append(requestId).append('\t')
                .append(OP_GLOBAL_STATS).append('\t')
                .append(if (ok) "1" else "0").append('\t')
                .append(gameId).append('\n')
            if (ok) {
                for (stat in stats) {
                    val b64Name = encoder.encodeToString(stat.name.toByteArray(StandardCharsets.UTF_8))
                    val kind = if (stat.isDouble) "D" else "I"
                    val histCsv = stat.historyRawBits.joinToString(",")
                    append(b64Name).append('\t')
                        .append(kind).append('\t')
                        .append(stat.totalRawBits).append('\t')
                        .append(histCsv).append('\n')
                }
            }
        }
    }

    fun writeCurrentPlayersResponse(
        context: Context,
        requestId: Long,
        ok: Boolean,
        playerCount: Int,
    ) {
        val text = "$IPC_SCHEMA\t$requestId\t$OP_CURRENT_PLAYERS\t${if (ok) "1" else "0"}\t${playerCount.coerceAtLeast(0)}\n"
        writeAtomically(responseFile(context, requestId), text)
    }

    fun writeUploadLeaderboardScoreResponse(
        context: Context,
        requestId: Long,
        ok: Boolean,
        leaderboardId: Long,
        score: Int,
        scoreChanged: Boolean,
        globalRankNew: Int,
        globalRankPrevious: Int,
        entryCount: Int,
    ) {
        val text = formatUploadLeaderboardScoreResponse(
            requestId = requestId,
            ok = ok,
            leaderboardId = leaderboardId,
            score = score,
            scoreChanged = scoreChanged,
            globalRankNew = globalRankNew,
            globalRankPrevious = globalRankPrevious,
            entryCount = entryCount,
        )
        writeAtomically(responseFile(context, requestId), text)
    }

    fun formatUploadLeaderboardScoreResponse(
        requestId: Long,
        ok: Boolean,
        leaderboardId: Long,
        score: Int,
        scoreChanged: Boolean,
        globalRankNew: Int,
        globalRankPrevious: Int,
        entryCount: Int,
    ): String =
        "$IPC_SCHEMA\t$requestId\t$OP_UPLOAD_LB_SCORE\t${if (ok) "1" else "0"}\t$leaderboardId\t$score\t" +
            "${if (scoreChanged) "1" else "0"}\t${globalRankNew.coerceAtLeast(0)}\t" +
            "${globalRankPrevious.coerceAtLeast(0)}\t$entryCount\n"

    fun writeGetUserStatsResponse(
        context: Context,
        requestId: Long,
        ok: Boolean,
        gameId: Long,
        steamId64: Long,
        stats: List<UserStatRecord>,
    ) {
        val text = formatGetUserStatsResponse(requestId, ok, gameId, steamId64, stats)
        writeAtomically(responseFile(context, requestId), text)
    }

    fun formatGetUserStatsResponse(
        requestId: Long,
        ok: Boolean,
        gameId: Long,
        steamId64: Long,
        stats: List<UserStatRecord>,
    ): String {
        val encoder = Base64.getEncoder()
        return buildString {
            append(IPC_SCHEMA).append('\t')
                .append(requestId).append('\t')
                .append(OP_GET_USER_STATS).append('\t')
                .append(if (ok) "1" else "0").append('\t')
                .append(gameId).append('\t')
                .append(steamId64).append('\n')
            if (ok) {
                for (stat in stats) {
                    val b64Name = encoder.encodeToString(stat.name.toByteArray(StandardCharsets.UTF_8))
                    append(b64Name).append('\t')
                        .append(if (stat.isFloat) "F" else "I").append('\t')
                        .append(stat.rawInt32Bits).append('\n')
                }
            }
        }
    }

    fun writeStoreUserStatsResponse(
        context: Context,
        requestId: Long,
        ok: Boolean,
        gameId: Long,
    ) {
        val text = "$IPC_SCHEMA\t$requestId\t$OP_STORE_USER_STATS\t${if (ok) "1" else "0"}\t$gameId\n"
        writeAtomically(responseFile(context, requestId), text)
    }

    fun extractUserStatRecords(
        response: SteammessagesClientserverUserstats.CMsgClientGetUserStatsResponse,
        schemaById: Map<Int, StatSchemaEntry>,
    ): List<UserStatRecord> {
        if (schemaById.isEmpty()) return emptyList()
        val valuesByStatId = HashMap<Int, Int>(response.statsCount)
        for (stat in response.statsList) {
            valuesByStatId[stat.statId] = stat.statValue
        }
        return schemaById.values
            .sortedBy(StatSchemaEntry::statId)
            .map { def ->
                UserStatRecord(
                    name = def.name,
                    isFloat = def.isDouble,
                    rawInt32Bits = valuesByStatId[def.statId] ?: 0,
                )
            }
    }

    /**
     * Parses non-achievement stat definitions (`statId -> StatSchemaEntry`) from the binary VDF
     * schema returned by `CMsgClientGetUserStatsResponse.schema`.
     */
    fun parseStatDefinitionsFromSchema(schemaBytes: ByteArray?): Map<Int, StatSchemaEntry> {
        if (schemaBytes == null || schemaBytes.isEmpty()) return emptyMap()
        val root = KeyValue()
        val parsed = runCatching { root.tryReadAsBinary(ByteArrayInputStream(schemaBytes)) }.getOrDefault(false)
        if (!parsed) return emptyMap()
        return parseStatDefinitionsFromKeyValue(root)
    }

    internal fun parseStatDefinitionsFromKeyValue(root: KeyValue): Map<Int, StatSchemaEntry> {
        val result = LinkedHashMap<Int, StatSchemaEntry>()
        collectStatDefinitions(root, result)
        return result
    }

    private fun collectStatDefinitions(node: KeyValue, out: MutableMap<Int, StatSchemaEntry>) {
        if ("stats".equals(node.name, ignoreCase = true)) {
            for (statNode in node.children) {
                val statId = statNode.name?.trim()?.toIntOrNull() ?: continue
                if (statId < 0) continue
                // Skip achievement bitfields (type 4 / has "bits" child without a regular stat name).
                val bitsNode = statNode["bits"]
                val typeNode = statNode["type"]
                val rawType = typeNode.takeIf { it !== KeyValue.INVALID }?.asString()?.trim().orEmpty()
                val typeInt = typeNode.takeIf { it !== KeyValue.INVALID }?.asInteger(-1) ?: -1
                if (typeInt == 4 || rawType.equals("ACHIEVEMENTS", ignoreCase = true) || rawType.equals("GROUPACHIEVEMENTS", ignoreCase = true)) {
                    continue
                }
                val name = statNode["name"].takeIf { it !== KeyValue.INVALID }?.asString()?.trim().orEmpty()
                if (name.isEmpty()) continue
                if (bitsNode !== KeyValue.INVALID && bitsNode.children.isNotEmpty() && typeInt != 1 && typeInt != 2 && typeInt != 3) {
                    continue
                }
                val isDouble = typeInt == 2 || typeInt == 3 ||
                    rawType.equals("FLOAT", ignoreCase = true) ||
                    rawType.equals("AVGRATE", ignoreCase = true)
                val aggregatedRaw = statNode["aggregated"].takeIf { it !== KeyValue.INVALID }?.asString()?.trim().orEmpty()
                val aggregated = aggregatedRaw == "1" || aggregatedRaw.equals("true", ignoreCase = true)
                val incrementOnlyRaw = statNode["incrementonly"].takeIf { it !== KeyValue.INVALID }?.asString()?.trim().orEmpty()
                val incrementOnly = incrementOnlyRaw == "1" || incrementOnlyRaw.equals("true", ignoreCase = true)
                out[statId] = StatSchemaEntry(
                    statId = statId,
                    name = name,
                    isDouble = isDouble,
                    aggregated = aggregated,
                    incrementOnly = incrementOnly,
                )
            }
        }
        for (child in node.children) {
            collectStatDefinitions(child, out)
        }
    }

    fun writeSchemaCache(context: Context, appId: Int, schema: Map<Int, StatSchemaEntry>) {
        if (schema.isEmpty()) return
        val encoder = Base64.getEncoder()
        val text = buildString {
            append(IPC_SCHEMA).append('\t').append(appId).append('\n')
            for (entry in schema.values.sortedBy(StatSchemaEntry::statId)) {
                val b64Name = encoder.encodeToString(entry.name.toByteArray(StandardCharsets.UTF_8))
                append(entry.statId).append('\t')
                    .append(b64Name).append('\t')
                    .append(if (entry.isDouble) "D" else "I").append('\t')
                    .append(if (entry.aggregated) "1" else "0").append('\t')
                    .append(if (entry.incrementOnly) "1" else "0").append('\n')
            }
        }
        writeAtomically(schemaCacheFile(context, appId), text)
    }

    fun readSchemaCache(context: Context, appId: Int): Map<Int, StatSchemaEntry> {
        val file = schemaCacheFile(context, appId)
        if (!file.isFile) return emptyMap()
        val lines = runCatching { file.readLines(StandardCharsets.UTF_8) }.getOrNull() ?: return emptyMap()
        if (lines.isEmpty()) return emptyMap()
        val header = lines[0].split('\t')
        if (header.size < 2 || header[0] != IPC_SCHEMA || header[1].toIntOrNull() != appId) {
            return emptyMap()
        }
        val decoder = Base64.getDecoder()
        val result = LinkedHashMap<Int, StatSchemaEntry>()
        for (i in 1 until lines.size) {
            val cols = lines[i].split('\t')
            if (cols.size < 4) continue
            val statId = cols[0].toIntOrNull() ?: continue
            val name = runCatching { String(decoder.decode(cols[1]), StandardCharsets.UTF_8) }.getOrNull().orEmpty()
            if (name.isEmpty()) continue
            val isDouble = cols[2] == "D"
            val aggregated = cols[3] == "1"
            val incrementOnly = cols.getOrNull(4) == "1"
            result[statId] = StatSchemaEntry(statId, name, isDouble, aggregated, incrementOnly)
        }
        return result
    }

    /**
     * Aggregates `CMsgClientUGSGetGlobalStatsResponse` days into cumulative totals and
     * most-recent-first daily history arrays keyed by schema stat name.
     *
     * In Steam's protocol, `day_id == 0` carries the all-time cumulative stat value while
     * `day_id > 0` carries per-day deltas ordered by day number. If `day_id == 0` is absent
     * for a stat, the daily buckets are summed as a fallback.
     */
    fun aggregateGlobalStats(
        response: SteammessagesClientserver2.CMsgClientUGSGetGlobalStatsResponse,
        schemaById: Map<Int, StatSchemaEntry>,
    ): List<GlobalStatRecord> {
        val totalByStatId = LinkedHashMap<Int, Long>()
        val dailyByStatId = LinkedHashMap<Int, MutableList<Pair<Int, Long>>>()

        for (day in response.daysList) {
            val dayId = day.dayId
            for (stat in day.statsList) {
                val statId = stat.statId
                val rawData = stat.data
                if (dayId == 0) {
                    totalByStatId[statId] = rawData
                } else {
                    dailyByStatId.getOrPut(statId) { ArrayList() }.add(dayId to rawData)
                }
            }
        }

        val allStatIds = LinkedHashSet<Int>()
        allStatIds.addAll(totalByStatId.keys)
        allStatIds.addAll(dailyByStatId.keys)

        val records = ArrayList<GlobalStatRecord>()
        for (statId in allStatIds) {
            val def = schemaById[statId] ?: continue
            val dayPairs = dailyByStatId[statId].orEmpty().sortedByDescending { it.first }
            val historyRaw = dayPairs.map { it.second }
            val totalRaw = totalByStatId[statId] ?: if (def.isDouble) {
                val sum = historyRaw.sumOf { java.lang.Double.longBitsToDouble(it) }
                java.lang.Double.doubleToRawLongBits(sum)
            } else {
                historyRaw.sum()
            }
            records += GlobalStatRecord(
                name = def.name,
                isDouble = def.isDouble,
                totalRawBits = totalRaw,
                historyRawBits = historyRaw,
            )
        }
        records.sortBy { it.name.lowercase(Locale.ROOT) }
        return records
    }

    fun writeCmServersCache(
        context: Context,
        servers: List<CmServer>,
        savedAtMs: Long = System.currentTimeMillis(),
    ) {
        val cleaned = LinkedHashMap<String, CmServer>()
        for (server in servers) {
            if (cleaned.size >= MAX_CACHED_CM_SERVERS) break
            val endpoint = server.endpoint.trim()
            val type = server.type.trim()
            if (endpoint.isEmpty() || !type.equals("websockets", ignoreCase = true)) continue
            cleaned.putIfAbsent(endpoint, CmServer(endpoint = endpoint, type = "websockets"))
        }
        if (cleaned.isEmpty()) return
        val text = buildString {
            append(IPC_SCHEMA).append('\t').append(savedAtMs).append('\n')
            for (server in cleaned.values) {
                append(server.endpoint).append('\t').append(server.type).append('\n')
            }
        }
        writeAtomically(cmServersCacheFile(context), text)
    }

    fun readCmServersCache(
        context: Context,
        maxAgeMs: Long = Long.MAX_VALUE,
        nowMs: Long = System.currentTimeMillis(),
    ): CachedCmServers? {
        val file = cmServersCacheFile(context)
        if (!file.isFile) return null
        val lines = runCatching { file.readLines(StandardCharsets.UTF_8) }.getOrNull() ?: return null
        if (lines.isEmpty()) return null
        val header = lines[0].split('\t')
        if (header.size < 2 || header[0] != IPC_SCHEMA) return null
        val savedAtMs = header[1].trim().toLongOrNull()?.takeIf { it > 0L } ?: return null
        if (maxAgeMs < Long.MAX_VALUE) {
            val ageMs = nowMs - savedAtMs
            if (ageMs > maxAgeMs || savedAtMs > nowMs + 60_000L) {
                return null
            }
        }
        val servers = ArrayList<CmServer>()
        val seen = HashSet<String>()
        for (i in 1 until lines.size) {
            if (servers.size >= MAX_CACHED_CM_SERVERS) break
            val cols = lines[i].split('\t')
            if (cols.size < 2) continue
            val endpoint = cols[0].trim()
            val type = cols[1].trim()
            if (endpoint.isEmpty() || !type.equals("websockets", ignoreCase = true)) continue
            if (seen.add(endpoint)) {
                servers += CmServer(endpoint = endpoint, type = "websockets")
            }
        }
        if (servers.isEmpty()) return null
        return CachedCmServers(savedAtMs = savedAtMs, servers = servers)
    }

    /**
     * Last-resort built-in WebSocket CM endpoint from JavaSteam when the Steam Directory HTTP API
     * is unreachable and no disk cache is available yet.
     */
    fun defaultFallbackCmServers(): List<CmServer> {
        val raw = runCatching { SmartCMServerList.defaultServerWebSocket }.getOrNull()
        val endpoint = normalizeWebSocketEndpoint(raw) ?: return emptyList()
        return listOf(CmServer(endpoint = endpoint, type = "websockets"))
    }

    internal fun normalizeWebSocketEndpoint(raw: String?): String? {
        var value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val schemeIdx = value.indexOf("://")
        if (schemeIdx >= 0) {
            value = value.substring(schemeIdx + 3)
        }
        val slashIdx = value.indexOf('/')
        if (slashIdx >= 0) {
            value = value.substring(0, slashIdx)
        }
        value = value.trim()
        if (value.isEmpty()) return null
        if (!value.contains(':')) {
            value = "$value:443"
        }
        return value
    }

    fun writeLeaderboardMetaCache(
        context: Context,
        appId: Int,
        entries: Map<String, CachedLeaderboardMetaRecord>,
    ) {
        if (entries.isEmpty()) return
        val encoder = Base64.getEncoder()
        val sorted = entries.values
            .filter { it.leaderboardId > 0L && it.name.isNotBlank() }
            .sortedByDescending(CachedLeaderboardMetaRecord::fetchedAtMs)
            .take(MAX_CACHED_LEADERBOARDS_PER_APP)
        if (sorted.isEmpty()) return
        val text = buildString {
            append(IPC_SCHEMA).append('\t').append(appId).append('\n')
            for (entry in sorted) {
                val b64Name = encoder.encodeToString(entry.name.toByteArray(StandardCharsets.UTF_8))
                append(b64Name).append('\t')
                    .append(entry.leaderboardId).append('\t')
                    .append(entry.entryCount.coerceAtLeast(0)).append('\t')
                    .append(entry.sortMethod).append('\t')
                    .append(entry.displayType).append('\t')
                    .append(entry.fetchedAtMs).append('\n')
            }
        }
        writeAtomically(leaderboardMetaCacheFile(context, appId), text)
    }

    fun readLeaderboardMetaCache(
        context: Context,
        appId: Int,
    ): Map<String, CachedLeaderboardMetaRecord> {
        val file = leaderboardMetaCacheFile(context, appId)
        if (!file.isFile) return emptyMap()
        val lines = runCatching { file.readLines(StandardCharsets.UTF_8) }.getOrNull() ?: return emptyMap()
        if (lines.isEmpty()) return emptyMap()
        val header = lines[0].split('\t')
        if (header.size < 2 || header[0] != IPC_SCHEMA || header[1].toIntOrNull() != appId) {
            return emptyMap()
        }
        val decoder = Base64.getDecoder()
        val result = LinkedHashMap<String, CachedLeaderboardMetaRecord>()
        for (i in 1 until lines.size) {
            val cols = lines[i].split('\t')
            if (cols.size < 6) continue
            val name = runCatching { String(decoder.decode(cols[0]), StandardCharsets.UTF_8) }.getOrNull()?.trim().orEmpty()
            if (name.isEmpty()) continue
            val leaderboardId = cols[1].trim().toLongOrNull()?.takeIf { it > 0L } ?: continue
            val entryCount = cols[2].trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
            val sortMethod = cols[3].trim().toIntOrNull() ?: 0
            val displayType = cols[4].trim().toIntOrNull() ?: 0
            val fetchedAtMs = cols[5].trim().toLongOrNull()?.takeIf { it > 0L } ?: continue
            result[name] = CachedLeaderboardMetaRecord(
                leaderboardId = leaderboardId,
                entryCount = entryCount,
                sortMethod = sortMethod,
                displayType = displayType,
                name = name,
                fetchedAtMs = fetchedAtMs,
            )
        }
        return result
    }

    /** Clears transient per-session IPC files (keeps schema/leaderboard/CM caches unless [includeSchemaCache] is true). */
    @JvmStatic
    fun clearIpcFiles(context: Context, includeSchemaCache: Boolean = false) {
        runCatching { RuntimePaths.steamUserStatsRequestFile(context).delete() }
        val dir = RuntimePaths.steamUserStatsResponseDir(context)
        if (!dir.isDirectory) return
        dir.listFiles().orEmpty().forEach { child ->
            if (!child.isFile) return@forEach
            val isPersistentCache = child.name.startsWith(SCHEMA_CACHE_PREFIX) ||
                child.name.startsWith(LEADERBOARD_META_CACHE_PREFIX) ||
                child.name == CM_SERVERS_CACHE_FILE
            if (!isPersistentCache || includeSchemaCache) {
                runCatching { child.delete() }
            }
        }
    }

    private fun writeAtomically(target: File, content: String) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(target.parentFile, "${target.name}.tmp.${tempFileSeq.incrementAndGet()}")
        try {
            FileOutputStream(tmp, false).use { out ->
                out.write(content.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: IOException) {
            tmp.delete()
        }
    }
}

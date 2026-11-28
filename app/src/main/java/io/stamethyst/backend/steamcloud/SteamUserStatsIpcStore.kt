package io.stamethyst.backend.steamcloud

import android.content.Context
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserver2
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

internal object SteamUserStatsIpcStore {
    const val IPC_SCHEMA = "schema=1"
    const val OP_FIND_LB = "find_lb"
    const val OP_GET_LB_ENTRIES = "get_lb_entries"
    const val OP_GLOBAL_STATS = "global_stats"
    const val OP_CURRENT_PLAYERS = "current_players"

    private const val MAX_HISTORY_DAYS = 60
    private const val MAX_USERS_PER_QUERY = 100
    private const val SCHEMA_CACHE_PREFIX = "steam-userstats-schema-"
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

    data class GetGlobalStatsRequest(
        override val requestId: Long,
        override val appId: Int,
        val historyDays: Int,
    ) : UserStatsRequest

    data class GetCurrentPlayersRequest(
        override val requestId: Long,
        override val appId: Int,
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
    )

    data class GlobalStatRecord(
        val name: String,
        val isDouble: Boolean,
        val totalRawBits: Long,
        val historyRawBits: List<Long>,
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
            }
        }
        return result
    }

    fun responseFile(context: Context, requestId: Long): File =
        File(RuntimePaths.steamUserStatsResponseDir(context), "resp_$requestId.tsv")

    fun schemaCacheFile(context: Context, appId: Int): File =
        File(RuntimePaths.steamUserStatsResponseDir(context), "$SCHEMA_CACHE_PREFIX$appId.tsv")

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
                out[statId] = StatSchemaEntry(
                    statId = statId,
                    name = name,
                    isDouble = isDouble,
                    aggregated = aggregated,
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
                    .append(if (entry.aggregated) "1" else "0").append('\n')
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
            result[statId] = StatSchemaEntry(statId, name, isDouble, aggregated)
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

    /** Clears transient per-session IPC files (keeps schema cache unless [includeSchemaCache] is true). */
    @JvmStatic
    fun clearIpcFiles(context: Context, includeSchemaCache: Boolean = false) {
        runCatching { RuntimePaths.steamUserStatsRequestFile(context).delete() }
        val dir = RuntimePaths.steamUserStatsResponseDir(context)
        if (!dir.isDirectory) return
        dir.listFiles().orEmpty().forEach { child ->
            if (!child.isFile) return@forEach
            val isSchemaCache = child.name.startsWith(SCHEMA_CACHE_PREFIX)
            if (!isSchemaCache || includeSchemaCache) {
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

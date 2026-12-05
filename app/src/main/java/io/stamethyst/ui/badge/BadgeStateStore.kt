package io.stamethyst.ui.badge

import android.content.Context
import io.stamethyst.backend.mods.AgentPatchContributionStore
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStore
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.ui.aimod.EditorTokenUsage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

internal enum class BadgeUnlockSource {
    EARNED,
    MANUAL_TIER_EDIT,
}

internal data class BadgeUnlockEvent(
    val eventId: Long,
    val badgeId: String,
    val tier: BadgeTier,
    val previousTier: BadgeTier?,
    val source: BadgeUnlockSource = BadgeUnlockSource.EARNED,
) {
    val badge: BadgeDefinition get() = BadgeCatalog.findById(badgeId)
    val isUpgrade: Boolean get() = previousTier != null && tier.index > previousTier.index
}

internal fun detectEarnedUnlock(
    badge: BadgeDefinition,
    previousState: BadgeUserState,
    nextState: BadgeUserState,
    eventId: Long,
): BadgeUnlockEvent? {
    val previousTier = badge.earnedTier(previousState.count(badge))
    val nextTier = badge.earnedTier(nextState.count(badge)) ?: return null
    if (previousTier != null && nextTier.index <= previousTier.index) return null
    return BadgeUnlockEvent(
        eventId = eventId,
        badgeId = badge.id,
        tier = nextTier,
        previousTier = previousTier,
        source = BadgeUnlockSource.EARNED,
    )
}

internal fun detectManualTierUnlock(
    badge: BadgeDefinition,
    previousState: BadgeUserState,
    nextState: BadgeUserState,
    selectedLevel: Int?,
    eventId: Long,
): BadgeUnlockEvent? {
    if (!previousState.tierEditingEnabled) return null
    val previousOverride = previousState.activeTierOverride(badge)
    val previousTier = previousState.tier(badge)
    val nextTier = nextState.tier(badge) ?: return null

    if (selectedLevel != null) {
        if (selectedLevel <= 0 || previousOverride == selectedLevel) return null
        return BadgeUnlockEvent(
            eventId = eventId,
            badgeId = badge.id,
            tier = nextTier,
            previousTier = previousTier,
            source = BadgeUnlockSource.MANUAL_TIER_EDIT,
        )
    }

    if (previousTier != null && nextTier.index <= previousTier.index) return null
    return BadgeUnlockEvent(
        eventId = eventId,
        badgeId = badge.id,
        tier = nextTier,
        previousTier = previousTier,
        source = BadgeUnlockSource.MANUAL_TIER_EDIT,
    )
}

internal fun enqueueBadgeUnlockEvent(
    queue: List<BadgeUnlockEvent>,
    event: BadgeUnlockEvent,
): List<BadgeUnlockEvent> {
    if (event.source == BadgeUnlockSource.MANUAL_TIER_EDIT) {
        val withoutManual = queue.filterNot { it.source == BadgeUnlockSource.MANUAL_TIER_EDIT }
        return listOf(event) + withoutManual
    }
    val existingIndex = queue.indexOfFirst {
        it.source == BadgeUnlockSource.EARNED && it.badgeId == event.badgeId
    }
    if (existingIndex < 0) return queue + event
    val existing = queue[existingIndex]
    val mergedTier = if (event.tier.index >= existing.tier.index) event.tier else existing.tier
    val merged = existing.copy(tier = mergedTier)
    return queue.toMutableList().apply { this[existingIndex] = merged }
}

internal fun serializePendingEarnedUnlocks(queue: List<BadgeUnlockEvent>): String =
    queue.filter { it.source == BadgeUnlockSource.EARNED }
        .joinToString(";") { event ->
            val prevIndex = event.previousTier?.index ?: -1
            "${event.badgeId}|${event.tier.index}|$prevIndex"
        }

internal fun deserializePendingEarnedUnlocks(
    raw: String?,
    allocateId: () -> Long,
): List<BadgeUnlockEvent> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.split(';').mapNotNull { entry ->
        val parts = entry.split('|')
        if (parts.size != 3) return@mapNotNull null
        val badgeId = parts[0]
        if (BadgeCatalog.all.none { it.id == badgeId }) return@mapNotNull null
        val tierIndex = parts[1].toIntOrNull() ?: return@mapNotNull null
        val tier = BadgeTier.entries.getOrNull(tierIndex) ?: return@mapNotNull null
        val prevIndex = parts[2].toIntOrNull() ?: -1
        val previousTier = if (prevIndex >= 0) BadgeTier.entries.getOrNull(prevIndex) else null
        BadgeUnlockEvent(
            eventId = allocateId(),
            badgeId = badgeId,
            tier = tier,
            previousTier = previousTier,
            source = BadgeUnlockSource.EARNED,
        )
    }
}

internal fun isDevBuildVersion(versionName: String): Boolean =
    versionName.contains("dev", ignoreCase = true)

internal data class BadgeUserState(
    val editorTokens: Long = 0,
    val editorDate: String = "",
    val launchCount: Int = 0,
    val launchDate: String = "",
    val lastLaunchId: String = "",
    val workshopIds: Set<String> = emptySet(),
    val downloadDate: String = "",
    val crashDate: String = "",
    val patchContributionIds: Set<String> = emptySet(),
    val patchUploadDate: String = "",
    val devBuildDate: String = "",
    val tierEditingEnabled: Boolean = false,
    val tierOverrides: Map<String, Int> = emptyMap(),
) {
    fun count(badge: BadgeDefinition): Long = when (badge) {
        BadgeCatalog.RuneCompiler -> editorTokens
        BadgeCatalog.StarGate -> launchCount.toLong()
        BadgeCatalog.ModArchive -> workshopIds.size.toLong()
        BadgeCatalog.PatchWeaver -> patchContributionIds.size.toLong()
        else -> if (date(badge).isEmpty()) 0L else 1L
    }

    fun date(badge: BadgeDefinition): String = when (badge) {
        BadgeCatalog.StarGate -> launchDate
        BadgeCatalog.ModArchive -> downloadDate
        BadgeCatalog.LastEmber -> crashDate
        BadgeCatalog.RuneCompiler -> editorDate
        BadgeCatalog.PatchWeaver -> patchUploadDate
        BadgeCatalog.DawnPioneer -> devBuildDate
        else -> ""
    }

    fun activeTierOverride(badge: BadgeDefinition): Int? =
        tierOverrides[badge.id]?.takeIf { tierEditingEnabled && it in 0..badge.milestones.size }

    fun tier(badge: BadgeDefinition): BadgeTier? {
        val override = activeTierOverride(badge) ?: return badge.earnedTier(count(badge))
        return BadgeTier.entries.getOrNull(override - 1)
    }

    val visibleBadges get() = BadgeCatalog.all.filter { !it.hiddenUntilEarned || tier(it) != null }
    val collectedCount get() = BadgeCatalog.all.count { tier(it) != null }

    fun withLaunch(id: String, date: String) =
        if (lastLaunchId == id) this else copy(
            launchCount = launchCount + 1, lastLaunchId = id, launchDate = launchDate.ifEmpty { date },
        )

    fun withDownloads(ids: Set<String>, date: String): BadgeUserState {
        if (ids.isEmpty()) return this
        return copy(workshopIds = workshopIds + ids, downloadDate = minOf(downloadDate.ifEmpty { date }, date))
    }

    fun withCrash(date: String) = copy(crashDate = crashDate.ifEmpty { date })

    fun withPatchUploads(ids: Set<String>, date: String): BadgeUserState {
        if (ids.isEmpty()) return this
        return copy(
            patchContributionIds = patchContributionIds + ids,
            patchUploadDate = minOf(patchUploadDate.ifEmpty { date }, date),
        )
    }

    fun withDevBuild(versionName: String, date: String): BadgeUserState =
        if (!isDevBuildVersion(versionName)) this else copy(devBuildDate = devBuildDate.ifEmpty { date })
}

/** Only the launcher process owns these preferences; :game reports READY via a private receiver. */
internal object BadgeStateStore {
    private const val TIER_EDITING_ENABLED = "tier_editing_enabled"
    private const val PENDING_UNLOCKS = "pending_unlocks_v1"
    private fun tierOverrideKey(badge: BadgeDefinition) = "tier_override_${badge.id}"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("launcher_badges_v1", Context.MODE_PRIVATE)

    private fun date(time: Long = System.currentTimeMillis()) =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(time))

    private val nextUnlockEventId = AtomicLong(1L)
    private val current = MutableStateFlow(BadgeUserState())
    val state = current.asStateFlow()
    private val pendingUnlocksFlow = MutableStateFlow<List<BadgeUnlockEvent>>(emptyList())
    val pendingUnlocks = pendingUnlocksFlow.asStateFlow()
    private var loaded = false

    @Synchronized
    fun ensureLoaded(context: Context): BadgeUserState {
        if (!loaded) {
            val store = prefs(context)
            current.value = BadgeUserState(
                editorTokens = store.getLong("editor_tokens", 0L),
                editorDate = store.getString("editor_date", null).orEmpty(),
                launchCount = store.getInt("launch_count", 0),
                launchDate = store.getString("launch_date", null).orEmpty(),
                lastLaunchId = store.getString("last_launch", null).orEmpty(),
                workshopIds = store.getStringSet("workshop_ids", null).orEmpty().toSet(),
                downloadDate = store.getString("download_date", null).orEmpty(),
                crashDate = store.getString("crash_date", null).orEmpty(),
                patchContributionIds = store.getStringSet("patch_contribution_ids", null).orEmpty().toSet(),
                patchUploadDate = store.getString("patch_upload_date", null).orEmpty(),
                devBuildDate = store.getString("dev_build_date", null).orEmpty(),
                tierEditingEnabled = store.getBoolean(TIER_EDITING_ENABLED, false),
                tierOverrides = BadgeCatalog.all.mapNotNull { badge ->
                    val level = store.getInt(tierOverrideKey(badge), -1)
                    if (level in 0..badge.milestones.size) badge.id to level else null
                }.toMap(),
            )
            pendingUnlocksFlow.value = deserializePendingEarnedUnlocks(
                raw = store.getString(PENDING_UNLOCKS, null),
                allocateId = nextUnlockEventId::getAndIncrement,
            )
            loaded = true
        }
        return current.value
    }

    private fun enqueueUnlockLocked(context: Context, event: BadgeUnlockEvent?) {
        if (event == null) return
        val updated = enqueueBadgeUnlockEvent(pendingUnlocksFlow.value, event)
        pendingUnlocksFlow.value = updated
        if (event.source == BadgeUnlockSource.EARNED) {
            prefs(context).edit()
                .putString(PENDING_UNLOCKS, serializePendingEarnedUnlocks(updated))
                .apply()
        }
    }

    @Synchronized
    fun consumeUnlockEvent(context: Context, eventId: Long) {
        ensureLoaded(context)
        val previous = pendingUnlocksFlow.value
        val updated = previous.filterNot { it.eventId == eventId }
        if (updated.size == previous.size) return
        pendingUnlocksFlow.value = updated
        prefs(context).edit()
            .putString(PENDING_UNLOCKS, serializePendingEarnedUnlocks(updated))
            .apply()
    }

    @Synchronized
    fun setTierEditingEnabled(context: Context, enabled: Boolean) {
        val previous = ensureLoaded(context)
        if (previous.tierEditingEnabled == enabled) return
        prefs(context).edit().putBoolean(TIER_EDITING_ENABLED, enabled).apply()
        current.value = previous.copy(tierEditingEnabled = enabled)
    }

    /** A null level restores automatic progression; zero displays the locked badge. */
    @Synchronized
    fun setTierOverride(context: Context, badge: BadgeDefinition, level: Int?) {
        val previous = ensureLoaded(context)
        if (!previous.tierEditingEnabled || (level != null && level !in 0..badge.milestones.size)) return

        val editor = prefs(context).edit()
        val key = tierOverrideKey(badge)
        val overrides = if (level == null) {
            editor.remove(key)
            previous.tierOverrides - badge.id
        } else {
            editor.putInt(key, level)
            previous.tierOverrides + (badge.id to level)
        }
        editor.apply()
        val next = previous.copy(tierOverrides = overrides)
        current.value = next
        enqueueUnlockLocked(
            context,
            detectManualTierUnlock(
                badge = badge,
                previousState = previous,
                nextState = next,
                selectedLevel = level,
                eventId = nextUnlockEventId.getAndIncrement(),
            ),
        )
    }

    @Synchronized
    fun recordEditorUsage(context: Context, usage: EditorTokenUsage, notify: Boolean = true) {
        val previous = ensureLoaded(context)
        val earliest = listOfNotNull(previous.editorDate.ifBlank { null }, usage.firstUseMs?.let { date(it) }).minOrNull().orEmpty()
        val next = previous.copy(editorTokens = maxOf(previous.editorTokens, usage.tokens), editorDate = earliest)
        if (next == previous) return
        prefs(context).edit().putLong("editor_tokens", next.editorTokens).putString("editor_date", earliest).apply()
        current.value = next
        if (notify) {
            enqueueUnlockLocked(
                context,
                detectEarnedUnlock(
                    badge = BadgeCatalog.RuneCompiler,
                    previousState = previous,
                    nextState = next,
                    eventId = nextUnlockEventId.getAndIncrement(),
                ),
            )
        }
    }

    @Synchronized
    fun recordLaunch(context: Context, id: String, notify: Boolean = true) {
        val previous = ensureLoaded(context)
        val next = previous.withLaunch(id, date())
        if (next == previous) return
        prefs(context).edit().putString("last_launch", id).putInt("launch_count", next.launchCount)
            .putString("launch_date", next.launchDate).apply()
        current.value = next
        if (notify) {
            enqueueUnlockLocked(
                context,
                detectEarnedUnlock(
                    badge = BadgeCatalog.StarGate,
                    previousState = previous,
                    nextState = next,
                    eventId = nextUnlockEventId.getAndIncrement(),
                ),
            )
        }
    }

    @Synchronized
    fun recordDownloads(
        context: Context,
        ids: Set<String>,
        time: Long = System.currentTimeMillis(),
        notify: Boolean = true,
    ) {
        val previous = ensureLoaded(context)
        val next = previous.withDownloads(ids, date(time))
        if (next == previous) return
        prefs(context).edit().putStringSet("workshop_ids", next.workshopIds)
            .putString("download_date", next.downloadDate).apply()
        current.value = next
        if (notify) {
            enqueueUnlockLocked(
                context,
                detectEarnedUnlock(
                    badge = BadgeCatalog.ModArchive,
                    previousState = previous,
                    nextState = next,
                    eventId = nextUnlockEventId.getAndIncrement(),
                ),
            )
        }
    }

    @Synchronized
    fun recordCrash(context: Context, notify: Boolean = true) {
        val previous = ensureLoaded(context)
        val next = previous.withCrash(date())
        if (next == previous) return
        prefs(context).edit().putString("crash_date", next.crashDate).apply()
        current.value = next
        if (notify) {
            enqueueUnlockLocked(
                context,
                detectEarnedUnlock(
                    badge = BadgeCatalog.LastEmber,
                    previousState = previous,
                    nextState = next,
                    eventId = nextUnlockEventId.getAndIncrement(),
                ),
            )
        }
    }

    @Synchronized
    fun recordPatchUpload(
        context: Context,
        contributionId: String,
        time: Long = System.currentTimeMillis(),
        notify: Boolean = true,
    ) {
        if (contributionId.isBlank()) return
        recordPatchUploads(context, setOf(contributionId), time = time, notify = notify)
    }

    @Synchronized
    fun recordPatchUploads(
        context: Context,
        ids: Set<String>,
        time: Long = System.currentTimeMillis(),
        notify: Boolean = true,
    ) {
        val cleanIds = ids.filterTo(mutableSetOf()) { it.isNotBlank() }
        if (cleanIds.isEmpty()) return
        val previous = ensureLoaded(context)
        val next = previous.withPatchUploads(cleanIds, date(time))
        if (next == previous) return
        prefs(context).edit()
            .putStringSet("patch_contribution_ids", next.patchContributionIds)
            .putString("patch_upload_date", next.patchUploadDate)
            .apply()
        current.value = next
        if (notify) {
            enqueueUnlockLocked(
                context,
                detectEarnedUnlock(
                    badge = BadgeCatalog.PatchWeaver,
                    previousState = previous,
                    nextState = next,
                    eventId = nextUnlockEventId.getAndIncrement(),
                ),
            )
        }
    }

    /** Imports local patch upload receipts accumulated before the Patch Weaver badge existed. */
    fun importPatchContributionHistory(context: Context) {
        val store = prefs(context)
        if (store.getBoolean("patch_history_imported", false)) return
        val existingKeys = AgentPatchContributionStore.allContributionKeys(context)
        if (existingKeys.isNotEmpty()) {
            recordPatchUploads(context = context, ids = existingKeys, notify = false)
        }
        store.edit().putBoolean("patch_history_imported", true).apply()
    }

    /** Awards the commemorative Dawn Pioneer badge once when running a dev test build. */
    @Synchronized
    fun recordAppVersion(
        context: Context,
        versionName: String,
        time: Long = System.currentTimeMillis(),
        notify: Boolean = true,
    ) {
        if (!isDevBuildVersion(versionName)) return
        val previous = ensureLoaded(context)
        val next = previous.withDevBuild(versionName, date(time))
        if (next == previous) return
        prefs(context).edit().putString("dev_build_date", next.devBuildDate).apply()
        current.value = next
        if (notify) {
            enqueueUnlockLocked(
                context,
                detectEarnedUnlock(
                    badge = BadgeCatalog.DawnPioneer,
                    previousState = previous,
                    nextState = next,
                    eventId = nextUnlockEventId.getAndIncrement(),
                ),
            )
        }
    }

    /** Run off the UI thread. Queued and failed records can also have an installedAt timestamp. */
    fun importDownloadHistory(context: Context) {
        val store = prefs(context)
        if (store.getBoolean("download_history_imported", false)) return
        val downloads = WorkshopDownloadTaskStore(context).list()
            .filter { it.status == WorkshopDownloadTaskStatus.Completed }
            .map { it.publishedFileId to it.updatedAtMillis }
        val installed = WorkshopMetadataStore(context).load()
            .filter { it.localJarPath.isNotBlank() || it.localJarPaths.isNotEmpty() || it.contentPath.isNotBlank() }
            .map { it.publishedFileId to it.installedAtMillis }
        val history = downloads + installed
        recordDownloads(
            context = context,
            ids = history.mapTo(mutableSetOf()) { it.first.toString() },
            time = history.map { it.second }.filter { it > 0 }.minOrNull() ?: System.currentTimeMillis(),
            notify = false,
        )
        store.edit().putBoolean("download_history_imported", true).apply()
    }
}

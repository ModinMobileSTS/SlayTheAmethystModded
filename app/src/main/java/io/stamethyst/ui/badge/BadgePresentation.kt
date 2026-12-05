package io.stamethyst.ui.badge

import android.content.Context
import android.database.sqlite.SQLiteException
import android.graphics.BitmapFactory
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.stamethyst.BuildConfig
import io.stamethyst.R
import io.stamethyst.config.RuntimePaths
import io.stamethyst.ui.aimod.EditorTokenLedger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal object BadgeAssetBitmapCache {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()

    fun peek(assetPath: String): ImageBitmap? = cache[assetPath]

    fun load(context: Context, assetPath: String): ImageBitmap? {
        cache[assetPath]?.let { return it }
        return runCatching {
            val opts = BitmapFactory.Options().apply { inScaled = false }
            context.applicationContext.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)?.asImageBitmap()
            }
        }.getOrNull()?.also { bmp ->
            cache.putIfAbsent(assetPath, bmp)
        }
    }
}

@Composable
internal fun BadgeStateSyncEffect() {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) {
        withContext(Dispatchers.IO) {
            BadgeStateStore.ensureLoaded(context)
            BadgeStateStore.recordAppVersion(context, BuildConfig.VERSION_NAME)
            try {
                BadgeStateStore.importDownloadHistory(context)
            } catch (e: IOException) {
                Log.w("BadgeHistory", "Workshop history unavailable", e)
            }
            BadgeStateStore.importPatchContributionHistory(context)
        }
    }
    LaunchedEffect(context) {
        withContext(Dispatchers.IO) {
            EditorTokenLedger.changes.collect {
                try {
                    val usage = EditorTokenLedger.acrossMods(RuntimePaths.agentConversationsRoot(context))
                    BadgeStateStore.recordEditorUsage(context, usage)
                } catch (error: IOException) {
                    Log.w("BadgeHistory", "Editor history unavailable", error)
                } catch (error: SQLiteException) {
                    Log.w("BadgeHistory", "Editor usage unavailable", error)
                }
            }
        }
    }
}

@Composable
internal fun badgeUserState(): BadgeUserState {
    BadgeStateSyncEffect()
    val state by BadgeStateStore.state.collectAsState()
    return state
}

@StringRes
internal fun BadgeTier.shortLabelResId(): Int = when (this) {
    BadgeTier.TIER_1 -> R.string.badge_tier_1_short
    BadgeTier.TIER_2 -> R.string.badge_tier_2_short
    BadgeTier.TIER_3 -> R.string.badge_tier_3_short
    BadgeTier.TIER_4 -> R.string.badge_tier_4_short
}

@Composable
internal fun BadgeDefinition.title(tier: BadgeTier?): String {
    val name = stringResource(nameResId)
    return if (tier != null && milestones.size > 1) {
        stringResource(R.string.badge_ranked_title, name, tier.romanNumeral)
    } else name
}

@Composable
internal fun badgeLevelLabel(level: Int): String =
    BadgeTier.entries.getOrNull(level - 1)?.romanNumeral
        ?: stringResource(R.string.badge_level_locked)

@Composable
internal fun BadgeDefinition.progressLabel(count: Long): String {
    val goal = milestones.firstOrNull { it > count }
    if (this == BadgeCatalog.RuneCompiler) {
        return if (goal != null) stringResource(R.string.badge_compiler_progress, count, milestoneLabel(goal))
        else stringResource(R.string.badge_compiler_max, count)
    }
    return when {
        goal == null -> stringResource(R.string.badge_max_tier, count)
        count == 0L -> stringResource(R.string.badge_locked_progress, count, goal)
        else -> stringResource(R.string.badge_next_progress, count, goal)
    }
}

internal fun BadgeDefinition.milestoneLabel(goal: Int): String = when {
    this != BadgeCatalog.RuneCompiler -> goal.toString()
    goal == 1_000_000_000 -> "1B"
    goal >= 1_000_000 -> "${goal / 1_000_000}M"
    else -> goal.toString()
}

internal fun BadgeDefinition.compactProgressLabel(count: Long): String {
    val formattedCount = if (this == BadgeCatalog.RuneCompiler) {
        String.format(Locale.US, "%,d", count)
    } else {
        count.toString()
    }
    val nextGoal = milestones.firstOrNull { it > count }
    return if (nextGoal != null) {
        "$formattedCount / ${milestoneLabel(nextGoal)}"
    } else {
        formattedCount
    }
}

internal fun BadgeDefinition.segmentedProgress(count: Long): Float {
    if (milestones.isEmpty() || count <= 0L) return 0f
    val segment = 1f / milestones.size.toFloat()
    var previous = 0L
    for ((index, goal) in milestones.withIndex()) {
        val goalLong = goal.toLong()
        if (count < goalLong) {
            val span = (goalLong - previous).coerceAtLeast(1L)
            val within = ((count - previous).coerceAtLeast(0L).toFloat() / span.toFloat()).coerceIn(0f, 1f)
            return (index * segment + within * segment).coerceIn(0f, 1f)
        }
        previous = goalLong
    }
    return 1f
}

package io.stamethyst.backend.background

import android.content.Context
import android.util.Log
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class BackgroundWorkEntry(
    val id: String,
    val title: String,
    val message: String = "",
    val progressPercent: Int? = null,
    val needsWifi: Boolean = true,
    val startedAtMs: Long = System.currentTimeMillis(),
)

internal data class BackgroundWorkNotificationSummary(
    val title: String,
    val content: String,
    val progressPercent: Int?,
)

/**
 * Active keep-alive lease held by a main-process long-running task.
 *
 * Closing the lease releases the task's claim on [LauncherBackgroundWorkService]. When the last
 * active lease closes, the service automatically releases its wake/Wi-Fi locks and stops itself.
 */
internal class BackgroundWorkLease internal constructor(
    val id: String,
    private val onUpdate: (id: String, message: String?, progressPercent: Int?) -> Unit,
    private val onClose: (id: String) -> Unit,
) : Closeable {
    private val closed = AtomicBoolean(false)

    val isClosed: Boolean
        get() = closed.get()

    fun update(message: String? = null, progressPercent: Int? = null) {
        if (!closed.get()) {
            onUpdate(id, message, progressPercent)
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            onClose(id)
        }
    }
}

/**
 * Reference-counted registry coordinating main-process background work leases with a single
 * foreground keep-alive service ([LauncherBackgroundWorkService]).
 *
 * Business coordinators (downloads, migrations, resource-pack setup, mod imports, exports, and
 * future `TaskRuntime` tasks) stay decoupled from Android `Service` mechanics and simply hold a
 * [BackgroundWorkLease] while executing.
 */
internal class LauncherBackgroundWorkRegistry private constructor(
    private val startService: (Context) -> Boolean,
    private val stopService: (Context) -> Unit,
) {
    internal interface ServiceHost {
        fun onEntriesUpdated(entries: List<BackgroundWorkEntry>)
        fun onAllEntriesReleased()
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, BackgroundWorkEntry>()
    private val mutableActiveEntries = MutableStateFlow<List<BackgroundWorkEntry>>(emptyList())
    val activeEntries: StateFlow<List<BackgroundWorkEntry>> = mutableActiveEntries.asStateFlow()

    @Volatile
    private var serviceHost: ServiceHost? = null

    @Volatile
    private var lastContext: Context? = null

    fun acquire(
        context: Context,
        title: String,
        message: String = "",
        progressPercent: Int? = null,
        needsWifi: Boolean = true,
        id: String = UUID.randomUUID().toString(),
    ): BackgroundWorkLease {
        val appContext = context.applicationContext ?: context
        val snapshot: List<BackgroundWorkEntry>
        val host: ServiceHost?
        val shouldStartService: Boolean
        synchronized(lock) {
            lastContext = appContext
            entries[id] = BackgroundWorkEntry(
                id = id,
                title = title.ifBlank { DEFAULT_TITLE },
                message = message,
                progressPercent = progressPercent?.coerceIn(0, 100),
                needsWifi = needsWifi,
            )
            snapshot = entries.values.toList()
            mutableActiveEntries.value = snapshot
            host = serviceHost
            shouldStartService = host == null
        }
        if (host != null) {
            host.onEntriesUpdated(snapshot)
        } else if (shouldStartService) {
            runCatching { startService(appContext) }
                .onFailure { Log.w(TAG, "Unable to start keep-alive service for $title", it) }
        }
        return BackgroundWorkLease(
            id = id,
            onUpdate = ::updateEntry,
            onClose = ::releaseEntry,
        )
    }

    inline fun <T> withLease(
        context: Context,
        title: String,
        message: String = "",
        progressPercent: Int? = null,
        needsWifi: Boolean = true,
        id: String = UUID.randomUUID().toString(),
        block: (BackgroundWorkLease) -> T,
    ): T {
        val lease = acquire(
            context = context,
            title = title,
            message = message,
            progressPercent = progressPercent,
            needsWifi = needsWifi,
            id = id,
        )
        return try {
            block(lease)
        } finally {
            lease.close()
        }
    }

    fun hasActiveWork(): Boolean = synchronized(lock) { entries.isNotEmpty() }

    fun snapshotEntries(): List<BackgroundWorkEntry> = synchronized(lock) { entries.values.toList() }

    /**
     * Promotes pending active work to foreground when the launcher returns to foreground after an
     * earlier Android 12+ background-start deferral.
     */
    fun onAppForegrounded(context: Context) {
        val appContext = context.applicationContext ?: context
        val needsStart = synchronized(lock) {
            lastContext = appContext
            entries.isNotEmpty() && serviceHost == null
        }
        if (needsStart) {
            runCatching { startService(appContext) }
                .onFailure { Log.w(TAG, "Unable to promote deferred background work service", it) }
        }
    }

    internal fun attachServiceHost(host: ServiceHost): List<BackgroundWorkEntry> {
        return synchronized(lock) {
            serviceHost = host
            entries.values.toList()
        }
    }

    internal fun detachServiceHost(host: ServiceHost) {
        synchronized(lock) {
            if (serviceHost === host) {
                serviceHost = null
            }
        }
    }

    private fun updateEntry(id: String, message: String?, progressPercent: Int?) {
        val snapshot: List<BackgroundWorkEntry>
        val host: ServiceHost?
        synchronized(lock) {
            val current = entries[id] ?: return
            val updated = current.copy(
                message = message ?: current.message,
                progressPercent = progressPercent?.coerceIn(0, 100) ?: current.progressPercent,
            )
            if (updated == current) return
            entries[id] = updated
            snapshot = entries.values.toList()
            mutableActiveEntries.value = snapshot
            host = serviceHost
        }
        host?.onEntriesUpdated(snapshot)
    }

    private fun releaseEntry(id: String) {
        val snapshot: List<BackgroundWorkEntry>
        val host: ServiceHost?
        val appContext: Context?
        synchronized(lock) {
            if (entries.remove(id) == null) return
            snapshot = entries.values.toList()
            mutableActiveEntries.value = snapshot
            host = serviceHost
            appContext = lastContext
        }
        if (snapshot.isEmpty()) {
            if (host != null) {
                host.onAllEntriesReleased()
            } else if (appContext != null) {
                runCatching { stopService(appContext) }
            }
        } else {
            host?.onEntriesUpdated(snapshot)
        }
    }

    companion object {
        private const val TAG = "LauncherBgWorkRegistry"
        private const val DEFAULT_TITLE = "后台任务"

        val shared: LauncherBackgroundWorkRegistry = LauncherBackgroundWorkRegistry(
            startService = { context -> LauncherBackgroundWorkService.ensureStarted(context) },
            stopService = { context -> LauncherBackgroundWorkService.stop(context) },
        )

        fun acquire(
            context: Context,
            title: String,
            message: String = "",
            progressPercent: Int? = null,
            needsWifi: Boolean = true,
            id: String = UUID.randomUUID().toString(),
        ): BackgroundWorkLease = shared.acquire(
            context = context,
            title = title,
            message = message,
            progressPercent = progressPercent,
            needsWifi = needsWifi,
            id = id,
        )

        inline fun <T> withLease(
            context: Context,
            title: String,
            message: String = "",
            progressPercent: Int? = null,
            needsWifi: Boolean = true,
            id: String = UUID.randomUUID().toString(),
            block: (BackgroundWorkLease) -> T,
        ): T = shared.withLease(
            context = context,
            title = title,
            message = message,
            progressPercent = progressPercent,
            needsWifi = needsWifi,
            id = id,
            block = block,
        )

        fun onAppForegrounded(context: Context) = shared.onAppForegrounded(context)

        internal fun summarizeNotification(entries: List<BackgroundWorkEntry>): BackgroundWorkNotificationSummary {
            if (entries.isEmpty()) {
                return BackgroundWorkNotificationSummary(
                    title = DEFAULT_TITLE,
                    content = "正在执行后台任务",
                    progressPercent = null,
                )
            }
            if (entries.size == 1) {
                val entry = entries.first()
                return BackgroundWorkNotificationSummary(
                    title = entry.title,
                    content = entry.message.ifBlank { "正在后台处理..." },
                    progressPercent = entry.progressPercent?.coerceIn(0, 100),
                )
            }
            val primary = entries.first()
            val detail = buildString {
                append(primary.title)
                primary.progressPercent?.let { append(" (${it.coerceIn(0, 100)}%)") }
                if (primary.message.isNotBlank()) {
                    append(" · ")
                    append(primary.message)
                }
            }
            return BackgroundWorkNotificationSummary(
                title = "正在进行 ${entries.size} 项后台任务",
                content = detail,
                progressPercent = null,
            )
        }

        internal fun forTest(
            startService: (Context) -> Boolean,
            stopService: (Context) -> Unit,
        ): LauncherBackgroundWorkRegistry = LauncherBackgroundWorkRegistry(
            startService = startService,
            stopService = stopService,
        )
    }
}

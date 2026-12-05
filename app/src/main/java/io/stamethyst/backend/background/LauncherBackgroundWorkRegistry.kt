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
    private val token: Long,
    private val onUpdate: (token: Long, message: String?, progressPercent: Int?) -> Unit,
    private val onClose: (token: Long) -> Unit,
) : Closeable {
    private val closed = AtomicBoolean(false)

    val isClosed: Boolean
        get() = closed.get()

    fun update(message: String? = null, progressPercent: Int? = null) {
        if (!closed.get()) {
            onUpdate(token, message, progressPercent)
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            onClose(token)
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
    private val leases = LinkedHashMap<Long, BackgroundWorkEntry>()
    private var nextLeaseToken = 1L
    private val mutableActiveEntries = MutableStateFlow<List<BackgroundWorkEntry>>(emptyList())
    val activeEntries: StateFlow<List<BackgroundWorkEntry>> = mutableActiveEntries.asStateFlow()

    @Volatile
    private var serviceHost: ServiceHost? = null

    private var startRequested: Boolean = false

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
        val token: Long
        val snapshot: List<BackgroundWorkEntry>
        val host: ServiceHost?
        val shouldStartService: Boolean
        synchronized(lock) {
            lastContext = appContext
            token = nextLeaseToken++
            leases[token] = BackgroundWorkEntry(
                id = id,
                title = title.ifBlank { DEFAULT_TITLE },
                message = message,
                progressPercent = progressPercent?.coerceIn(0, 100),
                needsWifi = needsWifi,
            )
            snapshot = snapshotEntriesLocked()
            mutableActiveEntries.value = snapshot
            host = serviceHost
            shouldStartService = host == null && !startRequested
            if (shouldStartService) {
                startRequested = true
            }
        }
        if (host != null) {
            host.onEntriesUpdated(snapshot)
        } else if (shouldStartService) {
            val started = runCatching { startService(appContext) }
                .onFailure { Log.w(TAG, "Unable to start keep-alive service for $title", it) }
                .getOrDefault(false)
            if (!started) {
                synchronized(lock) {
                    if (serviceHost == null) {
                        startRequested = false
                    }
                }
            }
        }
        return BackgroundWorkLease(
            id = id,
            token = token,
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

    fun hasActiveWork(): Boolean = synchronized(lock) { leases.isNotEmpty() }

    fun snapshotEntries(): List<BackgroundWorkEntry> = synchronized(lock) { snapshotEntriesLocked() }

    /**
     * Promotes pending active work to foreground when the launcher returns to foreground after an
     * earlier Android 12+ background-start deferral.
     */
    fun onAppForegrounded(context: Context) {
        val appContext = context.applicationContext ?: context
        val needsStart = synchronized(lock) {
            lastContext = appContext
            val shouldStart = leases.isNotEmpty() && serviceHost == null && !startRequested
            if (shouldStart) {
                startRequested = true
            }
            shouldStart
        }
        if (needsStart) {
            val started = runCatching { startService(appContext) }
                .onFailure { Log.w(TAG, "Unable to promote deferred background work service", it) }
                .getOrDefault(false)
            if (!started) {
                synchronized(lock) {
                    if (serviceHost == null) {
                        startRequested = false
                    }
                }
            }
        }
    }

    internal fun attachServiceHost(host: ServiceHost): List<BackgroundWorkEntry> {
        return synchronized(lock) {
            serviceHost = host
            startRequested = false
            snapshotEntriesLocked()
        }
    }

    internal fun detachServiceHost(host: ServiceHost) {
        synchronized(lock) {
            if (serviceHost === host) {
                serviceHost = null
            }
        }
    }

    internal fun detachServiceHostIfIdle(host: ServiceHost): Boolean {
        return synchronized(lock) {
            if (leases.isNotEmpty()) return false
            if (serviceHost === host) {
                serviceHost = null
            }
            true
        }
    }

    private fun snapshotEntriesLocked(): List<BackgroundWorkEntry> {
        if (leases.isEmpty()) return emptyList()
        val byId = LinkedHashMap<String, BackgroundWorkEntry>()
        for (entry in leases.values) {
            byId[entry.id] = entry
        }
        return byId.values.toList()
    }

    private fun updateEntry(token: Long, message: String?, progressPercent: Int?) {
        val snapshot: List<BackgroundWorkEntry>
        val host: ServiceHost?
        synchronized(lock) {
            val current = leases[token] ?: return
            val updated = current.copy(
                message = message ?: current.message,
                progressPercent = progressPercent?.coerceIn(0, 100) ?: current.progressPercent,
            )
            if (updated == current) return
            leases[token] = updated
            snapshot = snapshotEntriesLocked()
            mutableActiveEntries.value = snapshot
            host = serviceHost
        }
        host?.onEntriesUpdated(snapshot)
    }

    private fun releaseEntry(token: Long) {
        val snapshot: List<BackgroundWorkEntry>
        val host: ServiceHost?
        synchronized(lock) {
            if (leases.remove(token) == null) return
            snapshot = snapshotEntriesLocked()
            mutableActiveEntries.value = snapshot
            host = serviceHost
        }
        if (snapshot.isEmpty()) {
            // If host == null while a startForegroundService() is in flight, do NOT call
            // stopService() here: Android 8-12 requires onStartCommand() to call startForeground()
            // first, after which onStartCommand() immediately stops itself when entries are empty.
            host?.onAllEntriesReleased()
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

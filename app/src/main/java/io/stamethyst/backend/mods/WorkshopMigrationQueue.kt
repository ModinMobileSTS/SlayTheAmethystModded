package io.stamethyst.backend.mods

import android.content.Context
import android.util.Log
import io.stamethyst.backend.background.BackgroundWorkLease
import io.stamethyst.backend.background.LauncherBackgroundWorkRegistry
import io.stamethyst.backend.workshop.WorkshopService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicBoolean

internal class WorkshopMigrationQueue(
    private val scope: CoroutineScope,
    private val waitForRefreshWindow: suspend (Long) -> Unit = { delay(it) },
    private val onActiveTasksChanged: (List<Task>) -> Unit = {},
    private val migrate: suspend (WorkshopLegacyMigration.Entry, (Int?) -> Unit, () -> Unit, () -> Unit) -> Unit,
) {
    enum class Phase { Queued, Downloading, Preparing, Installing, Succeeded, Failed, Cancelled }
    data class Task(
        val entry: WorkshopLegacyMigration.Entry,
        val phase: Phase,
        val progress: Int? = null,
        val error: String? = null,
    ) {
        val cancellable: Boolean get() = phase == Phase.Queued || phase == Phase.Downloading || phase == Phase.Preparing
        val active: Boolean get() = cancellable || phase == Phase.Installing
    }

    private val lock = Any()
    private val permits = Semaphore(PARALLELISM)
    private val jobs = mutableMapOf<String, Job>()
    private val mutableTasks = MutableStateFlow<Map<String, Task>>(emptyMap())
    val tasks = mutableTasks.asStateFlow()

    private val refreshWindowOpen = AtomicBoolean()
    private val refreshRevision = MutableStateFlow(0L)
    private val refreshDeliveryLock = Mutex()
    private var acknowledgedRefreshRevision = 0L

    /** Keep the latest invalidation across collector gaps until a launcher accepts it. */
    suspend fun collectRefreshRequests(refresh: () -> Boolean) {
        refreshRevision.collect {
            refreshDeliveryLock.withLock {
                val pending = refreshRevision.value
                if (pending != acknowledgedRefreshRevision && refresh()) {
                    acknowledgedRefreshRevision = pending
                }
            }
        }
    }

    private fun scheduleRefresh() {
        if (!refreshWindowOpen.compareAndSet(false, true)) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // Anchor the window to its first success; ongoing completions cannot postpone it.
            waitForRefreshWindow(REFRESH_WINDOW_MS)
            refreshWindowOpen.set(false)
            refreshRevision.update { it + 1 }
        }
    }

    fun enqueue(entries: List<WorkshopLegacyMigration.Entry>) = synchronized(lock) {
        entries.forEach { entry ->
            if (entry.skip != null || entry.workshop == null || entry.id in jobs ||
                mutableTasks.value[entry.id]?.phase == Phase.Succeeded) return@forEach
            val id = entry.id
            set(Task(entry, Phase.Queued))
            var terminal = Task(entry, Phase.Cancelled)
            val job = scope.launch(start = CoroutineStart.LAZY) {
                permits.withPermit {
                    synchronized(lock) {
                        if (jobs[id]?.isActive != true) throw CancellationException()
                        set(Task(entry, Phase.Downloading))
                    }
                    try {
                        migrate(entry, { progress ->
                            synchronized(lock) {
                                if (jobs[id]?.isActive != true) throw CancellationException()
                                set(Task(entry, Phase.Downloading, progress))
                            }
                        }, {
                            synchronized(lock) {
                                if (jobs[id]?.isActive != true) throw CancellationException()
                                set(Task(entry, Phase.Preparing))
                            }
                        }, {
                            synchronized(lock) {
                                if (jobs[id]?.isActive != true) throw CancellationException()
                                set(Task(entry, Phase.Installing))
                            }
                        })
                        terminal = Task(entry, Phase.Succeeded)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        terminal = Task(entry, Phase.Failed, error = failure.message)
                    }
                }
            }
            jobs[id] = job
            job.invokeOnCompletion { cause ->
                val finished = if (cause is CancellationException) Task(entry, Phase.Cancelled) else terminal
                synchronized(lock) {
                    jobs.remove(id)
                    set(finished)
                }
                if (finished.phase == Phase.Succeeded) scheduleRefresh()
            }
            job.start()
        }
    }

    fun cancel(id: String) = synchronized(lock) {
        if (mutableTasks.value[id]?.cancellable == true) jobs[id]?.cancel()
    }

    private fun set(task: Task) {
        val next = mutableTasks.value + (task.entry.id to task)
        mutableTasks.value = next
        onActiveTasksChanged(next.values.filter(Task::active))
    }

    companion object {
        const val PARALLELISM = 5
        private const val REFRESH_WINDOW_MS = 200L
        private var queue: WorkshopMigrationQueue? = null

        @Synchronized
        fun activeTaskCount(): Int = queue?.tasks?.value?.values?.count(Task::active) ?: 0

        @Synchronized
        fun hasActiveTasks(): Boolean = activeTaskCount() > 0

        @Synchronized
        fun get(context: Context): WorkshopMigrationQueue {
            val app = context.applicationContext
            val service by lazy { WorkshopService(app) }
            val leaseLock = Any()
            var activeLease: BackgroundWorkLease? = null
            return queue ?: WorkshopMigrationQueue(
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                onActiveTasksChanged = { activeTasks ->
                    synchronized(leaseLock) {
                        if (activeTasks.isEmpty()) {
                            activeLease?.close()
                            activeLease = null
                        } else {
                            val lease = activeLease ?: LauncherBackgroundWorkRegistry.acquire(
                                context = app,
                                id = "workshop-legacy-migration",
                                title = "迁移创意工坊模组",
                                needsWifi = true,
                            ).also { activeLease = it }
                            val message = if (activeTasks.size == 1) {
                                activeTasks.first().entry.title.ifBlank { "正在迁移 1 个模组" }
                            } else {
                                "剩余 ${activeTasks.size} 个模组迁移中"
                            }
                            val progress = if (activeTasks.size == 1) activeTasks.first().progress else null
                            lease.update(message = message, progressPercent = progress)
                        }
                    }
                },
            ) { entry, progress, prepare, commit ->
                try {
                    WorkshopLegacyMigration.migrate(app, service, entry, progress, prepare, commit)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w("WorkshopMigration", "Migration failed for ${entry.workshop}", failure)
                    throw failure
                }
            }.also { queue = it }
        }
    }
}

package io.stamethyst.backend.steam

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.stamethyst.R
import io.stamethyst.backend.background.LauncherBackgroundWorkRegistry
import io.stamethyst.backend.launch.MtsClasspathWarmupCoordinator
import io.stamethyst.backend.launch.MtsStartupCacheCoordinator
import io.stamethyst.config.RuntimePaths
import io.stamethyst.ui.UiText
import io.stamethyst.ui.preferences.LauncherPreferences
import io.stamethyst.ui.settings.files.QuickStartSteamImport
import io.stamethyst.ui.settings.files.StsJarImportLogStore
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class GameJarDownloadMode {
    ANONYMOUS,
    AUTHENTICATED,
}

enum class GameJarDownloadStatus {
    IDLE,
    CONNECTING,
    RESOLVING,
    DOWNLOADING,
    PAUSED,
    IMPORTING,
    FAILED,
}

data class GameJarTransferRateSample(
    val networkBytesPerSecond: Long?,
    val diskBytesPerSecond: Long?,
)

data class GameJarTransferTrace(
    val samples: List<GameJarTransferRateSample> = emptyList(),
    val peakNetworkBytesPerSecond: Long? = null,
    val progressBytesPerSecond: Long? = null,
    val revision: Int = 0,
)

data class GameJarDownloadSnapshot(
    val status: GameJarDownloadStatus = GameJarDownloadStatus.IDLE,
    val mode: GameJarDownloadMode = GameJarDownloadMode.ANONYMOUS,
    val progressPercent: Int? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long? = null,
    val receivedBytes: Long? = null,
    val diskWriteBytes: Long? = null,
    val writeProgressBytes: Long? = null,
    val importProgressPercent: Int? = null,
    val completedChunks: Int? = null,
    val totalChunks: Int? = null,
    val depotId: UInt? = null,
    val statusMessage: UiText? = null,
    val errorMessage: UiText? = null,
    val errorClass: String = "",
    val requiresSteamLogin: Boolean = false,
    val wattAccelerationEnabled: Boolean = true,
    val accelerationSwitchEnabled: Boolean = true,
    val logFilePath: String? = null,
    val trace: GameJarTransferTrace = GameJarTransferTrace(),
) {
    val isActive: Boolean
        get() = status == GameJarDownloadStatus.CONNECTING ||
            status == GameJarDownloadStatus.RESOLVING ||
            status == GameJarDownloadStatus.DOWNLOADING ||
            status == GameJarDownloadStatus.PAUSED ||
            status == GameJarDownloadStatus.IMPORTING

    val isPaused: Boolean
        get() = status == GameJarDownloadStatus.PAUSED

    val isFailed: Boolean
        get() = status == GameJarDownloadStatus.FAILED

    val isActiveOrFailed: Boolean
        get() = isActive || isFailed

    val canPauseOrResume: Boolean
        get() = status == GameJarDownloadStatus.CONNECTING ||
            status == GameJarDownloadStatus.RESOLVING ||
            status == GameJarDownloadStatus.DOWNLOADING ||
            status == GameJarDownloadStatus.PAUSED
}

sealed interface GameJarDownloadEvent {
    data class Completed(
        val mode: GameJarDownloadMode,
        val warmupWarning: String? = null,
    ) : GameJarDownloadEvent

    data class Failed(
        val message: UiText,
        val requiresSteamLogin: Boolean,
    ) : GameJarDownloadEvent
}

internal class GameJarTransferSampler {
    private data class Baseline(
        val atMs: Long,
        val rx: Long?,
        val disk: Long?,
        val done: Long,
        val trace: GameJarTransferTrace,
    )

    private var baseline: Baseline? = null

    fun reset() {
        baseline = null
    }

    fun currentTrace(): GameJarTransferTrace = baseline?.trace ?: GameJarTransferTrace()

    fun sample(snapshot: GameJarDownloadSnapshot, nowMs: Long): GameJarTransferTrace {
        if (snapshot.status != GameJarDownloadStatus.DOWNLOADING) {
            return baseline?.trace ?: snapshot.trace
        }
        val rx = snapshot.receivedBytes
        val disk = snapshot.diskWriteBytes
        val done = snapshot.downloadedBytes
        val prev = baseline
        if (prev == null ||
            nowMs < prev.atMs ||
            done < prev.done ||
            (rx != null && prev.rx != null && rx < prev.rx) ||
            (disk != null && prev.disk != null && disk < prev.disk)
        ) {
            baseline = Baseline(nowMs, rx, disk, done, GameJarTransferTrace())
            return GameJarTransferTrace()
        }
        val elapsed = nowMs - prev.atMs
        if (elapsed < 1000L) {
            return prev.trace
        }
        fun rate(current: Long?, previous: Long?): Long? {
            if (current == null || previous == null) return null
            return ((current - previous).toDouble() * 1000.0 / elapsed).toLong().coerceAtLeast(0L)
        }
        val sample = GameJarTransferRateSample(
            networkBytesPerSecond = rate(rx, prev.rx),
            diskBytesPerSecond = rate(disk, prev.disk),
        )
        val peak = sample.networkBytesPerSecond?.let {
            maxOf(it, prev.trace.peakNetworkBytesPerSecond ?: 0L)
        } ?: prev.trace.peakNetworkBytesPerSecond
        val nextTrace = GameJarTransferTrace(
            samples = prev.trace.samples.takeLast(35) + sample,
            peakNetworkBytesPerSecond = peak,
            progressBytesPerSecond = rate(done, prev.done),
            revision = prev.trace.revision + 1,
        )
        baseline = Baseline(nowMs, rx, disk, done, nextTrace)
        return nextTrace
    }
}

object GameJarDownloadCoordinator {
    private const val TAG = "GameJarDownload"
    private const val SAMPLE_INTERVAL_MS = 1_000L

    private class PauseGate {
        private val lock = Object()
        @Volatile
        private var paused = false

        fun pause() {
            synchronized(lock) {
                paused = true
            }
        }

        fun resume() {
            synchronized(lock) {
                paused = false
                lock.notifyAll()
            }
        }

        fun awaitIfPaused() {
            synchronized(lock) {
                while (paused) {
                    if (Thread.currentThread().isInterrupted) {
                        throw CancellationException("Game jar download interrupted while paused")
                    }
                    try {
                        lock.wait(250L)
                    } catch (error: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw CancellationException("Game jar download interrupted while paused")
                    }
                }
            }
        }
    }

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "STS-GameJarBackgroundDownload").apply { isDaemon = true }
    }
    private val sampler = GameJarTransferSampler()
    private val _state = MutableStateFlow(GameJarDownloadSnapshot())
    val state: StateFlow<GameJarDownloadSnapshot> = _state.asStateFlow()

    private val _events = MutableSharedFlow<GameJarDownloadEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<GameJarDownloadEvent> = _events.asSharedFlow()

    @Volatile
    private var generation = 0
    private var activeTask: Future<*>? = null
    private var activePauseGate: PauseGate? = null
    private var samplerJob: Job? = null
    private var lastActiveStatusBeforePause: GameJarDownloadStatus = GameJarDownloadStatus.DOWNLOADING

    fun syncPreferences(context: Context) {
        val appContext = context.applicationContext
        val accelEnabled = LauncherPreferences.isWorkshopWattAccelerationEnabled(appContext)
        _state.update { current ->
            if (current.wattAccelerationEnabled == accelEnabled) {
                current
            } else {
                current.copy(wattAccelerationEnabled = accelEnabled)
            }
        }
    }

    fun startDownload(
        context: Context,
        mode: GameJarDownloadMode,
        keepAccelerationSwitchDisabled: Boolean = false,
    ) {
        val appContext = context.applicationContext
        val accelEnabled = LauncherPreferences.isWorkshopWattAccelerationEnabled(appContext)
        val newGeneration: Int
        val pauseGate = PauseGate()
        synchronized(lock) {
            generation += 1
            newGeneration = generation
            activePauseGate?.resume()
            activePauseGate = pauseGate
            activeTask?.cancel(true)
            sampler.reset()
            lastActiveStatusBeforePause = GameJarDownloadStatus.CONNECTING
            _state.value = GameJarDownloadSnapshot(
                status = GameJarDownloadStatus.CONNECTING,
                mode = mode,
                progressPercent = null,
                downloadedBytes = 0L,
                totalBytes = null,
                receivedBytes = null,
                diskWriteBytes = null,
                writeProgressBytes = null,
                completedChunks = null,
                totalChunks = null,
                depotId = null,
                statusMessage = UiText.StringResource(R.string.quick_start_steam_download_connecting),
                errorMessage = null,
                errorClass = "",
                requiresSteamLogin = false,
                wattAccelerationEnabled = accelEnabled,
                accelerationSwitchEnabled = !keepAccelerationSwitchDisabled,
                logFilePath = null,
                trace = GameJarTransferTrace(),
            )
            ensureSamplerLoopLocked()
            activeTask = executor.submit {
                runDownloadTask(
                    appContext = appContext,
                    taskGeneration = newGeneration,
                    mode = mode,
                    pauseGate = pauseGate,
                    keepAccelerationSwitchDisabled = keepAccelerationSwitchDisabled,
                )
            }
        }
    }

    fun pause() {
        synchronized(lock) {
            val current = _state.value
            if (!current.canPauseOrResume || current.isPaused) return
            lastActiveStatusBeforePause = current.status
            activePauseGate?.pause()
            _state.update {
                it.copy(
                    status = GameJarDownloadStatus.PAUSED,
                    statusMessage = UiText.StringResource(R.string.quick_start_steam_download_paused),
                )
            }
        }
    }

    fun resume() {
        synchronized(lock) {
            val current = _state.value
            if (!current.isPaused) return
            val restoredStatus = lastActiveStatusBeforePause
                .takeUnless { it == GameJarDownloadStatus.PAUSED || it == GameJarDownloadStatus.IDLE }
                ?: GameJarDownloadStatus.DOWNLOADING
            activePauseGate?.resume()
            _state.update {
                it.copy(
                    status = restoredStatus,
                    statusMessage = when (restoredStatus) {
                        GameJarDownloadStatus.CONNECTING ->
                            UiText.StringResource(R.string.quick_start_steam_download_connecting)
                        GameJarDownloadStatus.RESOLVING ->
                            UiText.StringResource(R.string.quick_start_steam_download_resolving)
                        else -> UiText.StringResource(R.string.workshop_download_task_message_downloading)
                    },
                )
            }
        }
    }

    fun retry(context: Context) {
        val current = _state.value
        if (current.isActive) return
        startDownload(context, current.mode)
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val accelEnabled = LauncherPreferences.isWorkshopWattAccelerationEnabled(appContext)
        synchronized(lock) {
            generation += 1
            activePauseGate?.resume()
            activePauseGate = null
            activeTask?.cancel(true)
            activeTask = null
            sampler.reset()
            stopSamplerLoopLocked()
            _state.value = GameJarDownloadSnapshot(
                status = GameJarDownloadStatus.IDLE,
                wattAccelerationEnabled = accelEnabled,
            )
        }
        executor.execute {
            runCatching { SteamStsJarDownloadService.clearQuickStartSteamCache(appContext) }
        }
    }

    fun dismissFailure(context: Context) {
        val appContext = context.applicationContext
        val accelEnabled = LauncherPreferences.isWorkshopWattAccelerationEnabled(appContext)
        synchronized(lock) {
            if (_state.value.status != GameJarDownloadStatus.FAILED) return
            sampler.reset()
            _state.value = GameJarDownloadSnapshot(
                status = GameJarDownloadStatus.IDLE,
                wattAccelerationEnabled = accelEnabled,
            )
        }
    }

    fun setWattAccelerationEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        LauncherPreferences.setWorkshopWattAccelerationEnabled(appContext, enabled)
        val current = _state.value
        if (current.isActive && current.status != GameJarDownloadStatus.IMPORTING) {
            startDownload(
                context = appContext,
                mode = current.mode,
                keepAccelerationSwitchDisabled = true,
            )
        } else {
            _state.update { it.copy(wattAccelerationEnabled = enabled) }
        }
    }

    fun markInstalledExternally(context: Context) {
        val appContext = context.applicationContext
        val accelEnabled = LauncherPreferences.isWorkshopWattAccelerationEnabled(appContext)
        synchronized(lock) {
            if (_state.value.status == GameJarDownloadStatus.IDLE) return
            generation += 1
            activePauseGate?.resume()
            activePauseGate = null
            activeTask?.cancel(true)
            activeTask = null
            sampler.reset()
            stopSamplerLoopLocked()
            _state.value = GameJarDownloadSnapshot(
                status = GameJarDownloadStatus.IDLE,
                wattAccelerationEnabled = accelEnabled,
            )
        }
    }

    private fun ensureSamplerLoopLocked() {
        if (samplerJob?.isActive == true) return
        samplerJob = scope.launch {
            while (true) {
                delay(SAMPLE_INTERVAL_MS)
                val current = _state.value
                if (!current.isActive) break
                val nextTrace = synchronized(lock) {
                    sampler.sample(_state.value, SystemClock.elapsedRealtime())
                }
                if (nextTrace != current.trace) {
                    _state.update { snapshot ->
                        if (snapshot.isActive) snapshot.copy(trace = nextTrace) else snapshot
                    }
                }
            }
        }
    }

    private fun stopSamplerLoopLocked() {
        samplerJob?.cancel()
        samplerJob = null
    }

    private fun isCancelled(taskGeneration: Int): Boolean =
        taskGeneration != generation || Thread.currentThread().isInterrupted

    private fun throwIfCancelled(taskGeneration: Int) {
        if (isCancelled(taskGeneration)) {
            throw CancellationException("Game jar background download cancelled")
        }
    }

    private fun runDownloadTask(
        appContext: Context,
        taskGeneration: Int,
        mode: GameJarDownloadMode,
        pauseGate: PauseGate,
        keepAccelerationSwitchDisabled: Boolean,
    ) {
        val importLog = runCatching { StsJarImportLogStore.create(appContext) }.getOrNull()
        val backgroundLease = LauncherBackgroundWorkRegistry.acquire(
            context = appContext,
            id = "game-jar-download",
            title = "下载游戏本体",
            message = runCatching { appContext.getString(R.string.quick_start_steam_download_connecting) }
                .getOrDefault("正在连接 Steam..."),
            needsWifi = true,
        )
        StsJarImportLogStore.append(
            importLog,
            "start type=background_game_jar mode=$mode generation=$taskGeneration thread=${Thread.currentThread().name}"
        )
        if (importLog != null) {
            synchronized(lock) {
                if (taskGeneration == generation) {
                    _state.update { it.copy(logFilePath = importLog.absolutePath) }
                }
            }
        }
        var downloadedJarForDiag: File? = null
        try {
            val downloadService = SteamStsJarDownloadService(appContext)
            val progressHandler: (SteamStsJarDownloadProgress) -> Unit = { progress ->
                synchronized(lock) {
                    if (taskGeneration == generation) {
                        val mappedStatus = when (progress.phase) {
                            SteamStsJarDownloadPhase.CONNECTING -> GameJarDownloadStatus.CONNECTING
                            SteamStsJarDownloadPhase.RESOLVING -> GameJarDownloadStatus.RESOLVING
                            SteamStsJarDownloadPhase.DOWNLOADING -> GameJarDownloadStatus.DOWNLOADING
                        }
                        if (_state.value.status != GameJarDownloadStatus.PAUSED) {
                            lastActiveStatusBeforePause = mappedStatus
                        }
                        val nextStatus = if (_state.value.status == GameJarDownloadStatus.PAUSED) {
                            GameJarDownloadStatus.PAUSED
                        } else {
                            mappedStatus
                        }
                        val statusMsg = when (nextStatus) {
                            GameJarDownloadStatus.PAUSED ->
                                UiText.StringResource(R.string.quick_start_steam_download_paused)
                            GameJarDownloadStatus.CONNECTING ->
                                UiText.StringResource(R.string.quick_start_steam_download_connecting)
                            GameJarDownloadStatus.RESOLVING ->
                                UiText.StringResource(R.string.quick_start_steam_download_resolving)
                            else -> UiText.StringResource(R.string.workshop_download_task_message_downloading)
                        }
                        _state.update { current ->
                            current.copy(
                                status = nextStatus,
                                progressPercent = progress.progressPercent,
                                downloadedBytes = progress.downloadedBytes,
                                totalBytes = progress.totalBytes ?: current.totalBytes,
                                receivedBytes = progress.receivedBytes ?: current.receivedBytes,
                                diskWriteBytes = progress.diskWriteBytes ?: current.diskWriteBytes,
                                writeProgressBytes = progress.writeProgressBytes ?: current.writeProgressBytes,
                                completedChunks = progress.completedChunks ?: current.completedChunks,
                                totalChunks = progress.totalChunks ?: current.totalChunks,
                                depotId = progress.depotId ?: current.depotId,
                                statusMessage = statusMsg,
                                accelerationSwitchEnabled = if (keepAccelerationSwitchDisabled &&
                                    progress.phase == SteamStsJarDownloadPhase.DOWNLOADING
                                ) {
                                    true
                                } else {
                                    current.accelerationSwitchEnabled
                                },
                            )
                        }
                        val notifMessage = when (nextStatus) {
                            GameJarDownloadStatus.PAUSED -> "下载已暂停"
                            GameJarDownloadStatus.CONNECTING -> "正在连接 Steam"
                            GameJarDownloadStatus.RESOLVING -> "正在解析下载信息"
                            else -> "正在下载游戏本体"
                        }
                        backgroundLease.update(
                            message = notifMessage,
                            progressPercent = progress.progressPercent,
                        )
                    }
                }
            }
            val waitHandler: suspend () -> Unit = {
                throwIfCancelled(taskGeneration)
                pauseGate.awaitIfPaused()
                throwIfCancelled(taskGeneration)
            }
            var effectiveMode = mode
            val downloadedJar = when (mode) {
                GameJarDownloadMode.AUTHENTICATED -> downloadService.downloadDesktopJar(
                    onProgress = progressHandler,
                    waitIfPaused = waitHandler,
                    onFallbackToAnonymousDueToUnowned = {
                        effectiveMode = GameJarDownloadMode.ANONYMOUS
                        StsJarImportLogStore.append(
                            importLog,
                            "ownership=not_owned fallback=anonymous generation=$taskGeneration"
                        )
                        synchronized(lock) {
                            if (taskGeneration == generation) {
                                _state.update { it.copy(mode = GameJarDownloadMode.ANONYMOUS) }
                            }
                        }
                    },
                )
                GameJarDownloadMode.ANONYMOUS -> downloadService.downloadDesktopJarWithoutAuth(
                    onProgress = progressHandler,
                    waitIfPaused = waitHandler,
                )
            }
            downloadedJarForDiag = downloadedJar
            StsJarImportLogStore.append(
                importLog,
                "download_complete path=${downloadedJar.absolutePath} size=${downloadedJar.length()} generation=$taskGeneration"
            )
            throwIfCancelled(taskGeneration)
            synchronized(lock) {
                if (taskGeneration == generation) {
                    _state.update { current ->
                        val finalTotal = current.totalBytes ?: downloadedJar.length()
                        current.copy(
                            status = GameJarDownloadStatus.IMPORTING,
                            progressPercent = 100,
                            downloadedBytes = finalTotal,
                            totalBytes = finalTotal,
                            writeProgressBytes = finalTotal,
                            importProgressPercent = 5,
                            statusMessage = UiText.StringResource(R.string.quick_start_steam_importing_jar),
                            accelerationSwitchEnabled = false,
                        )
                    }
                }
            }
            backgroundLease.update(message = "正在导入游戏本体", progressPercent = 5)
            val sourceCleaned = QuickStartSteamImport.importDownloadedJar(
                context = appContext,
                source = downloadedJar,
            )
            StsJarImportLogStore.append(
                importLog,
                "import=success target=${RuntimePaths.importedStsJar(appContext).absolutePath} cleanup=$sourceCleaned"
            )
            synchronized(lock) {
                if (taskGeneration == generation) {
                    _state.update { it.copy(importProgressPercent = 12) }
                }
            }
            MtsStartupCacheCoordinator.invalidate(appContext)
            val warmupWarning = runCatching {
                MtsClasspathWarmupCoordinator.prewarmIfReady(appContext) { percent, message ->
                    val mapped = (12 + (percent.coerceIn(0, 100) * 88) / 100).coerceIn(12, 100)
                    synchronized(lock) {
                        if (taskGeneration == generation) {
                            _state.update { current ->
                                current.copy(
                                    importProgressPercent = maxOf(current.importProgressPercent ?: 12, mapped),
                                    statusMessage = UiText.DynamicString(message),
                                )
                            }
                        }
                    }
                    backgroundLease.update(message = message, progressPercent = mapped)
                }
                null
            }.getOrElse { error ->
                appContext.getString(
                    R.string.sts_jar_import_prewarm_failed,
                    error.message?.takeIf(String::isNotBlank) ?: error.javaClass.simpleName,
                )
            }

            synchronized(lock) {
                if (taskGeneration == generation) {
                    activeTask = null
                    activePauseGate = null
                    sampler.reset()
                    stopSamplerLoopLocked()
                    _state.value = GameJarDownloadSnapshot(
                        status = GameJarDownloadStatus.IDLE,
                        wattAccelerationEnabled = LauncherPreferences.isWorkshopWattAccelerationEnabled(appContext),
                    )
                } else {
                    return
                }
            }
            _events.tryEmit(GameJarDownloadEvent.Completed(mode = effectiveMode, warmupWarning = warmupWarning))
        } catch (error: Throwable) {
            StsJarImportLogStore.append(
                importLog,
                "failure ${error.javaClass.name}: ${error.message} file=${downloadedJarForDiag?.absolutePath.orEmpty()} generation=$taskGeneration"
            )
            StsJarImportLogStore.append(importLog, error.stackTraceToString())
            if (isCancelled(taskGeneration) || error is CancellationException) {
                runCatching { SteamStsJarDownloadService.clearQuickStartSteamCache(appContext) }
                return
            }
            Log.w(TAG, "Background game jar download failed", error)
            val anonymousRequiresLogin = _state.value.mode == GameJarDownloadMode.ANONYMOUS &&
                error.hasCause<SteamAnonymousDepotAccessException>()
            val detail = error.message?.trim()?.takeIf(String::isNotEmpty) ?: error.javaClass.simpleName
            val failureText = if (anonymousRequiresLogin) {
                UiText.StringResource(R.string.quick_start_auto_import_requires_login, detail)
            } else {
                UiText.StringResource(R.string.quick_start_steam_download_failed, detail)
            }
            synchronized(lock) {
                if (taskGeneration != generation) return
                activeTask = null
                activePauseGate = null
                stopSamplerLoopLocked()
                _state.update { current ->
                    current.copy(
                        status = GameJarDownloadStatus.FAILED,
                        errorMessage = failureText,
                        errorClass = error.javaClass.simpleName,
                        requiresSteamLogin = anonymousRequiresLogin,
                        accelerationSwitchEnabled = true,
                    )
                }
            }
            _events.tryEmit(
                GameJarDownloadEvent.Failed(
                    message = failureText,
                    requiresSteamLogin = anonymousRequiresLogin,
                )
            )
        } finally {
            backgroundLease.close()
        }
    }

    private inline fun <reified T : Throwable> Throwable.hasCause(): Boolean {
        return generateSequence(this) { current -> current.cause?.takeUnless { it === current } }
            .any { it is T }
    }
}

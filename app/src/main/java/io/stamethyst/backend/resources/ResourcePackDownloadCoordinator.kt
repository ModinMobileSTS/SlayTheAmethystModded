package io.stamethyst.backend.resources

import android.content.Context
import io.stamethyst.R
import io.stamethyst.backend.background.LauncherBackgroundWorkRegistry
import io.stamethyst.backend.launch.StartupProgressCallback
import io.stamethyst.backend.launch.progressText
import io.stamethyst.backend.update.GithubMirrorFallback
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal sealed interface ResourcePackPreparationState {
    data class Preparing(
        val percent: Int,
        val message: String,
    ) : ResourcePackPreparationState

    data object Ready : ResourcePackPreparationState

    data class Failed(
        val summary: String,
    ) : ResourcePackPreparationState
}

/**
 * Process-scoped coordinator for downloading and unpacking the external resource pack.
 *
 * Keeping execution outside Compose's `LaunchedEffect` prevents Activity configuration changes
 * (rotation, fold/unfold, theme switches) from cancelling in-flight downloads, and acquiring a
 * [LauncherBackgroundWorkRegistry] lease keeps the process alive when backgrounded.
 */
internal object ResourcePackDownloadCoordinator {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val generationCounter = AtomicLong(0L)

    private val _state = MutableStateFlow<ResourcePackPreparationState>(
        ResourcePackPreparationState.Preparing(percent = 0, message = ""),
    )
    val state: StateFlow<ResourcePackPreparationState> = _state.asStateFlow()

    private val _slowDownloadSwitch = MutableStateFlow<ResourcePackSlowDownloadMirrorSwitch?>(null)
    val slowDownloadSwitch: StateFlow<ResourcePackSlowDownloadMirrorSwitch?> = _slowDownloadSwitch.asStateFlow()

    private var activeJob: Job? = null
    private var activeForceReinstall: Boolean = false
    private var activeController: ResourcePackDownloadMirrorSwitchController? = null

    fun syncInitialState(context: Context, forceReinstall: Boolean): ResourcePackPreparationState {
        val appContext = context.applicationContext ?: context
        synchronized(lock) {
            if (activeJob?.isActive == true) {
                return _state.value
            }
            val next = if (!forceReinstall && ResourcePackStore.isQuickStartReady(appContext)) {
                ResourcePackPreparationState.Ready
            } else {
                ResourcePackPreparationState.Preparing(
                    percent = 0,
                    message = appContext.progressText(R.string.startup_progress_checking_external_resources),
                )
            }
            _state.value = next
            return next
        }
    }

    fun ensureStarted(context: Context, forceReinstall: Boolean = false) {
        val appContext = context.applicationContext ?: context
        synchronized(lock) {
            if (activeJob?.isActive == true) {
                if (!forceReinstall || activeForceReinstall) return
            }
            if (!forceReinstall && ResourcePackStore.isQuickStartReady(appContext)) {
                _slowDownloadSwitch.value = null
                _state.value = ResourcePackPreparationState.Ready
                return
            }
            startLocked(appContext, forceReinstall)
        }
    }

    fun restart(context: Context, forceReinstall: Boolean = false) {
        val appContext = context.applicationContext ?: context
        synchronized(lock) {
            startLocked(appContext, forceReinstall)
        }
    }

    fun requestSwitchToNextMirror() {
        val controller = synchronized(lock) { activeController }
        controller?.requestSwitchToNextMirror()
    }

    private fun startLocked(appContext: Context, forceReinstall: Boolean) {
        activeController?.cancel()
        activeJob?.cancel()
        val generation = generationCounter.incrementAndGet()
        val controller = ResourcePackDownloadMirrorSwitchController()
        controller.addSlowDownloadListener { prompt ->
            if (generationCounter.get() == generation) {
                _slowDownloadSwitch.value = prompt
            }
        }
        activeController = controller
        activeForceReinstall = forceReinstall
        _slowDownloadSwitch.value = null
        val initialMessage = appContext.progressText(R.string.startup_progress_checking_external_resources)
        _state.value = ResourcePackPreparationState.Preparing(
            percent = 0,
            message = initialMessage,
        )
        activeJob = scope.launch {
            val lease = LauncherBackgroundWorkRegistry.acquire(
                context = appContext,
                id = "external-resource-pack",
                title = "下载基础资源包",
                message = initialMessage,
                progressPercent = 0,
                needsWifi = true,
            )
            try {
                ExternalResourcePackService.ensureAvailable(
                    context = appContext,
                    progressCallback = StartupProgressCallback { percent, message ->
                        if (generationCounter.get() != generation) return@StartupProgressCallback
                        val clamped = percent.coerceIn(0, 100)
                        _state.value = ResourcePackPreparationState.Preparing(
                            percent = clamped,
                            message = message,
                        )
                        lease.update(message = message, progressPercent = clamped)
                    },
                    mirrorSwitchController = controller,
                    forceReinstall = forceReinstall,
                )
                if (generationCounter.get() == generation) {
                    controller.clearSlowDownloadPrompt()
                    _slowDownloadSwitch.value = null
                    _state.value = ResourcePackPreparationState.Ready
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (generationCounter.get() == generation) {
                    controller.clearSlowDownloadPrompt()
                    _slowDownloadSwitch.value = null
                    _state.value = ResourcePackPreparationState.Failed(
                        summary = GithubMirrorFallback.summarize(error)
                            .ifBlank { error.javaClass.simpleName },
                    )
                }
            } finally {
                synchronized(lock) {
                    if (activeController === controller) {
                        activeController = null
                        activeForceReinstall = false
                    }
                }
                lease.close()
            }
        }
    }
}

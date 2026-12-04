package io.stamethyst

import android.media.AudioManager
import android.os.Handler
import android.os.FileObserver
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.Toast
import androidx.lifecycle.ViewModelProvider
import io.stamethyst.backend.audio.ForegroundAudioPolicy
import io.stamethyst.performance.PerformanceOverlayView
import io.stamethyst.backend.audio.ForegroundAudioHealthMonitor
import io.stamethyst.backend.diag.MemoryDiagnosticsLogger
import io.stamethyst.backend.diag.WebViewDiagnosticsLogStore
import io.stamethyst.backend.easytier.EasyTierInGameSessionState
import io.stamethyst.backend.easytier.EasyTierInGameStatusReporter
import io.stamethyst.backend.launch.progressText
import io.stamethyst.backend.crash.LatestLogCrashDetector
import io.stamethyst.ui.badge.BadgeGameReadyReceiver
import java.util.UUID
import io.stamethyst.backend.launch.BackExitNotice
import io.stamethyst.backend.launch.ExpectedGameExitNotice
import io.stamethyst.backend.launch.ExpectedGameExitReturnPolicy
import io.stamethyst.backend.launch.UserExitProcessFallback
import io.stamethyst.backend.render.AndroidGameModeSupport
import io.stamethyst.backend.render.DisplayConfigSync
import io.stamethyst.backend.render.GameWindowVisibilityPolicy
import io.stamethyst.backend.launch.JvmLaunchController
import io.stamethyst.backend.launch.LaunchPreparationFailureMessageResolver
import io.stamethyst.backend.launch.LauncherReturnCoordinator
import io.stamethyst.backend.launch.StsLaunchSpec
import io.stamethyst.backend.render.RendererBackend
import io.stamethyst.backend.runtime.RuntimePackInstaller
import io.stamethyst.backend.steamcloud.SteamAchievementSyncService
import io.stamethyst.backend.steamcloud.AchievementSyncLogStore
import io.stamethyst.backend.steamcloud.SteamCloudAuthStore
import io.stamethyst.backend.steamcloud.SteamFriendsSyncService
import io.stamethyst.backend.steamcloud.SteamGamePresenceService
import io.stamethyst.backend.steamcloud.SteamUserStatsIpcStore
import io.stamethyst.backend.steamcloud.SteamUserStatsSyncService
import io.stamethyst.backend.steamcloud.shouldAutoSyncRuntimeAchievementRequest
import io.stamethyst.config.BackBehavior
import io.stamethyst.config.BootOverlayStyle
import io.stamethyst.config.LauncherConfig
import io.stamethyst.config.RuntimePaths
import io.stamethyst.config.SpecialKeyInputMode
import io.stamethyst.input.GameInputHandler
import io.stamethyst.input.SystemKeyboardPreviewRequest
import io.stamethyst.ui.LauncherTransientNoticeBus
import io.stamethyst.ui.main.MainScreenViewModel
import net.kdt.pojavlaunch.LwjglGlfwKeycode
import org.lwjgl.glfw.CallbackBridge
import java.io.File
import kotlin.math.roundToInt

internal class GameSessionCoordinator(
    private val activity: StsGameActivity,
    private val config: GameSessionConfig,
    private val renderSurfaceManager: RenderSurfaceManager,
    private val inputHandler: GameInputHandler,
    private val onRuntimeReady: () -> Unit,
    private val onJvmLaunchFinished: () -> Unit
) {
    companion object {
        private const val BACK_FORCE_RESTART_DELAY_MS = 120L
        private const val BACK_FORCE_KILL_FALLBACK_MS = 1500L
        private const val BACK_EXIT_CONFIRMATION_WINDOW_MS = 2000L
        private const val CRASH_LAUNCHER_RESTART_DELAY_MS = 320L
        private const val REQUEST_CHANGE_SETTLE_MS = 40L
        private const val REQUEST_FOREGROUND_FALLBACK_POLL_MS = 1000L
        private const val REQUEST_BACKGROUND_FALLBACK_POLL_MS = 2000L
        private const val EXPECTED_GAME_EXIT_PROCESS_KILL_DELAY_MS = 1500L
        private const val EXPECTED_GAME_EXIT_LAUNCHER_RESTART_DELAY_MS = 180L
        private const val LANDSCAPE_WAIT_TIMEOUT_MS = 4000L

        internal fun shouldAttemptPostBootSurfaceSoftRefresh(
            useTextureViewSurface: Boolean,
            rendererBackend: RendererBackend
        ): Boolean {
            // MobileGlues can crash in the device EGL dispatcher when this refresh destroys a
            // SurfaceView and the native bridge temporarily falls back to a PBuffer.
            return !useTextureViewSurface &&
                rendererBackend != RendererBackend.OPENGL_ES_MOBILEGLUES
        }
    }

    @Volatile
    private var backExitRequested = false

    @Volatile
    private var backExitHardRestartTriggered = false

    @Volatile
    private var backExitLauncherShown = false

    private var backExitConfirmationDeadlineMs = 0L

    @Volatile
    private var crashReturnTriggered = false

    @Volatile
    private var expectedGameExitReturnTriggered = false

    @Volatile
    private var activityResumed = false

    @Volatile
    private var activityStopped = false

    @Volatile
    private var userLeaveHintReceived = false

    private var waitingLandscapeSinceMs = -1L
    private var lastJvmLaunchGateLogAtMs = -1L
    private var jvmLaunchStartedWallTimeMs = 0L
    private var startCheckPosted = false
    private var lastKeyboardRequestPayload = ""
    private var lastLanGameStateRequestPayload = ""
    private var lastFilePickerRequestPayload = ""
    private var lastRescueToastRequestPayload = ""
    private var requestPollingStarted = false
    private var requestPollingInitialized = false
    private var lastAchievementRequestKey = ""
    private var lastInvalidAchievementPayload = ""
    private var lastSteamAvatarRequestPayload = ""
    private var lastSteamUserStatsRequestPayload = ""
    private var rescueToastShown = false
    @Volatile
    private var destroyed = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val requestFileReader = RuntimeRequestFileReader()
    private val pendingRequestFileNames = mutableSetOf<String>()
    private val watchedRequestFileNames by lazy {
        setOf(
            RuntimePaths.inGameKeyboardRequestFile(activity).name,
            RuntimePaths.inGameLanGameStateRequestFile(activity).name,
            RuntimePaths.inGameFilePickerRequestFile(activity).name,
            RuntimePaths.runtimeRescueToastRequestFile(activity).name,
            RuntimePaths.achievementRequestFile(activity).name,
            RuntimePaths.harnessExitRequestFile(activity).name,
            RuntimePaths.steamFriendAvatarRequestFile(activity).name,
            RuntimePaths.steamUserStatsRequestFile(activity).name,
        )
    }
    private var requestFileObserver: FileObserver? = null
    private val slingBreakBootMode =
        LauncherConfig.readBootOverlayStyle(activity) == BootOverlayStyle.GODOT_SLING_BREAK
    private val expectedGameExitReturnPolicy = ExpectedGameExitReturnPolicy()
    private val foregroundAudioPolicy = ForegroundAudioPolicy()
    private val audioManager = activity.getSystemService(AudioManager::class.java)
    private var audioHealthBridgeFailureLogged = false
    private val foregroundAudioHealthMonitor = ForegroundAudioHealthMonitor(
        postDelayed = { runnable, delayMs -> mainHandler.postDelayed(runnable, delayMs) },
        removeCallbacks = { mainHandler.removeCallbacks(it) },
        canCheckHealth = { shouldAllowForegroundAudio() },
        readAudioMode = {
            try {
                audioManager?.mode
            } catch (_: Throwable) {
                null
            }
        },
        requestHealthCheck = { reason -> requestRuntimeAudioHealthCheck(reason) },
        setRecoveryAllowed = { allowed ->
            runCatching { CallbackBridge.nativeSetAudioRecoveryAllowed(allowed) }
        }
    )
    private val inGameEasyTierOverlayController by lazy {
        InGameEasyTierOverlayController(
            activity = activity,
            viewModel = ViewModelProvider(activity)[MainScreenViewModel::class.java],
        )
    }
    private val inGameAchievementOverlayController by lazy {
        InGameAchievementOverlayController(activity)
    }
    private val startCheckRunnable = Runnable {
        startCheckPosted = false
        tryStartJvmWhenSurfaceReady()
    }
    private val userExitProcessFallback = UserExitProcessFallback(
        postDelayed = { task, delay -> mainHandler.postDelayed(task, delay) },
        delayMs = BACK_FORCE_KILL_FALLBACK_MS,
        terminateProcess = { forceRestartLauncherAndTerminateProcess() }
    )
    private val expectedGameExitReturnWatchdogRunnable = object : Runnable {
        override fun run() {
            pollExpectedGameExitReturn()
        }
    }
    private val requestPollRunnable = object : Runnable {
        override fun run() {
            if (!requestPollingStarted || destroyed) return
            val changedFiles = pendingRequestFileNames.toSet()
            pendingRequestFileNames.clear()
            pollInGameKeyboardRequest(changedFiles)
            pollInGameFilePickerRequest(changedFiles)
            pollInGameLanGameStateRequest(changedFiles)
            pollRuntimeRescueToastRequest(changedFiles)
            pollHarnessExitRequest(changedFiles)
            pollAchievementRequest(changedFiles)
            pollSteamAvatarRequest(changedFiles)
            pollSteamUserStatsRequest(changedFiles)
            if (!destroyed && requestPollingStarted) {
                mainHandler.postDelayed(
                    this,
                    if (resolveRuntimeVisible()) REQUEST_FOREGROUND_FALLBACK_POLL_MS
                    else REQUEST_BACKGROUND_FALLBACK_POLL_MS,
                )
            }
        }
    }

    private val bootOverlayController: BootOverlayController = BootOverlayController(
        activity = activity,
        manualDismissBootOverlay = config.manualDismissBootOverlay,
        useTextureViewSurface = config.useTextureViewSurface,
        onDismissed = {
            if (!backExitRequested) {
                applyForegroundWindowState()
            }
            renderSurfaceManager.setBootOverlayActive(false)
            updateFloatingMouseVisibility()
            updatePerformanceOverlayVisibility()
            updateSystemGameState()
            trySchedulePostBootSurfaceSoftRefresh("overlay_dismissed")
        },
        onRuntimePauseRequested = {
            foregroundAudioHealthMonitor.stop()
            syncRuntimeForegroundState(false)
            setRuntimeAudioMuted(true)
        },
        onRequestEarlyDismiss = {
            bootOverlayController.setEarlyDismissRequestTimestamp(
                renderSurfaceManager.getLastTextureFrameTimestampNs()
            )
        },
        onSignalLaunchFailure = { detail -> signalLaunchFailure(detail) }
    )

    private val badgeLaunchSession = UUID.randomUUID().toString()
    private val jvmLaunchController: JvmLaunchController = JvmLaunchController(
        context = activity,
        launchMode = config.launchMode,
        mtsLaunchModIdsOverride = config.launchModIds,
        debugMode = config.debugMode,
        rendererDecision = config.rendererDecision,
        renderScale = config.renderScale,
        effectiveTargetFps = config.effectiveTargetFps,
        forceJvmCrash = config.forceJvmCrash,
        forceRuntimeCrash = config.forceRuntimeCrash,
        autoplay = config.autoplay,
        autoplaySaveMode = config.autoplaySaveMode,
        autoplayMode = config.autoplayMode,
        autoplaySingleRoomSpecPath = config.autoplaySingleRoomSpecPath,
        autoplayChoiceDelayMs = config.autoplayChoiceDelayMs,
        autoplaySingleRoomBenchMode = config.autoplaySingleRoomBenchMode,
        performanceDeepDiagnostics = config.performanceDeepDiagnostics,
        cardObtainEffectOwnershipCompatEnabled = config.cardObtainEffectOwnershipCompatEnabled,
        mirrorJvmLogsToLogcat = config.mirrorJvmLogsToLogcat,
        onProgressUpdate = { percent, message ->
            bootOverlayController.updateProgress(
                percent,
                bootOverlayController.mapLaunchProgressMessage(percent, message)
            )
        },
        onLaunchComplete = { exitCode -> handleJvmExit(exitCode) },
        onLaunchFailed = { throwable -> handleJvmLaunchFailed(throwable) },
        onRuntimeCrashDetected = { detail -> handleRuntimeCrashDetected(detail) },
        onGameReady = { BadgeGameReadyReceiver.report(activity, badgeLaunchSession) },
        onRuntimeReady = {
            activity.runOnUiThread {
                // JVM/native library initialization has completed before Swappy touches EGL.
                onRuntimeReady()
                startExpectedGameExitReturnWatchdog()
                applyForegroundWindowState()
                updateFloatingMouseVisibility()
                startRuntimeRequestPolling()
                SteamGamePresenceService.startIfEnabled(activity)
                SteamFriendsSyncService.syncIfStaleAsync(activity)
                SteamUserStatsSyncService.prewarmSessionAsync(activity)
                updatePerformanceOverlayVisibility()
                updateSystemGameState()
                trySchedulePostBootSurfaceSoftRefresh("runtime_ready")
            }
        },
        onSurfaceSizeSync = {
            renderSurfaceManager.updateWindowSize()
            renderSurfaceManager.logRenderInfo()
            renderSurfaceManager.syncDisplayConfigToSurfaceSize()
        },
        onJvmLaunchSurfaceSizeSync = {
            renderSurfaceManager.lockWindowSizeForJvmStartup()
            renderSurfaceManager.updateWindowSize()
            renderSurfaceManager.logRenderInfo()
            renderSurfaceManager.syncDisplayConfigToSurfaceSize()
        },
        getWindowWidth = { renderSurfaceManager.resolvePhysicalWidth() },
        getWindowHeight = { renderSurfaceManager.resolvePhysicalHeight() }
    )

    val jvmLaunchStarted: Boolean
        get() = jvmLaunchController.vmStarted

    private var performanceOverlayController: GamePerformanceOverlayController? = null

    fun initSessionUi(overlayView: PerformanceOverlayView) {
        bootOverlayController.init()
        activity.findViewById<android.widget.FrameLayout>(R.id.gameHost).let { host ->
            inGameEasyTierOverlayController.attachToHost(host)
            inGameAchievementOverlayController.attachToHost(host)
        }
        if (performanceOverlayController == null) {
            performanceOverlayController = GamePerformanceOverlayController(
                activity = activity,
                overlayView = overlayView,
                rendererSummary = config.rendererDecision.overlaySummary(),
                readJvmRuntimeMemorySnapshot = { jvmLaunchController.runtimeMemorySnapshot },
                readJvmLaunchStartedElapsedMs = { jvmLaunchController.jvmLaunchStartedElapsedMs },
                snapshotFile = io.stamethyst.config.RuntimePaths.launcherPerfSnapshot(activity),
                performanceDeepDiagnostics = config.performanceDeepDiagnostics
            )
        }
        performanceOverlayController?.init()
    }

    fun refreshSessionUiVisibility() {
        updateFloatingMouseVisibility()
        updatePerformanceOverlayVisibility()
    }

    fun onDestroy() {
        destroyed = true
        cancelStartCheck()
        cancelExpectedGameExitReturnWatchdog()
        stopRuntimeRequestPolling()
        inGameEasyTierOverlayController.onDestroy()
        inGameAchievementOverlayController.onDestroy()
        RuntimePaths.touchscreenCardHoldStateFile(activity).delete()
        reportEasyTierInGameState(EasyTierInGameSessionState.Online)
        foregroundAudioHealthMonitor.stop()
        activityResumed = false
        foregroundAudioPolicy.markActivityResumed(false)
        updateSystemGameState()
        syncRuntimeForegroundState(false)
        bootOverlayController.onDestroy()
        performanceOverlayController?.onDestroy()
        restoreRequestedTargetFps()
        jvmLaunchController.cleanup()
    }

    fun onResume() {
        if (destroyed) {
            return
        }
        bootOverlayController.onActivityResumed()
        activityResumed = true
        activityStopped = false
        userLeaveHintReceived = false
        if (jvmLaunchController.runtimeLifecycleReady && !backExitRequested) {
            resumeRuntimeRequestPolling()
            SteamGamePresenceService.startIfEnabled(activity)
        }
        foregroundAudioPolicy.markActivityResumed(true)
        performanceOverlayController?.onResume()
        syncRuntimeForegroundState(true)
        applyForegroundWindowState()
        updateFloatingMouseVisibility()
        updatePerformanceOverlayVisibility()
        updateSystemGameState()
        tryStartJvmWhenSurfaceReady()
    }

    fun onPause() {
        bootOverlayController.onActivityPaused()
        activityResumed = false
        // A paused-but-visible multi-window session must keep rendering and playing audio, so the
        // runtime is only pushed into the background state once the window actually leaves screen.
        val runtimeVisible = resolveRuntimeVisible()
        foregroundAudioPolicy.markActivityResumed(runtimeVisible)
        performanceOverlayController?.onPause()
        if (runtimeVisible) {
            resumeRuntimeRequestPolling()
            updateSystemGameState()
            return
        }
        stopRuntimeRequestPolling()
        foregroundAudioHealthMonitor.stop()
        syncRuntimeForegroundState(false)
        applyBackgroundWindowState()
        updateSystemGameState()
    }

    fun onStop() {
        activityStopped = true
        activityResumed = false
        stopRuntimeRequestPolling()
        foregroundAudioPolicy.markActivityResumed(false)
        foregroundAudioHealthMonitor.stop()
        syncRuntimeForegroundState(false)
        applyBackgroundWindowState()
        updateSystemGameState()
    }

    /**
     * Android calls this when the user leaves the game for the launcher, home screen, or recents.
     * It can arrive before onPause, and onPause may classify a desktop/freeform window as still
     * visible, so apply the runtime pause and audio mute immediately here.
     */
    fun onUserLeaveHint() {
        if (destroyed || backExitRequested) {
            return
        }
        userLeaveHintReceived = true
        activityResumed = false
        stopRuntimeRequestPolling()
        foregroundAudioPolicy.markActivityResumed(false)
        foregroundAudioHealthMonitor.stop()
        syncRuntimeForegroundState(false)
        setRuntimeAudioMuted(true)
        updateSystemGameState()
    }

    fun onStart() {
        activityStopped = false
    }

    private fun resolveRuntimeVisible(): Boolean {
        if (godotMinigameVisible && !activityStopped && !userLeaveHintReceived) return true
        if (userLeaveHintReceived) {
            return false
        }
        return GameWindowVisibilityPolicy.resolveRuntimeVisible(
            activityStopped = activityStopped,
            activityResumed = activityResumed,
            inMultiWindowMode = isActivityInMultiWindowMode()
        )
    }

    private var godotMinigameVisible = false

    /** Only a session-scoped debug Binder can keep the still-visible loading Surface active. */
    fun onGodotMinigameVisibilityChanged(visible: Boolean) {
        if (destroyed) return
        godotMinigameVisible = visible
        if (visible && !activityStopped) {
            syncRuntimeForegroundState(true)
            applyForegroundWindowState()
            setRuntimeAudioMuted(true)
            tryStartJvmWhenSurfaceReady()
        } else if (!activityResumed) {
            syncRuntimeForegroundState(false)
            applyBackgroundWindowState()
        }
    }

    private fun isActivityInMultiWindowMode(): Boolean {
        return try {
            activity.isInMultiWindowMode
        } catch (_: Throwable) {
            false
        }
    }

    fun onPlatformAudioFocusChanged(granted: Boolean) {
        if (!granted) {
            foregroundAudioHealthMonitor.stop()
            setRuntimeAudioMuted(true)
            return
        }
        foregroundAudioHealthMonitor.checkNow("foreground")
    }

    fun onAudioOutputRouteChanged() {
        foregroundAudioHealthMonitor.checkNow("output_route_changed")
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        updatePerformanceOverlayVisibility()
        syncFocusStateToNative(hasFocus)
        if (hasFocus) {
            foregroundAudioHealthMonitor.checkNow("window_focus_gained")
        }
    }

    fun onSurfaceReady() {
        tryStartJvmWhenSurfaceReady()
    }

    fun onTextureFrameUpdate(timestampNs: Long) {
        bootOverlayController.onTextureFrameUpdate(timestampNs)
    }

    fun isInputDispatchReady(): Boolean {
        if (backExitRequested) return false
        if (!jvmLaunchController.runtimeLifecycleReady) return false
        if (!renderSurfaceManager.bridgeSurfaceReady) return false
        return CallbackBridge.windowWidth > 0 && CallbackBridge.windowHeight > 0
    }

    fun handleAndroidBackPressed() {
        when (config.backBehavior) {
            BackBehavior.EXIT_TO_LAUNCHER -> confirmBackExitToLauncher()
            BackBehavior.SEND_ESCAPE -> sendEscapeKeyToGame()
            BackBehavior.NONE -> Unit
        }
    }

    private fun confirmBackExitToLauncher() {
        val now = SystemClock.uptimeMillis()
        if (backExitConfirmationDeadlineMs != 0L && now <= backExitConfirmationDeadlineMs) {
            backExitConfirmationDeadlineMs = 0L
            requestBackExitToLauncher()
            return
        }
        backExitConfirmationDeadlineMs = now + BACK_EXIT_CONFIRMATION_WINDOW_MS
        Toast.makeText(
            activity,
            R.string.game_back_exit_confirmation,
            Toast.LENGTH_SHORT
        ).show()
    }

    fun handleAndroidBackKeyEvent(event: KeyEvent): Boolean {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> return true
            KeyEvent.ACTION_UP -> {
                if (!event.isCanceled) {
                    handleAndroidBackPressed()
                }
                return true
            }
            else -> return true
        }
    }

    private fun tryStartJvmWhenSurfaceReady() {
        if (destroyed || activity.isFinishing || activity.isDestroyed || backExitRequested || jvmLaunchController.vmStarted) {
            return
        }

        val rawWidth = renderSurfaceManager.resolvePhysicalWidth()
        val rawHeight = renderSurfaceManager.resolvePhysicalHeight()

        if (rawWidth <= 1 || rawHeight <= 1) {
            logJvmLaunchGate("waiting_for_size", rawWidth, rawHeight)
            scheduleStartCheck()
            return
        }

        // Freeform owns its geometry; Godot deliberately keeps the Android boot window portrait.
        // Neither should stall waiting for a rotation of the physical window.
        if (GameOrientationPolicy.shouldWaitForOrientation(
                rawWidth, rawHeight, isActivityInMultiWindowMode(), activity.isGodotBootPreparing, config.portrait
            )) {
            val now = SystemClock.uptimeMillis()
            if (waitingLandscapeSinceMs < 0L) {
                waitingLandscapeSinceMs = now
            }
            val waitedMs = now - waitingLandscapeSinceMs
            if (waitedMs < LANDSCAPE_WAIT_TIMEOUT_MS) {
                logJvmLaunchGate("waiting_for_orientation", rawWidth, rawHeight)
                scheduleStartCheck()
                return
            }
        } else {
            waitingLandscapeSinceMs = -1L
        }

        logJvmLaunchGate("starting", rawWidth, rawHeight, force = true)
        startJvmOnce()
    }

    private fun logJvmLaunchGate(reason: String, width: Int, height: Int, force: Boolean = false) {
        if (!slingBreakBootMode) return
        val now = SystemClock.uptimeMillis()
        if (!force && lastJvmLaunchGateLogAtMs >= 0L && now - lastJvmLaunchGateLogAtMs < 5_000L) return
        lastJvmLaunchGateLogAtMs = now
        val view = renderSurfaceManager.renderView
        WebViewDiagnosticsLogStore.append(
            activity,
            "jvm_launch_gate",
            "reason=$reason size=${width}x$height view=${view.width}x${view.height} " +
                "attached=${view.isAttachedToWindow} visible=${view.visibility} " +
                "resumed=$activityResumed multiWindow=${isActivityInMultiWindowMode()}"
        )
    }

    private fun startJvmOnce() {
        if (destroyed || activity.isFinishing || activity.isDestroyed) {
            return
        }
        if (jvmLaunchController.vmStarted || backExitRequested) {
            if (backExitRequested) {
                activity.finish()
            }
            return
        }

        val runtimeRoot = RuntimePaths.runtimeRoot(activity)
        val javaHome = RuntimePackInstaller.locateJavaHome(runtimeRoot) ?: File(runtimeRoot, "jre")
        MemoryDiagnosticsLogger.logEvent(
            activity,
            "game_session_launch_begin",
            mapOf(
                "launchMode" to config.launchMode,
                "renderScale" to config.renderScale,
                "rendererBackend" to config.rendererDecision.effectiveBackend.rendererId(),
                "rendererSurface" to config.rendererDecision.effectiveSurfaceBackend.persistedValue,
                "useTextureViewSurface" to config.useTextureViewSurface
            )
        )

        clearStaleAchievementRequestBeforeLaunch()
        runCatching { RuntimePaths.steamFriendAvatarRequestFile(activity).delete() }
        SteamUserStatsIpcStore.clearIpcFiles(activity.applicationContext, includeSchemaCache = false)
        SteamUserStatsSyncService.clearSessionMemoryState()
        syncRuntimeForegroundState(true)
        ExpectedGameExitNotice.clearExpectedGameExit(activity)
        jvmLaunchStartedWallTimeMs = System.currentTimeMillis()
        jvmLaunchController.start(
            javaHome = javaHome,
            bootOverlayController = bootOverlayController
        )
    }

    private fun clearStaleAchievementRequestBeforeLaunch() {
        val requestFile = RuntimePaths.achievementRequestFile(activity)
        if (!requestFile.isFile) return
        val deleted = runCatching { requestFile.delete() }.getOrDefault(false)
        AchievementSyncLogStore.append(
            activity,
            if (deleted) "request_cleared_before_launch" else "request_clear_before_launch_failed",
        )
    }

    private fun scheduleStartCheck() {
        if (destroyed || activity.isFinishing || activity.isDestroyed || jvmLaunchController.vmStarted || startCheckPosted) {
            return
        }
        startCheckPosted = true
        mainHandler.postDelayed(startCheckRunnable, 120L)
    }

    private fun cancelStartCheck() {
        if (!startCheckPosted) {
            return
        }
        startCheckPosted = false
        mainHandler.removeCallbacks(startCheckRunnable)
    }

    private fun handleJvmExit(exitCode: Int) {
        cancelExpectedGameExitReturnWatchdog()
        onJvmLaunchFinished()
        if (crashReturnTriggered || expectedGameExitReturnTriggered) {
            return
        }
        val heapPressureNotice = if (exitCode == 0) {
            jvmLaunchController.buildHeapPressureNotice()
        } else {
            null
        }
        MemoryDiagnosticsLogger.logEvent(
            activity,
            "game_session_jvm_exit",
            mapOf(
                "launchMode" to config.launchMode,
                "exitCode" to exitCode,
                "bootInteractiveSignalSeen" to jvmLaunchController.bootInteractiveSignalSeen,
                "backExitRequested" to backExitRequested,
                "heapPressureWarning" to (heapPressureNotice != null),
                "peakJvmHeapUsedBytes" to heapPressureNotice?.peakHeapUsedBytes,
                "peakJvmHeapMaxBytes" to heapPressureNotice?.peakHeapMaxBytes,
                "suggestedJvmHeapMb" to heapPressureNotice?.suggestedHeapMaxMb
            )
        )
        if (backExitRequested) {
            activity.runOnUiThread {
                if (heapPressureNotice != null) {
                    activity.startActivity(
                        LauncherReturnCoordinator.createHeapPressureIntent(activity, heapPressureNotice)
                    )
                }
                activity.finish()
            }
            return
        }

        val exitedBeforeInteractiveBoot = exitCode == 0 && !jvmLaunchController.bootInteractiveSignalSeen
        val latestCrash = if (exitCode == 0) {
            LatestLogCrashDetector.detect(activity)
        } else {
            null
        }

        activity.runOnUiThread {
            if (latestCrash != null) {
                reportCrashAndReturn(
                    -1,
                    false,
                    latestCrash.detail,
                    terminateProcessAfterReturn = true
                )
                return@runOnUiThread
            }

            if (exitedBeforeInteractiveBoot) {
                reportCrashAndReturn(
                    JvmLaunchController.CRASH_CODE_BOOT_FAILURE,
                    false,
                    jvmLaunchController.buildExitedBeforeInteractiveDetail(),
                    terminateProcessAfterReturn = true
                )
                return@runOnUiThread
            }

            if (exitCode == 0) {
                BackExitNotice.markLauncherReturnHandledInProcess()
                if (heapPressureNotice != null) {
                    activity.startActivity(
                        LauncherReturnCoordinator.createHeapPressureIntent(activity, heapPressureNotice)
                    )
                } else {
                    activity.startActivity(LauncherReturnCoordinator.createReturnIntent(activity))
                }
                activity.finish()
            } else {
                reportCrashAndReturn(
                    exitCode,
                    false,
                    null,
                    terminateProcessAfterReturn = true
                )
            }
        }
    }

    private fun handleJvmLaunchFailed(throwable: Throwable) {
        cancelExpectedGameExitReturnWatchdog()
        onJvmLaunchFinished()
        if (crashReturnTriggered) {
            return
        }
        MemoryDiagnosticsLogger.logEvent(
            activity,
            "game_session_jvm_launch_failed",
            mapOf(
                "launchMode" to config.launchMode,
                "errorClass" to throwable.javaClass.name,
                "errorMessage" to throwable.message
            )
        )
        if (backExitRequested) {
            activity.runOnUiThread { activity.finish() }
            return
        }
        val resolvedMessage = LaunchPreparationFailureMessageResolver.resolve(activity, throwable)
        val message = if (resolvedMessage != null) {
            resolvedMessage
        } else {
            val detail = buildString {
                append(throwable.javaClass.simpleName)
                val throwableMessage = throwable.message?.trim().orEmpty()
                if (throwableMessage.isNotEmpty()) {
                    append(": ")
                    append(throwableMessage)
                }
            }
            activity.progressText(R.string.startup_failure_launch_failed_with_detail, detail)
        }
        activity.runOnUiThread { reportCrashAndReturn(-1, false, message) }
    }

    private fun signalLaunchFailure(detail: String) {
        cancelExpectedGameExitReturnWatchdog()
        if (crashReturnTriggered) {
            return
        }
        MemoryDiagnosticsLogger.logEvent(
            activity,
            "game_session_launch_failure_signaled",
            mapOf(
                "launchMode" to config.launchMode,
                "detail" to detail
            )
        )
        if (backExitRequested) {
            activity.runOnUiThread { activity.finish() }
            return
        }

        val crashCode = if (detail.lowercase().contains("outofmemory")) {
            JvmLaunchController.CRASH_CODE_OUT_OF_MEMORY
        } else {
            JvmLaunchController.CRASH_CODE_BOOT_FAILURE
        }

        activity.runOnUiThread { reportCrashAndReturn(crashCode, false, detail) }
    }

    private fun handleRuntimeCrashDetected(detail: String) {
        cancelExpectedGameExitReturnWatchdog()
        if (backExitRequested || !tryMarkCrashReturnTriggered()) {
            return
        }
        MemoryDiagnosticsLogger.logEvent(
            activity,
            "game_session_runtime_crash_detected",
            mapOf(
                "launchMode" to config.launchMode,
                "detail" to detail
            )
        )
        activity.runOnUiThread {
            launchCrashReturn(
                code = -1,
                isSignal = false,
                detail = detail,
                terminateProcessAfterReturn = true
            )
        }
    }

    /** Godot has already saved (or the user explicitly discarded); never dismiss into gameplay. */
    fun returnToLauncherFromGodot() {
        if (destroyed || backExitRequested) return
        activity.markGodotBootCancelled()
        requestBackExitToLauncher()
        // The common explicit-exit fallback owns process termination, including the boot gate.
    }

    private fun requestBackExitToLauncher() {
        if (backExitRequested) {
            return
        }
        cancelExpectedGameExitReturnWatchdog()
        MemoryDiagnosticsLogger.logEvent(
            activity,
            "game_session_back_exit_requested",
            mapOf(
                "launchMode" to config.launchMode,
                "pid" to android.os.Process.myPid(),
                "fallbackDelayMs" to BACK_FORCE_KILL_FALLBACK_MS
            )
        )
        backExitRequested = true
        // Own this promise independently of the render View and Activity destruction.
        // This is the existing explicit user-exit timeout, never an audio-stall timeout.
        userExitProcessFallback.request()
        backExitLauncherShown = false
        stopRuntimeRequestPolling()
        foregroundAudioHealthMonitor.stop()
        syncRuntimeForegroundState(false)
        setRuntimeAudioMuted(true)
        updateSystemGameState()
        val bootOverlayActive = !bootOverlayController.isDismissed

        inputHandler.hideSoftKeyboard()
        inputHandler.resetGamepadState()
        updateFloatingMouseVisibility()
        updatePerformanceOverlayVisibility()
        BackExitNotice.markExpectedBackExit(activity)

        bootOverlayController.updateProgress(100, activity.progressText(R.string.startup_progress_stopping_game))

        jvmLaunchController.interrupt()

        if (!jvmLaunchController.runtimeLifecycleReady) {
            showLauncherForExpectedBackExit()
            activity.finish()
            return
        }

        try {
            CallbackBridge.nativeSetInputReady(false)
        } catch (_: Throwable) {
        }

        val closeRequested = requestJvmCloseSignal()
        if (bootOverlayActive) {
            showLauncherForExpectedBackExit()
            activity.finish()
            return
        }
        showLauncherForExpectedBackExit()
        if (!closeRequested || !jvmLaunchController.runtimeLifecycleReady) {
            forceRestartLauncherAndTerminateProcess()
            return
        }
    }

    private fun requestJvmCloseSignal(): Boolean {
        return try {
            CallbackBridge.nativeRequestCloseWindow()
        } catch (_: Throwable) {
            false
        }
    }

    private fun sendEscapeKeyToGame() {
        if (backExitRequested) {
            return
        }
        val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE)
        val up = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE)
        inputHandler.dispatchKeyboardEventToGame(down)
        inputHandler.dispatchKeyboardEventToGame(up)
    }

    private fun forceRestartLauncherAndTerminateProcess() {
        if (backExitHardRestartTriggered) {
            return
        }
        backExitHardRestartTriggered = true
        MemoryDiagnosticsLogger.logEvent(
            activity,
            "game_session_user_exit_process_termination",
            mapOf("pid" to android.os.Process.myPid(), "launcherShown" to backExitLauncherShown)
        )
        if (!backExitLauncherShown) {
            LauncherReturnCoordinator.scheduleLauncherRestart(
                context = activity,
                delayMs = BACK_FORCE_RESTART_DELAY_MS,
                markExpectedBackExitRestart = true
            )
        }
        activity.finishAffinity()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun startExpectedGameExitReturnWatchdog() {
        cancelExpectedGameExitReturnWatchdog()
        expectedGameExitReturnTriggered = false
        expectedGameExitReturnPolicy.reset()
        mainHandler.postDelayed(
            expectedGameExitReturnWatchdogRunnable,
            ExpectedGameExitReturnPolicy.DEFAULT_POLL_INTERVAL_MS
        )
    }

    private fun cancelExpectedGameExitReturnWatchdog() {
        try {
            mainHandler.removeCallbacks(expectedGameExitReturnWatchdogRunnable)
        } catch (_: Throwable) {
        }
        expectedGameExitReturnPolicy.reset()
    }

    private fun pollExpectedGameExitReturn() {
        val launchStartedAtMs = jvmLaunchStartedWallTimeMs
        val markerRecent = launchStartedAtMs > 0L &&
            ExpectedGameExitNotice.isExpectedGameExitRecent(activity, launchStartedAtMs)
        val active = !destroyed &&
            !activity.isFinishing &&
            !activity.isDestroyed &&
            !backExitRequested &&
            !crashReturnTriggered &&
            !expectedGameExitReturnTriggered &&
            jvmLaunchController.runtimeLifecycleReady
        when (
            expectedGameExitReturnPolicy.evaluate(
                nowElapsedMs = SystemClock.uptimeMillis(),
                expectedExitMarkerRecent = markerRecent,
                active = active
            )
        ) {
            ExpectedGameExitReturnPolicy.Decision.ContinuePolling -> {
                mainHandler.postDelayed(
                    expectedGameExitReturnWatchdogRunnable,
                    ExpectedGameExitReturnPolicy.DEFAULT_POLL_INTERVAL_MS
                )
            }

            ExpectedGameExitReturnPolicy.Decision.StopPolling -> Unit
            ExpectedGameExitReturnPolicy.Decision.ReturnToLauncher -> {
                returnToLauncherAfterExpectedGameExitMarker()
            }
        }
    }

    private fun returnToLauncherAfterExpectedGameExitMarker() {
        if (expectedGameExitReturnTriggered || backExitRequested || crashReturnTriggered || destroyed) {
            return
        }
        expectedGameExitReturnTriggered = true
        onJvmLaunchFinished()
        updateSystemGameState()
        BackExitNotice.markLauncherReturnHandledInProcess()
        MemoryDiagnosticsLogger.logEvent(
            activity,
            "game_session_expected_exit_watchdog_return",
            mapOf(
                "launchMode" to config.launchMode,
                "launchStartedAtMs" to jvmLaunchStartedWallTimeMs,
                "runtimeLifecycleReady" to jvmLaunchController.runtimeLifecycleReady
            )
        )
        val launchedImmediately = try {
            activity.startActivity(LauncherReturnCoordinator.createReturnIntent(activity))
            true
        } catch (_: Throwable) {
            false
        }
        if (!launchedImmediately) {
            LauncherReturnCoordinator.scheduleLauncherRestart(
                context = activity,
                delayMs = EXPECTED_GAME_EXIT_LAUNCHER_RESTART_DELAY_MS,
                markExpectedBackExitRestart = false
            )
        }
        activity.finish()
        mainHandler.postDelayed({
            android.os.Process.killProcess(android.os.Process.myPid())
        }, EXPECTED_GAME_EXIT_PROCESS_KILL_DELAY_MS)
    }

    private fun reportCrashAndReturn(
        code: Int,
        isSignal: Boolean,
        detail: String?,
        terminateProcessAfterReturn: Boolean = false
    ) {
        if (backExitRequested) {
            activity.finish()
            return
        }
        if (!tryMarkCrashReturnTriggered()) {
            activity.finish()
            return
        }
        launchCrashReturn(code, isSignal, detail, terminateProcessAfterReturn)
    }

    private fun launchCrashReturn(
        code: Int,
        isSignal: Boolean,
        detail: String?,
        terminateProcessAfterReturn: Boolean
    ) {
        updateSystemGameState()
        val crashIntent = LauncherReturnCoordinator.createCrashIntent(activity, code, isSignal, detail)
        if (terminateProcessAfterReturn) {
            val launchedImmediately = try {
                activity.startActivity(crashIntent)
                true
            } catch (_: Throwable) {
                false
            }
            if (!launchedImmediately) {
                LauncherReturnCoordinator.scheduleCrashLauncherRestart(
                    context = activity,
                    delayMs = CRASH_LAUNCHER_RESTART_DELAY_MS,
                    code = code,
                    isSignal = isSignal,
                    detail = detail
                )
            }
            activity.finishAffinity()
            mainHandler.postDelayed({
                android.os.Process.killProcess(android.os.Process.myPid())
            }, 220L)
            return
        }
        activity.startActivity(crashIntent)
        activity.finish()
    }

    @Synchronized
    private fun tryMarkCrashReturnTriggered(): Boolean {
        if (crashReturnTriggered) {
            return false
        }
        crashReturnTriggered = true
        return true
    }

    private fun showLauncherForExpectedBackExit() {
        if (backExitLauncherShown) {
            return
        }
        backExitLauncherShown = true
        BackExitNotice.markLauncherReturnHandledInProcess()
        activity.startActivity(LauncherReturnCoordinator.createReturnIntent(activity))
    }

    private fun applyForegroundWindowState() {
        if (bootOverlayController.shouldPauseRuntimeUntilEntry) {
            foregroundAudioHealthMonitor.stop()
            syncRuntimeForegroundState(false)
            setRuntimeAudioMuted(true)
            return
        }
        syncRuntimeForegroundState(true)
        if (!jvmLaunchController.runtimeLifecycleReady) {
            return
        }
        try {
            CallbackBridge.nativeSetInputReady(true)
            CallbackBridge.nativeSetAudioMuted(!shouldAllowForegroundAudio())
            CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_ICONIFIED, 0)
            CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_VISIBLE, 1)
            CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_FOCUSED, 1)
            CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_HOVERED, 1)
        } catch (_: Throwable) {
        }
        if (shouldAllowForegroundAudio()) {
            foregroundAudioHealthMonitor.start()
        } else {
            foregroundAudioHealthMonitor.stop()
        }
    }

    private fun applyBackgroundWindowState() {
        foregroundAudioHealthMonitor.stop()
        syncRuntimeForegroundState(false)
        if (!jvmLaunchController.runtimeLifecycleReady) {
            return
        }
        try {
            CallbackBridge.nativeSetInputReady(false)
            setRuntimeAudioMuted(true)
            CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_ICONIFIED, 1)
            CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_FOCUSED, 0)
            CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_HOVERED, 0)
            CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_VISIBLE, 0)
        } catch (_: Throwable) {
        }
    }

    private fun syncRuntimeForegroundState(foreground: Boolean) {
        try {
            CallbackBridge.nativeSetRuntimeForeground(foreground)
        } catch (_: Throwable) {
        }
    }

    private fun syncFocusStateToNative(hasFocus: Boolean) {
        if (!jvmLaunchController.runtimeLifecycleReady) {
            return
        }
        try {
            CallbackBridge.nativeSetWindowAttrib(
                LwjglGlfwKeycode.GLFW_FOCUSED,
                if (hasFocus) 1 else 0
            )
            CallbackBridge.nativeSetWindowAttrib(
                LwjglGlfwKeycode.GLFW_HOVERED,
                if (hasFocus) 1 else 0
            )
            if (hasFocus) {
                CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_VISIBLE, 1)
                CallbackBridge.nativeSetWindowAttrib(LwjglGlfwKeycode.GLFW_ICONIFIED, 0)
            }
        } catch (_: Throwable) {
        }
    }

    private fun updateFloatingMouseVisibility() {
        val showAndroidFloatingMouse = config.showFloatingMouseWindow
        val showCustomSoftKeys =
            config.showFloatingMouseWindow || config.specialKeyInputMode == SpecialKeyInputMode.BUILT_IN_MOD
        inputHandler.updateFloatingMouseVisibility(
            showAndroidFloatingMouse,
            showCustomSoftKeys,
            jvmLaunchController.runtimeLifecycleReady,
            bootOverlayController.isDismissed,
            backExitRequested
        )
    }

    private fun updatePerformanceOverlayVisibility() {
        val shouldCollect = !backExitRequested &&
            (config.showGamePerformanceOverlay || config.performanceDeepDiagnostics) &&
            jvmLaunchController.runtimeLifecycleReady &&
            bootOverlayController.isDismissed &&
            activity.hasWindowFocus()
        performanceOverlayController?.setVisible(shouldCollect)
    }

    private fun updateSystemGameState() {
        val inForeground = resolveRuntimeVisible() && !backExitRequested
        val isLoading = inForeground &&
            (!jvmLaunchController.runtimeLifecycleReady || !bootOverlayController.isDismissed)
        AndroidGameModeSupport.reportGameState(
            context = activity,
            isLoading = isLoading,
            inForeground = inForeground
        )
    }

    private fun startRuntimeRequestPolling() {
        if (requestPollingStarted || destroyed) return
        if (!requestPollingInitialized) {
            requestPollingInitialized = true
            lastKeyboardRequestPayload = ""
            RuntimePaths.inGameKeyboardRequestFile(activity).delete()
            RuntimePaths.touchscreenCardHoldStateFile(activity).delete()
            lastLanGameStateRequestPayload = ""
            RuntimePaths.inGameLanGameStateRequestFile(activity).delete()
            lastFilePickerRequestPayload = ""
            RuntimePaths.inGameFilePickerRequestFile(activity).delete()
            RuntimePaths.inGameFilePickerResultFile(activity).delete()
            RuntimePaths.inGameFilePickerSelectionFile(activity).delete()
            rescueToastShown = false
            lastRescueToastRequestPayload = ""
            RuntimePaths.runtimeRescueToastRequestFile(activity).delete()
            lastAchievementRequestKey = ""
            lastInvalidAchievementPayload = ""
            lastSteamAvatarRequestPayload = ""
            lastSteamUserStatsRequestPayload = ""
            AchievementSyncLogStore.append(activity, "polling_started")
            requestFileReader.clear()
            pendingRequestFileNames.clear()
        }
        resumeRuntimeRequestPolling()
    }

    private fun resumeRuntimeRequestPolling() {
        if (requestPollingStarted || destroyed || !requestPollingInitialized) return
        requestPollingStarted = true
        pendingRequestFileNames.clear()
        lastSteamUserStatsRequestPayload = ""
        val watchedNames = watchedRequestFileNames
        requestFileObserver = object : FileObserver(
            RuntimePaths.stsRoot(activity).absolutePath,
            CLOSE_WRITE or MOVED_TO or CREATE or DELETE,
        ) {
            override fun onEvent(event: Int, path: String?) {
                if (path == null) {
                    mainHandler.post {
                        if (destroyed || !requestPollingStarted) return@post
                        requestFileReader.clear()
                        pendingRequestFileNames.clear()
                        scheduleRequestPoll(REQUEST_CHANGE_SETTLE_MS)
                    }
                    return
                }
                if (path !in watchedNames) return
                mainHandler.post {
                    if (destroyed || !requestPollingStarted) return@post
                    pendingRequestFileNames.add(path)
                    scheduleRequestPoll(REQUEST_CHANGE_SETTLE_MS)
                }
            }
        }.also { it.startWatching() }
        scheduleRequestPoll(0L)
    }

    private fun stopRuntimeRequestPolling() {
        if (!requestPollingStarted) return
        requestPollingStarted = false
        requestFileObserver?.stopWatching()
        requestFileObserver = null
        mainHandler.removeCallbacks(requestPollRunnable)
        pendingRequestFileNames.clear()
        AchievementSyncLogStore.append(activity, "polling_stopped")
    }

    private fun scheduleRequestPoll(delayMs: Long) {
        if (destroyed || !requestPollingStarted) return
        mainHandler.removeCallbacks(requestPollRunnable)
        mainHandler.postDelayed(requestPollRunnable, delayMs)
    }

    private fun readChangedRuntimeRequest(file: File, changedFiles: Set<String>): String {
        return requestFileReader.readChanged(file, force = file.name in changedFiles)
    }

    private fun pollAchievementRequest(changedFiles: Set<String>) {
        if (!jvmLaunchController.runtimeLifecycleReady || backExitRequested) return
        val requestFile = RuntimePaths.achievementRequestFile(activity)
        val payload = try {
            readChangedRuntimeRequest(requestFile, changedFiles)
        } catch (error: Throwable) {
            AchievementSyncLogStore.append(
                activity,
                "request_read_failed",
                "error=${AchievementSyncLogStore.errorType(error)}",
            )
            return
        }
        if (payload.isBlank()) return
        val request = SteamAchievementSyncService.parseRequest(payload)
        if (request == null) {
            if (payload != lastInvalidAchievementPayload) {
                lastInvalidAchievementPayload = payload
                AchievementSyncLogStore.append(
                    activity,
                    "request_rejected",
                    "bytes=${payload.toByteArray().size}",
                )
            }
            return
        }
        lastInvalidAchievementPayload = ""
        if (request.dedupeKey == lastAchievementRequestKey) return
        lastAchievementRequestKey = request.dedupeKey
        AchievementSyncLogStore.append(
            activity,
            "request_parsed",
            "request=${request.id} slot=${request.saveSlot ?: "none"} ids=${request.achievementIds.sorted().joinToString(",")}",
        )
        val requestUnchanged = runCatching {
            requestFile.isFile && requestFile.readText().trim() == payload
        }.getOrDefault(false)
        if (requestUnchanged && !requestFile.delete()) {
            AchievementSyncLogStore.append(activity, "request_delete_failed", "request=${request.id}")
        } else if (!requestUnchanged) {
            AchievementSyncLogStore.append(activity, "request_delete_deferred", "request=${request.id}")
        }
        if (LauncherConfig.isAchievementUnlockNotificationEnabled(activity)) {
            inGameAchievementOverlayController.enqueue(request.achievementIds)
        }
        val syncEnabled = LauncherConfig.isSteamAchievementSyncEnabled(activity)
        val authenticated = SteamCloudAuthStore.readAuthMaterial(activity) != null
        if (!shouldAutoSyncRuntimeAchievementRequest(syncEnabled, authenticated)) {
            val reason = if (!syncEnabled) "disabled" else "not_authenticated"
            AchievementSyncLogStore.append(
                activity,
                "sync_skipped",
                "source=runtime request=${request.id} reason=$reason",
            )
            return
        }
        SteamAchievementSyncService.syncRequestAsync(activity.applicationContext, request) { error ->
            if (error != null) {
                activity.runOnUiThread {
                    Toast.makeText(activity, R.string.achievement_sync_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun pollInGameKeyboardRequest(changedFiles: Set<String>) {
        if (!jvmLaunchController.runtimeLifecycleReady || backExitRequested) {
            return
        }
        val requestFile = RuntimePaths.inGameKeyboardRequestFile(activity)
        val payload = try {
            readChangedRuntimeRequest(requestFile, changedFiles)
        } catch (_: Throwable) {
            ""
        }
        if (payload.isEmpty() || payload == lastKeyboardRequestPayload) {
            return
        }
        lastKeyboardRequestPayload = payload
        val source = payload.lineSequence().firstOrNull()?.trim().orEmpty()
        if (source.startsWith("input_processor:") && !config.autoPopupKeyboardEnabled) {
            return
        }
        if (source.startsWith("online_panel:")) {
            inGameEasyTierOverlayController.show()
        } else if (source.startsWith("custom_button:")) {
            inputHandler.requestCustomSoftKeyButtonForGameInput("game_custom_button")
        } else if (source.startsWith("system_keyboard_preview:")) {
            SystemKeyboardPreviewRequest.parse(payload)?.let { request ->
                inputHandler.requestSystemSoftKeyboardPreviewForGameTextInput(
                    reason = "game_text_input_preview",
                    request = request,
                )
            }
        } else if (source.startsWith("system_keyboard:")) {
            inputHandler.requestSystemSoftKeyboardForGameTextInput("game_text_input_system")
        } else {
            inputHandler.requestSoftKeyboardForGameTextInput("game_text_input")
        }
    }

    private fun pollInGameLanGameStateRequest(changedFiles: Set<String>) {
        if (!jvmLaunchController.runtimeLifecycleReady || backExitRequested) {
            return
        }
        val requestFile = RuntimePaths.inGameLanGameStateRequestFile(activity)
        val payload = try {
            readChangedRuntimeRequest(requestFile, changedFiles)
        } catch (_: Throwable) {
            ""
        }
        if (payload.isEmpty() || payload == lastLanGameStateRequestPayload) {
            return
        }
        lastLanGameStateRequestPayload = payload
        val state = EasyTierInGameSessionState.fromWireValue(
            payload.lineSequence().firstOrNull().orEmpty()
        ) ?: return
        reportEasyTierInGameState(state)
    }

    private fun reportEasyTierInGameState(state: EasyTierInGameSessionState) {
        Thread(
            { runCatching { EasyTierInGameStatusReporter.report(activity, state) } },
            "STS-EasyTierInGameState-${state.wireValue}",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun pollInGameFilePickerRequest(changedFiles: Set<String>) {
        if (!jvmLaunchController.runtimeLifecycleReady || backExitRequested) {
            return
        }
        val requestFile = RuntimePaths.inGameFilePickerRequestFile(activity)
        val payload = try {
            readChangedRuntimeRequest(requestFile, changedFiles)
        } catch (_: Throwable) {
            ""
        }
        if (payload.isEmpty() || payload == lastFilePickerRequestPayload) {
            return
        }
        lastFilePickerRequestPayload = payload
        val lines = payload.lineSequence().map { it.trim() }.toList()
        val requestId = lines.getOrNull(0).orEmpty()
        val mimeType = lines.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: "*/*"
        if (requestId.isNotEmpty()) {
            activity.requestInGameFileSelection(requestId, mimeType)
        }
    }

    private fun pollRuntimeRescueToastRequest(changedFiles: Set<String>) {
        if (!jvmLaunchController.runtimeLifecycleReady || backExitRequested || rescueToastShown) {
            return
        }
        val requestFile = RuntimePaths.runtimeRescueToastRequestFile(activity)
        val payload = try {
            readChangedRuntimeRequest(requestFile, changedFiles)
        } catch (_: Throwable) {
            ""
        }
        if (payload.isEmpty() || payload == lastRescueToastRequestPayload) {
            return
        }
        lastRescueToastRequestPayload = payload
        rescueToastShown = true
        LauncherTransientNoticeBus.show(
            activity,
            R.string.runtime_save_rescue_toast,
            Toast.LENGTH_LONG
        )
    }

    private fun pollHarnessExitRequest(changedFiles: Set<String>) {
        if (!jvmLaunchController.runtimeLifecycleReady || backExitRequested) return
        val requestFile = RuntimePaths.harnessExitRequestFile(activity)
        val requested = try { readChangedRuntimeRequest(requestFile, changedFiles).isNotEmpty() } catch (_: Throwable) { false }
        if (!requested) return
        requestFile.delete()
        requestBackExitToLauncher()
    }

    private fun pollSteamAvatarRequest(changedFiles: Set<String>) {
        if (!jvmLaunchController.runtimeLifecycleReady || backExitRequested) return
        val requestFile = RuntimePaths.steamFriendAvatarRequestFile(activity)
        val payload = try {
            readChangedRuntimeRequest(requestFile, changedFiles)
        } catch (_: Throwable) {
            ""
        }
        if (payload.isEmpty() || payload == lastSteamAvatarRequestPayload) return
        lastSteamAvatarRequestPayload = payload
        SteamFriendsSyncService.fulfillAvatarRequestsAsync(activity.applicationContext, payload)
    }

    private fun pollSteamUserStatsRequest(changedFiles: Set<String>) {
        if (!jvmLaunchController.runtimeLifecycleReady || backExitRequested) return
        val requestFile = RuntimePaths.steamUserStatsRequestFile(activity)
        val payload = try {
            // Always read by content because rapid leaderboard switches (e.g. Friends <-> Global or
            // adjacent pages) can produce equal-length rewrites within FUSE's 1-second mtime granularity.
            requestFileReader.readChanged(requestFile, force = true)
        } catch (_: Throwable) {
            ""
        }
        if (payload.isEmpty() || payload == lastSteamUserStatsRequestPayload) return
        lastSteamUserStatsRequestPayload = payload
        SteamUserStatsSyncService.fulfillRequestsAsync(activity.applicationContext, payload)
    }

    private fun trySchedulePostBootSurfaceSoftRefresh(triggerReason: String) {
        if (!shouldAttemptPostBootSurfaceSoftRefresh(
                useTextureViewSurface = config.useTextureViewSurface,
                rendererBackend = config.rendererDecision.effectiveBackend
            ) ||
            !jvmLaunchController.runtimeLifecycleReady ||
            !bootOverlayController.isDismissed
        ) {
            return
        }
        renderSurfaceManager.schedulePostBootSurfaceSoftRefresh(triggerReason)
    }

    private fun restoreRequestedTargetFps() {
        try {
            DisplayConfigSync.saveTargetFpsLimit(activity, config.requestedTargetFps.roundToInt())
        } catch (_: Throwable) {
        }
    }

    private fun shouldAllowForegroundAudio(): Boolean {
        // markActivityResumed() is fed the resolved visibility, so a paused-but-visible small
        // window still counts as foreground audio here.
        return !destroyed && foregroundAudioPolicy.shouldRestoreForegroundAudio(
            runtimeLifecycleReady = jvmLaunchController.runtimeLifecycleReady,
            backExitRequested = backExitRequested,
            runtimeAudioSuppressed = godotMinigameVisible || bootOverlayController.shouldPauseRuntimeUntilEntry
        )
    }

    private fun setRuntimeAudioMuted(muted: Boolean) {
        if (!jvmLaunchController.runtimeLifecycleReady) {
            return
        }
        try {
            CallbackBridge.nativeSetAudioMuted(muted)
        } catch (_: Throwable) {
        }
    }

    private fun requestRuntimeAudioHealthCheck(reason: String?): Boolean {
        if (!shouldAllowForegroundAudio()) return false
        return try {
            // The monitor retains interruptions until the actual OpenAL device is ready.
            if (CallbackBridge.nativeGetAudioRuntimeState() != 1) return false
            if (reason == "output_route_changed") {
                CallbackBridge.nativeRequestAudioRouteRecovery()
            } else {
                CallbackBridge.nativeRequestAudioHealthCheck(reason != null)
            }
            setRuntimeAudioMuted(false)
            if (reason != null) {
                println("[amethyst-audio-route] event=health_check_requested trigger=$reason")
            }
            audioHealthBridgeFailureLogged = false
            true
        } catch (error: Throwable) {
            if (!audioHealthBridgeFailureLogged) {
                println("[amethyst-audio-route] event=health_bridge_failed error=$error")
                audioHealthBridgeFailureLogged = true
            }
            false
        }
    }
}

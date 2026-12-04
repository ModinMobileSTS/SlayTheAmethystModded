package io.stamethyst.ui.settings.core

import io.stamethyst.ui.settings.baidu.*
import io.stamethyst.ui.settings.common.*
import io.stamethyst.ui.settings.files.*
import io.stamethyst.ui.settings.first_run.*
import io.stamethyst.ui.settings.mobileglues.*
import io.stamethyst.ui.settings.native_library.*
import io.stamethyst.ui.settings.sections.*
import io.stamethyst.ui.settings.services.*
import io.stamethyst.ui.settings.steamcloud.*

import android.content.Context
import io.stamethyst.BuildConfig
import io.stamethyst.R
import io.stamethyst.backend.mods.CompatibilitySettings
import io.stamethyst.backend.mods.ImportDownscaleMaterialPolicy
import io.stamethyst.backend.mods.RuntimeDownscaleMaterialPolicy
import io.stamethyst.backend.mods.importing.patches.ImportPatchRegistry
import io.stamethyst.backend.mods.importing.patches.ImportPatchSettings
import io.stamethyst.backend.mods.importing.patches.texture.AtlasFilterPatchModule
import io.stamethyst.backend.mods.importing.patches.texture.AtlasOfflineDownscalePatchModule
import io.stamethyst.backend.launch.MtsPatchCacheCoordinator
import io.stamethyst.backend.render.MobileGluesConfigFile
import io.stamethyst.backend.render.MobileGluesSettings
import io.stamethyst.backend.render.RendererBackend
import io.stamethyst.backend.render.RendererSelectionMode
import io.stamethyst.backend.render.VirtualResolutionMode
import io.stamethyst.backend.update.UpdateMirrorManager
import io.stamethyst.backend.update.LauncherUpdateVersioning
import io.stamethyst.backend.update.UpdateSource
import io.stamethyst.backend.workshop.SteamLanguagePreference
import io.stamethyst.backend.workshop.WorkshopBrowseSort
import io.stamethyst.config.BackBehavior
import io.stamethyst.config.FramePacingMode
import io.stamethyst.config.BootOverlayAnimation
import io.stamethyst.config.BootOverlayImageConfig
import io.stamethyst.config.BootOverlayStyle
import io.stamethyst.config.CardPlayOptimizationMode
import io.stamethyst.config.GpuResourceGuardianMode
import io.stamethyst.config.LauncherConfig
import io.stamethyst.config.ModPageLayout
import io.stamethyst.config.LauncherIconMode
import io.stamethyst.config.LauncherThemeColor
import io.stamethyst.config.LauncherThemeMode
import io.stamethyst.config.RenderSurfaceBackend
import io.stamethyst.config.RichPresenceDisplayPreferences
import io.stamethyst.config.SpecialKeyInputMode
import io.stamethyst.config.TouchMouseInteractionMode
import io.stamethyst.ui.badge.BadgeStateStore
import io.stamethyst.ui.preferences.LauncherPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object SettingsRepository {
    data class SettingsSnapshot(
        val themeMode: LauncherThemeMode,
        val themeColor: LauncherThemeColor,
        val launcherIconMode: LauncherIconMode,
        val chromeBackgroundOpacity: Float,
        val launcherBlurDisabled: Boolean,
        val modPageLayout: ModPageLayout,
        val bootOverlayStyle: BootOverlayStyle,
        val bootOverlayAnimation: BootOverlayAnimation,
        val bootOverlayImageConfig: BootOverlayImageConfig,
        val accelerationStrategy: io.stamethyst.backend.network.AccelerationStrategy,
        val localTestCloudControlEnabled: Boolean,
        val steamAchievementDebugModeEnabled: Boolean,
        val slingBreakAudioDebugModeEnabled: Boolean,
        val localTestOnlineServiceBaseUrl: String,
        val localTestConfigServerUrl: String,
        val localTestEntryNodeUrl: String,
        val playerName: String,
        val rendering: RenderingSnapshot,
        val jvm: JvmSnapshot,
        val input: InputSnapshot,
        val diagnostics: DiagnosticsSnapshot,
        val market: MarketSnapshot,
        val steam: SteamPreferencesSnapshot,
        val compatibility: CompatibilitySnapshot
    )

    data class RenderingSnapshot(
        val renderScale: Float,
        val targetFps: Float,
        val nonRecommendedFpsEnabled: Boolean,
        val framePacingMode: FramePacingMode,
        val virtualResolutionMode: VirtualResolutionMode,
        val renderSurfaceBackend: RenderSurfaceBackend,
        val rendererSelectionMode: RendererSelectionMode,
        val manualRendererBackend: RendererBackend,
        val mobileGluesSettings: MobileGluesSettings,
        val gpuResourceGuardianMode: GpuResourceGuardianMode,
        val gpuResourceGuardianPressureDownscaleEnabled: Boolean
    )

    data class JvmSnapshot(
        val heapMaxMb: Int,
        val heapStartMb: Int,
        val tieredStopAtLevel: Int,
        val compressedPointersEnabled: Boolean,
        val stringDeduplicationEnabled: Boolean
    )

    data class InputSnapshot(
        val backBehavior: BackBehavior,
        val manualDismissBootOverlay: Boolean,
        val specialKeyInputMode: SpecialKeyInputMode,
        val showFloatingMouseWindow: Boolean,
        val touchMouseInteractionMode: TouchMouseInteractionMode,
        val touchDoubleClickAsRightClick: Boolean,
        val ignoreLongPressRightClickWhilePlayingCard: Boolean,
        val builtInSoftKeyboardEnabled: Boolean,
        val autoPopupKeyboardEnabled: Boolean,
        val floatingToolButtons: Set<String>,
        val hapticFeedbackEnabled: Boolean,
        val autoSwitchLeftAfterRightClick: Boolean,
        val showModFileName: Boolean,
        val mobileHudEnabled: Boolean,
        val compendiumUpgradeTouchFixEnabled: Boolean,
        val togetherInSpireRouteLockEnabled: Boolean,
        val togetherInSpireEasyTierAutofillEnabled: Boolean,
        val avoidDisplayCutout: Boolean,
        val cropScreenBottom: Boolean,
        val gameDisplayRegion: io.stamethyst.backend.render.GameDisplayRegion?,
        val ramSaverEnabled: Boolean,
        val ramSaverOptimizations: Map<io.stamethyst.config.RamSaverOptimization, Boolean>,
        val cardArtPlaceholder: io.stamethyst.config.CardArtPlaceholder,
        val mtsPatchCacheEnabled: Boolean,
        val mtsCacheStartupOptimizations: Map<io.stamethyst.config.MtsCacheStartupOptimization, Boolean>,
        val keepScreenOnTimeoutMinutes: Int,
        val touchscreenEnabled: Boolean,
        val cardPlayOptimizationMode: CardPlayOptimizationMode,
        val touchIndicatorEnabled: Boolean,
        val hideEnemyPanelWhileTargeting: Boolean =
            GameplaySettingsService.DEFAULT_HIDE_ENEMY_PANEL_WHILE_TARGETING,
        val fontScale: Float,
        val largerUiEnabled: Boolean
    )

    data class DiagnosticsSnapshot(
        val showGamePerformanceOverlay: Boolean,
        val performanceOverlaySettings: io.stamethyst.config.PerformanceOverlaySettings = io.stamethyst.config.PerformanceOverlaySettings(),
        val sustainedPerformanceModeEnabled: Boolean,
        val lwjglDebugEnabled: Boolean,
        val preloadAllJreLibrariesEnabled: Boolean,
        val logcatCaptureEnabled: Boolean,
        val launcherLogcatCaptureEnabled: Boolean,
        val jvmLogcatMirrorEnabled: Boolean,
        val gpuResourceDiagEnabled: Boolean,
        val arthasAnalysisEnabled: Boolean,
        val gdxPadCursorDebugEnabled: Boolean,
        val glBridgeSwapHeartbeatDebugEnabled: Boolean
    )

    data class MarketSnapshot(
        val workshopMaxConcurrentDownloads: Int,
        val workshopDownloadThreads: Int,
        val workshopWattAccelerationEnabled: Boolean,
        val workshopSteamLanguage: SteamLanguagePreference,
        val workshopDefaultSort: WorkshopBrowseSort,
        val workshopAutoImportEnabled: Boolean,
        val workshopAutoImportAtlasDownscaleEnabled: Boolean,
        val workshopAutoImportAtlasDownscaleMaxEdgePx: Int,
    )

    data class SteamPreferencesSnapshot(
        val wattAccelerationEnabled: Boolean,
        val autoLaunchAfterSyncEnabled: Boolean,
        val syncDisabled: Boolean,
        val gamePresenceEnabled: Boolean,
        val richPresenceDisplayPreferences: RichPresenceDisplayPreferences,
        val achievementSyncEnabled: Boolean,
        val achievementUnlockNotificationEnabled: Boolean,
        val leaderboardUploadEnabled: Boolean,
    )

    data class CompatibilitySnapshot(
        val globalAtlasFilterCompatEnabled: Boolean,
        val modManifestRootCompatEnabled: Boolean,
        val runtimeTextureCompatEnabled: Boolean,
        val nativeTouchscreenAllowlistCompatEnabled: Boolean,
        val texturePressureDownscaleDivisor: Int,
        val forceLinearMipmapFilterEnabled: Boolean,
        val runtimeDownscaleMaterialPolicy: RuntimeDownscaleMaterialPolicy,
        val importDownscaleMaterialPolicy: ImportDownscaleMaterialPolicy
    )

    data class UpdateStateSnapshot(
        val autoCheckUpdatesEnabled: Boolean,
        val preferredUpdateMirror: UpdateSource,
        val availableUpdateMirrors: List<UpdateSource>,
        val currentVersionText: String,
        val statusSummary: String,
        val lastCheckedAtText: String? = null,
        val lastKnownRemoteTag: String? = null,
        val lastMetadataSourceDisplayName: String? = null,
        val lastErrorSummary: String? = null,
        val hasStoredUpdateAvailable: Boolean = false,
        val slingBreakLastCheckedAtText: String? = null,
        val slingBreakLastKnownRemoteTag: String? = null,
        val slingBreakLastMetadataSourceDisplayName: String? = null,
        val slingBreakLastErrorSummary: String? = null,
    )

    fun loadThemeMode(context: Context): LauncherThemeMode {
        return LauncherPreferences.readThemeMode(context)
    }

    fun loadThemeColor(context: Context): LauncherThemeColor {
        return LauncherPreferences.readThemeColor(context)
    }

    fun loadLauncherIconMode(context: Context): LauncherIconMode {
        return LauncherPreferences.readLauncherIconMode(context)
    }

    fun loadLauncherBlurDisabled(context: Context): Boolean {
        return LauncherPreferences.readLauncherBlurDisabled(context)
    }

    fun loadChromeBackgroundOpacity(context: Context): Float {
        return LauncherPreferences.readChromeBackgroundOpacity(context)
    }

    fun loadBootOverlayAnimation(context: Context): BootOverlayAnimation {
        return LauncherPreferences.readBootOverlayAnimation(context)
    }

    fun loadBootOverlayStyle(context: Context): BootOverlayStyle {
        return LauncherPreferences.readBootOverlayStyle(context)
    }

    fun loadBootOverlayImageConfig(context: Context): BootOverlayImageConfig {
        return LauncherPreferences.readBootOverlayImageConfig(context)
    }

    fun loadSettingsSnapshot(context: Context): SettingsSnapshot {
        val renderSurfaceBackend = LauncherPreferences.readRenderSurfaceBackend(context)
        val rendererSelectionMode = LauncherPreferences.readRendererSelectionMode(context)
        val manualRendererBackend = LauncherPreferences.readManualRendererBackend(context)
        val mobileGluesSettings = LauncherPreferences.readMobileGluesSettings(context)
        val heapMaxMb = LauncherPreferences.readJvmHeapMaxMb(context)
        return SettingsSnapshot(
            themeMode = LauncherPreferences.readThemeMode(context),
            themeColor = LauncherPreferences.readThemeColor(context),
            launcherIconMode = LauncherPreferences.readLauncherIconMode(context),
            chromeBackgroundOpacity = LauncherPreferences.readChromeBackgroundOpacity(context),
            launcherBlurDisabled = LauncherPreferences.readLauncherBlurDisabled(context),
            modPageLayout = LauncherPreferences.readModPageLayout(context),
            bootOverlayStyle = LauncherPreferences.readBootOverlayStyle(context),
            bootOverlayAnimation = LauncherPreferences.readBootOverlayAnimation(context),
            bootOverlayImageConfig = LauncherPreferences.readBootOverlayImageConfig(context),
            accelerationStrategy = LauncherPreferences.readAccelerationStrategy(context),
            localTestCloudControlEnabled = LauncherPreferences.isLocalTestCloudControlEnabled(context),
            steamAchievementDebugModeEnabled = LauncherPreferences.isSteamAchievementDebugModeEnabled(context),
            slingBreakAudioDebugModeEnabled = LauncherPreferences.isSlingBreakAudioDebugModeEnabled(context),
            localTestOnlineServiceBaseUrl = LauncherPreferences.readLocalTestOnlineServiceBaseUrl(context),
            localTestConfigServerUrl = LauncherPreferences.readLocalTestConfigServerUrl(context),
            localTestEntryNodeUrl = LauncherPreferences.readLocalTestEntryNodeUrl(context),
            playerName = LauncherPreferences.readPlayerName(context),
            rendering = RenderingSnapshot(
                renderScale = RenderScaleService.readValue(context),
                targetFps = LauncherPreferences.readTargetFpsValue(context),
                nonRecommendedFpsEnabled = LauncherPreferences.isNonRecommendedFpsEnabled(context),
                framePacingMode = LauncherPreferences.readFramePacingMode(context),
                virtualResolutionMode = LauncherPreferences.readVirtualResolutionMode(context),
                renderSurfaceBackend = renderSurfaceBackend,
                rendererSelectionMode = rendererSelectionMode,
                manualRendererBackend = manualRendererBackend,
                mobileGluesSettings = mobileGluesSettings,
                gpuResourceGuardianMode = LauncherPreferences.readGpuResourceGuardianMode(context),
                gpuResourceGuardianPressureDownscaleEnabled =
                    LauncherPreferences.isGpuResourceGuardianPressureDownscaleEnabled(context)
            ),
            jvm = JvmSnapshot(
                heapMaxMb = heapMaxMb,
                heapStartMb = LauncherPreferences.resolveJvmHeapStartMb(heapMaxMb),
                tieredStopAtLevel = LauncherPreferences.readJvmTieredStopAtLevel(context),
                compressedPointersEnabled = LauncherPreferences.isJvmCompressedPointersEnabled(context),
                stringDeduplicationEnabled = LauncherPreferences.isJvmStringDeduplicationEnabled(context)
            ),
            input = InputSnapshot(
                backBehavior = LauncherPreferences.readBackBehavior(context),
                manualDismissBootOverlay = LauncherPreferences.readManualDismissBootOverlay(context),
                specialKeyInputMode = LauncherPreferences.readSpecialKeyInputMode(context),
                showFloatingMouseWindow = LauncherPreferences.readShowFloatingMouseWindow(context),
                touchMouseInteractionMode = LauncherPreferences.readTouchMouseInteractionMode(context),
                touchDoubleClickAsRightClick = LauncherPreferences.readTouchDoubleClickAsRightClick(context),
                ignoreLongPressRightClickWhilePlayingCard =
                    LauncherPreferences.readIgnoreLongPressRightClickWhilePlayingCard(context),
                builtInSoftKeyboardEnabled =
                    LauncherPreferences.isBuiltInSoftKeyboardEnabled(context),
                autoPopupKeyboardEnabled =
                    LauncherPreferences.isAutoPopupKeyboardEnabled(context),
                floatingToolButtons = LauncherPreferences.readFloatingToolButtons(context),
                hapticFeedbackEnabled = LauncherPreferences.isHapticFeedbackEnabled(context),
                autoSwitchLeftAfterRightClick = LauncherPreferences.readAutoSwitchLeftAfterRightClick(context),
                showModFileName = LauncherPreferences.readShowModFileName(context),
                mobileHudEnabled = LauncherPreferences.readMobileHudEnabled(context),
                compendiumUpgradeTouchFixEnabled =
                    LauncherPreferences.readCompendiumUpgradeTouchFixEnabled(context),
                togetherInSpireRouteLockEnabled =
                    LauncherPreferences.isTogetherInSpireRouteLockEnabled(context),
                togetherInSpireEasyTierAutofillEnabled =
                    LauncherPreferences.isTogetherInSpireEasyTierAutofillEnabled(context),
                avoidDisplayCutout = LauncherPreferences.isDisplayCutoutAvoidanceEnabled(context),
                cropScreenBottom = LauncherPreferences.isScreenBottomCropEnabled(context),
                gameDisplayRegion = LauncherPreferences.readGameDisplayRegion(context),
                ramSaverEnabled = LauncherPreferences.isRamSaverEnabled(context),
                ramSaverOptimizations = LauncherPreferences.readRamSaverOptimizations(context),
                cardArtPlaceholder = LauncherConfig.readCardArtPlaceholder(context),
                mtsPatchCacheEnabled = LauncherPreferences.isMtsPatchCacheEnabled(context),
                mtsCacheStartupOptimizations = io.stamethyst.config.LauncherConfig.readMtsCacheStartupOptimizations(context),
                keepScreenOnTimeoutMinutes = LauncherPreferences.readKeepScreenOnTimeoutMinutes(context),
                touchscreenEnabled = GameplaySettingsService.readTouchscreenEnabled(context),
                cardPlayOptimizationMode =
                    GameplaySettingsService.readCardPlayOptimizationMode(context),
                touchIndicatorEnabled = GameplaySettingsService.readTouchIndicatorEnabled(context),
                hideEnemyPanelWhileTargeting = GameplaySettingsService.readHideEnemyPanelWhileTargeting(context),
                fontScale = GameplaySettingsService.readFontScale(context),
                largerUiEnabled = GameplaySettingsService.readLargerUiEnabled(context)
            ),
            diagnostics = DiagnosticsSnapshot(
                showGamePerformanceOverlay = LauncherPreferences.isGamePerformanceOverlayEnabled(context),
                performanceOverlaySettings = LauncherConfig.readPerformanceOverlaySettings(context),
                sustainedPerformanceModeEnabled =
                    LauncherPreferences.isSustainedPerformanceModeEnabled(context),
                lwjglDebugEnabled = LauncherPreferences.isLwjglDebugEnabled(context),
                preloadAllJreLibrariesEnabled =
                    LauncherPreferences.isPreloadAllJreLibrariesEnabled(context),
                logcatCaptureEnabled = LauncherPreferences.isLogcatCaptureEnabled(context),
                launcherLogcatCaptureEnabled =
                    LauncherPreferences.isLauncherLogcatCaptureEnabled(context),
                jvmLogcatMirrorEnabled = LauncherPreferences.isJvmLogcatMirrorEnabled(context),
                gpuResourceDiagEnabled = LauncherPreferences.isGpuResourceDiagEnabled(context),
                arthasAnalysisEnabled = LauncherPreferences.isArthasAnalysisEnabled(context),
                gdxPadCursorDebugEnabled = LauncherPreferences.isGdxPadCursorDebugEnabled(context),
                glBridgeSwapHeartbeatDebugEnabled =
                    LauncherPreferences.isGlBridgeSwapHeartbeatDebugEnabled(context)
            ),
            market = MarketSnapshot(
                workshopMaxConcurrentDownloads = LauncherPreferences.readWorkshopMaxConcurrentDownloads(context),
                workshopDownloadThreads = LauncherPreferences.readWorkshopDownloadThreads(context),
                workshopWattAccelerationEnabled = LauncherPreferences.isWorkshopWattAccelerationEnabled(context),
                workshopSteamLanguage = LauncherPreferences.readWorkshopSteamLanguage(context),
                workshopDefaultSort = LauncherPreferences.readWorkshopDefaultSort(context),
                workshopAutoImportEnabled = LauncherPreferences.isWorkshopAutoImportEnabled(context),
                workshopAutoImportAtlasDownscaleEnabled =
                    ImportPatchRegistry.isEnabled(context, AtlasOfflineDownscalePatchModule.id),
                workshopAutoImportAtlasDownscaleMaxEdgePx =
                    LauncherPreferences.readWorkshopAutoImportAtlasDownscaleMaxEdgePx(context),
            ),
            steam = SteamPreferencesSnapshot(
                wattAccelerationEnabled = LauncherPreferences.isSteamCloudWattAccelerationEnabled(context),
                autoLaunchAfterSyncEnabled = LauncherPreferences.isSteamCloudAutoLaunchAfterSyncEnabled(context),
                syncDisabled = LauncherPreferences.isSteamCloudSyncDisabled(context),
                gamePresenceEnabled = LauncherPreferences.isSteamGamePresenceEnabled(context),
                richPresenceDisplayPreferences = LauncherPreferences.readRichPresenceDisplayPreferences(context),
                achievementSyncEnabled = LauncherPreferences.isSteamAchievementSyncEnabled(context),
                achievementUnlockNotificationEnabled = LauncherPreferences.isAchievementUnlockNotificationEnabled(context),
                leaderboardUploadEnabled = LauncherPreferences.isSteamLeaderboardUploadEnabled(context),
            ),
            compatibility = CompatibilitySnapshot(
                globalAtlasFilterCompatEnabled =
                    ImportPatchRegistry.isEnabled(context, AtlasFilterPatchModule.id),
                modManifestRootCompatEnabled =
                    CompatibilitySettings.isModManifestRootCompatEnabled(context),
                runtimeTextureCompatEnabled = CompatibilitySettings.isRuntimeTextureCompatEnabled(context),
                nativeTouchscreenAllowlistCompatEnabled =
                    CompatibilitySettings.isNativeTouchscreenAllowlistCompatEnabled(context),
                texturePressureDownscaleDivisor =
                    CompatibilitySettings.readTexturePressureDownscaleDivisor(context),
                forceLinearMipmapFilterEnabled =
                    CompatibilitySettings.isForceLinearMipmapFilterEnabled(context),
                runtimeDownscaleMaterialPolicy =
                    CompatibilitySettings.readRuntimeDownscaleMaterialPolicy(context),
                importDownscaleMaterialPolicy =
                    CompatibilitySettings.readImportDownscaleMaterialPolicy(context)
            )
        )
    }

    fun loadUpdateStateSnapshot(context: Context): UpdateStateSnapshot {
        val lastCheckedAtMs = LauncherPreferences.readLastUpdateCheckAtMs(context)
        val remoteTag = LauncherPreferences.readLastKnownRemoteTag(context)
        val errorSummary = LauncherPreferences.readLastUpdateErrorSummary(context)
        val hasStoredUpdate = errorSummary.isNullOrBlank() &&
            !remoteTag.isNullOrBlank() &&
            LauncherUpdateVersioning.isRemoteNewer(BuildConfig.VERSION_NAME, remoteTag)
        val slingBreakLastCheckedAtMs = LauncherPreferences.readSlingBreakLastUpdateCheckAtMs(context)
        return UpdateStateSnapshot(
            autoCheckUpdatesEnabled = LauncherPreferences.isAutoCheckUpdatesEnabled(context),
            preferredUpdateMirror = UpdateMirrorManager.current(context),
            availableUpdateMirrors = UpdateMirrorManager.selectableSources(context),
            currentVersionText = BuildConfig.VERSION_NAME,
            statusSummary = buildUpdateStatusSummary(context),
            lastCheckedAtText = lastCheckedAtMs.takeIf { it > 0L }?.let(::formatCompactUpdateCheckTime),
            lastKnownRemoteTag = remoteTag,
            lastMetadataSourceDisplayName = resolveUpdateSourceDisplayName(
                LauncherPreferences.readLastSuccessfulMetadataSourceId(context)
            ),
            lastErrorSummary = errorSummary,
            hasStoredUpdateAvailable = hasStoredUpdate,
            slingBreakLastCheckedAtText = slingBreakLastCheckedAtMs
                .takeIf { it > 0L }
                ?.let(::formatCompactUpdateCheckTime),
            slingBreakLastKnownRemoteTag = LauncherPreferences.readSlingBreakLastKnownRemoteTag(context),
            slingBreakLastMetadataSourceDisplayName = resolveUpdateSourceDisplayName(
                LauncherPreferences.readSlingBreakLastSuccessfulMetadataSourceId(context)
            ),
            slingBreakLastErrorSummary = LauncherPreferences.readSlingBreakLastUpdateErrorSummary(context),
        )
    }

    fun resetLauncherSettingsToDefaults(context: Context) {
        BadgeStateStore.setTierEditingEnabled(context, false)
        LauncherPreferences.saveModPageLayout(context, LauncherPreferences.DEFAULT_MOD_PAGE_LAYOUT)
        LauncherPreferences.saveLauncherBlurDisabled(
            context,
            LauncherPreferences.DEFAULT_LAUNCHER_BLUR_DISABLED
        )
        LauncherPreferences.saveThemeMode(context, LauncherPreferences.DEFAULT_THEME_MODE)
        LauncherPreferences.saveThemeColor(context, LauncherPreferences.DEFAULT_THEME_COLOR)
        LauncherPreferences.saveLauncherIconMode(
            context,
            LauncherPreferences.DEFAULT_LAUNCHER_ICON_MODE
        )
        LauncherPreferences.saveChromeBackgroundOpacity(
            context,
            LauncherPreferences.DEFAULT_CHROME_BACKGROUND_OPACITY
        )
        LauncherPreferences.saveBootOverlayStyle(
            context,
            LauncherPreferences.DEFAULT_BOOT_OVERLAY_STYLE
        )
        LauncherPreferences.saveBootOverlayAnimation(
            context,
            LauncherPreferences.DEFAULT_BOOT_OVERLAY_ANIMATION
        )
        BootOverlayImageService.reset(context)
        LauncherPreferences.saveBootOverlayImageConfig(context, BootOverlayImageConfig())
        LauncherPreferences.savePlayerName(context, LauncherPreferences.DEFAULT_PLAYER_NAME)
        RenderScaleService.reset(context)
        LauncherPreferences.saveTargetFps(context, LauncherPreferences.DEFAULT_TARGET_FPS)
        LauncherConfig.setForceHighRefreshRateEnabled(
            context,
            LauncherConfig.DEFAULT_FORCE_HIGH_REFRESH_RATE
        )
        LauncherPreferences.saveVirtualResolutionMode(
            context,
            LauncherPreferences.DEFAULT_VIRTUAL_RESOLUTION_MODE
        )
        LauncherPreferences.saveRenderSurfaceBackend(
            context,
            LauncherPreferences.DEFAULT_RENDER_SURFACE_BACKEND
        )
        LauncherPreferences.saveRendererSelectionMode(
            context,
            LauncherPreferences.DEFAULT_RENDERER_SELECTION_MODE
        )
        LauncherPreferences.saveManualRendererBackend(
            context,
            LauncherPreferences.DEFAULT_MANUAL_RENDERER_BACKEND
        )
        LauncherPreferences.saveMobileGluesSettings(context, defaultMobileGluesSettings())
        MobileGluesConfigFile.syncFromLauncherPreferences(context)
        LauncherPreferences.saveBackBehavior(context, LauncherPreferences.DEFAULT_BACK_BEHAVIOR)
        LauncherPreferences.saveManualDismissBootOverlay(
            context,
            LauncherPreferences.DEFAULT_MANUAL_DISMISS_BOOT_OVERLAY
        )
        LauncherPreferences.saveSpecialKeyInputMode(
            context,
            LauncherPreferences.DEFAULT_SPECIAL_KEY_INPUT_MODE
        )
        LauncherPreferences.saveTouchMouseInteractionMode(
            context,
            LauncherPreferences.DEFAULT_TOUCH_MOUSE_INTERACTION_MODE
        )
        LauncherPreferences.saveTouchDoubleClickAsRightClick(
            context,
            LauncherPreferences.DEFAULT_TOUCH_DOUBLE_CLICK_AS_RIGHT_CLICK
        )
        LauncherPreferences.saveIgnoreLongPressRightClickWhilePlayingCard(
            context,
            LauncherPreferences.DEFAULT_IGNORE_LONG_PRESS_RIGHT_CLICK_WHILE_PLAYING_CARD
        )
        LauncherPreferences.setBuiltInSoftKeyboardEnabled(
            context,
            LauncherPreferences.DEFAULT_BUILT_IN_SOFT_KEYBOARD_ENABLED
        )
        LauncherPreferences.saveFloatingToolButtons(
            context,
            LauncherPreferences.DEFAULT_FLOATING_TOOL_BUTTONS
        )
        LauncherPreferences.setHapticFeedbackEnabled(
            context,
            LauncherPreferences.DEFAULT_HAPTIC_FEEDBACK_ENABLED
        )
        LauncherPreferences.saveAutoSwitchLeftAfterRightClick(
            context,
            LauncherPreferences.DEFAULT_AUTO_SWITCH_LEFT_AFTER_RIGHT_CLICK
        )
        LauncherPreferences.saveShowModFileName(
            context,
            LauncherPreferences.DEFAULT_SHOW_MOD_FILE_NAME
        )
        LauncherPreferences.saveMobileHudEnabled(
            context,
            LauncherPreferences.DEFAULT_MOBILE_HUD_ENABLED
        )
        LauncherPreferences.saveCompendiumUpgradeTouchFixEnabled(
            context,
            LauncherPreferences.DEFAULT_COMPENDIUM_UPGRADE_TOUCH_FIX_ENABLED
        )
        LauncherPreferences.setTogetherInSpireRouteLockEnabled(
            context,
            LauncherPreferences.DEFAULT_TOGETHER_IN_SPIRE_ROUTE_LOCK_ENABLED
        )
        LauncherPreferences.setTogetherInSpireEasyTierAutofillEnabled(
            context,
            LauncherPreferences.DEFAULT_TOGETHER_IN_SPIRE_EASYTIER_AUTOFILL_ENABLED
        )
        LauncherPreferences.setDisplayCutoutAvoidanceEnabled(
            context,
            LauncherPreferences.DEFAULT_AVOID_DISPLAY_CUTOUT
        )
        LauncherPreferences.setScreenBottomCropEnabled(
            context,
            LauncherPreferences.DEFAULT_CROP_SCREEN_BOTTOM
        )
        LauncherPreferences.saveGameDisplayRegion(
            context,
            io.stamethyst.backend.render.GameDisplayRegion.FULLSCREEN
        )
        LauncherPreferences.setRamSaverEnabled(
            context,
            LauncherPreferences.DEFAULT_RAM_SAVER_ENABLED
        )
        LauncherPreferences.setMtsPatchCacheEnabled(
            context,
            LauncherPreferences.DEFAULT_MTS_PATCH_CACHE_ENABLED
        )
        if (!LauncherPreferences.DEFAULT_MTS_PATCH_CACHE_ENABLED) {
            MtsPatchCacheCoordinator.clear(context)
        }
        io.stamethyst.config.MtsCacheStartupOptimization.entries.forEach {
            io.stamethyst.config.LauncherConfig.setMtsCacheStartupOptimization(context, it, false)
        }
        LauncherPreferences.saveKeepScreenOnTimeoutMinutes(
            context,
            LauncherPreferences.DEFAULT_KEEP_SCREEN_ON_TIMEOUT_MINUTES
        )
        LauncherPreferences.setGamePerformanceOverlayEnabled(
            context,
            LauncherPreferences.DEFAULT_SHOW_GAME_PERFORMANCE_OVERLAY
        )
        LauncherConfig.savePerformanceOverlaySettings(context, io.stamethyst.config.PerformanceOverlaySettings())
        LauncherPreferences.setSustainedPerformanceModeEnabled(
            context,
            LauncherPreferences.DEFAULT_SUSTAINED_PERFORMANCE_MODE_ENABLED
        )
        LauncherPreferences.setLwjglDebugEnabled(context, LauncherPreferences.DEFAULT_LWJGL_DEBUG)
        LauncherPreferences.setPreloadAllJreLibrariesEnabled(
            context,
            LauncherPreferences.DEFAULT_PRELOAD_ALL_JRE_LIBRARIES
        )
        LauncherPreferences.setLogcatCaptureEnabled(
            context,
            LauncherPreferences.DEFAULT_LOGCAT_CAPTURE_ENABLED
        )
        LauncherPreferences.setLauncherLogcatCaptureEnabled(
            context,
            LauncherPreferences.DEFAULT_LAUNCHER_LOGCAT_CAPTURE_ENABLED
        )
        LauncherPreferences.setJvmLogcatMirrorEnabled(
            context,
            LauncherPreferences.DEFAULT_JVM_LOGCAT_MIRROR_ENABLED
        )
        LauncherPreferences.setGpuResourceDiagEnabled(
            context,
            LauncherPreferences.DEFAULT_GPU_RESOURCE_DIAG_ENABLED
        )
        LauncherPreferences.resetGpuResourceGuardianMode(context)
        LauncherPreferences.resetAccelerationStrategy(context)
        LauncherPreferences.setGdxPadCursorDebugEnabled(
            context,
            LauncherPreferences.DEFAULT_GDX_PAD_CURSOR_DEBUG
        )
        LauncherPreferences.setSlingBreakAudioDebugModeEnabled(context, false)
        LauncherPreferences.setGlBridgeSwapHeartbeatDebugEnabled(
            context,
            LauncherPreferences.DEFAULT_GLBRIDGE_SWAP_HEARTBEAT_DEBUG
        )
        LauncherPreferences.saveJvmHeapMaxMb(context, LauncherPreferences.DEFAULT_JVM_HEAP_MAX_MB)
        LauncherPreferences.saveJvmTieredStopAtLevel(
            context,
            LauncherPreferences.DEFAULT_JVM_TIERED_STOP_AT_LEVEL
        )
        LauncherPreferences.setJvmCompressedPointersEnabled(
            context,
            LauncherPreferences.DEFAULT_JVM_COMPRESSED_POINTERS_ENABLED
        )
        LauncherPreferences.setJvmStringDeduplicationEnabled(
            context,
            LauncherPreferences.DEFAULT_JVM_STRING_DEDUPLICATION_ENABLED
        )
        GameplaySettingsService.saveTouchscreenInputMode(
            context,
            GameplaySettingsService.DEFAULT_TOUCHSCREEN_INPUT_MODE
        )
        GameplaySettingsService.saveCardPlayOptimizationMode(
            context,
            GameplaySettingsService.DEFAULT_CARD_PLAY_OPTIMIZATION_MODE
        )
        GameplaySettingsService.saveFontScale(context, GameplaySettingsService.DEFAULT_FONT_SCALE)
        GameplaySettingsService.saveLargerUiEnabled(
            context,
            GameplaySettingsService.DEFAULT_LARGER_UI_ENABLED
        )
        LauncherPreferences.setAutoCheckUpdatesEnabled(
            context,
            LauncherPreferences.DEFAULT_AUTO_CHECK_UPDATES_ENABLED
        )
        LauncherPreferences.savePreferredUpdateMirrorId(
            context,
            LauncherPreferences.DEFAULT_PREFERRED_UPDATE_MIRROR_ID
        )
        LauncherPreferences.setSteamCloudWattAccelerationEnabled(
            context,
            LauncherPreferences.DEFAULT_STEAM_CLOUD_WATT_ACCELERATION_ENABLED
        )
        LauncherPreferences.saveWorkshopMaxConcurrentDownloads(
            context,
            LauncherPreferences.DEFAULT_WORKSHOP_MAX_CONCURRENT_DOWNLOADS
        )
        LauncherPreferences.saveWorkshopDownloadThreads(
            context,
            LauncherPreferences.DEFAULT_WORKSHOP_DOWNLOAD_THREADS
        )
        LauncherPreferences.setWorkshopWattAccelerationEnabled(
            context,
            LauncherPreferences.DEFAULT_WORKSHOP_WATT_ACCELERATION_ENABLED
        )
        LauncherPreferences.saveWorkshopSteamLanguage(
            context,
            LauncherPreferences.DEFAULT_WORKSHOP_STEAM_LANGUAGE
        )
        LauncherPreferences.setWorkshopAutoImportEnabled(
            context,
            LauncherPreferences.DEFAULT_WORKSHOP_AUTO_IMPORT_ENABLED
        )
        LauncherPreferences.saveWorkshopAutoImportAtlasDownscaleMaxEdgePx(
            context,
            LauncherPreferences.DEFAULT_WORKSHOP_AUTO_IMPORT_ATLAS_DOWNSCALE_MAX_EDGE_PX
        )
        CompatibilitySettings.resetToDefaults(context)
        ImportPatchSettings.resetToDefaults(context)
    }

    private fun buildUpdateStatusSummary(context: Context): String {
        val lastCheckedAtMs = LauncherPreferences.readLastUpdateCheckAtMs(context)
        if (lastCheckedAtMs <= 0L) {
            return context.getString(R.string.update_status_not_checked)
        }

        val lines = mutableListOf<String>()
        lines += context.getString(
            R.string.update_status_last_checked,
            formatUpdateCheckTime(lastCheckedAtMs)
        )

        val remoteTag = LauncherPreferences.readLastKnownRemoteTag(context)
        if (!remoteTag.isNullOrBlank()) {
            lines += context.getString(R.string.update_status_remote_version, remoteTag)
        }

        val metadataSource = resolveUpdateSourceDisplayName(
            LauncherPreferences.readLastSuccessfulMetadataSourceId(context)
        )
        if (metadataSource != null) {
            lines += context.getString(R.string.update_status_metadata_source, metadataSource)
        }

        val errorSummary = LauncherPreferences.readLastUpdateErrorSummary(context)
        if (!errorSummary.isNullOrBlank()) {
            lines += context.getString(
                R.string.update_status_result,
                context.getString(R.string.update_status_result_failed)
            )
            lines += errorSummary
            return lines.joinToString("\n")
        }

        val hasUpdate = !remoteTag.isNullOrBlank() &&
            LauncherUpdateVersioning.isRemoteNewer(BuildConfig.VERSION_NAME, remoteTag)
        lines += context.getString(
            R.string.update_status_result,
            if (hasUpdate) {
                context.getString(R.string.update_status_result_available)
            } else {
                context.getString(R.string.update_status_result_latest)
            }
        )

        return lines.joinToString("\n")
    }

    private fun defaultMobileGluesSettings(): MobileGluesSettings {
        return MobileGluesSettings(
            anglePolicy = LauncherPreferences.DEFAULT_MOBILEGLUES_ANGLE_POLICY,
            noErrorPolicy = LauncherPreferences.DEFAULT_MOBILEGLUES_NO_ERROR_POLICY,
            multidrawMode = LauncherPreferences.DEFAULT_MOBILEGLUES_MULTIDRAW_MODE,
            extComputeShaderEnabled = LauncherPreferences.DEFAULT_MOBILEGLUES_EXT_COMPUTE_SHADER_ENABLED,
            extTimerQueryEnabled = LauncherPreferences.DEFAULT_MOBILEGLUES_EXT_TIMER_QUERY_ENABLED,
            extDirectStateAccessEnabled =
                LauncherPreferences.DEFAULT_MOBILEGLUES_EXT_DIRECT_STATE_ACCESS_ENABLED,
            glslCacheSizePreset = LauncherPreferences.DEFAULT_MOBILEGLUES_GLSL_CACHE_SIZE_PRESET,
            angleDepthClearFixMode = LauncherPreferences.DEFAULT_MOBILEGLUES_ANGLE_DEPTH_CLEAR_FIX_MODE,
            customGlVersion = LauncherPreferences.DEFAULT_MOBILEGLUES_CUSTOM_GL_VERSION,
            fsr1QualityPreset = LauncherPreferences.DEFAULT_MOBILEGLUES_FSR1_QUALITY_PRESET
        )
    }

    private fun resolveUpdateSourceDisplayName(sourceId: String?): String? {
        return UpdateMirrorManager.displayNameOf(sourceId)
    }

    private fun formatUpdateCheckTime(timestampMs: Long): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            .format(Date(timestampMs))
    }

    private fun formatCompactUpdateCheckTime(timestampMs: Long): String {
        return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            .format(Date(timestampMs))
    }
}

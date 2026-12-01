package io.stamethyst.ui.settings.sections

import io.stamethyst.ui.settings.baidu.*
import io.stamethyst.ui.settings.common.*
import io.stamethyst.ui.settings.core.*
import io.stamethyst.ui.settings.files.*
import io.stamethyst.ui.settings.first_run.*
import io.stamethyst.ui.settings.mobileglues.*
import io.stamethyst.ui.settings.native_library.*
import io.stamethyst.ui.settings.services.*
import io.stamethyst.ui.settings.steamcloud.*

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import io.stamethyst.R
import io.stamethyst.backend.render.VirtualResolutionMode
import io.stamethyst.backend.update.UpdateSource
import io.stamethyst.backend.workshop.SteamLanguagePreference
import io.stamethyst.backend.workshop.WorkshopBrowseSort
import io.stamethyst.navigation.Route
import io.stamethyst.config.BackBehavior
import io.stamethyst.config.BootOverlayAnimation
import io.stamethyst.config.BootOverlayArtwork
import io.stamethyst.config.BootOverlayImageMode
import io.stamethyst.config.BootOverlayImageSlot
import io.stamethyst.config.BootOverlayStyle
import io.stamethyst.config.CardPlayOptimizationMode
import io.stamethyst.config.LauncherIconMode
import io.stamethyst.config.LauncherThemeColor
import io.stamethyst.config.LauncherThemeMode
import io.stamethyst.config.RenderSurfaceBackend
import io.stamethyst.config.RichPresenceDisplayPreferences
import io.stamethyst.config.SpecialKeyInputMode
import io.stamethyst.config.TouchMouseInteractionMode
import io.stamethyst.config.TouchscreenInputMode
import io.stamethyst.ui.AppSearchBar
import io.stamethyst.ui.SearchHistoryStore
import io.stamethyst.ui.feedback.FeedbackSubmissionNotice
import io.stamethyst.ui.preferences.LauncherPreferences


@OptIn(ExperimentalMaterial3Api::class)
@Preview(showBackground = true, heightDp = 2000)
@Composable
internal fun LauncherSettingsScreenPreview() {
    LauncherSettingsScreenContent(
        uiState = SettingsScreenViewModel.UiState(
            busy = false,
            playerName = "player",
            selectedRenderScale = 1.00f,
             selectedTargetFps = 120f,
            virtualResolutionMode = VirtualResolutionMode.FULLSCREEN_FILL,
            renderSurfaceBackend = RenderSurfaceBackend.SURFACE_VIEW,
            themeMode = LauncherThemeMode.FOLLOW_SYSTEM,
            themeColor = LauncherThemeColor.COLORLESS,
            selectedJvmHeapMaxMb = 512,
            compressedPointersEnabled = false,
            stringDeduplicationEnabled = false,
            jvmHeapMinMb = 256,
            jvmHeapMaxMb = 2048,
            jvmHeapStepMb = 128,
            backBehavior = BackBehavior.EXIT_TO_LAUNCHER,
            manualDismissBootOverlay = false,
            specialKeyInputMode = SpecialKeyInputMode.BUILT_IN_MOD,
            showFloatingMouseWindow = false,
            touchMouseInteractionMode = TouchMouseInteractionMode.OPEN_MENU_ON_TAP,
            builtInSoftKeyboardEnabled = true,
            autoPopupKeyboardEnabled = false,
            hapticFeedbackEnabled = true,
            autoSwitchLeftAfterRightClick = true,
            showModFileName = false,
            mobileHudEnabled = false,
            avoidDisplayCutout = false,
            cropScreenBottom = false,
            showGamePerformanceOverlay = false,
            keepScreenOnTimeoutMinutes = LauncherPreferences.DEFAULT_KEEP_SCREEN_ON_TIMEOUT_MINUTES,
            sustainedPerformanceModeEnabled = true,
            lwjglDebugEnabled = false,
            preloadAllJreLibrariesEnabled = false,
            logcatCaptureEnabled = true,
            launcherLogcatCaptureEnabled = true,
            jvmLogcatMirrorEnabled = false,
            gpuResourceDiagEnabled = false,
            gdxPadCursorDebugEnabled = false,
            glBridgeSwapHeartbeatDebugEnabled = false,
            touchscreenInputMode = TouchscreenInputMode.HYBRID,
            cardPlayOptimizationMode = CardPlayOptimizationMode.RELEASE_POP_BACK,
            gameplayFontScale = 1.50f,
            gameplayLargerUiEnabled = GameplaySettingsService.DEFAULT_LARGER_UI_ENABLED,
            statusText = "desktop-1.0.jar: OK\nBaseMod.jar: OK\nStSLib.jar: OK\nAmethystRuntimeCompat.jar: OK",
            logPathText = "/example/path/to/logs",
             targetFpsOptions = listOf(120f, 60f, 40f, 30f, 24f),
            keepScreenOnTimeoutMinuteOptions = listOf(0, 5, 10, 30, 60),
            updateStatusSummary = "最近检查：2026-03-09 11:20\n远端版本：1.0.6-hotfix1\n结果：发现新版本\n下载源：gh-proxy.com",
            updateLastCheckedAtText = "03-09 11:20",
            updateLastKnownRemoteTag = "1.0.6-hotfix1",
            updateLastMetadataSourceDisplayName = "gh-proxy.com",
            updateHasStoredUpdateAvailable = true,
            slingBreakInstalledVersion = "v0.3.2",
            slingBreakLastCheckedAtText = "03-09 11:20",
            slingBreakLastMetadataSourceDisplayName = "gh-proxy.com",
        ),
        feedbackSubmissionNotice = FeedbackSubmissionNotice(
            title = "反馈已提交",
            message = "GitHub Issue #10 已创建。",
            issueUrl = "https://github.com/ModinMobileSTS/SlayTheAmethystModded/issues/10"
        )
    )
}



@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LauncherSettingsScreenContent(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
    onGoBack: () -> Unit = {},
    showBackButton: Boolean = true,
    onOpenSettingsRoute: (Route) -> Unit = {},
    searchActions: SettingsSearchActions? = null,
    feedbackSubmissionNotice: FeedbackSubmissionNotice? = null,
    onDismissFeedbackSubmissionNotice: () -> Unit = {},
) {
    val blockingInteractionLocked = uiState.busyOperation.locksInteraction(uiState.busy)
    val context = LocalContext.current.applicationContext
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchHistoryExpanded by remember { mutableStateOf(false) }
    var wasSearchKeyboardVisible by remember { mutableStateOf(false) }
    var searchHistory by remember(context) {
        mutableStateOf(SearchHistoryStore.loadSettingsSearchHistory(context))
    }
    val searchKeyboardVisible = WindowInsets.ime.getBottom(density) > 0
    LaunchedEffect(searchKeyboardVisible) {
        if (
            wasSearchKeyboardVisible &&
            !searchKeyboardVisible &&
            searchHistoryExpanded
        ) {
            focusManager.clearFocus(force = true)
            searchHistoryExpanded = false
        }
        wasSearchKeyboardVisible = searchKeyboardVisible
    }
    fun submitSettingsSearch(query: String = searchQuery) {
        val normalizedQuery = query.trim()
        keyboardController?.hide()
        searchHistoryExpanded = false
        if (normalizedQuery.isNotEmpty()) {
            searchHistory = SearchHistoryStore.recordSettingsSearch(context, normalizedQuery)
        }
    }
    val filterKeyword = searchQuery.trim()
    val searchActive = filterKeyword.isNotEmpty()
    val resolvedSearchEntries = SettingsSearchEntries.map { entry ->
        ResolvedSettingsSearchEntry(
            entry = entry,
            title = stringResource(entry.titleResId),
            subtitle = entry.subtitleResId?.let { stringResource(it) },
            aliases = entry.aliases.map { stringResource(it) },
        )
    }
    val searchSections = if (searchActive) {
        SettingsHomeDestinations.mapNotNull { destination ->
            val categoryTitleResId = destination.spec.titleResId
            val categoryTitle = stringResource(categoryTitleResId)
            val categorySubtitle = stringResource(destination.spec.subtitleResId)
            val categoryMatched =
                categoryTitle.contains(filterKeyword, ignoreCase = true) ||
                    categorySubtitle.contains(filterKeyword, ignoreCase = true)
            val matchingEntries = resolvedSearchEntries.filter { item ->
                item.entry.categoryTitleResId == categoryTitleResId &&
                    (
                        categoryMatched ||
                            item.title.contains(filterKeyword, ignoreCase = true) ||
                            item.subtitle?.contains(filterKeyword, ignoreCase = true) == true ||
                            item.aliases.any { it.contains(filterKeyword, ignoreCase = true) }
                        )
            }
            if (!categoryMatched && matchingEntries.isEmpty()) {
                null
            } else {
                SettingsSearchSection(
                    destination = destination,
                    categoryTitle = categoryTitle,
                    categoryMatched = categoryMatched,
                    entries = matchingEntries,
                )
            }
        }
    } else {
        emptyList()
    }

    SettingsRouteScaffold(
        modifier = modifier,
        uiState = uiState,
        spec = SettingsHomeRouteSpec,
        showBackButton = showBackButton,
        onGoBack = onGoBack,
    ) {
        item(key = "settings_search") {
            AppSearchBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                onSearch = { submitSettingsSearch(it) },
                expanded = searchHistoryExpanded,
                onExpandedChange = { searchHistoryExpanded = it },
                history = searchHistory,
                onHistorySelected = { selected ->
                    searchQuery = selected
                    submitSettingsSearch(selected)
                },
                onHistoryDeleted = { entry ->
                    searchHistory = SearchHistoryStore.deleteSettingsSearch(context, entry)
                },
                placeholder = stringResource(R.string.settings_search_placeholder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 0.dp, vertical = 2.dp),
                shape = RoundedCornerShape(16.dp),
            )
        }
        if (searchActive) {
            if (searchSections.isEmpty()) {
                item(key = "settings_search_empty") {
                    Text(
                        text = stringResource(R.string.settings_search_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                    )
                }
            }
            searchSections.forEach { section ->
                item(key = "search_section_${section.destination.route}") {
                    val sectionContent: @Composable () -> Unit = {
                        SettingsGroup(
                            title = section.categoryTitle,
                            dividerStartIndent = 16.dp,
                        ) {
                            if (section.categoryMatched && section.entries.isEmpty()) {
                                item {
                                    SettingsCategoryRow(
                                        iconResId = section.destination.spec.iconResId,
                                        title = section.categoryTitle,
                                        subtitle = stringResource(section.destination.spec.subtitleResId),
                                        enabled = !blockingInteractionLocked,
                                        onClick = { onOpenSettingsRoute(section.destination.route) },
                                    )
                                }
                            }
                            section.entries.forEach { item ->
                                item {
                                    key(item.entry.titleResId) {
                                        SettingsSearchResultItem(
                                            entry = item.entry,
                                            uiState = uiState,
                                            actions = searchActions,
                                            onOpenSettingsRoute = onOpenSettingsRoute,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (searchActions != null && section.destination.route == Route.DeveloperSettings) {
                        SettingsSearchDeveloperWarning(sectionContent)
                    } else {
                        sectionContent()
                    }
                }
            }
        } else {
            val destinationsByRoute = SettingsHomeDestinations.associateBy { it.route }
            val homeGroups = listOf(
                R.string.settings_home_group_general to listOf(
                    Route.SettingsLauncher,
                    Route.SettingsGame,
                    Route.SettingsPerformance,
                ),
                R.string.settings_home_group_services to listOf(
                    Route.SettingsMarketCloud,
                    Route.SettingsLlm,
                    Route.SettingsFeedback,
                    Route.NativeLibraryMarket,
                ),
                R.string.settings_home_group_system to listOf(
                    Route.DeveloperSettings,
                    Route.SettingsAbout,
                ),
            )
            homeGroups.forEachIndexed { groupIndex, (groupTitleResId, routes) ->
                val groupDestinations = routes.mapNotNull { destinationsByRoute[it] }
                if (groupDestinations.isNotEmpty()) {
                    item(key = "settings_home_group_$groupTitleResId") {
                        SettingsGroup(
                            title = stringResource(groupTitleResId),
                            topSpacing = if (groupIndex == 0) 2.dp else 8.dp,
                            dividerStartIndent = 66.dp,
                        ) {
                            groupDestinations.forEach { destination ->
                                item {
                                    val spec = destination.spec
                                    SettingsCategoryRow(
                                        iconResId = spec.iconResId,
                                        title = stringResource(spec.titleResId),
                                        subtitle = stringResource(spec.subtitleResId),
                                        enabled = !blockingInteractionLocked,
                                        onClick = { onOpenSettingsRoute(destination.route) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (destinationsByRoute.containsKey(Route.Feedback)) {
                item(key = Route.Feedback.toString()) {
                    SettingsFeedbackEntryCard(
                        busy = blockingInteractionLocked,
                        onOpenFeedback = { onOpenSettingsRoute(Route.Feedback) },
                        onOpenFeedbackSubscriptions = { onOpenSettingsRoute(Route.FeedbackSubscriptions) },
                        onOpenFeedbackIssueBrowser = { onOpenSettingsRoute(Route.FeedbackIssueBrowser) },
                    )
                }
            }
        }
    }

    SettingsFeedbackSubmissionNoticeDialog(
        notice = feedbackSubmissionNotice,
        onDismiss = onDismissFeedbackSubmissionNotice,
    )
}

private data class ResolvedSettingsSearchEntry(
    val entry: SettingsSearchEntry,
    val title: String,
    val subtitle: String?,
    val aliases: List<String>,
)

private data class SettingsSearchSection(
    val destination: SettingsHomeDestination,
    val categoryTitle: String,
    val categoryMatched: Boolean,
    val entries: List<ResolvedSettingsSearchEntry>,
)

@Composable
internal fun LauncherSettingsLauncherScreenContent(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
    onGoBack: () -> Unit = {},
    onOpenBasicTutorial: () -> Unit = {},
    onThemeModeChanged: (LauncherThemeMode) -> Unit = {},
    onThemeColorChanged: (LauncherThemeColor) -> Unit = {},
    onLauncherIconModeChanged: (LauncherIconMode) -> Unit = {},
    onChromeBackgroundOpacityChanged: (Float) -> Unit = {},
    onLauncherBlurDisabledChanged: (Boolean) -> Unit = {},
    onModPageLayoutChanged: (io.stamethyst.config.ModPageLayout) -> Unit = {},
    onBootOverlayStyleChanged: (BootOverlayStyle) -> Unit = {},
    onPrepareSlingBreak: () -> Unit = {},
    onDismissSlingBreakDependencyFailure: () -> Unit = {},
    onSwitchSlingBreakDownloadMirror: () -> Unit = {},
    onBootOverlayAnimationChanged: (BootOverlayAnimation) -> Unit = {},
    onBootOverlayImageModeChanged: (BootOverlayImageMode) -> Unit = {},
    onBootOverlayArtworkChanged: (BootOverlayArtwork) -> Unit = {},
    onPickBootOverlayImage: (BootOverlayImageSlot) -> Unit = {},
    onResetBootOverlayImages: () -> Unit = {},
    onShowModFileNameChanged: (Boolean) -> Unit = {},
    onAutoCheckUpdatesChanged: (Boolean) -> Unit = {},
    onPreferredUpdateMirrorChanged: (UpdateSource) -> Unit = {},
    onManualCheckUpdates: () -> Unit = {},
    onShowUpdatePrompt: () -> Unit = {},
    onCheckSlingBreakUpdates: () -> Unit = {},
    onInstallSlingBreakUpdate: () -> Unit = {},
    onOpenReleaseHistory: () -> Unit = {},
    onDismissReleaseHistoryDialog: () -> Unit = {},
) {
    SettingsRouteScaffold(
        modifier = modifier,
        uiState = uiState,
        spec = SettingsLauncherRouteSpec,
        onGoBack = onGoBack,
    ) {
        item(key = "launcher_appearance_groups") {
            LauncherAppearanceGroups(
                uiState = uiState,
                actions = AppearanceSettingsActions(
                    onThemeModeChanged = onThemeModeChanged,
                    onThemeColorChanged = onThemeColorChanged,
                    onLauncherIconModeChanged = onLauncherIconModeChanged,
                    onChromeBackgroundOpacityChanged = onChromeBackgroundOpacityChanged,
                    onLauncherBlurDisabledChanged = onLauncherBlurDisabledChanged,
                    onModPageLayoutChanged = onModPageLayoutChanged,
                    onBootOverlayStyleChanged = onBootOverlayStyleChanged,
                    onPrepareSlingBreak = onPrepareSlingBreak,
                    onDismissSlingBreakDependencyFailure = onDismissSlingBreakDependencyFailure,
                    onSwitchSlingBreakDownloadMirror = onSwitchSlingBreakDownloadMirror,
                    onBootOverlayAnimationChanged = onBootOverlayAnimationChanged,
                    onBootOverlayImageModeChanged = onBootOverlayImageModeChanged,
                    onBootOverlayArtworkChanged = onBootOverlayArtworkChanged,
                    onPickBootOverlayImage = onPickBootOverlayImage,
                    onResetBootOverlayImages = onResetBootOverlayImages,
                    onShowModFileNameChanged = onShowModFileNameChanged,
                ),
            )
        }
        item(key = "launcher_update_group") {
            LauncherUpdateGroup(
                uiState = uiState,
                actions = UpdateSettingsActions(
                    onAutoCheckUpdatesChanged = onAutoCheckUpdatesChanged,
                    onPreferredUpdateMirrorChanged = onPreferredUpdateMirrorChanged,
                    onManualCheckUpdates = onManualCheckUpdates,
                    onShowUpdatePrompt = onShowUpdatePrompt,
                    onCheckSlingBreakUpdates = onCheckSlingBreakUpdates,
                    onInstallSlingBreakUpdate = onInstallSlingBreakUpdate,
                    onOpenReleaseHistory = onOpenReleaseHistory,
                    onDismissReleaseHistoryDialog = onDismissReleaseHistoryDialog,
                ),
            )
        }
        item(key = "launcher_help_group") {
            SettingsGroup(
                title = stringResource(R.string.settings_help_section_title),
            ) {
                item {
                    val tutorialEnabled = settingsControlEnabled(!uiState.busy)
                    SettingsGroupedRow(
                        title = stringResource(R.string.settings_basic_tutorial_title),
                        subtitle = stringResource(R.string.settings_basic_tutorial_desc),
                        leadingIcon = SettingsLauncherIcons.Tutorial,
                        trailingContent = {
                            Icon(
                                imageVector = SettingsLauncherIcons.ExternalLink,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                    alpha = if (tutorialEnabled) 0.8f else 0.38f,
                                ),
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        enabled = !uiState.busy,
                        onClick = onOpenBasicTutorial,
                    )
                }
            }
        }
    }

    SlingBreakDependencyDialogs(
        progress = uiState.slingBreakDependencyProgress,
        message = uiState.slingBreakDownloadMessage,
        failure = uiState.slingBreakDependencyFailure,
        slowDownloadSwitch = uiState.slingBreakSlowDownloadSwitch,
        onRetry = onPrepareSlingBreak,
        onSwitchMirror = onSwitchSlingBreakDownloadMirror,
        onDismissFailure = onDismissSlingBreakDependencyFailure,
    )
}

@Composable
internal fun LauncherSettingsGameScreenContent(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
    onGoBack: () -> Unit = {},
    onPlayerNameChanged: (String) -> Boolean = { true },
    onBackBehaviorChanged: (BackBehavior) -> Unit = {},
    onTouchscreenInputModeChanged: (TouchscreenInputMode) -> Unit = {},
    onCardPlayOptimizationModeChanged: (CardPlayOptimizationMode) -> Unit = {},
    onTouchIndicatorEnabledChanged: (Boolean) -> Unit = {},
    onSpecialKeyInputModeChanged: (SpecialKeyInputMode) -> Unit = {},
    onTouchMouseInteractionModeChanged: (TouchMouseInteractionMode) -> Unit = {},
    onTouchDoubleClickAsRightClickChanged: (Boolean) -> Unit = {},
    onIgnoreLongPressRightClickWhilePlayingCardChanged: (Boolean) -> Unit = {},
    onBuiltInSoftKeyboardChanged: (Boolean) -> Unit = {},
    onAutoPopupKeyboardChanged: (Boolean) -> Unit = {},
    onFloatingToolButtonChanged: (String, Boolean) -> Unit = { _, _ -> },
    onHapticFeedbackChanged: (Boolean) -> Unit = {},
    onAutoSwitchLeftAfterRightClickChanged: (Boolean) -> Unit = {},
    onGameplayFontScaleChanged: (Float) -> Unit = {},
    onGameplayLargerUiChanged: (Boolean) -> Unit = {},
    onHideEnemyPanelWhileTargetingChanged: (Boolean) -> Unit = {},
    onKeepScreenOnTimeoutSelected: (Int) -> Unit = {},
) {
    SettingsRouteScaffold(
        modifier = modifier,
        uiState = uiState,
        spec = SettingsGameRouteSpec,
        onGoBack = onGoBack,
    ) {
        item(key = "game_player_name_group") {
            SettingsGroup(
                title = stringResource(R.string.settings_player_name_title),
                topSpacing = 0.dp,
                dividerStartIndent = 50.dp,
            ) {
                item {
                    SettingsPlayerNameAction(
                        uiState = uiState,
                        onPlayerNameChanged = onPlayerNameChanged,
                    )
                }
            }
        }
        item(key = "game_input_group") {
            SettingsInputSection(
                uiState = uiState,
                actions = InputSettingsActions(
                    onBackBehaviorChanged = onBackBehaviorChanged,
                    onTouchscreenInputModeChanged = onTouchscreenInputModeChanged,
                    onCardPlayOptimizationModeChanged = onCardPlayOptimizationModeChanged,
                    onTouchIndicatorEnabledChanged = onTouchIndicatorEnabledChanged,
                    onSpecialKeyInputModeChanged = onSpecialKeyInputModeChanged,
                    onTouchMouseInteractionModeChanged = onTouchMouseInteractionModeChanged,
                    onTouchDoubleClickAsRightClickChanged = onTouchDoubleClickAsRightClickChanged,
                    onIgnoreLongPressRightClickWhilePlayingCardChanged =
                        onIgnoreLongPressRightClickWhilePlayingCardChanged,
                    onBuiltInSoftKeyboardChanged = onBuiltInSoftKeyboardChanged,
                    onAutoPopupKeyboardChanged = onAutoPopupKeyboardChanged,
                    onFloatingToolButtonChanged = onFloatingToolButtonChanged,
                    onHapticFeedbackChanged = onHapticFeedbackChanged,
                    onAutoSwitchLeftAfterRightClickChanged = onAutoSwitchLeftAfterRightClickChanged,
                ),
                groupTitle = stringResource(R.string.settings_section_input),
            )
        }
        item(key = "game_display_group") {
            SettingsGameplayDisplaySection(
                uiState = uiState,
                actions = GameplayDisplaySettingsActions(
                    onGameplayFontScaleChanged = onGameplayFontScaleChanged,
                    onGameplayLargerUiChanged = onGameplayLargerUiChanged,
                    onHideEnemyPanelWhileTargetingChanged = onHideEnemyPanelWhileTargetingChanged,
                    onKeepScreenOnTimeoutSelected = onKeepScreenOnTimeoutSelected,
                ),
                groupTitle = stringResource(R.string.settings_section_game_display),
            )
        }
    }
}


@Composable
internal fun LauncherSettingsPerformanceScreenContent(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
    onGoBack: () -> Unit = {},
    onGameResolutionSaved: (io.stamethyst.backend.render.GameResolutionDraft) -> Unit = {},
    onTargetFpsSelected: (Float) -> Unit = {},
    onFramePacingModeChanged: (io.stamethyst.config.FramePacingMode) -> Unit = {},
    onRamSaverEnabledChanged: (Boolean) -> Unit = {},
    onMtsPatchCacheEnabledChanged: (Boolean) -> Unit = {},
    onOpenMtsCacheOptimizations: () -> Unit = {},
    onOpenPerformanceOverlay: () -> Unit = {},
) {
    SettingsRouteScaffold(
        modifier = modifier,
        uiState = uiState,
        spec = SettingsPerformanceRouteSpec,
        onGoBack = onGoBack,
    ) {
        item(key = "performance_render_group") {
            SettingsPerformanceSection(
                uiState = uiState,
                actions = PerformanceSettingsActions(
                    onGameResolutionSaved = onGameResolutionSaved,
                    onTargetFpsSelected = onTargetFpsSelected,
                    onFramePacingModeChanged = onFramePacingModeChanged,
                    onRamSaverEnabledChanged = onRamSaverEnabledChanged,
                    onMtsPatchCacheEnabledChanged = onMtsPatchCacheEnabledChanged,
                    onOpenMtsCacheOptimizations = onOpenMtsCacheOptimizations,
                    onOpenPerformanceOverlay = onOpenPerformanceOverlay,
                ),
                groupTitle = stringResource(R.string.settings_section_render),
            )
        }
    }
}



@Composable
internal fun LauncherSettingsMarketCloudScreenContent(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
    onGoBack: () -> Unit = {},
    onOpenSteamCloudLogin: () -> Unit = {},
    onSteamCloudWattAccelerationChanged: (Boolean) -> Unit = {},
    onSteamCloudAutoLaunchAfterSyncChanged: (Boolean) -> Unit = {},
    onSteamCloudSyncDisabledChanged: (Boolean) -> Unit = {},
    onSteamGamePresenceChanged: (Boolean) -> Unit = {},
    onRichPresenceDisplayPreferencesChanged: (RichPresenceDisplayPreferences) -> Unit = {},
    onSteamAchievementSyncChanged: (Boolean) -> Unit = {},
    onAchievementUnlockNotificationChanged: (Boolean) -> Unit = {},
    onSteamLeaderboardUploadChanged: (Boolean) -> Unit = {},
    onOpenSteamCloudSaveSettings: () -> Unit = {},
    onClearSteamCloudCredentials: () -> Unit = {},
    onClearSteamCloudNetworkCache: () -> Unit = {},
    onWorkshopMaxConcurrentDownloadsChanged: (Int) -> Unit = {},
    onWorkshopDownloadThreadsChanged: (Int) -> Unit = {},
    onWorkshopWattAccelerationChanged: (Boolean) -> Unit = {},
    onWorkshopSteamLanguageChanged: (SteamLanguagePreference) -> Unit = {},
    onWorkshopDefaultSortChanged: (WorkshopBrowseSort) -> Unit = {},
    onWorkshopAutoImportChanged: (Boolean) -> Unit = {},
    onOpenBaiduTranslationCredentials: () -> Unit = {},
) {
    val steamActions = SteamCloudSettingsActions(
        onOpenSteamCloudLogin = onOpenSteamCloudLogin,
        onSteamCloudWattAccelerationChanged = onSteamCloudWattAccelerationChanged,
        onSteamCloudAutoLaunchAfterSyncChanged = onSteamCloudAutoLaunchAfterSyncChanged,
        onSteamCloudSyncDisabledChanged = onSteamCloudSyncDisabledChanged,
        onSteamGamePresenceChanged = onSteamGamePresenceChanged,
        onRichPresenceDisplayPreferencesChanged = onRichPresenceDisplayPreferencesChanged,
        onSteamAchievementSyncChanged = onSteamAchievementSyncChanged,
        onAchievementUnlockNotificationChanged = onAchievementUnlockNotificationChanged,
        onSteamLeaderboardUploadChanged = onSteamLeaderboardUploadChanged,
        onOpenSteamCloudSaveSettings = onOpenSteamCloudSaveSettings,
        onClearSteamCloudCredentials = onClearSteamCloudCredentials,
        onClearSteamCloudNetworkCache = onClearSteamCloudNetworkCache,
    )
    var showRequiresPurchaseDialog by remember { mutableStateOf(false) }
    val requiresPurchaseAction: @Composable () -> Unit = {
        IconButton(onClick = { showRequiresPurchaseDialog = true }) {
            Icon(
                painter = painterResource(R.drawable.ic_info_outline),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (showRequiresPurchaseDialog) {
        AlertDialog(
            onDismissRequest = { showRequiresPurchaseDialog = false },
            title = { Text(stringResource(R.string.settings_steam_services_requires_purchase_title)) },
            text = {
                Text(
                    text = stringResource(R.string.settings_steam_services_requires_purchase_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                HapticTextButton(onClick = { showRequiresPurchaseDialog = false }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        )
    }
    SettingsRouteScaffold(
        modifier = modifier,
        uiState = uiState,
        spec = SettingsMarketCloudRouteSpec,
        onGoBack = onGoBack,
    ) {
        item(key = "steam_account_group") {
            SteamAccountSection(uiState = uiState, actions = steamActions)
        }
        item(key = "steam_presence_group") {
            SteamGamePresenceSection(
                uiState = uiState,
                actions = steamActions,
                groupTitle = stringResource(R.string.settings_steam_services_presence_section_title),
                trailingHeader = requiresPurchaseAction,
            )
        }
        item(key = "steam_achievement_group") {
            SteamAchievementSection(
                uiState = uiState,
                actions = steamActions,
                groupTitle = stringResource(R.string.settings_steam_services_achievement_section_title),
                trailingHeader = requiresPurchaseAction,
            )
        }
        item(key = "steam_leaderboard_group") {
            SteamLeaderboardSection(
                uiState = uiState,
                actions = steamActions,
                groupTitle = stringResource(R.string.settings_steam_services_leaderboard_section_title),
                trailingHeader = requiresPurchaseAction,
            )
        }
        item(key = "steam_cloud_group") {
            SettingsSteamCloudSection(
                uiState = uiState,
                actions = steamActions,
                groupTitle = stringResource(R.string.settings_steam_cloud_title),
                trailingHeader = requiresPurchaseAction,
            )
        }
        item(key = "steam_network_group") {
            SteamNetworkSection(
                uiState = uiState,
                actions = steamActions,
                groupTitle = stringResource(R.string.settings_steam_services_network_section_title),
            )
        }
        item(key = "market_settings_group") {
            SettingsMarketSection(
                uiState = uiState,
                actions = MarketSettingsActions(
                    onWorkshopMaxConcurrentDownloadsChanged = onWorkshopMaxConcurrentDownloadsChanged,
                    onWorkshopDownloadThreadsChanged = onWorkshopDownloadThreadsChanged,
                    onWorkshopWattAccelerationChanged = onWorkshopWattAccelerationChanged,
                    onWorkshopSteamLanguageChanged = onWorkshopSteamLanguageChanged,
                    onWorkshopDefaultSortChanged = onWorkshopDefaultSortChanged,
                    onWorkshopAutoImportChanged = onWorkshopAutoImportChanged,
                    onOpenBaiduTranslationCredentials = onOpenBaiduTranslationCredentials,
                ),
                groupTitle = stringResource(R.string.settings_market_section_title),
            )
        }
    }
}



@Composable
internal fun LauncherSettingsWorkshopAutoImportDefaultsScreenContent(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
    onGoBack: () -> Unit = {},
    onAtlasDownscaleChanged: (Boolean) -> Unit = {},
    onAtlasDownscaleMaxEdgeChanged: (Int) -> Unit = {},
) {
    SettingsRouteScaffold(
        modifier = modifier,
        uiState = uiState,
        spec = SettingsWorkshopAutoImportDefaultsRouteSpec,
        onGoBack = onGoBack,
    ) {
        item {
            SettingsGroup(
                title = stringResource(R.string.settings_workshop_auto_import_defaults_atlas_section_title),
                topSpacing = 0.dp,
                dividerStartIndent = 50.dp,
            ) {
                item {
                    Text(
                        text = stringResource(R.string.settings_workshop_auto_import_defaults_atlas_intro),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
                item {
                    SettingsSwitchItem(
                        SettingsSwitchSpec(
                            checked = uiState.workshopAutoImportAtlasDownscaleEnabled,
                            enabled = !uiState.busy,
                            title = stringResource(R.string.settings_workshop_auto_import_defaults_atlas_enabled_title),
                            description = stringResource(R.string.settings_workshop_auto_import_defaults_atlas_desc),
                            leadingIcon = SettingsLauncherIcons.Maximize,
                            onCheckedChange = onAtlasDownscaleChanged,
                        )
                    )
                }
                item {
                    SettingsDropdownField(
                        label = stringResource(R.string.settings_workshop_auto_import_defaults_atlas_level_title),
                        valueText = stringResource(
                            R.string.mod_import_atlas_downscale_level_max_edge_label,
                            uiState.workshopAutoImportAtlasDownscaleMaxEdgePx,
                        ),
                        enabled = !uiState.busy && uiState.workshopAutoImportAtlasDownscaleEnabled,
                        supportingText = stringResource(
                            R.string.mod_import_atlas_downscale_level_max_edge_desc,
                            uiState.workshopAutoImportAtlasDownscaleMaxEdgePx,
                        ),
                        options = LauncherPreferences.WORKSHOP_AUTO_IMPORT_ATLAS_DOWNSCALE_MAX_EDGE_OPTIONS.toList(),
                        optionLabel = { stringResource(R.string.mod_import_atlas_downscale_level_max_edge_label, it) },
                        optionDescription = { stringResource(R.string.mod_import_atlas_downscale_level_max_edge_desc, it) },
                        leadingIcon = SettingsLauncherIcons.Sliders,
                        onOptionSelected = onAtlasDownscaleMaxEdgeChanged,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SettingsWorkshopAutoImportDefaultsSection(
    uiState: SettingsScreenViewModel.UiState,
    onAtlasDownscaleChanged: (Boolean) -> Unit,
    onAtlasDownscaleMaxEdgeChanged: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.settings_workshop_auto_import_defaults_atlas_intro),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
        SettingsGroupDivider(startIndent = 50.dp)
        SettingsSwitchItem(
            SettingsSwitchSpec(
                checked = uiState.workshopAutoImportAtlasDownscaleEnabled,
                enabled = !uiState.busy,
                title = stringResource(R.string.settings_workshop_auto_import_defaults_atlas_enabled_title),
                description = stringResource(R.string.settings_workshop_auto_import_defaults_atlas_desc),
                leadingIcon = SettingsLauncherIcons.Maximize,
                onCheckedChange = onAtlasDownscaleChanged,
            )
        )
        SettingsGroupDivider(startIndent = 50.dp)
        SettingsDropdownField(
            label = stringResource(R.string.settings_workshop_auto_import_defaults_atlas_level_title),
            valueText = stringResource(
                R.string.mod_import_atlas_downscale_level_max_edge_label,
                uiState.workshopAutoImportAtlasDownscaleMaxEdgePx,
            ),
            enabled = !uiState.busy && uiState.workshopAutoImportAtlasDownscaleEnabled,
            supportingText = stringResource(
                R.string.mod_import_atlas_downscale_level_max_edge_desc,
                uiState.workshopAutoImportAtlasDownscaleMaxEdgePx,
            ),
            options = LauncherPreferences.WORKSHOP_AUTO_IMPORT_ATLAS_DOWNSCALE_MAX_EDGE_OPTIONS.toList(),
            optionLabel = { stringResource(R.string.mod_import_atlas_downscale_level_max_edge_label, it) },
            optionDescription = { stringResource(R.string.mod_import_atlas_downscale_level_max_edge_desc, it) },
            leadingIcon = SettingsLauncherIcons.Sliders,
            onOptionSelected = onAtlasDownscaleMaxEdgeChanged,
        )
    }
}



@Composable
internal fun LauncherSettingsFeedbackScreenContent(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
    onGoBack: () -> Unit = {},
     onImportJar: () -> Unit = {},
     onReinstallResourcePack: () -> Unit = {},
    onImportMods: () -> Unit = {},
    onExportMods: () -> Unit = {},
    onImportSaves: () -> Unit = {},
    onExportSaves: () -> Unit = {},
    onExportLogs: () -> Unit = {},
    onExportLogsToFile: () -> Unit = {},
    feedbackSubmissionNotice: FeedbackSubmissionNotice? = null,
    onDismissFeedbackSubmissionNotice: () -> Unit = {},
) {
    SettingsRouteScaffold(
        modifier = modifier,
        uiState = uiState,
        spec = SettingsFeedbackRouteSpec,
        onGoBack = onGoBack,
    ) {
        item {
            SettingsImportSection(
                busy = uiState.busy,
                onImportJar = onImportJar,
                onReinstallResourcePack = onReinstallResourcePack,
                onImportMods = onImportMods,
                onExportMods = onExportMods,
                onImportSaves = onImportSaves,
                onExportSaves = onExportSaves,
                onExportLogs = onExportLogs,
                onExportLogsToFile = onExportLogsToFile,
                groupTitle = stringResource(R.string.settings_section_resources_files),
            )
        }
    }

    SettingsFeedbackSubmissionNoticeDialog(
        notice = feedbackSubmissionNotice,
        onDismiss = onDismissFeedbackSubmissionNotice,
    )
}



@Composable
internal fun LauncherSettingsAboutScreenContent(
    modifier: Modifier = Modifier,
    uiState: SettingsScreenViewModel.UiState,
    onGoBack: () -> Unit = {},
) {
    SettingsRouteScaffold(
        modifier = modifier,
        uiState = uiState,
        spec = SettingsAboutRouteSpec,
        onGoBack = onGoBack,
    ) {
        item {
            SettingsSectionCard(title = stringResource(R.string.settings_author_info_title)) {
                SettingsAuthorInfoSection()
            }
        }
    }
}

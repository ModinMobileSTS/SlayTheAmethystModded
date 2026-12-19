package io.stamethyst.ui.main

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import io.stamethyst.ui.LauncherPanelDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.stamethyst.BuildConfig
import io.stamethyst.R
import io.stamethyst.backend.easytier.EasyTierFailureCategory
import io.stamethyst.backend.easytier.EasyTierRoomInfo
import io.stamethyst.backend.easytier.EasyTierRoomListItem
import io.stamethyst.backend.easytier.EasyTierRoomMember
import io.stamethyst.backend.easytier.EasyTierRoomShareCodec
import io.stamethyst.backend.easytier.EasyTierSharedRoomInvite
import io.stamethyst.backend.easytier.EASY_TIER_ROOM_DESCRIPTION_MAX_LENGTH
import io.stamethyst.backend.easytier.EasyTierCredentialStore
import io.stamethyst.backend.easytier.EASY_TIER_ROOM_PASSWORD_MAX_LENGTH
import io.stamethyst.backend.easytier.EASY_TIER_KICK_MESSAGE_MAX_LENGTH
import io.stamethyst.backend.mods.WorkshopMigrationQueue
import io.stamethyst.backend.render.RendererBackendResolver
import io.stamethyst.backend.render.RendererBackend
import io.stamethyst.backend.render.RendererSelectionMode
import io.stamethyst.backend.render.DisplayRefreshRatePolicy
import io.stamethyst.backend.steam.GameJarDownloadSnapshot
import io.stamethyst.backend.steam.GameJarDownloadStatus
import io.stamethyst.backend.steamcloud.SteamCloudSyncDirection
import io.stamethyst.backend.update.LauncherUpdateVersioning
import io.stamethyst.backend.workshop.WorkshopUpdateCheckCoordinator
import io.stamethyst.backend.workshop.WorkshopUpdateCheckUiState
import io.stamethyst.backend.workshop.WorkshopItemSummary
import io.stamethyst.backend.workshop.WorkshopService
import io.stamethyst.backend.workshop.isActiveDownload
import io.stamethyst.config.RuntimePaths
import io.stamethyst.ui.CollapsibleFloatingGlassHeader
import io.stamethyst.ui.FloatingGlassHeader
import io.stamethyst.ui.LauncherBannerTitleRow
import io.stamethyst.ui.LauncherSwitch
import io.stamethyst.ui.LauncherTopAppBar
import io.stamethyst.ui.launcherBannerExpandedHeight
import io.stamethyst.ui.LauncherTransientNoticeBus
import io.stamethyst.ui.LauncherTransientNoticeDuration
import io.stamethyst.ui.LauncherTransientNoticeRequest
import io.stamethyst.ui.LoadingSkeletonBlock
import io.stamethyst.ui.UiText
import io.stamethyst.ui.rememberCloudControlSettings
import io.stamethyst.model.ModItemUi
import io.stamethyst.model.WorkshopModState
import io.stamethyst.ui.Icons
import io.stamethyst.ui.badge.BadgeOverviewCard
import io.stamethyst.ui.haptics.LauncherHaptics
import io.stamethyst.ui.resolve
import io.stamethyst.ui.rememberLoadingSkeletonStyle
import io.stamethyst.ui.icon.ArrowBack
import io.stamethyst.ui.icon.Close
import io.stamethyst.ui.icon.Download
import io.stamethyst.ui.icon.PlayArrow
import io.stamethyst.ui.icon.Settings
import io.stamethyst.ui.modimport.ModImportRequestBus
import io.stamethyst.ui.preferences.LauncherPreferences
import io.stamethyst.ui.LauncherNavigationRequestBus
import io.stamethyst.ui.workshop.WorkshopDownloadCenterStore
import io.stamethyst.ui.workshop.WORKSHOP_DOWNLOAD_PROGRESS_REFRESH_INTERVAL_MS
import io.stamethyst.ui.workshop.WorkshopAnimatedDownloadArrow
import io.stamethyst.ui.workshop.WorkshopDownloadActionButton
import io.stamethyst.ui.workshop.WorkshopDownloadMotion
import io.stamethyst.ui.workshop.WorkshopDetailScreen
import io.stamethyst.ui.workshop.WorkshopItemCard
import io.stamethyst.ui.workshop.WorkshopListSkeletonCard
import io.stamethyst.ui.workshop.WorkshopModDownloadState
import io.stamethyst.ui.workshop.WorkshopSummaryCard
import io.stamethyst.ui.workshop.WorkshopViewModel
import io.stamethyst.ui.workshop.WorkshopUpdatesAction
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.util.Locale
import kotlinx.coroutines.delay

internal enum class GamePageCard(
    val storageId: String,
    @StringRes val labelResId: Int,
) {
    OVERVIEW("overview", R.string.main_game_card_visibility_overview),
    FEEDBACK("feedback", R.string.main_game_card_visibility_feedback),
    UPDATE("update", R.string.main_game_card_visibility_update),
    STEAM_CLOUD("steam_cloud", R.string.main_game_card_visibility_steam_cloud),
    EASY_TIER("easytier", R.string.main_game_card_visibility_easytier),
    ACHIEVEMENTS("achievements", R.string.main_game_card_visibility_achievements),
    BADGES("badges", R.string.main_game_card_visibility_badges),
    RENDERER("renderer", R.string.main_game_card_visibility_renderer),
}

private const val MODS_CONTENT_MOUNT_DELAY_MS = 80L
private const val MODS_PULL_REFRESH_MIN_DURATION_MS = 500L
private const val TOGETHER_IN_SPIRE_WORKSHOP_ID = 2384072973UL
private const val EASY_TIER_WORKSHOP_APP_ID = 646570u
private const val TOGETHER_IN_SPIRE_CHINESE_PATCH_WORKSHOP_ID = 3766232527UL
private const val TOGETHER_IN_SPIRE_PREVIEW_URL =
    "https://images.steamusercontent.com/ugc/1847035764735395146/39A52A0B3EEE28127C403167CC7F2D87400691B8/"
private const val TOGETHER_IN_SPIRE_CHINESE_PATCH_PREVIEW_URL =
    "https://images.steamusercontent.com/ugc/61465446613181762/80882D085E6E5EF35E795498B925C8D81C448A60/"
private const val EASY_TIER_ROOM_AUTO_REFRESH_INTERVAL_MS = 5_000L

// Clearance kept below the sheet content so the connection FAB never covers the last room card.
private val EASY_TIER_SHEET_FAB_CLEARANCE = 88.dp

private const val EASY_TIER_SHEET_NOTICE_DURATION_MS = 4_000L

@Composable
private fun LauncherGamePage(
    modifier: Modifier = Modifier,
    uiState: MainScreenViewModel.UiState,
    actions: MainScreenActions,
    updateNotice: LauncherUpdateNoticeUiState?,
    feedbackUnreadCount: Int,
    feedbackActiveIssueCount: Int,
    gameJarDownloadSnapshot: GameJarDownloadSnapshot = GameJarDownloadSnapshot(),
    onOpenGameJarImportPicker: () -> Unit = {},
    onOpenGameJarTaskSheet: () -> Unit = {},
    onPauseGameJarDownload: () -> Unit = {},
    onResumeGameJarDownload: () -> Unit = {},
    onRetryGameJarDownload: () -> Unit = {},
    onStartSteamLoginGameJarDownload: () -> Unit = {},
    onImportLocalGameJar: () -> Unit = {},
    onOpenFirstRunSetup: () -> Unit = {},
    onOpenFeedbackUpdates: () -> Unit,
    onOpenFeedbackSubscriptions: () -> Unit,
    onUpdateNoticeClick: () -> Unit,
    onEnabledModsClick: () -> Unit,
    onModSizeClick: () -> Unit,
    onSteamCloudClick: () -> Unit,
    onEasyTierClick: () -> Unit,
    onSteamAchievementsClick: () -> Unit,
    onBadgesClick: () -> Unit,
    onLaunch: () -> Unit,
) {
    val steamCloudIndicator = uiState.steamCloudIndicator
    val easyTierIndicator = uiState.easyTierIndicator
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var refreshRateSnapshot by remember {
        mutableStateOf(DisplayRefreshRatePolicy.Snapshot(0f, 0f))
    }
    var showRefreshRateSettingsDialog by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                refreshRateSnapshot = DisplayRefreshRatePolicy.readSnapshot(context)
                delay(500L)
            }
        }
    }
    var hiddenGameCards by remember {
        mutableStateOf(LauncherPreferences.readHiddenMainCards(context))
    }
    var showRefreshRateDetector by remember {
        mutableStateOf(LauncherPreferences.isRefreshRateDetectorEnabled(context))
    }
    var showOptionalFirstRunSetup by remember(context) {
        mutableStateOf(!LauncherPreferences.isFirstRunSetupCompleted(context))
    }
    DisposableEffect(context) {
        val unregister = LauncherPreferences.observeFirstRunSetupCompleted(context) { completed ->
            showOptionalFirstRunSetup = !completed
        }
        onDispose { unregister() }
    }
    fun isGameCardVisible(card: GamePageCard): Boolean = card.storageId !in hiddenGameCards
    fun toggleGameCardVisibility(storageId: String) {
        val updated = if (storageId in hiddenGameCards) {
            hiddenGameCards - storageId
        } else {
            hiddenGameCards + storageId
        }
        hiddenGameCards = updated
        LauncherPreferences.saveHiddenMainCards(context, updated)
    }
    val enabledMods = remember(uiState.optionalMods) {
        uiState.optionalMods.filter { mod -> mod.enabled && mod.isSelectableMod && !mod.required }
    }
    val enabledModBytes = remember(enabledMods) {
        enabledMods.sumOf { mod -> mod.fileSizeBytes.coerceAtLeast(0L) }
    }
    val launchEnabled = !uiState.initializing &&
        !uiState.busy &&
        uiState.storageIssue == null &&
        !uiState.launchInFlight
    val headerActionsEnabled = !uiState.busy &&
        !steamCloudIndicator.operationInFlight
    val initialGameJarExists = remember(context) {
        RuntimePaths.importedStsJar(context).isFile
    }
    val hasGameJar = if (uiState.initializing) initialGameJarExists else uiState.hasImportedStsJar
    val showGameJarCard = !hasGameJar || gameJarDownloadSnapshot.isActiveOrFailed
    val showInstalledGameCards = hasGameJar
    val gameHeaderHazeState = rememberHazeState()
    val scrollState = rememberScrollState()
    val gameHeaderContentTopInset = launcherBannerExpandedHeight(104.dp)

    Box(
        modifier = modifier
            .fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = gameHeaderHazeState)
                .verticalScroll(scrollState)
                .padding(start = 16.dp, top = 18.dp, end = 16.dp, bottom = 118.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(gameHeaderContentTopInset))

            val showNonBlockingBusy = uiState.busy && !uiState.busyOperation.locksInteraction(uiState.busy)
            var lastBusyMessage by remember { mutableStateOf(uiState.busyMessage) }
            SideEffect {
                if (uiState.busyMessage != null) {
                    lastBusyMessage = uiState.busyMessage
                }
            }
            AnimatedVisibility(
                visible = showNonBlockingBusy,
                enter = fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                    expandVertically(
                        animationSpec = WorkshopDownloadMotion.cardSizeSpring,
                        expandFrom = Alignment.Top,
                    ),
                exit = fadeOut(tween(160, easing = FastOutSlowInEasing)) +
                    shrinkVertically(
                        animationSpec = WorkshopDownloadMotion.cardSizeSpring,
                        shrinkTowards = Alignment.Top,
                    ),
                label = "gamePageBusyIndicatorVisibility",
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    (uiState.busyMessage ?: lastBusyMessage)?.let { message ->
                        val resolved = message.resolve()
                        SlidingTextSwap(
                            text = resolved,
                            transitionKey = slidingTextStageKey(resolved),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            var lastStorageIssue by remember { mutableStateOf(uiState.storageIssue) }
            SideEffect {
                if (uiState.storageIssue != null) {
                    lastStorageIssue = uiState.storageIssue
                }
            }
            AnimatedVisibility(
                visible = uiState.storageIssue != null,
                enter = fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                    expandVertically(
                        animationSpec = WorkshopDownloadMotion.cardSizeSpring,
                        expandFrom = Alignment.Top,
                    ),
                exit = fadeOut(tween(160, easing = FastOutSlowInEasing)) +
                    shrinkVertically(
                        animationSpec = WorkshopDownloadMotion.cardSizeSpring,
                        shrinkTowards = Alignment.Top,
                    ),
                label = "gamePageStorageIssueVisibility",
            ) {
                (uiState.storageIssue ?: lastStorageIssue)?.let { issue ->
                    StorageIssueCard(
                        issue = issue,
                        retryEnabled = actions.isHostAvailable && !uiState.busy,
                        onRetry = actions.onRetryStorageCheck,
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
            ) {
                AnimatedVisibility(
                    visible = showGameJarCard,
                    enter = fadeIn(tween(durationMillis = 280, easing = FastOutSlowInEasing)) +
                        expandVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            expandFrom = Alignment.Top,
                        ) +
                        scaleIn(
                            initialScale = 0.96f,
                            animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                        ),
                    exit = fadeOut(tween(durationMillis = 220, easing = FastOutSlowInEasing)) +
                        shrinkVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            shrinkTowards = Alignment.Top,
                        ) +
                        scaleOut(
                            targetScale = 0.96f,
                            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                        ),
                    label = "gameJarTransferCardVisibility",
                ) {
                    Box(modifier = Modifier.padding(bottom = 16.dp)) {
                        GameJarTransferCard(
                            snapshot = gameJarDownloadSnapshot,
                            onOpenImportPicker = onOpenGameJarImportPicker,
                            onOpenTaskSheet = onOpenGameJarTaskSheet,
                            onPause = onPauseGameJarDownload,
                            onResume = onResumeGameJarDownload,
                            onRetry = onRetryGameJarDownload,
                            onOpenSteamLoginDownload = onStartSteamLoginGameJarDownload,
                            onImportLocalFile = onImportLocalGameJar,
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showInstalledGameCards && isGameCardVisible(GamePageCard.OVERVIEW),
                    enter = fadeIn(
                        tween(
                            durationMillis = 320,
                            delayMillis = 70,
                            easing = FastOutSlowInEasing,
                        ),
                    ) +
                        expandVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            expandFrom = Alignment.Top,
                        ) +
                        slideInVertically(
                            animationSpec = tween(
                                durationMillis = 340,
                                delayMillis = 70,
                                easing = FastOutSlowInEasing,
                            ),
                            initialOffsetY = { fullHeight ->
                                (fullHeight * 0.12f).toInt().coerceAtMost(36)
                            },
                        ),
                    exit = fadeOut(tween(durationMillis = 200, easing = FastOutSlowInEasing)) +
                        shrinkVertically(
                            animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                            shrinkTowards = Alignment.Top,
                        ),
                    label = "gameOverviewCardVisibility",
                ) {
                    Box(modifier = Modifier.padding(bottom = 16.dp)) {
                        GameStatusHeroCard(
                            enabledModCount = enabledMods.size,
                            totalModCount = uiState.optionalMods.size,
                            enabledModBytes = enabledModBytes,
                            gameRunning = uiState.gameProcessRunning,
                            hasStorageIssue = uiState.storageIssue != null,
                            onEnabledModsClick = onEnabledModsClick,
                            onModSizeClick = onModSizeClick,
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showOptionalFirstRunSetup,
                    enter = fadeIn(tween(durationMillis = 260, easing = FastOutSlowInEasing)) +
                        expandVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            expandFrom = Alignment.Top,
                        ),
                    exit = fadeOut(tween(durationMillis = 200, easing = FastOutSlowInEasing)) +
                        shrinkVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            shrinkTowards = Alignment.Top,
                        ),
                    label = "optionalFirstRunSetupCardVisibility",
                ) {
                    Box(modifier = Modifier.padding(bottom = 16.dp)) {
                        OptionalFirstRunSetupCard(
                            onOpenWizard = onOpenFirstRunSetup,
                            onDismiss = {
                                LauncherPreferences.setFirstRunSetupCompleted(context, true)
                                showOptionalFirstRunSetup = false
                            },
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showInstalledGameCards,
                    enter = fadeIn(
                        tween(
                            durationMillis = 340,
                            delayMillis = 110,
                            easing = FastOutSlowInEasing,
                        ),
                    ) +
                        expandVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            expandFrom = Alignment.Top,
                        ) +
                        slideInVertically(
                            animationSpec = tween(
                                durationMillis = 360,
                                delayMillis = 110,
                                easing = FastOutSlowInEasing,
                            ),
                            initialOffsetY = { fullHeight ->
                                (fullHeight * 0.06f).toInt().coerceAtMost(48)
                            },
                        ),
                    exit = fadeOut(tween(durationMillis = 200, easing = FastOutSlowInEasing)) +
                        shrinkVertically(
                            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                            shrinkTowards = Alignment.Top,
                        ),
                    label = "installedGameCardsVisibility",
                ) {
                    var lastUpdateNotice by remember { mutableStateOf(updateNotice) }
                    SideEffect {
                        if (updateNotice != null) {
                            lastUpdateNotice = updateNotice
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        AnimatedGameCardSlot(
                            visible = (feedbackUnreadCount > 0 || feedbackActiveIssueCount > 0) &&
                                isGameCardVisible(GamePageCard.FEEDBACK),
                            label = "gameFeedbackCardVisibility",
                        ) {
                            FeedbackReplyUpdateCard(
                                unreadCount = feedbackUnreadCount,
                                activeIssueCount = feedbackActiveIssueCount,
                                onView = onOpenFeedbackSubscriptions,
                            )
                        }

                        AnimatedGameCardSlot(
                            visible = updateNotice != null && isGameCardVisible(GamePageCard.UPDATE),
                            label = "gameUpdateCardVisibility",
                        ) {
                            (updateNotice ?: lastUpdateNotice)?.let { notice ->
                                LauncherUpdateNoticeCard(
                                    notice = notice,
                                    onClick = onUpdateNoticeClick,
                                )
                            }
                        }

                        AnimatedGameCardSlot(
                            visible = isGameCardVisible(GamePageCard.STEAM_CLOUD),
                            label = "gameSteamCloudCardVisibility",
                        ) {
                            SteamCloudStatusCard(
                                state = steamCloudIndicator,
                                onClick = onSteamCloudClick,
                            )
                        }

                        AnimatedGameCardSlot(
                            visible = isGameCardVisible(GamePageCard.EASY_TIER),
                            label = "gameEasyTierCardVisibility",
                        ) {
                            EasyTierOverviewCard(
                                indicator = easyTierIndicator,
                                onClick = onEasyTierClick,
                                onReinstallResourcePack = actions.onReinstallResourcePack,
                            )
                        }

                        AnimatedGameCardSlot(
                            visible = isGameCardVisible(GamePageCard.ACHIEVEMENTS),
                            label = "gameAchievementsCardVisibility",
                        ) {
                            SteamAchievementOverviewCard(
                                state = uiState.steamAchievements,
                                onClick = onSteamAchievementsClick,
                            )
                        }

                        AnimatedGameCardSlot(
                            visible = isGameCardVisible(GamePageCard.BADGES),
                            label = "gameBadgesCardVisibility",
                        ) {
                            BadgeOverviewCard(
                                onClick = onBadgesClick,
                            )
                        }

                        AnimatedGameCardSlot(
                            visible = isGameCardVisible(GamePageCard.RENDERER),
                            label = "gameRendererCardVisibility",
                        ) {
                            RendererQuickSwitchCard(
                                currentBackend = uiState.effectiveRendererBackend,
                                mobileGluesAvailable = uiState.mobileGluesRendererAvailable,
                                enabled = actions.isHostAvailable &&
                                    !uiState.busy &&
                                    !uiState.gameProcessRunning &&
                                    !uiState.launchInFlight,
                                onSelect = actions.onSetQuickRenderer,
                            )
                        }

                        AnimatedGameCardSlot(
                            visible = showRefreshRateDetector && refreshRateSnapshot.shouldShowMismatch,
                            label = "gameRefreshRateCardVisibility",
                        ) {
                            RefreshRateMismatchCard(
                                snapshot = refreshRateSnapshot,
                                onClick = { showRefreshRateSettingsDialog = true },
                            )
                        }
                    }
                }
            }
        }

        GameLaunchActionBar(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 28.dp, bottom = 120.dp),
            enabled = launchEnabled,
            gameRunning = uiState.gameProcessRunning,
            hasImportedStsJar = hasGameJar,
            gameJarDownloadSnapshot = gameJarDownloadSnapshot,
            onLaunch = {
                when {
                    gameJarDownloadSnapshot.isActive -> onOpenGameJarTaskSheet()
                    !hasGameJar -> onOpenGameJarImportPicker()
                    else -> onLaunch()
                }
            },
        )

        CollapsibleFloatingGlassHeader(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(),
            hazeState = gameHeaderHazeState,
            shape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp),
            contentPadding = PaddingValues(0.dp),
            pinnedContent = {
                GameHeader(
                    feedbackUnreadCount = feedbackUnreadCount,
                    headerActionsEnabled = headerActionsEnabled,
                    hiddenGameCards = hiddenGameCards,
                    showRefreshRateDetector = showRefreshRateDetector,
                    onOpenFeedbackUpdates = onOpenFeedbackUpdates,
                    onToggleCardVisibility = ::toggleGameCardVisibility,
                    onToggleRefreshRateDetector = {
                        showRefreshRateDetector = !showRefreshRateDetector
                        LauncherPreferences.saveRefreshRateDetectorEnabled(
                            context,
                            showRefreshRateDetector,
                        )
                    },
                )
            },
        )
    }

    if (showRefreshRateSettingsDialog) {
        RefreshRateSettingsDialog(
            onDismissRequest = { showRefreshRateSettingsDialog = false },
            enabled = !uiState.busy,
            onOpenDisplaySettings = { openDisplayRefreshRateSettings(context) },
        )
    }
}

@Composable
private fun GameHeader(
    feedbackUnreadCount: Int,
    headerActionsEnabled: Boolean,
    hiddenGameCards: Set<String>,
    showRefreshRateDetector: Boolean,
    onOpenFeedbackUpdates: () -> Unit,
    onToggleCardVisibility: (String) -> Unit,
    onToggleRefreshRateDetector: () -> Unit,
) {
    var cardVisibilityMenuExpanded by remember { mutableStateOf(false) }
    val hasHiddenGameCard = hiddenGameCards.isNotEmpty() || !showRefreshRateDetector
    HeaderPinnedRow(
        iconResId = R.drawable.ic_dock_game,
        iconContentDescription = null,
        iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
        iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        title = stringResource(R.string.main_app_title),
        subtitle = "v${BuildConfig.VERSION_NAME}",
        iconSize = 30.dp,
    ) {
        if (feedbackUnreadCount > 0) {
            CompactTopBarIconButton(
                onClick = onOpenFeedbackUpdates,
                enabled = headerActionsEnabled,
            ) {
                NotificationBadge(
                    count = feedbackUnreadCount,
                    badgeShape = RoundedCornerShape(999.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_feedback_updates),
                        contentDescription = stringResource(R.string.main_feedback_updates_content_description),
                    )
                }
            }
        }
        Box {
            CompactTopBarIconButton(
                onClick = { cardVisibilityMenuExpanded = true },
                enabled = headerActionsEnabled,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_dashboard_customize),
                    contentDescription = stringResource(R.string.main_game_card_visibility_title),
                    tint = if (hasHiddenGameCard) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            DropdownMenu(
                expanded = cardVisibilityMenuExpanded,
                onDismissRequest = { cardVisibilityMenuExpanded = false },
            ) {
                GamePageCard.values().forEach { card ->
                    DropdownMenuItem(
                        text = { Text(stringResource(card.labelResId)) },
                        onClick = { onToggleCardVisibility(card.storageId) },
                        leadingIcon = {
                            Checkbox(
                                checked = card.storageId !in hiddenGameCards,
                                onCheckedChange = null,
                            )
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.main_game_card_visibility_refresh_rate_detector)) },
                    onClick = onToggleRefreshRateDetector,
                    leadingIcon = {
                        Checkbox(
                            checked = showRefreshRateDetector,
                            onCheckedChange = null,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun HeaderPinnedRow(
    @DrawableRes iconResId: Int,
    iconContentDescription: String?,
    iconContainerColor: Color,
    iconContentColor: Color,
    title: String,
    subtitle: String,
    iconSize: Dp,
    actions: @Composable RowScope.() -> Unit,
) {
    LauncherBannerTitleRow(
        iconResId = iconResId,
        iconContentDescription = iconContentDescription,
        iconContainerColor = iconContainerColor,
        iconContentColor = iconContentColor,
        title = title,
        subtitle = subtitle,
        iconSize = iconSize,
        actions = actions,
    )
}

@Composable
private fun LoadingStateCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator()
            Text(
                text = stringResource(R.string.main_loading_mods),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GameInfoChip(text: String) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.74f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.44f)),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun AnimatedGameCardSlot(
    visible: Boolean,
    label: String,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(240, easing = FastOutSlowInEasing)) +
            expandVertically(
                animationSpec = WorkshopDownloadMotion.cardSizeSpring,
                expandFrom = Alignment.Top,
            ),
        exit = fadeOut(tween(180, easing = FastOutSlowInEasing)) +
            shrinkVertically(
                animationSpec = WorkshopDownloadMotion.cardSizeSpring,
                shrinkTowards = Alignment.Top,
            ),
        label = label,
    ) {
        Box(modifier = Modifier.padding(bottom = 16.dp)) {
            content()
        }
    }
}

private enum class GameLaunchActionMode {
    INSTALL,
    DOWNLOADING,
    PAUSED,
    IMPORTING,
    RESTART,
    LAUNCH,
}

private enum class GameLaunchActionIcon {
    DOWNLOAD_IDLE,
    DOWNLOAD_ACTIVE,
    IMPORTING,
    GAME,
}

@Composable
private fun GameLaunchActionBar(
    modifier: Modifier = Modifier,
    enabled: Boolean,
    gameRunning: Boolean,
    hasImportedStsJar: Boolean = true,
    gameJarDownloadSnapshot: GameJarDownloadSnapshot = GameJarDownloadSnapshot(),
    onLaunch: () -> Unit,
) {
    val activeDownload = gameJarDownloadSnapshot.isActive
    val actionMode = when {
        gameJarDownloadSnapshot.status == GameJarDownloadStatus.IMPORTING -> GameLaunchActionMode.IMPORTING
        gameJarDownloadSnapshot.isPaused -> GameLaunchActionMode.PAUSED
        activeDownload -> GameLaunchActionMode.DOWNLOADING
        !hasImportedStsJar -> GameLaunchActionMode.INSTALL
        gameRunning -> GameLaunchActionMode.RESTART
        else -> GameLaunchActionMode.LAUNCH
    }
    val iconMode = when (actionMode) {
        GameLaunchActionMode.IMPORTING -> GameLaunchActionIcon.IMPORTING
        GameLaunchActionMode.DOWNLOADING -> GameLaunchActionIcon.DOWNLOAD_ACTIVE
        GameLaunchActionMode.PAUSED, GameLaunchActionMode.INSTALL -> GameLaunchActionIcon.DOWNLOAD_IDLE
        GameLaunchActionMode.RESTART, GameLaunchActionMode.LAUNCH -> GameLaunchActionIcon.GAME
    }
    val progressPercent = gameJarDownloadSnapshot.progressPercent
    Button(
        onClick = onLaunch,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .height(56.dp)
            .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 6.dp,
            pressedElevation = 1.dp,
            disabledElevation = 0.dp,
        ),
        contentPadding = PaddingValues(horizontal = 22.dp),
    ) {
        AnimatedContent(
            targetState = iconMode,
            transitionSpec = { WorkshopDownloadMotion.iconSwapTransition() },
            label = "gameLaunchActionIcon",
        ) { targetIcon ->
            val iconTint = LocalContentColor.current
            when (targetIcon) {
                GameLaunchActionIcon.IMPORTING -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = iconTint,
                    )
                }

                GameLaunchActionIcon.DOWNLOAD_ACTIVE -> {
                    WorkshopAnimatedDownloadArrow(
                        color = iconTint,
                        size = 20.dp,
                        animating = true,
                    )
                }

                GameLaunchActionIcon.DOWNLOAD_IDLE -> {
                    Icon(
                        imageVector = Icons.Download,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }

                GameLaunchActionIcon.GAME -> {
                    Icon(
                        painter = painterResource(R.drawable.ic_dock_game),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        AnimatedContent(
            targetState = actionMode,
            transitionSpec = {
                (
                    fadeIn(animationSpec = tween(durationMillis = 200)) +
                        slideInVertically(animationSpec = tween(durationMillis = 220)) { height -> height / 2 }
                    ) togetherWith (
                    fadeOut(animationSpec = tween(durationMillis = 140)) +
                        slideOutVertically(animationSpec = tween(durationMillis = 220)) { height -> -height / 2 }
                    ) using SizeTransform(clip = false) { _, _ -> WorkshopDownloadMotion.cardSizeSpring }
            },
            label = "gameLaunchActionLabel",
        ) { targetMode ->
            val label = when (targetMode) {
                GameLaunchActionMode.IMPORTING -> stringResource(R.string.game_jar_fab_importing)
                GameLaunchActionMode.PAUSED -> progressPercent?.let {
                    stringResource(R.string.game_jar_fab_paused_format, it)
                } ?: stringResource(R.string.game_jar_fab_paused)
                GameLaunchActionMode.DOWNLOADING -> progressPercent?.let {
                    stringResource(R.string.game_jar_fab_downloading_format, it)
                } ?: stringResource(R.string.game_jar_fab_downloading)
                GameLaunchActionMode.INSTALL -> stringResource(R.string.game_jar_fab_install)
                GameLaunchActionMode.RESTART -> stringResource(R.string.main_restart_game)
                GameLaunchActionMode.LAUNCH -> stringResource(R.string.main_launch_game)
            }
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ModsHeaderPinnedContent(
    batchActions: BatchEditBarState? = null,
    localMods: List<ModItemUi>,
    folderControlsEnabled: Boolean,
    dragLocked: Boolean,
    showEnabledModsOnly: Boolean,
    showUpdateAvailableModsOnly: Boolean,
    hostAvailable: Boolean,
    feedbackUnreadCount: Int,
    workshopUpdateCheckState: WorkshopUpdateCheckUiState,
    migrationEnabled: Boolean,
    activeMigrationCount: Int = 0,
    onMigrateLegacyMods: () -> Unit,
    onToggleDragLocked: () -> Unit,
    onShowEnabledModsOnlyChange: (Boolean) -> Unit,
    onShowUpdateAvailableModsOnlyChange: (Boolean) -> Unit,
    onAddFolderClick: () -> Unit,
    onCheckWorkshopUpdates: () -> Unit,
    onOpenFeedbackUpdates: () -> Unit,
    onOpenCommunityPatches: () -> Unit,
    onSortModsClick: () -> Unit,
) {
    HeaderPinnedRow(
        iconResId = R.drawable.ic_dock_mods,
        iconContentDescription = null,
        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        title = stringResource(R.string.main_mods_title),
        subtitle = "",
        iconSize = 28.dp,
    ) {
        AgentWorkingIndicator()
        WorkshopUpdatesAction(
            localMods = localMods,
            lastCheckedAtMs = workshopUpdateCheckState.lastCompletedAtMs,
            enabled = folderControlsEnabled && hostAvailable,
        )
        if (batchActions == null) {
            ModsActionsMenu(
                canEditFolders = folderControlsEnabled && hostAvailable,
                dragLocked = dragLocked,
                showEnabledModsOnly = showEnabledModsOnly,
                showUpdateAvailableModsOnly = showUpdateAvailableModsOnly,
                feedbackUnreadCount = feedbackUnreadCount,
                checkingUpdates = workshopUpdateCheckState.checking,
                migrationEnabled = migrationEnabled,
                activeMigrationCount = activeMigrationCount,
                onMigrateLegacyMods = onMigrateLegacyMods,
                onToggleDragLocked = onToggleDragLocked,
                onShowEnabledModsOnlyChange = onShowEnabledModsOnlyChange,
                onShowUpdateAvailableModsOnlyChange = onShowUpdateAvailableModsOnlyChange,
                onAddFolderClick = onAddFolderClick,
                onCheckWorkshopUpdates = onCheckWorkshopUpdates,
                onOpenFeedbackUpdates = onOpenFeedbackUpdates,
                onOpenCommunityPatches = onOpenCommunityPatches,
                onSortModsClick = onSortModsClick,
            )
        }
    }
}

@Composable
private fun ModsHeaderExpandedContent(
    folderControlsEnabled: Boolean,
    dragLocked: Boolean,
    hostAvailable: Boolean,
    enabledCount: Int,
    totalCount: Int,
    folderCount: Int,
    importEnabled: Boolean,
    profiles: List<ModLaunchProfile>,
    activeProfileId: String,
    profileAutoSave: Boolean,
    profileDirty: Boolean,
    profileEnabled: Boolean,
    profileMenuEnabled: Boolean,
    onImportMods: () -> Unit,
    onSelectProfile: (String, Boolean) -> Unit,
    onAddProfile: (String) -> Unit,
    onRenameProfile: (String, String) -> Unit,
    onDeleteProfile: (String, Boolean) -> Unit,
    onSetProfileAutoSave: (Boolean) -> Unit,
    onSaveProfileSelection: () -> Unit,
    onRestoreProfileSelection: () -> Unit,
) {
    val canEditFolders = folderControlsEnabled && hostAvailable

//    if (!canEditFolders) {
//        Text(
//            text = stringResource(R.string.main_mod_folder_controls_unavailable),
//            style = MaterialTheme.typography.bodySmall,
//            color = MaterialTheme.colorScheme.onSurfaceVariant,
//        )
//    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onImportMods,
            enabled = importEnabled,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
        ) {
            Text(
                text = stringResource(R.string.main_import_mods),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.56f)),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.36f),
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                ModLaunchProfileMenu(
                    modifier = Modifier.fillMaxSize(),
                    profiles = profiles,
                    activeProfileId = activeProfileId,
                    autoSave = profileAutoSave,
                    selectionDirty = profileDirty,
                    enabled = profileEnabled,
                    menuEnabled = profileMenuEnabled,
                    onSelectProfile = onSelectProfile,
                    onAddProfile = onAddProfile,
                    onRenameProfile = onRenameProfile,
                    onDeleteProfile = onDeleteProfile,
                    onSetAutoSave = onSetProfileAutoSave,
                    onSaveSelection = onSaveProfileSelection,
                    onRestoreSelection = onRestoreProfileSelection,
                )
            }
        }
    }
}

@Composable
private fun GameStatusHeroCard(
    enabledModCount: Int,
    totalModCount: Int,
    enabledModBytes: Long,
    gameRunning: Boolean,
    hasStorageIssue: Boolean,
    onEnabledModsClick: () -> Unit,
    onModSizeClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.main_game_overview_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GameMetricCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.main_game_loaded_mods),
                    value = "$enabledModCount / $totalModCount",
                    onClick = onEnabledModsClick,
                )
                GameMetricCard(
                    modifier = Modifier.weight(1f),
                    label = stringResource(R.string.main_game_mod_size),
                    value = formatLauncherByteSize(enabledModBytes),
                    onClick = onModSizeClick,
                )
            }
            val statusText = when {
                hasStorageIssue -> stringResource(R.string.main_status_storage_unavailable_os_issue)
                gameRunning -> stringResource(R.string.main_status_game_running)
                else -> null
            }
            if (statusText != null) {
                TextButton(onClick = onEnabledModsClick) {
                    SlidingTextSwap(
                        text = statusText,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun RefreshRateMismatchCard(
    snapshot: DisplayRefreshRatePolicy.Snapshot,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ) {
                Icon(
                    imageVector = RendererIcons.Clock,
                    contentDescription = null,
                    modifier = Modifier.padding(10.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.main_refresh_rate_mismatch_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(
                        R.string.main_refresh_rate_mismatch_message,
                        snapshot.requestedRefreshRateHz,
                        snapshot.actualRefreshRateHz,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RendererQuickSwitchCard(
    currentBackend: RendererBackend,
    mobileGluesAvailable: Boolean,
    enabled: Boolean,
    onSelect: (RendererBackend) -> Unit,
) {
    val selectedBackend = when (currentBackend) {
        RendererBackend.OPENGL_ES_MOBILEGLUES,
        RendererBackend.OPENGL_ES2_NATIVE -> currentBackend
        else -> null
    }
    val targetBackend = when (selectedBackend) {
        RendererBackend.OPENGL_ES_MOBILEGLUES -> RendererBackend.OPENGL_ES2_NATIVE
        RendererBackend.OPENGL_ES2_NATIVE -> RendererBackend.OPENGL_ES_MOBILEGLUES
        null -> if (mobileGluesAvailable) {
            RendererBackend.OPENGL_ES_MOBILEGLUES
        } else {
            RendererBackend.OPENGL_ES2_NATIVE
        }
        else -> error("Unexpected quick renderer backend")
    }
    val mobileGluesFraction by animateFloatAsState(
        targetValue = when (selectedBackend) {
            RendererBackend.OPENGL_ES_MOBILEGLUES -> 0.62264f
            RendererBackend.OPENGL_ES2_NATIVE -> 0.37736f
            null -> 0.5f
            else -> error("Unexpected quick renderer backend")
        },
        animationSpec = tween(durationMillis = 360),
        label = "rendererQuickSwitchFraction",
    )
    val selectedContainerColor by animateColorAsState(
        targetValue = if (selectedBackend != RendererBackend.OPENGL_ES2_NATIVE) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        animationSpec = tween(durationMillis = 360),
        label = "rendererQuickSwitchContainerColor",
    )
    val selectionDepth by animateFloatAsState(
        targetValue = when (selectedBackend) {
            RendererBackend.OPENGL_ES_MOBILEGLUES -> 1f
            RendererBackend.OPENGL_ES2_NATIVE -> -1f
            else -> 0f
        },
        animationSpec = tween(durationMillis = 360),
        label = "rendererSelectionDepth",
    )
    val selectorOutlineColor = MaterialTheme.colorScheme.outlineVariant
    val edgeHighlight = MaterialTheme.colorScheme.surface
    val selectorShape = RoundedCornerShape(8.dp)
    val rendererAccent = GameCardAccents.renderer

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = accentTileColor(rendererAccent),
                    contentColor = rendererAccent,
                ) {
                    Icon(
                        imageVector = RendererIcons.RenderViewport,
                        contentDescription = null,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.main_renderer_quick_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.main_renderer_quick_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(164.dp)
                    .clip(selectorShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .clickable(
                        enabled = enabled &&
                            (targetBackend != RendererBackend.OPENGL_ES_MOBILEGLUES || mobileGluesAvailable),
                        role = Role.Button,
                    ) {
                        onSelect(targetBackend)
                    },
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val splitX = size.width * mobileGluesFraction
                    val slant = 18.dp.toPx()
                    val selectedPath = Path().apply {
                        if (selectionDepth > 0f) {
                            moveTo(0f, 0f)
                            lineTo(splitX + slant, 0f)
                            lineTo(splitX - slant, size.height)
                            lineTo(0f, size.height)
                        } else if (selectionDepth < 0f) {
                            moveTo(splitX + slant, 0f)
                            lineTo(size.width, 0f)
                            lineTo(size.width, size.height)
                            lineTo(splitX - slant, size.height)
                        }
                        close()
                    }
                    val depth = kotlin.math.abs(selectionDepth)
                    val direction = if (selectionDepth > 0f) 1f else -1f
                    if (depth > 0f) {
                        drawPath(path = selectedPath, color = selectedContainerColor, alpha = depth)
                        // A soft cast shadow sits exclusively on the lower panel.
                        for (step in 8 downTo 1) {
                            val distance = step / 8f
                            val offset = direction * step.dp.toPx() * depth
                            drawLine(
                                color = Color.Black.copy(alpha = 0.065f * depth * (1f - distance) * (1f - distance)),
                                start = Offset(splitX + slant + offset, 0f),
                                end = Offset(splitX - slant + offset, size.height),
                                strokeWidth = 1.5.dp.toPx(),
                            )
                        }
                        val rimOffset = -direction * 1.dp.toPx()
                        drawLine(
                            color = edgeHighlight.copy(alpha = 0.3f * depth),
                            start = Offset(splitX + slant + rimOffset, 0f),
                            end = Offset(splitX - slant + rimOffset, size.height),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                    drawLine(
                        color = selectorOutlineColor.copy(alpha = 0.25f + 0.1f * depth),
                        start = Offset(splitX + slant, 0f),
                        end = Offset(splitX - slant, size.height),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
                Row(modifier = Modifier.fillMaxSize()) {
                    RendererQuickSwitchOption(
                        modifier = Modifier.weight(mobileGluesFraction),
                        backend = RendererBackend.OPENGL_ES_MOBILEGLUES,
                        selected = selectedBackend == RendererBackend.OPENGL_ES_MOBILEGLUES,
                        accentColor = MaterialTheme.colorScheme.primary,
                    )
                    RendererQuickSwitchOption(
                        modifier = Modifier.weight(1f - mobileGluesFraction),
                        backend = RendererBackend.OPENGL_ES2_NATIVE,
                        selected = selectedBackend == RendererBackend.OPENGL_ES2_NATIVE,
                        accentColor = MaterialTheme.colorScheme.secondary,
                    )
                }
            }

            Column(
                modifier = Modifier.animateContentSize(animationSpec = tween(durationMillis = 220)),
            ) {
                SlidingTextSwap(
                    text = stringResource(
                        when (selectedBackend) {
                            RendererBackend.OPENGL_ES_MOBILEGLUES -> R.string.main_renderer_quick_mobileglues_summary
                            RendererBackend.OPENGL_ES2_NATIVE -> R.string.main_renderer_quick_gles2_summary
                            null -> R.string.main_renderer_quick_other_summary
                            else -> error("Unexpected quick renderer backend")
                        },
                        *if (selectedBackend == null) arrayOf(currentBackend.displayName) else emptyArray(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

}

@Composable
private fun RendererQuickSwitchOption(
    modifier: Modifier,
    backend: RendererBackend,
    selected: Boolean,
    accentColor: Color,
) {
    val lift by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = 360),
        label = "rendererOptionLift",
    )
    val iconRotation by animateFloatAsState(
        targetValue = when (backend) {
            RendererBackend.OPENGL_ES_MOBILEGLUES -> -12f
            RendererBackend.OPENGL_ES2_NATIVE -> if (selected) 0f else 12f
            else -> 0f
        },
        animationSpec = tween(durationMillis = 360),
        label = "rendererQuickSwitchIconRotation",
    )
    val iconScale by animateFloatAsState(
        targetValue = if (selected) 1.12f else 1f,
        animationSpec = tween(durationMillis = 360),
        label = "rendererQuickSwitchIconScale",
    )
    val iconAlpha by animateFloatAsState(
        targetValue = if (selected) 0.19f else 0.10f,
        animationSpec = tween(durationMillis = 360),
        label = "rendererQuickSwitchIconAlpha",
    )
    val iconRightOffset by animateDpAsState(
        targetValue = if (selected) 14.dp else 30.dp,
        animationSpec = tween(durationMillis = 360),
        label = "rendererQuickSwitchIconOffset",
    )
    val titleStyle = MaterialTheme.typography.titleMedium
    val titleFontSize by animateFloatAsState(
        targetValue = if (selected) {
            MaterialTheme.typography.titleLarge.fontSize.value
        } else {
            titleStyle.fontSize.value
        },
        animationSpec = tween(durationMillis = 220),
        label = "rendererQuickSwitchTitleSize",
    )
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clipToBounds(),
    ) {
        if (backend == RendererBackend.OPENGL_ES_MOBILEGLUES) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 8.dp, y = 4.dp)
                    .size(108.dp),
            ) {
                for (layer in 0..2) {
                    Icon(
                        imageVector = RendererIcons.RenderLayer,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val separation = 7.dp.toPx() + 8.dp.toPx() * lift
                                translationY = (1 - layer) * separation - 3.dp.toPx() * lift
                                scaleX = 0.9f + layer * 0.04f
                                scaleY = scaleX
                                alpha = (0.09f + layer * 0.035f) + lift * 0.09f
                            },
                    )
                }
            }
        } else {
            Icon(
                imageVector = RendererIcons.CpuBackground,
                contentDescription = null,
                tint = accentColor.copy(alpha = iconAlpha),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = iconRightOffset, y = 15.dp)
                    .size(116.dp)
                    .graphicsLayer {
                        rotationZ = iconRotation
                        scaleX = iconScale
                        scaleY = iconScale
                    },
            )
        }
        AnimatedVisibility(
            visible = !selected,
            modifier = Modifier
                .align(
                    if (backend == RendererBackend.OPENGL_ES_MOBILEGLUES) {
                        Alignment.TopStart
                    } else {
                        Alignment.TopEnd
                    },
                )
                .padding(horizontal = 12.dp, vertical = 14.dp),
            enter = fadeIn(animationSpec = tween(durationMillis = 140)) +
                scaleIn(initialScale = 0.82f, animationSpec = tween(durationMillis = 180)),
            exit = fadeOut(animationSpec = tween(durationMillis = 90)) +
                scaleOut(targetScale = 0.82f, animationSpec = tween(durationMillis = 90)),
        ) {
            Icon(
                imageVector = RendererIcons.SwitchTile,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(
            visible = selected,
            modifier = Modifier.align(
                if (backend == RendererBackend.OPENGL_ES_MOBILEGLUES) {
                    Alignment.TopStart
                } else {
                    Alignment.TopEnd
                },
            ).padding(horizontal = 12.dp, vertical = 14.dp),
            enter = fadeIn(animationSpec = tween(durationMillis = 160)) +
                slideInHorizontally(
                    initialOffsetX = { width ->
                        if (backend == RendererBackend.OPENGL_ES_MOBILEGLUES) -width / 2 else width / 2
                    },
                    animationSpec = tween(durationMillis = 220),
                ),
            exit = fadeOut(animationSpec = tween(durationMillis = 100)) +
                slideOutHorizontally(
                    targetOffsetX = { width ->
                        if (backend == RendererBackend.OPENGL_ES_MOBILEGLUES) -width / 3 else width / 3
                    },
                    animationSpec = tween(durationMillis = 160),
                ),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = RendererIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = accentColor,
                )
                Text(
                    text = stringResource(R.string.main_renderer_quick_selected),
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                )
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .graphicsLayer {
                    translationY = -4.dp.toPx() * lift
                }
                .padding(
                    start = if (backend == RendererBackend.OPENGL_ES2_NATIVE) 22.dp else 16.dp,
                    end = if (backend == RendererBackend.OPENGL_ES_MOBILEGLUES) 24.dp else 16.dp,
                    bottom = 14.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = if (backend == RendererBackend.OPENGL_ES_MOBILEGLUES) "MobileGlues" else "GLES2",
                style = titleStyle.copy(fontSize = titleFontSize.sp),
                fontWeight = FontWeight.SemiBold,
                color = if (selected) accentColor else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = stringResource(
                    if (backend == RendererBackend.OPENGL_ES_MOBILEGLUES) {
                        R.string.main_renderer_quick_mobileglues_caption
                    } else {
                        R.string.main_renderer_quick_gles2_caption
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun GameMetricCard(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    val surfaceModifier = if (onClick == null) {
        modifier
    } else {
        modifier.clickable(onClick = onClick)
    }
    Surface(
        modifier = surfaceModifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SlidingTextSwap(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun FeedbackReplyUpdateCard(
    unreadCount: Int,
    activeIssueCount: Int,
    onView: () -> Unit,
) {
    val titleResId = if (unreadCount > 0) {
        R.string.main_feedback_reply_card_title
    } else {
        R.string.main_feedback_tracking_card_title
    }
    val summaryText = when {
        unreadCount == 1 -> stringResource(R.string.main_feedback_reply_card_single)
        unreadCount > 1 -> stringResource(R.string.main_feedback_reply_card_multiple, unreadCount)
        activeIssueCount == 1 -> stringResource(R.string.main_feedback_tracking_card_single)
        else -> stringResource(R.string.main_feedback_tracking_card_multiple, activeIssueCount)
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                    contentColor = MaterialTheme.colorScheme.tertiary,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_feedback_updates),
                        contentDescription = null,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .animateContentSize(animationSpec = tween(durationMillis = 220)),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SlidingTextSwap(
                        text = stringResource(titleResId),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    SlidingTextSwap(
                        text = summaryText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.82f),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(onClick = onView) {
                    Text(text = stringResource(R.string.main_feedback_reply_card_action))
                }
            }
        }
    }
}

@Composable
private fun LauncherUpdateNoticeCard(
    notice: LauncherUpdateNoticeUiState,
    onClick: () -> Unit,
) {
    GameOverviewCard(
        title = stringResource(R.string.main_update_notice_card_title),
        iconResId = R.drawable.ic_launcher_update_available,
        iconTint = MaterialTheme.colorScheme.primary,
        onClick = onClick,
    ) {
        SlidingTextSwap(
            text = stringResource(R.string.main_update_notice_card_version, notice.currentVersion, notice.latestVersion),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun EasyTierOverviewCard(
    indicator: MainScreenViewModel.EasyTierIndicatorUi,
    onClick: () -> Unit,
    onReinstallResourcePack: () -> Unit,
) {
    val indicatorTint by animateColorAsState(
        targetValue = easyTierIndicatorTint(indicator.state),
        animationSpec = tween(durationMillis = 220),
        label = "easyTierOverviewTint",
    )
    val hasDetails = indicator.assignedIpv4Cidr.isNotBlank()
    Card(
        modifier = Modifier
            .fillMaxWidth(),
        onClick = onClick,
        enabled = indicator.visible,
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = indicatorTint.copy(alpha = 0.14f),
                contentColor = indicatorTint,
            ) {
                Box(
                    modifier = Modifier
                        .padding(10.dp)
                        .size(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = indicator.operationInFlight,
                        transitionSpec = {
                            (fadeIn(animationSpec = tween(durationMillis = 140)) +
                                scaleIn(initialScale = 0.82f, animationSpec = tween(durationMillis = 180))) togetherWith
                                (fadeOut(animationSpec = tween(durationMillis = 90)) +
                                    scaleOut(targetScale = 0.82f, animationSpec = tween(durationMillis = 90)))
                        },
                        label = "easyTierOverviewActivity",
                    ) { operationInFlight ->
                        if (operationInFlight) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(21.dp),
                                color = indicatorTint,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = RendererIcons.Network,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .animateContentSize(animationSpec = tween(durationMillis = 220)),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.main_easytier_overview_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                AnimatedContent(
                    targetState = indicator.state,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(durationMillis = 180)) +
                            slideInVertically(
                                initialOffsetY = { height -> height / 3 },
                                animationSpec = tween(durationMillis = 220),
                            )) togetherWith fadeOut(animationSpec = tween(durationMillis = 110))
                    },
                    label = "easyTierOverviewState",
                ) { state ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = easyTierStatusTitle(state),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (state != MainScreenViewModel.EasyTierIndicatorState.CONNECTED) {
                            Text(
                                text = easyTierOverviewSummary(indicator.copy(state = state)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (indicator.failureCategory == EasyTierFailureCategory.RuntimeBridgeUnavailable &&
                            indicator.errorSummary.contains("resource pack", ignoreCase = true)) {
                            TextButton(
                                onClick = onReinstallResourcePack,
                                enabled = !indicator.operationInFlight,
                            ) {
                                Text(stringResource(R.string.settings_reinstall_resource_pack_title))
                            }
                        }
                    }
                }
                AnimatedVisibility(
                    visible = hasDetails,
                    enter = fadeIn(animationSpec = tween(durationMillis = 180)) +
                        slideInVertically(
                            initialOffsetY = { height -> height / 2 },
                            animationSpec = tween(durationMillis = 220),
                        ),
                    exit = fadeOut(animationSpec = tween(durationMillis = 120)) +
                        slideOutVertically(
                            targetOffsetY = { height -> height / 3 },
                            animationSpec = tween(durationMillis = 160),
                        ),
                ) {
                    EasyTierOverviewDetails(indicator)
                }
            }
        }
    }
}

@Composable
private fun EasyTierOverviewDetails(
    indicator: MainScreenViewModel.EasyTierIndicatorUi,
) {
    val details = mutableListOf<String>()
    if (indicator.assignedIpv4Cidr.isNotBlank()) {
        details += stringResource(R.string.main_easytier_detail_local_ip, indicator.assignedIpv4Cidr)
    }
    if (details.isEmpty()) {
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        details.forEach { detail ->
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun easyTierStatusTitle(
    state: MainScreenViewModel.EasyTierIndicatorState,
): String = when (state) {
    MainScreenViewModel.EasyTierIndicatorState.HIDDEN,
    MainScreenViewModel.EasyTierIndicatorState.IDLE,
    MainScreenViewModel.EasyTierIndicatorState.DISCONNECTED -> {
        stringResource(R.string.main_easytier_status_not_connected)
    }
    MainScreenViewModel.EasyTierIndicatorState.PERMISSION_REQUIRED -> {
        stringResource(R.string.main_easytier_status_permission_required)
    }
    MainScreenViewModel.EasyTierIndicatorState.CONNECTING -> {
        stringResource(R.string.main_easytier_status_connecting)
    }
    MainScreenViewModel.EasyTierIndicatorState.SESSION_READY -> {
        stringResource(R.string.main_easytier_status_connecting)
    }
    MainScreenViewModel.EasyTierIndicatorState.CONNECTED -> {
        stringResource(R.string.main_easytier_status_connected)
    }
    MainScreenViewModel.EasyTierIndicatorState.RECONNECTING -> {
        stringResource(R.string.main_easytier_status_reconnecting)
    }
    MainScreenViewModel.EasyTierIndicatorState.DISCONNECTING -> {
        stringResource(R.string.main_easytier_status_disconnecting)
    }
    MainScreenViewModel.EasyTierIndicatorState.CONNECTION_FAILED -> {
        stringResource(R.string.main_easytier_status_not_connected)
    }
}

@Composable
private fun easyTierOverviewSummary(
    indicator: MainScreenViewModel.EasyTierIndicatorUi,
): String = when (indicator.state) {
    MainScreenViewModel.EasyTierIndicatorState.HIDDEN,
    MainScreenViewModel.EasyTierIndicatorState.IDLE -> {
        stringResource(R.string.main_easytier_summary_not_connected)
    }
    MainScreenViewModel.EasyTierIndicatorState.DISCONNECTED -> {
        stringResource(R.string.main_easytier_summary_not_connected)
    }
    MainScreenViewModel.EasyTierIndicatorState.PERMISSION_REQUIRED -> {
        localizedEasyTierFailureSummary(indicator)
    }
    MainScreenViewModel.EasyTierIndicatorState.CONNECTING -> {
        stringResource(R.string.main_easytier_summary_connecting)
    }
    MainScreenViewModel.EasyTierIndicatorState.SESSION_READY -> {
        stringResource(R.string.main_easytier_summary_session_ready)
    }
    MainScreenViewModel.EasyTierIndicatorState.CONNECTED -> {
        stringResource(R.string.main_easytier_summary_connected)
    }
    MainScreenViewModel.EasyTierIndicatorState.RECONNECTING -> {
        stringResource(R.string.main_easytier_summary_reconnecting)
    }
    MainScreenViewModel.EasyTierIndicatorState.DISCONNECTING -> {
        stringResource(R.string.main_easytier_summary_disconnecting)
    }
    MainScreenViewModel.EasyTierIndicatorState.CONNECTION_FAILED -> {
        stringResource(R.string.main_easytier_summary_not_connected)
    }
}

@Composable
private fun localizedEasyTierFailureSummary(
    indicator: MainScreenViewModel.EasyTierIndicatorUi,
): String {
    return when (indicator.failureCategory) {
        EasyTierFailureCategory.None -> indicator.errorSummary.ifBlank {
            stringResource(R.string.main_easytier_unknown_error)
        }
        EasyTierFailureCategory.VpnPermissionRequired -> {
            stringResource(R.string.main_easytier_summary_permission_required)
        }
        EasyTierFailureCategory.VpnPermissionDenied -> {
            stringResource(R.string.main_easytier_vpn_permission_denied)
        }
        EasyTierFailureCategory.VpnPermissionRevoked -> {
            stringResource(R.string.main_easytier_vpn_revoked)
        }
        EasyTierFailureCategory.ConfigMissing -> {
            stringResource(R.string.main_easytier_config_missing)
        }
        EasyTierFailureCategory.SessionClosed -> {
            stringResource(R.string.main_easytier_summary_session_stopped)
        }
        EasyTierFailureCategory.SessionKicked -> indicator.errorSummary.ifBlank {
            stringResource(R.string.main_easytier_summary_session_kicked)
        }
        EasyTierFailureCategory.SessionExpired -> {
            stringResource(R.string.main_easytier_summary_session_expired)
        }
        EasyTierFailureCategory.RoomClosed -> {
            stringResource(R.string.main_easytier_summary_room_closed)
        }
        EasyTierFailureCategory.RuntimeBridgePending -> {
            stringResource(R.string.main_easytier_runtime_bridge_pending)
        }
        EasyTierFailureCategory.RuntimeBridgeUnavailable -> {
            indicator.errorSummary.ifBlank {
                stringResource(R.string.main_easytier_runtime_bridge_unavailable)
            }
        }
        EasyTierFailureCategory.BackgroundStartBlocked -> {
            stringResource(R.string.main_easytier_service_start_blocked)
        }
        EasyTierFailureCategory.Unknown -> indicator.errorSummary.ifBlank {
            stringResource(R.string.main_easytier_unknown_error)
        }
    }
}

@StringRes
internal fun easyTierTroubleshootingMessageResId(
    state: MainScreenViewModel.EasyTierIndicatorState,
    failureCategory: EasyTierFailureCategory,
    errorSummary: String = "",
): Int? {
    val shouldShow = state == MainScreenViewModel.EasyTierIndicatorState.PERMISSION_REQUIRED ||
        state == MainScreenViewModel.EasyTierIndicatorState.CONNECTION_FAILED ||
        (state == MainScreenViewModel.EasyTierIndicatorState.DISCONNECTED &&
            (failureCategory != EasyTierFailureCategory.None || errorSummary.isNotBlank()))
    if (!shouldShow) {
        return null
    }
    return when (failureCategory) {
        EasyTierFailureCategory.None -> {
            if (state == MainScreenViewModel.EasyTierIndicatorState.PERMISSION_REQUIRED) {
                R.string.main_easytier_troubleshooting_vpn_permission
            } else {
                R.string.main_easytier_troubleshooting_unknown
            }
        }
        EasyTierFailureCategory.VpnPermissionRequired,
        EasyTierFailureCategory.VpnPermissionDenied,
        EasyTierFailureCategory.VpnPermissionRevoked -> {
            R.string.main_easytier_troubleshooting_vpn_permission
        }
        EasyTierFailureCategory.ConfigMissing -> R.string.main_easytier_troubleshooting_config_missing
        EasyTierFailureCategory.SessionClosed -> R.string.main_easytier_troubleshooting_session_stopped
        EasyTierFailureCategory.SessionKicked -> null
        EasyTierFailureCategory.SessionExpired -> R.string.main_easytier_troubleshooting_session_expired
        EasyTierFailureCategory.RoomClosed -> R.string.main_easytier_troubleshooting_room_closed
        EasyTierFailureCategory.RuntimeBridgePending -> R.string.main_easytier_troubleshooting_runtime_pending
        EasyTierFailureCategory.RuntimeBridgeUnavailable -> {
            R.string.main_easytier_troubleshooting_runtime_unavailable
        }
        EasyTierFailureCategory.BackgroundStartBlocked -> {
            R.string.main_easytier_troubleshooting_background_start
        }
        EasyTierFailureCategory.Unknown -> R.string.main_easytier_troubleshooting_unknown
    }
}

@Composable
private fun easyTierIndicatorTint(
    state: MainScreenViewModel.EasyTierIndicatorState,
): Color = when (state) {
    MainScreenViewModel.EasyTierIndicatorState.CONNECTED,
    MainScreenViewModel.EasyTierIndicatorState.SESSION_READY,
    MainScreenViewModel.EasyTierIndicatorState.CONNECTING,
    MainScreenViewModel.EasyTierIndicatorState.RECONNECTING,
    MainScreenViewModel.EasyTierIndicatorState.DISCONNECTING,
    MainScreenViewModel.EasyTierIndicatorState.PERMISSION_REQUIRED ->
        GameCardAccents.virtualLan
    MainScreenViewModel.EasyTierIndicatorState.CONNECTION_FAILED -> MaterialTheme.colorScheme.error
    MainScreenViewModel.EasyTierIndicatorState.HIDDEN,
    MainScreenViewModel.EasyTierIndicatorState.IDLE,
    MainScreenViewModel.EasyTierIndicatorState.DISCONNECTED -> MaterialTheme.colorScheme.outline
}

internal enum class EasyTierRoomSheetPage {
    Rooms,
    Create,
    Tutorial,
    MemberMods,
}

internal enum class EasyTierSheetBackTarget {
    None,
    Rooms,
    MemberMods,
    WorkshopDetail,
}

/**
 * Resolves what a system back press should do while the EasyTier sheet is open.
 *
 * Deepest level wins so back unwinds one step at a time. While a room creation request is
 * in flight the handler stays disabled to match the header back button, which is also disabled.
 */
internal fun easyTierSheetBackTarget(
    page: EasyTierRoomSheetPage,
    workshopDetailVisible: Boolean,
    creating: Boolean,
): EasyTierSheetBackTarget = when {
    workshopDetailVisible -> EasyTierSheetBackTarget.WorkshopDetail
    creating -> EasyTierSheetBackTarget.None
    page == EasyTierRoomSheetPage.MemberMods -> EasyTierSheetBackTarget.MemberMods
    page == EasyTierRoomSheetPage.Rooms -> EasyTierSheetBackTarget.None
    else -> EasyTierSheetBackTarget.Rooms
}

internal enum class EasyTierRoomPanelMode {
    Unjoined,
    JoinedMember,
    JoinedOwner,
}

internal enum class EasyTierRoomContentMode {
    Loading,
    Unjoined,
    JoinedMember,
    JoinedOwner,
    Create,
    Tutorial,
    MemberMods,
}

internal fun easyTierRoomContentMode(
    page: EasyTierRoomSheetPage,
    panelMode: EasyTierRoomPanelMode,
    roomsLoading: Boolean = false,
): EasyTierRoomContentMode = when {
    page == EasyTierRoomSheetPage.Create -> EasyTierRoomContentMode.Create
    page == EasyTierRoomSheetPage.Tutorial -> EasyTierRoomContentMode.Tutorial
    page == EasyTierRoomSheetPage.MemberMods -> EasyTierRoomContentMode.MemberMods
    roomsLoading -> EasyTierRoomContentMode.Loading
    else -> when (panelMode) {
        EasyTierRoomPanelMode.Unjoined -> EasyTierRoomContentMode.Unjoined
        EasyTierRoomPanelMode.JoinedMember -> EasyTierRoomContentMode.JoinedMember
        EasyTierRoomPanelMode.JoinedOwner -> EasyTierRoomContentMode.JoinedOwner
    }
}

internal fun shouldShowEasyTierConnectionAction(
    panelMode: EasyTierRoomPanelMode,
    hasSelectedRoom: Boolean = true,
): Boolean = hasSelectedRoom && panelMode != EasyTierRoomPanelMode.JoinedOwner

internal fun isEasyTierDisconnectActionEnabled(
    state: MainScreenViewModel.EasyTierIndicatorState,
): Boolean = state == MainScreenViewModel.EasyTierIndicatorState.CONNECTED

@Composable
private fun EasyTierOnlineRoomsLoadingSkeleton() {
    val skeletonStyle = rememberLoadingSkeletonStyle(
        label = "easytier_room_list_loading",
        softenInitialShimmer = true,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(4) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(86.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LoadingSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(0.46f)
                            .height(16.dp),
                        style = skeletonStyle,
                        shape = RoundedCornerShape(6.dp),
                    )
                    LoadingSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(0.78f)
                            .height(12.dp),
                        style = skeletonStyle,
                        shape = RoundedCornerShape(6.dp),
                    )
                    LoadingSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(0.30f)
                            .height(12.dp),
                        style = skeletonStyle,
                        shape = RoundedCornerShape(6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EasyTierOnlineRoomsSection(
    visibleRooms: List<EasyTierRoomListItem>,
    preferredRoomId: String,
    currentPlayerId: String,
    loading: Boolean,
    onSelectRoom: (String) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    joinableOnly: Boolean,
    onJoinableOnlyChange: (Boolean) -> Unit,
    onSelectLockedRoom: () -> Unit,
) {
    val view = LocalView.current
    val totalRoomCount = visibleRooms.size
    val listedRooms = remember(visibleRooms, searchQuery, joinableOnly, currentPlayerId) {
        sortEasyTierRooms(
            rooms = filterEasyTierRooms(
                rooms = visibleRooms,
                query = searchQuery,
                joinableOnly = joinableOnly,
                currentPlayerId = currentPlayerId,
            ),
            currentPlayerId = currentPlayerId,
        )
    }
    val filteredEmpty = isEasyTierRoomListFilteredEmpty(
        totalRoomCount = totalRoomCount,
        visibleRoomCount = listedRooms.size,
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = stringResource(R.string.main_easytier_room_list_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        // Search and the joinable filter stay mounted while loading so the query survives the 5s
        // auto-refresh instead of being torn down together with the list.
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.main_easytier_room_search_hint)) },
            singleLine = true,
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(
                            imageVector = Icons.Close,
                            contentDescription = stringResource(
                                R.string.main_easytier_room_search_clear,
                            ),
                        )
                    }
                }
            },
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(
                    value = joinableOnly,
                    role = Role.Checkbox,
                    onValueChange = { checked ->
                        LauncherHaptics.perform(view, HapticFeedbackConstants.CLOCK_TICK)
                        onJoinableOnlyChange(checked)
                    },
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = joinableOnly, onCheckedChange = null)
            Text(
                text = stringResource(R.string.main_easytier_room_filter_joinable),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (loading && listedRooms.isEmpty() && !filteredEmpty) {
            EasyTierOnlineRoomsLoadingSkeleton()
        } else {
            // The sheet owns a single vertical scroll, so the room list expands inline instead of
            // nesting a second scrollable viewport inside it.
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (listedRooms.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    ) {
                        Text(
                            text = if (filteredEmpty) {
                                stringResource(R.string.main_easytier_room_list_no_match)
                            } else {
                                stringResource(R.string.main_easytier_room_list_empty)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                listedRooms.forEach { room ->
                    val selected = room.roomId == preferredRoomId
                    val selectable = canSelectEasyTierRoom(room, currentPlayerId)
                    val roomColor by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        },
                        animationSpec = tween(durationMillis = 200),
                        label = "easyTierRoomSelectionColor",
                    )
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(animationSpec = tween(durationMillis = 220))
                            // Locked rooms stay clickable on purpose: tapping explains why the room
                            // cannot be joined instead of swallowing the gesture silently.
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = {
                                    if (selectable) {
                                        LauncherHaptics.perform(
                                            view,
                                            HapticFeedbackConstants.CLOCK_TICK,
                                        )
                                        onSelectRoom(room.roomId)
                                    } else {
                                        LauncherHaptics.perform(
                                            view,
                                            HapticFeedbackConstants.LONG_PRESS,
                                        )
                                        onSelectLockedRoom()
                                    }
                                },
                            ),
                        shape = RoundedCornerShape(18.dp),
                        color = if (selectable) {
                            roomColor
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.18f)
                        },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = room.roomId,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            room.description.trim().takeIf(String::isNotEmpty)?.let { description ->
                                Text(
                                    text = description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = stringResource(
                                    R.string.main_easytier_room_item_owner,
                                    room.ownerDisplayName.ifBlank { room.ownerPlayerId },
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val onlineOutsideGameMemberCount =
                                (room.onlineMemberCount - room.inGameMemberCount).coerceAtLeast(0)
                            if (onlineOutsideGameMemberCount > 0 || room.inGameMemberCount > 0) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    if (onlineOutsideGameMemberCount > 0) {
                                        Text(
                                            text = stringResource(
                                                R.string.main_easytier_room_item_online_count,
                                                onlineOutsideGameMemberCount,
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (room.inGameMemberCount > 0) {
                                        Text(
                                            text = stringResource(
                                                R.string.main_easytier_room_item_in_game_count,
                                                room.inGameMemberCount,
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.tertiary,
                                        )
                                    }
                                }
                            }
                             Column(
                                 verticalArrangement = Arrangement.spacedBy(2.dp),
                             ) {
                                 AnimatedContent(
                                     targetState = room.allowNewJoins,
                                     transitionSpec = {
                                         fadeIn(animationSpec = tween(durationMillis = 160)) togetherWith
                                             fadeOut(animationSpec = tween(durationMillis = 100))
                                     },
                                     label = "easyTierRoomJoinPolicy",
                                 ) { allowNewJoins ->
                                     Text(
                                         text = if (allowNewJoins) {
                                             stringResource(R.string.main_easytier_room_joinable)
                                         } else {
                                             stringResource(R.string.main_easytier_room_locked)
                                         },
                                         style = MaterialTheme.typography.labelMedium,
                                         color = if (allowNewJoins) {
                                             Color(0xFF2E7D32)
                                         } else {
                                             MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                                         },
                                     )
                                 }
                                 if (room.hasPassword) {
                                     // Tells the player a prompt is coming before they tap, rather
                                     // than letting them discover it through a 403.
                                     Text(
                                          text = stringResource(
                                              R.string.main_easytier_room_password_badge
                                          ),
                                          style = MaterialTheme.typography.labelMedium,
                                          color = MaterialTheme.colorScheme.error,
                                      )
                                 }
                             }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EasyTierRoomMembersSection(
    room: EasyTierRoomInfo,
    currentPlayerId: String,
    localIpv4Cidr: String,
    indicator: MainScreenViewModel.EasyTierIndicatorUi,
    canKickMembers: Boolean,
    mutating: Boolean,
    onKickMember: (EasyTierRoomMember) -> Unit,
    onViewMemberMods: (EasyTierRoomMember) -> Unit,
) {
    val view = LocalView.current
    var connectionNowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(indicator.peerConnectionsValidUntilMs) {
        connectionNowMs = System.currentTimeMillis()
        val remaining = indicator.peerConnectionsValidUntilMs - connectionNowMs
        if (remaining > 0L) {
            kotlinx.coroutines.delay(remaining)
            connectionNowMs = System.currentTimeMillis()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = stringResource(R.string.main_easytier_room_members_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(R.string.main_easytier_link_perspective),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        room.description.trim().takeIf(String::isNotEmpty)?.let { description ->
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        room.members.forEach { member ->
            val assignedIpv4Cidr = resolveEasyTierRoomMemberIpv4Cidr(
                member = member,
                currentPlayerId = currentPlayerId,
                localIpv4Cidr = localIpv4Cidr,
            )
            val canKickMember = canKickMembers &&
                !member.role.equals("owner", ignoreCase = true) &&
                member.playerId.trim() != currentPlayerId.trim()
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = tween(durationMillis = 220))
                    .clickable(
                        role = Role.Button,
                        onClick = { onViewMemberMods(member) },
                    ),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = if (canKickMember) 76.dp else 40.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = member.displayName.ifBlank { member.playerId },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            EasyTierMemberConnectionCapsule(
                                resolveEasyTierMemberLink(member, currentPlayerId, room.roomId, indicator, connectionNowMs),
                            )
                        }
                        AnimatedContent(
                            targetState = Triple(member.online, assignedIpv4Cidr, member.gameState),
                            transitionSpec = {
                                (fadeIn(animationSpec = tween(durationMillis = 170)) +
                                    slideInVertically(
                                        initialOffsetY = { height -> height / 4 },
                                        animationSpec = tween(durationMillis = 210),
                                    )) togetherWith fadeOut(animationSpec = tween(durationMillis = 100))
                            },
                            label = "easyTierRoomMemberState",
                        ) { (online, ipv4Cidr, gameState) ->
                            val inGame = online && gameState.equals("game", ignoreCase = true)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = localizedEasyTierRoomMemberRole(member),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = "·",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = when {
                                            inGame -> stringResource(R.string.main_easytier_member_in_game)
                                            online -> stringResource(R.string.main_easytier_member_online)
                                            else -> stringResource(R.string.main_easytier_member_offline)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (inGame) FontWeight.Medium else FontWeight.Normal,
                                        color = if (inGame) {
                                            MaterialTheme.colorScheme.tertiary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                                Text(
                                    text = if (ipv4Cidr.isNotBlank()) {
                                        stringResource(R.string.main_easytier_detail_ip, ipv4Cidr)
                                    } else {
                                        stringResource(R.string.main_easytier_member_ip_unavailable)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (canKickMember) {
                        IconButton(
                            onClick = {
                                LauncherHaptics.perform(view, HapticFeedbackConstants.LONG_PRESS)
                                onKickMember(member)
                            },
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 28.dp)
                                .size(36.dp),
                            enabled = !mutating,
                        ) {
                            Icon(
                                imageVector = Icons.Close,
                                contentDescription = stringResource(R.string.main_easytier_action_kick_member),
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.ArrowBack,
                        contentDescription = stringResource(R.string.main_easytier_action_view_member_mods),
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 14.dp)
                            .size(18.dp)
                            .graphicsLayer(rotationZ = 180f),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun EasyTierMemberModsPanel(
    member: EasyTierRoomMember,
    downloadStateFor: (WorkshopItemSummary) -> WorkshopModDownloadState,
    onOpenDetails: (WorkshopItemSummary) -> Unit,
    onDownload: (WorkshopItemSummary) -> Unit,
) {
    val context = LocalContext.current
    val modSignature = member.mods.joinToString(separator = "|") { mod ->
        "${mod.workshopId}:${mod.name}"
    }
    val workshopMods = member.mods.filter { mod -> mod.isWorkshopMod }
    val localMods = member.mods.filterNot { mod -> mod.isWorkshopMod }
    var workshopSummaries by remember(member.playerId, modSignature) {
        mutableStateOf<Map<String, WorkshopItemSummary>>(emptyMap())
    }
    var workshopDetailsLoading by remember(member.playerId, modSignature) {
        mutableStateOf(workshopMods.isNotEmpty())
    }

    LaunchedEffect(member.playerId, modSignature) {
        workshopSummaries = emptyMap()
        workshopDetailsLoading = workshopMods.isNotEmpty()
        try {
            runCatching {
                WorkshopService(context.applicationContext).getSummaryBatches(
                    appId = EASY_TIER_WORKSHOP_APP_ID,
                    publishedFileIds = workshopMods.mapNotNull { mod -> mod.workshopId.toULongOrNull() },
                ).collect { summaries ->
                    workshopSummaries += summaries.associateBy { summary -> summary.publishedFileId.toString() }
                }
            }
        } finally {
            workshopDetailsLoading = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (workshopMods.isEmpty() && localMods.isEmpty()) {
            Text(
                text = stringResource(R.string.main_easytier_member_mods_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            if (workshopMods.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.main_easytier_member_mods_workshop_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                workshopMods.forEachIndexed { index, mod ->
                    val summary = workshopSummaries[mod.workshopId]
                    if (summary == null && workshopDetailsLoading) {
                        WorkshopListSkeletonCard(variant = index)
                    } else {
                        val item = summary ?: WorkshopItemSummary(
                            publishedFileId = mod.workshopId.toULongOrNull() ?: 0u,
                            appId = EASY_TIER_WORKSHOP_APP_ID,
                            title = mod.name,
                            previewUrl = "",
                            description = "",
                        )
                        WorkshopItemCard(
                            item = item,
                            downloadState = downloadStateFor(item),
                            onClick = { onOpenDetails(item) },
                            onDownload = { onDownload(item) },
                        )
                    }
                }
            }
            if (localMods.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.main_easytier_member_mods_local_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                localMods.forEach { mod ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    ) {
                        Text(
                            text = mod.name,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun localizedEasyTierRoomMemberRole(
    member: EasyTierRoomMember,
): String {
    return if (member.role.equals("owner", ignoreCase = true)) {
        stringResource(R.string.main_easytier_role_owner)
    } else {
        stringResource(R.string.main_easytier_role_member)
    }
}

internal fun resolveEasyTierRoomMemberIpv4Cidr(
    member: EasyTierRoomMember,
    currentPlayerId: String,
    localIpv4Cidr: String,
): String {
    return member.assignedIpv4Cidr.trim().ifBlank {
        localIpv4Cidr.trim().takeIf { member.playerId.trim() == currentPlayerId.trim() }.orEmpty()
    }
}

@StringRes
internal fun easyTierCreateRoomProgressMessageResId(
    state: MainScreenViewModel.EasyTierIndicatorState,
): Int = when (state) {
    MainScreenViewModel.EasyTierIndicatorState.SESSION_READY ->
        R.string.main_easytier_create_room_progress_starting
    MainScreenViewModel.EasyTierIndicatorState.CONNECTING,
    MainScreenViewModel.EasyTierIndicatorState.RECONNECTING ->
        R.string.main_easytier_create_room_progress_joining
    else -> R.string.main_easytier_create_room_progress_creating
}

@Composable
private fun EasyTierOwnerActionsSection(
    room: EasyTierRoomInfo,
    mutating: Boolean,
    onLockRoom: () -> Unit,
    onUnlockRoom: () -> Unit,
    onCloseRoom: () -> Unit,
) {
    val view = LocalView.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.main_easytier_room_owner_actions_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(
                    R.string.main_easytier_manage_room_summary,
                    room.roomId,
                    room.memberCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AnimatedContent(
                targetState = room.allowNewJoins,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(durationMillis = 160)) +
                        slideInVertically(
                            initialOffsetY = { height -> height / 3 },
                            animationSpec = tween(durationMillis = 200),
                        )) togetherWith fadeOut(animationSpec = tween(durationMillis = 100))
                },
                label = "easyTierOwnerJoinPolicy",
            ) { allowNewJoins ->
                Text(
                    text = if (allowNewJoins) {
                        stringResource(R.string.main_easytier_room_joinable)
                    } else {
                        stringResource(R.string.main_easytier_room_locked)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        LauncherHaptics.perform(view, HapticFeedbackConstants.CLOCK_TICK)
                        if (room.allowNewJoins) onLockRoom() else onUnlockRoom()
                    },
                    enabled = !mutating,
                    modifier = Modifier.weight(1f),
                ) {
                    AnimatedContent(
                        targetState = room.allowNewJoins,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(durationMillis = 150)) togetherWith
                                fadeOut(animationSpec = tween(durationMillis = 90))
                        },
                        label = "easyTierOwnerJoinPolicyAction",
                    ) { allowNewJoins ->
                        Text(
                            if (allowNewJoins) {
                                stringResource(R.string.main_easytier_action_lock_room)
                            } else {
                                stringResource(R.string.main_easytier_action_unlock_room)
                            }
                        )
                    }
                }
                Button(
                    onClick = {
                        LauncherHaptics.perform(view, HapticFeedbackConstants.LONG_PRESS)
                        onCloseRoom()
                    },
                    enabled = !mutating,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(stringResource(R.string.main_easytier_action_close_room))
                }
            }
        }
    }
}

internal fun canSelectEasyTierRoom(
    room: EasyTierRoomListItem,
    currentPlayerId: String,
): Boolean {
    return room.closedAtMs <= 0L &&
        (room.allowNewJoins || room.ownerPlayerId.trim() == currentPlayerId.trim())
}

/**
 * Orders the room list so the entries a player actually wants are reachable without scrolling:
 * own rooms first, then joinable ones, then the busiest, and finally a stable id tiebreaker so
 * the 5s auto-refresh never reshuffles equal rooms under the user's finger.
 */
internal fun sortEasyTierRooms(
    rooms: List<EasyTierRoomListItem>,
    currentPlayerId: String,
): List<EasyTierRoomListItem> {
    val normalizedPlayerId = currentPlayerId.trim()
    return rooms.sortedWith(
        compareByDescending<EasyTierRoomListItem> {
            normalizedPlayerId.isNotEmpty() && it.ownerPlayerId.trim() == normalizedPlayerId
        }
            .thenByDescending { it.allowNewJoins }
            .thenByDescending { it.onlineMemberCount }
            .thenByDescending { it.memberCount }
            .thenBy { it.roomId.lowercase(Locale.ROOT) },
    )
}

/**
 * Applies the sheet's search query and the joinable-only toggle. Matching covers room id, owner
 * display name and owner id so players can find a room from whatever the host told them.
 */
internal fun filterEasyTierRooms(
    rooms: List<EasyTierRoomListItem>,
    query: String,
    joinableOnly: Boolean,
    currentPlayerId: String,
): List<EasyTierRoomListItem> {
    val normalizedQuery = query.trim().lowercase(Locale.ROOT)
    return rooms.filter { room ->
        val matchesQuery = normalizedQuery.isEmpty() ||
            room.roomId.lowercase(Locale.ROOT).contains(normalizedQuery) ||
            room.ownerDisplayName.lowercase(Locale.ROOT).contains(normalizedQuery) ||
            room.ownerPlayerId.lowercase(Locale.ROOT).contains(normalizedQuery)
        val matchesJoinable = !joinableOnly || canSelectEasyTierRoom(room, currentPlayerId)
        matchesQuery && matchesJoinable
    }
}

/**
 * True when the list is empty only because of the active search or filter, so the sheet can tell
 * the player to widen the filter instead of claiming no rooms exist at all.
 */
internal fun isEasyTierRoomListFilteredEmpty(
    totalRoomCount: Int,
    visibleRoomCount: Int,
): Boolean = totalRoomCount > 0 && visibleRoomCount == 0

internal enum class EasyTierRoomsHeaderSummary {
    SelectedRoom,
    RoomCount,
}

/**
 * The sheet header sits right above the overview card, so repeating the connection status there is
 * noise. The rooms page instead reports room-browser context: which room is selected, or how many
 * rooms are online when nothing is picked yet.
 */
internal fun easyTierRoomsHeaderSummary(
    selectedRoomId: String,
): EasyTierRoomsHeaderSummary = if (selectedRoomId.isNotBlank()) {
    EasyTierRoomsHeaderSummary.SelectedRoom
} else {
    EasyTierRoomsHeaderSummary.RoomCount
}

internal fun canConnectEasyTierRoom(
    room: EasyTierRoomInfo?,
    currentPlayerId: String,
    refreshingRoomInfo: Boolean,
    creating: Boolean,
    mutating: Boolean,
): Boolean {
    if (room == null || room.closedAtMs > 0L || refreshingRoomInfo || creating || mutating) {
        return false
    }
    return room.allowNewJoins || room.ownerPlayerId.trim() == currentPlayerId.trim()
}

@Composable
private fun EasyTierRoomDetailLoadingSkeleton() {
    val skeletonStyle = rememberLoadingSkeletonStyle(
        label = "easytier_room_detail_loading",
        softenInitialShimmer = true,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LoadingSkeletonBlock(
            modifier = Modifier
                .fillMaxWidth(0.42f)
                .height(18.dp),
            style = skeletonStyle,
            shape = RoundedCornerShape(6.dp),
        )
        LoadingSkeletonBlock(
            modifier = Modifier
                .fillMaxWidth(0.72f)
                .height(13.dp),
            style = skeletonStyle,
            shape = RoundedCornerShape(6.dp),
        )
        repeat(4) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(86.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LoadingSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(0.48f)
                            .height(15.dp),
                        style = skeletonStyle,
                        shape = RoundedCornerShape(6.dp),
                    )
                    LoadingSkeletonBlock(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .height(12.dp),
                        style = skeletonStyle,
                        shape = RoundedCornerShape(6.dp),
                    )
                }
            }
        }
        LoadingSkeletonBlock(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            style = skeletonStyle,
            shape = RoundedCornerShape(12.dp),
        )
    }
}

@Composable
private fun EasyTierTutorialPanel(
    downloadStateFor: (WorkshopItemSummary) -> WorkshopModDownloadState,
    onOpenDetails: (WorkshopItemSummary) -> Unit,
    onDownload: (WorkshopItemSummary) -> Unit,
) {
    val togetherInSpire = WorkshopItemSummary(
        publishedFileId = TOGETHER_IN_SPIRE_WORKSHOP_ID,
        appId = 646570u,
        title = stringResource(R.string.main_easytier_tutorial_together_in_spire_title),
        previewUrl = TOGETHER_IN_SPIRE_PREVIEW_URL,
        description = "",
        authorName = stringResource(
            R.string.main_easytier_tutorial_workshop_id,
            TOGETHER_IN_SPIRE_WORKSHOP_ID.toString(),
        ),
    )
    val chinesePatch = WorkshopItemSummary(
        publishedFileId = TOGETHER_IN_SPIRE_CHINESE_PATCH_WORKSHOP_ID,
        appId = 646570u,
        title = stringResource(R.string.main_easytier_tutorial_chinese_patch_title),
        previewUrl = TOGETHER_IN_SPIRE_CHINESE_PATCH_PREVIEW_URL,
        description = "",
        authorName = stringResource(
            R.string.main_easytier_tutorial_workshop_id,
            TOGETHER_IN_SPIRE_CHINESE_PATCH_WORKSHOP_ID.toString(),
        ),
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        EasyTierTutorialStep(
            stepNumber = 1,
            title = stringResource(R.string.main_easytier_tutorial_step_mods_title),
            body = stringResource(R.string.main_easytier_tutorial_step_mods_body),
        ) {
            WorkshopSummaryCard(
                publishedFileId = togetherInSpire.publishedFileId,
                previewUrl = togetherInSpire.previewUrl,
                title = togetherInSpire.title,
                supportingText = togetherInSpire.authorName,
                onClick = { onOpenDetails(togetherInSpire) },
                footerContent = {
                    Text(
                        text = stringResource(R.string.main_easytier_tutorial_mod_required),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                trailingContent = {
                    WorkshopDownloadActionButton(
                        state = downloadStateFor(togetherInSpire),
                        onClick = { onDownload(togetherInSpire) },
                        iconOnly = true,
                        preparing = WorkshopDownloadCenterStore.isPreparing(togetherInSpire.publishedFileId),
                        progress = WorkshopDownloadCenterStore.taskProgresses[togetherInSpire.publishedFileId],
                    )
                },
            )
            WorkshopSummaryCard(
                publishedFileId = chinesePatch.publishedFileId,
                previewUrl = chinesePatch.previewUrl,
                title = chinesePatch.title,
                supportingText = chinesePatch.authorName,
                onClick = { onOpenDetails(chinesePatch) },
                footerContent = {
                    Text(
                        text = stringResource(R.string.main_easytier_tutorial_mod_recommended),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                trailingContent = {
                    WorkshopDownloadActionButton(
                        state = downloadStateFor(chinesePatch),
                        onClick = { onDownload(chinesePatch) },
                        iconOnly = true,
                        preparing = WorkshopDownloadCenterStore.isPreparing(chinesePatch.publishedFileId),
                        progress = WorkshopDownloadCenterStore.taskProgresses[chinesePatch.publishedFileId],
                    )
                },
            )
        }

        EasyTierTutorialStep(
            stepNumber = 2,
            title = stringResource(R.string.main_easytier_tutorial_step_room_title),
            body = stringResource(R.string.main_easytier_tutorial_step_room_body),
        ) {
            EasyTierTutorialImage(
                imageResId = R.drawable.easytier_tutorial_room_flow,
                contentDescription = stringResource(R.string.main_easytier_tutorial_room_image_description),
                aspectRatio = 1040f / 1030f,
            )
        }

        EasyTierTutorialStep(
            stepNumber = 3,
            title = stringResource(R.string.main_easytier_tutorial_step_game_title),
            body = stringResource(R.string.main_easytier_tutorial_step_game_body),
        ) {
            EasyTierTutorialImage(
                imageResId = R.drawable.easytier_tutorial_game_roles,
                contentDescription = stringResource(R.string.main_easytier_tutorial_game_image_description),
                aspectRatio = 1280f / 820f,
            )
            Text(
                text = stringResource(R.string.main_easytier_tutorial_autofill_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun EasyTierTutorialStep(
    stepNumber: Int,
    title: String,
    body: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            modifier = Modifier.size(32.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = stepNumber.toString(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }
}

@Composable
private fun EasyTierTutorialImage(
    @DrawableRes imageResId: Int,
    contentDescription: String,
    aspectRatio: Float,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Image(
            painter = painterResource(imageResId),
            contentDescription = contentDescription,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio),
            contentScale = ContentScale.Crop,
        )
    }
}

@Composable
private fun EasyTierCreateRoomPanel(
    roomId: String,
    roomDescription: String,
    roomPassword: String,
    allowNewJoins: Boolean,
    creating: Boolean,
    mutating: Boolean,
    connectionState: MainScreenViewModel.EasyTierIndicatorState,
    onRoomIdChange: (String) -> Unit,
    onRoomDescriptionChange: (String) -> Unit,
    onRoomPasswordChange: (String) -> Unit,
    onAllowNewJoinsChange: (Boolean) -> Unit,
    onCreateRoom: (String, String, String, Boolean) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val cloudControlSettings by rememberCloudControlSettings()
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = roomId,
                onValueChange = onRoomIdChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.main_easytier_create_room_label)) },
                singleLine = true,
                enabled = !creating,
            )
            OutlinedTextField(
                value = roomDescription,
                onValueChange = { description ->
                    onRoomDescriptionChange(description.take(EASY_TIER_ROOM_DESCRIPTION_MAX_LENGTH))
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.main_easytier_create_room_description_label)) },
                minLines = 2,
                maxLines = 3,
                enabled = !creating,
            )
            OutlinedTextField(
                value = roomPassword,
                onValueChange = { password ->
                    onRoomPasswordChange(password.take(EASY_TIER_ROOM_PASSWORD_MAX_LENGTH))
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.main_easytier_room_password_optional_label)) },
                visualTransformation = PasswordVisualTransformation(),
                enabled = !creating,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = allowNewJoins,
                        role = Role.Checkbox,
                        enabled = !creating,
                        onValueChange = onAllowNewJoinsChange,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(
                    checked = allowNewJoins,
                    onCheckedChange = null,
                )
                Text(
                    text = stringResource(R.string.main_easytier_create_room_allow_joins),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Button(
                onClick = { onCreateRoom(roomId.trim(), roomDescription.trim(), roomPassword, allowNewJoins) },
                enabled = roomId.isNotBlank() && !creating && !mutating,
                modifier = Modifier.fillMaxWidth(),
            ) {
                AnimatedContent(
                    targetState = creating,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(durationMillis = 160)) +
                            scaleIn(
                                initialScale = 0.94f,
                                animationSpec = tween(durationMillis = 190),
                            )) togetherWith
                            (fadeOut(animationSpec = tween(durationMillis = 90)) +
                                scaleOut(
                                    targetScale = 0.94f,
                                    animationSpec = tween(durationMillis = 90),
                                )) using SizeTransform(clip = false)
                    },
                    contentAlignment = Alignment.Center,
                    label = "easyTierCreateRoomAction",
                ) { isCreating ->
                    if (isCreating) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                            Text(stringResource(R.string.main_easytier_action_create_room_loading))
                        }
                    } else {
                        Text(stringResource(R.string.main_easytier_action_create_room))
                    }
                }
            }
            Text(
                text = stringResource(R.string.main_easytier_create_room_join_group),
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clickable {
                        uriHandler.openUri(cloudControlSettings.onlineGroupUrl)
                },
                style = MaterialTheme.typography.labelMedium.copy(
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                ),
            )
            AnimatedVisibility(
                visible = creating,
                enter = fadeIn(animationSpec = tween(durationMillis = 140)) +
                    slideInVertically(
                        initialOffsetY = { height -> -height / 3 },
                        animationSpec = tween(durationMillis = 180),
                    ),
                exit = fadeOut(animationSpec = tween(durationMillis = 100)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AnimatedContent(
                        targetState = easyTierCreateRoomProgressMessageResId(connectionState),
                        transitionSpec = {
                            (fadeIn(animationSpec = tween(durationMillis = 160)) +
                                slideInVertically(
                                    initialOffsetY = { height -> height / 3 },
                                    animationSpec = tween(durationMillis = 190),
                                )) togetherWith fadeOut(animationSpec = tween(durationMillis = 90))
                        },
                        label = "easyTierCreateRoomProgress",
                    ) { messageResId ->
                        Text(
                            text = stringResource(messageResId),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EasyTierBottomSheetContent(
    indicator: MainScreenViewModel.EasyTierIndicatorUi,
    roomBrowser: MainScreenViewModel.EasyTierRoomBrowserUi,
    onRefreshRooms: () -> Unit,
    onSelectRoom: (String) -> Unit,
    onCreateRoom: (String, String, String, Boolean) -> Unit,
    onLockRoom: () -> Unit,
    onUnlockRoom: () -> Unit,
    onCloseRoom: () -> Unit,
    onKickMember: (String, String) -> Unit,
    onConnect: (String?) -> Unit,
    onDisconnect: () -> Unit,
    onRoomInviteShared: (String) -> Unit = {},
    tutorialWorkshopDownloadState: (WorkshopItemSummary) -> WorkshopModDownloadState = {
        WorkshopModDownloadState.NotDownloaded
    },
    onOpenTutorialWorkshopDetails: (WorkshopItemSummary) -> Unit = {},
    onDownloadTutorialWorkshopItem: (WorkshopItemSummary) -> Unit = {},
    initialLoading: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var page by remember { mutableStateOf(EasyTierRoomSheetPage.Rooms) }
    var createRoomId by remember { mutableStateOf("") }
    var createRoomDescription by remember { mutableStateOf("") }
    var createRoomPassword by remember { mutableStateOf("") }
    var createAllowNewJoins by remember { mutableStateOf(true) }
    // Non-null while the password prompt is showing; holds the room awaiting a password.
    var passwordPromptRoom by remember { mutableStateOf<EasyTierRoomInfo?>(null) }
    var passwordPromptValue by remember { mutableStateOf("") }
    var submittedCreateRoomId by remember { mutableStateOf("") }
    var closeConfirmationRoom by remember { mutableStateOf<EasyTierRoomInfo?>(null) }
    var kickConfirmationMember by remember { mutableStateOf<EasyTierRoomMember?>(null) }
    var memberModsPageMember by remember { mutableStateOf<EasyTierRoomMember?>(null) }
    var memberWorkshopDetailItem by remember { mutableStateOf<WorkshopItemSummary?>(null) }
    var kickMessage by remember { mutableStateOf("") }
    var roomSearchQuery by remember { mutableStateOf("") }
    var joinableRoomsOnly by remember { mutableStateOf(false) }
    // The launcher's snackbar host sits below this full-height sheet, so confirmations have to be
    // rendered inside the sheet to be visible at all.
    var sheetNotice by remember { mutableStateOf<LauncherTransientNoticeRequest?>(null) }
    val context = LocalContext.current
    val sheetView = LocalView.current
    val uriHandler = LocalUriHandler.current
    val cloudControlSettings by rememberCloudControlSettings()
    val memberWorkshopDetailViewModel: WorkshopViewModel = viewModel()
    // Secondary sheet pages own the system back gesture so it steps back one level
    // instead of tearing down the whole sheet and discarding in-progress form drafts.
    val backTarget = easyTierSheetBackTarget(
        page = page,
        workshopDetailVisible = memberWorkshopDetailItem != null,
        creating = roomBrowser.creating,
    )
    BackHandler(enabled = backTarget != EasyTierSheetBackTarget.None) {
        when (backTarget) {
            EasyTierSheetBackTarget.WorkshopDetail -> memberWorkshopDetailItem = null
            EasyTierSheetBackTarget.MemberMods -> {
                memberModsPageMember = null
                page = EasyTierRoomSheetPage.Rooms
            }
            EasyTierSheetBackTarget.Rooms -> page = EasyTierRoomSheetPage.Rooms
            EasyTierSheetBackTarget.None -> Unit
        }
    }
    val creatingRoom = page == EasyTierRoomSheetPage.Create && roomBrowser.creating
    val disconnectAction = shouldDisconnectEasyTierUiState(indicator.state)
    val selectedRoom = roomBrowser.selectedRoom
    val displayedMemberMods = memberModsPageMember?.let { requestedMember ->
        selectedRoom?.members?.firstOrNull { member ->
            member.playerId.trim() == requestedMember.playerId.trim()
        } ?: requestedMember
    }
    val ownsSelectedRoom = roomBrowser.currentUserOwnsSelectedRoom
    val visibleRooms = roomBrowser.rooms.filter { room -> room.closedAtMs <= 0L }
    val selectedRoomCanBeJoined = canConnectEasyTierRoom(
        room = selectedRoom,
        currentPlayerId = roomBrowser.currentPlayerId,
        refreshingRoomInfo = roomBrowser.refreshingRoomInfo,
        creating = roomBrowser.creating,
        mutating = roomBrowser.mutating,
    )
    val joinedSelectedRoom = selectedRoom?.let { room ->
        isEasyTierRoomJoined(indicator, room.roomId)
    } == true
    val panelMode = when {
        ownsSelectedRoom && joinedSelectedRoom -> EasyTierRoomPanelMode.JoinedOwner
        joinedSelectedRoom -> EasyTierRoomPanelMode.JoinedMember
        else -> EasyTierRoomPanelMode.Unjoined
    }
    val connectionActionEnabled = if (disconnectAction) {
        isEasyTierDisconnectActionEnabled(indicator.state)
    } else {
        selectedRoomCanBeJoined
    }
    val showConnectionFab = page == EasyTierRoomSheetPage.Rooms &&
        shouldShowEasyTierConnectionAction(
            panelMode = panelMode,
            hasSelectedRoom = roomBrowser.preferredRoomId.isNotBlank(),
        )
    val roomsLoading = page == EasyTierRoomSheetPage.Rooms &&
        (initialLoading || roomBrowser.loading)
    val contentMode = easyTierRoomContentMode(
        page = page,
        panelMode = panelMode,
        roomsLoading = roomsLoading,
    )
    val pullToRefreshState = rememberPullToRefreshState()
    // Mirror launcher notices into the sheet. Room actions report success through the shared
    // notice bus, whose host is stacked below this sheet and therefore invisible while it is open.
    LaunchedEffect(Unit) {
        LauncherTransientNoticeBus.requests.collect { request ->
            sheetNotice = request
        }
    }
    // Auto-dismiss the in-sheet notice so it behaves like a snackbar rather than a sticky banner.
    LaunchedEffect(sheetNotice) {
        if (sheetNotice != null) {
            delay(EASY_TIER_SHEET_NOTICE_DURATION_MS)
            sheetNotice = null
        }
    }
    LaunchedEffect(roomBrowser.creating, selectedRoom?.roomId, roomBrowser.errorSummary) {
        if (roomBrowser.creating || submittedCreateRoomId.isBlank()) {
            return@LaunchedEffect
        }
        if (roomBrowser.errorSummary.isNotBlank()) {
            submittedCreateRoomId = ""
            return@LaunchedEffect
        }
        if (selectedRoom?.roomId == submittedCreateRoomId) {
            createRoomId = ""
            createRoomDescription = ""
            createRoomPassword = ""
            createAllowNewJoins = true
            submittedCreateRoomId = ""
            page = EasyTierRoomSheetPage.Rooms
        }
    }

    Box(
        modifier = modifier.fillMaxWidth(),
    ) {
        // The workshop detail page is a branch instead of an early return, so the sheet keeps its
        // page/draft state alive underneath and restores it when the detail page is dismissed.
        val workshopDetailItem = memberWorkshopDetailItem
        if (workshopDetailItem != null) {
            WorkshopDetailScreen(
                appId = workshopDetailItem.appId,
                publishedFileId = workshopDetailItem.publishedFileId,
                viewModel = memberWorkshopDetailViewModel,
                modifier = Modifier.fillMaxWidth(),
                onBack = { memberWorkshopDetailItem = null },
                onOpenBaiduTranslationCredentials = {},
                onOpenDetails = { relatedItem -> memberWorkshopDetailItem = relatedItem },
            )
        } else {
        PullToRefreshBox(
            isRefreshing = roomsLoading,
            onRefresh = {
                if (
                    page == EasyTierRoomSheetPage.Rooms &&
                    !roomBrowser.loading &&
                    !roomBrowser.creating &&
                    !roomBrowser.mutating
                ) {
                    onRefreshRooms()
                }
            },
            state = pullToRefreshState,
            indicator = {
                if (page == EasyTierRoomSheetPage.Rooms) {
                    PullToRefreshDefaults.Indicator(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(2f),
                        isRefreshing = roomsLoading,
                        state = pullToRefreshState,
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    // The create-room form lives inside this scroller, so the keyboard has to
                    // shrink the viewport instead of covering the description field.
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    // Padding sits inside the scroller so the FAB clearance scrolls away with the
                    // content instead of permanently inflating this wrap-content sheet.
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        top = 12.dp,
                        bottom = if (showConnectionFab) EASY_TIER_SHEET_FAB_CLEARANCE else 12.dp,
                    ),
            ) {
            AnimatedContent(
            targetState = page,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = {
                val enteringSecondaryPage = targetState != EasyTierRoomSheetPage.Rooms
                val enter = fadeIn(animationSpec = tween(durationMillis = 180)) +
                    slideInHorizontally(
                        initialOffsetX = { width -> if (enteringSecondaryPage) width / 5 else -width / 5 },
                        animationSpec = tween(durationMillis = 240),
                    )
                val exit = fadeOut(animationSpec = tween(durationMillis = 120)) +
                    slideOutHorizontally(
                        targetOffsetX = { width -> if (enteringSecondaryPage) -width / 6 else width / 6 },
                        animationSpec = tween(durationMillis = 180),
                    )
                enter togetherWith exit using SizeTransform(clip = false)
            },
            label = "easyTierRoomHeader",
        ) { targetPage ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (targetPage != EasyTierRoomSheetPage.Rooms) {
                        IconButton(
                            onClick = { page = EasyTierRoomSheetPage.Rooms },
                            enabled = !roomBrowser.creating,
                        ) {
                            Icon(
                                imageVector = Icons.ArrowBack,
                                contentDescription = stringResource(R.string.common_content_desc_back),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = when (targetPage) {
                                EasyTierRoomSheetPage.Rooms -> stringResource(R.string.main_easytier_sheet_title)
                                EasyTierRoomSheetPage.Create -> stringResource(R.string.main_easytier_create_room_title)
                                EasyTierRoomSheetPage.Tutorial -> stringResource(R.string.main_easytier_tutorial_title)
                                EasyTierRoomSheetPage.MemberMods -> stringResource(
                                    R.string.main_easytier_member_mods_title,
                                    displayedMemberMods?.let { member ->
                                        member.displayName.ifBlank { member.playerId }
                                    }.orEmpty(),
                                )
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val summary = when (targetPage) {
                            // The overview card already owns the connection status, so the header
                            // reports room-browser context instead of repeating the same sentence.
                            EasyTierRoomSheetPage.Rooms -> when (
                                easyTierRoomsHeaderSummary(roomBrowser.preferredRoomId)
                            ) {
                                EasyTierRoomsHeaderSummary.SelectedRoom -> stringResource(
                                    R.string.main_easytier_sheet_summary_selected,
                                    roomBrowser.preferredRoomId,
                                )
                                EasyTierRoomsHeaderSummary.RoomCount -> stringResource(
                                    R.string.main_easytier_sheet_summary_room_count,
                                    visibleRooms.size,
                                )
                            }
                            EasyTierRoomSheetPage.Create -> stringResource(R.string.main_easytier_create_room_summary)
                            EasyTierRoomSheetPage.Tutorial -> stringResource(R.string.main_easytier_tutorial_summary)
                            EasyTierRoomSheetPage.MemberMods -> {
                                stringResource(R.string.main_easytier_member_mods_summary)
                            }
                        }
                        AnimatedContent(
                            targetState = summary,
                            transitionSpec = {
                                (fadeIn(animationSpec = tween(durationMillis = 160)) +
                                    slideInVertically(
                                        initialOffsetY = { height -> height / 3 },
                                        animationSpec = tween(durationMillis = 200),
                                    )) togetherWith fadeOut(animationSpec = tween(durationMillis = 100))
                            },
                            label = "easyTierRoomHeaderSummary",
                        ) { targetSummary ->
                            Text(
                                text = targetSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (targetPage == EasyTierRoomSheetPage.Rooms) {
                    // Joined-room actions must not consume the title's width. Keep them on a
                    // separate line that can wrap on narrow screens and at larger font scales.
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { uriHandler.openUri(cloudControlSettings.onlineGroupUrl) },
                            modifier = Modifier.heightIn(min = 40.dp),
                            shape = CircleShape,
                            border = BorderStroke(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.primary,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.main_easytier_create_room_join_group),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                        if (joinedSelectedRoom) {
                            selectedRoom?.let { joinedRoom ->
                                EasyTierRoomHeaderBadge(
                                    iconRes = R.drawable.ic_lan_room_key,
                                    label = stringResource(R.string.main_easytier_badge_password),
                                    onClick = {
                                        LauncherHaptics.perform(
                                            sheetView,
                                            HapticFeedbackConstants.KEYBOARD_TAP,
                                        )
                                        val password = EasyTierCredentialStore
                                            .roomPassword(context, joinedRoom.roomId)
                                        sheetNotice = if (password.isEmpty()) {
                                            LauncherTransientNoticeRequest(
                                                message = UiText.StringResource(
                                                    R.string.main_easytier_room_password_unavailable,
                                                ),
                                            )
                                        } else {
                                            LauncherTransientNoticeRequest(
                                                message = UiText.StringResource(
                                                    R.string.main_easytier_room_password_reveal,
                                                    password,
                                                ),
                                                duration = LauncherTransientNoticeDuration.LONG,
                                                actionLabel = UiText.StringResource(
                                                    R.string.main_easytier_room_password_copy,
                                                ),
                                                onAction = {
                                                    copyEasyTierRoomTextToClipboard(
                                                        context = context,
                                                        label = "stamethyst-room-password",
                                                        value = password,
                                                    )
                                                    sheetNotice = LauncherTransientNoticeRequest(
                                                        message = UiText.StringResource(
                                                            R.string.main_easytier_room_password_copied,
                                                        ),
                                                    )
                                                },
                                            )
                                        }
                                    },
                                )
                                EasyTierRoomHeaderBadge(
                                    iconRes = R.drawable.ic_lan_room_share,
                                    label = stringResource(R.string.main_easytier_badge_share),
                                    onClick = {
                                        LauncherHaptics.perform(
                                            sheetView,
                                            HapticFeedbackConstants.KEYBOARD_TAP,
                                        )
                                        val password = EasyTierCredentialStore
                                            .roomPassword(context, joinedRoom.roomId)
                                        val shareText = buildEasyTierRoomShareText(
                                            context = context,
                                            room = joinedRoom,
                                            password = password,
                                        )
                                        copyEasyTierRoomTextToClipboard(
                                            context = context,
                                            label = "stamethyst-easytier-room-invite",
                                            value = shareText,
                                        )
                                        onRoomInviteShared(shareText)
                                        sheetNotice = LauncherTransientNoticeRequest(
                                            message = UiText.StringResource(
                                                R.string.main_easytier_share_room_copied,
                                            ),
                                            duration = LauncherTransientNoticeDuration.LONG,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Keep room-detail loading feedback above the content without shifting the panel layout.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.dp)
                .zIndex(1f),
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = page != EasyTierRoomSheetPage.Tutorial &&
                    page != EasyTierRoomSheetPage.MemberMods &&
                    roomBrowser.refreshingRoomInfo,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = 8.dp),
                enter = fadeIn(animationSpec = tween(durationMillis = 140)) +
                    scaleIn(initialScale = 0.82f, animationSpec = tween(durationMillis = 180)),
                exit = fadeOut(animationSpec = tween(durationMillis = 100)) +
                    scaleOut(targetScale = 0.82f, animationSpec = tween(durationMillis = 100)),
                label = "easyTierRoomRefreshOverlay",
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(10.dp)
                            .size(20.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.dp,
                    )
                }
            }
        }
        if (page != EasyTierRoomSheetPage.Tutorial &&
            page != EasyTierRoomSheetPage.MemberMods &&
            roomBrowser.roomInfoStale
        ) {
            Text(
                text = stringResource(R.string.main_easytier_room_info_stale),
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedContent(
            targetState = roomBrowser.errorSummary.takeIf {
                page != EasyTierRoomSheetPage.Tutorial &&
                    page != EasyTierRoomSheetPage.MemberMods &&
                    it.isNotBlank()
            },
            transitionSpec = {
                (fadeIn(animationSpec = tween(durationMillis = 160)) +
                    slideInVertically(
                        initialOffsetY = { height -> height / 3 },
                        animationSpec = tween(durationMillis = 200),
                    )) togetherWith fadeOut(animationSpec = tween(durationMillis = 100))
            },
            label = "easyTierRoomError",
        ) { errorSummary ->
            if (errorSummary != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = errorSummary,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    // A room-list error is almost always recoverable by re-reading the list,
                    // so keep that step reachable without hunting for the pull-to-refresh gesture.
                    TextButton(
                        onClick = onRefreshRooms,
                        enabled = !roomBrowser.loading &&
                            !roomBrowser.creating &&
                            !roomBrowser.mutating,
                    ) {
                        Text(stringResource(R.string.main_easytier_action_refresh_rooms))
                    }
                }
            }
        }

        AnimatedContent(
            targetState = contentMode,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            transitionSpec = {
                val pageChange = initialState == EasyTierRoomContentMode.Create ||
                    initialState == EasyTierRoomContentMode.Tutorial ||
                    initialState == EasyTierRoomContentMode.MemberMods ||
                    targetState == EasyTierRoomContentMode.Create ||
                    targetState == EasyTierRoomContentMode.Tutorial ||
                    targetState == EasyTierRoomContentMode.MemberMods
                val movingToSecondaryPage = targetState == EasyTierRoomContentMode.Create ||
                    targetState == EasyTierRoomContentMode.Tutorial ||
                    targetState == EasyTierRoomContentMode.MemberMods
                val enter = if (pageChange) {
                    fadeIn(animationSpec = tween(durationMillis = 180)) +
                        slideInHorizontally(
                            initialOffsetX = { width -> if (movingToSecondaryPage) width / 4 else -width / 4 },
                            animationSpec = tween(durationMillis = 240),
                        )
                } else {
                    fadeIn(animationSpec = tween(durationMillis = 180, delayMillis = 30)) +
                        slideInVertically(
                            initialOffsetY = { height -> height / 7 },
                            animationSpec = tween(durationMillis = 230),
                        )
                }
                val exit = if (pageChange) {
                    fadeOut(animationSpec = tween(durationMillis = 120)) +
                        slideOutHorizontally(
                            targetOffsetX = { width -> if (movingToSecondaryPage) -width / 5 else width / 5 },
                            animationSpec = tween(durationMillis = 180),
                        )
                } else {
                    fadeOut(animationSpec = tween(durationMillis = 120)) +
                        slideOutVertically(
                            targetOffsetY = { height -> -height / 10 },
                            animationSpec = tween(durationMillis = 170),
                        )
                }
                enter togetherWith exit using SizeTransform(clip = false)
            },
            label = "easyTierRoomContent",
        ) { targetContentMode ->
            when (targetContentMode) {
                EasyTierRoomContentMode.Loading -> EasyTierRoomDetailLoadingSkeleton()
                EasyTierRoomContentMode.Tutorial -> EasyTierTutorialPanel(
                    downloadStateFor = tutorialWorkshopDownloadState,
                    onOpenDetails = onOpenTutorialWorkshopDetails,
                    onDownload = onDownloadTutorialWorkshopItem,
                )
                EasyTierRoomContentMode.MemberMods -> displayedMemberMods?.let { member ->
                    EasyTierMemberModsPanel(
                        member = member,
                        downloadStateFor = tutorialWorkshopDownloadState,
                        onOpenDetails = { item -> memberWorkshopDetailItem = item },
                        onDownload = onDownloadTutorialWorkshopItem,
                    )
                }
                EasyTierRoomContentMode.Create -> EasyTierCreateRoomPanel(
                    roomId = createRoomId,
                    roomDescription = createRoomDescription,
                    roomPassword = createRoomPassword,
                    allowNewJoins = createAllowNewJoins,
                    creating = creatingRoom,
                    mutating = roomBrowser.mutating,
                    connectionState = indicator.state,
                    onRoomIdChange = { createRoomId = it },
                    onRoomDescriptionChange = { createRoomDescription = it },
                    onRoomPasswordChange = { createRoomPassword = it },
                    onAllowNewJoinsChange = { createAllowNewJoins = it },
                    onCreateRoom = { roomId, description, password, allowNewJoins ->
                        submittedCreateRoomId = roomId
                        onCreateRoom(roomId, description, password, allowNewJoins)
                    },
                )
                EasyTierRoomContentMode.Unjoined,
                EasyTierRoomContentMode.JoinedMember,
                EasyTierRoomContentMode.JoinedOwner -> {
                    val contentPanelMode = when (targetContentMode) {
                        EasyTierRoomContentMode.JoinedMember -> EasyTierRoomPanelMode.JoinedMember
                        EasyTierRoomContentMode.JoinedOwner -> EasyTierRoomPanelMode.JoinedOwner
                        EasyTierRoomContentMode.Unjoined -> EasyTierRoomPanelMode.Unjoined
                        EasyTierRoomContentMode.Loading,
                        EasyTierRoomContentMode.Create,
                        EasyTierRoomContentMode.Tutorial,
                        EasyTierRoomContentMode.MemberMods -> error("Non-panel mode has no room panel")
                    }
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (contentPanelMode != EasyTierRoomPanelMode.Unjoined && selectedRoom != null) {
                        if (contentPanelMode == EasyTierRoomPanelMode.JoinedOwner) {
                            EasyTierOwnerActionsSection(
                                room = selectedRoom,
                                mutating = roomBrowser.mutating,
                                onLockRoom = onLockRoom,
                                onUnlockRoom = onUnlockRoom,
                                onCloseRoom = { closeConfirmationRoom = selectedRoom },
                            )
                        }
                        EasyTierRoomMembersSection(
                            room = selectedRoom,
                            currentPlayerId = roomBrowser.currentPlayerId,
                            localIpv4Cidr = indicator.assignedIpv4Cidr,
                            indicator = indicator,
                            canKickMembers = contentPanelMode == EasyTierRoomPanelMode.JoinedOwner,
                            mutating = roomBrowser.mutating,
                            onKickMember = { member ->
                                kickMessage = ""
                                kickConfirmationMember = member
                            },
                            onViewMemberMods = { member ->
                                memberModsPageMember = member
                                page = EasyTierRoomSheetPage.MemberMods
                            },
                        )
                    }

                    if (contentPanelMode == EasyTierRoomPanelMode.Unjoined) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = { page = EasyTierRoomSheetPage.Create },
                                enabled = !roomBrowser.creating && !roomBrowser.mutating,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_add_circle),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.main_easytier_action_create_room))
                            }
                            OutlinedButton(
                                onClick = { page = EasyTierRoomSheetPage.Tutorial },
                                enabled = !roomBrowser.creating && !roomBrowser.mutating,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_info_outline),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.main_easytier_action_view_tutorial))
                            }
                        }
                        EasyTierOnlineRoomsSection(
                            visibleRooms = visibleRooms,
                            preferredRoomId = roomBrowser.preferredRoomId,
                            currentPlayerId = roomBrowser.currentPlayerId,
                            loading = roomBrowser.loading,
                            onSelectRoom = onSelectRoom,
                            searchQuery = roomSearchQuery,
                            onSearchQueryChange = { roomSearchQuery = it },
                            joinableOnly = joinableRoomsOnly,
                            onJoinableOnlyChange = { joinableRoomsOnly = it },
                            onSelectLockedRoom = {
                                sheetNotice = LauncherTransientNoticeRequest(
                                    message = UiText.StringResource(
                                        R.string.main_easytier_room_locked_select_blocked,
                                    )
                                )
                            },
                        )
                    }

                }
            }
        }
        }
        }
        }
        }

        // In-sheet notice strip: the launcher SnackbarHost is stacked below this sheet, so
        // confirmations and blocked-action explanations are rendered here to stay visible.
        Box(modifier = Modifier.matchParentSize()) {
            AnimatedVisibility(
                visible = sheetNotice != null,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, bottom = 20.dp)
                    .zIndex(4f),
                enter = fadeIn(animationSpec = tween(durationMillis = 160)) +
                    slideInVertically(
                        initialOffsetY = { height -> height / 2 },
                        animationSpec = tween(durationMillis = 200),
                    ),
                exit = fadeOut(animationSpec = tween(durationMillis = 120)) +
                    slideOutVertically(
                        targetOffsetY = { height -> height / 2 },
                        animationSpec = tween(durationMillis = 160),
                    ),
            ) {
                val notice = sheetNotice
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = notice?.message?.resolve().orEmpty(),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(
                            onClick = {
                                val action = notice?.onAction
                                sheetNotice = null
                                action?.invoke()
                            },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.inversePrimary,
                            ),
                        ) {
                            Text(
                                notice?.actionLabel?.resolve()
                                    ?: stringResource(R.string.common_action_close)
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = showConnectionFab,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 20.dp, bottom = 20.dp)
                    .zIndex(3f),
                enter = fadeIn(animationSpec = tween(durationMillis = 160)) +
                    scaleIn(initialScale = 0.82f, animationSpec = tween(durationMillis = 180)),
                exit = fadeOut(animationSpec = tween(durationMillis = 100)) +
                    scaleOut(targetScale = 0.82f, animationSpec = tween(durationMillis = 100)),
            ) {
                ExtendedFloatingActionButton(
                    onClick = {
                        if (connectionActionEnabled) {
                            LauncherHaptics.perform(sheetView, HapticFeedbackConstants.KEYBOARD_TAP)
                            if (disconnectAction) {
                                onDisconnect()
                            } else {
                                // Prompt only when the selected room needs a password and nothing
                                // usable is stored; otherwise connect straight through and let the
                                // service reuse the remembered value.
                                if (selectedRoom != null && selectedRoom.hasPassword &&
                                    EasyTierCredentialStore
                                        .roomPassword(sheetView.context, selectedRoom.roomId)
                                        .isEmpty()
                                ) {
                                    passwordPromptValue = ""
                                    passwordPromptRoom = selectedRoom
                                } else {
                                    onConnect(null)
                                }
                            }
                        }
                    },
                    modifier = Modifier.alpha(if (connectionActionEnabled) 1f else 0.6f),
                    icon = {
                        Icon(
                            imageVector = if (disconnectAction) Icons.Close else Icons.PlayArrow,
                            contentDescription = null,
                        )
                    },
                    text = {
                        Text(
                            if (disconnectAction) {
                                stringResource(R.string.main_easytier_action_disconnect)
                            } else {
                                stringResource(R.string.main_easytier_action_connect_selected_room)
                            }
                        )
                    },
                )
            }
        }
    }
    closeConfirmationRoom?.let { room ->
        io.stamethyst.ui.LauncherAlertDialog(
            onDismissRequest = { closeConfirmationRoom = null },
            title = {
                Text(stringResource(R.string.main_easytier_close_room_confirm_title))
            },
            text = {
                Text(
                    stringResource(
                        R.string.main_easytier_close_room_confirm_message,
                        room.roomId,
                        room.memberCount,
                    )
                )
            },
            dismissButton = {
                TextButton(onClick = { closeConfirmationRoom = null }) {
                    Text(stringResource(R.string.main_easytier_action_cancel))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        closeConfirmationRoom = null
                        onCloseRoom()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(stringResource(R.string.main_easytier_action_close_room))
                }
            },
        )
    }
    passwordPromptRoom?.let { promptRoom ->
        io.stamethyst.ui.LauncherAlertDialog(
            onDismissRequest = {
                passwordPromptRoom = null
                passwordPromptValue = ""
            },
            title = { Text(stringResource(R.string.main_easytier_room_password_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        stringResource(
                            R.string.main_easytier_room_password_dialog_message,
                            promptRoom.roomId,
                        )
                    )
                    OutlinedTextField(
                        value = passwordPromptValue,
                        onValueChange = { value ->
                            passwordPromptValue = value.take(EASY_TIER_ROOM_PASSWORD_MAX_LENGTH)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = {
                            Text(stringResource(R.string.main_easytier_room_password_label))
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        passwordPromptRoom = null
                        passwordPromptValue = ""
                    },
                ) {
                    Text(stringResource(R.string.main_easytier_action_cancel))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val password = passwordPromptValue
                        passwordPromptRoom = null
                        passwordPromptValue = ""
                        onConnect(password)
                    },
                    enabled = passwordPromptValue.isNotEmpty(),
                ) {
                    Text(stringResource(R.string.main_easytier_action_join))
                }
            },
        )
    }
    kickConfirmationMember?.let { member ->
        io.stamethyst.ui.LauncherAlertDialog(
            onDismissRequest = {
                kickConfirmationMember = null
                kickMessage = ""
            },
            title = {
                Text(
                    stringResource(
                        R.string.main_easytier_kick_member_confirm_title,
                        member.displayName.ifBlank { member.playerId },
                    )
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.main_easytier_kick_member_confirm_message))
                    OutlinedTextField(
                        value = kickMessage,
                        onValueChange = { value ->
                            kickMessage = value.take(EASY_TIER_KICK_MESSAGE_MAX_LENGTH)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.main_easytier_kick_member_message_label)) },
                        maxLines = 3,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        kickConfirmationMember = null
                        kickMessage = ""
                    }
                ) {
                    Text(stringResource(R.string.main_easytier_action_cancel))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val message = kickMessage
                        kickConfirmationMember = null
                        kickMessage = ""
                        onKickMember(member.playerId, message)
                    },
                    enabled = !roomBrowser.mutating,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(stringResource(R.string.main_easytier_action_kick_member))
                }
            },
        )
    }
}

internal fun isEasyTierRoomJoined(
    indicator: MainScreenViewModel.EasyTierIndicatorUi,
    roomId: String,
): Boolean {
    if (roomId.isBlank() || indicator.roomId.trim() != roomId.trim()) {
        return false
    }
    return indicator.state == MainScreenViewModel.EasyTierIndicatorState.CONNECTING ||
        indicator.state == MainScreenViewModel.EasyTierIndicatorState.SESSION_READY ||
        indicator.state == MainScreenViewModel.EasyTierIndicatorState.CONNECTED ||
        indicator.state == MainScreenViewModel.EasyTierIndicatorState.RECONNECTING ||
        indicator.state == MainScreenViewModel.EasyTierIndicatorState.DISCONNECTING
}

@Composable
private fun EasyTierRoomHeaderBadge(
    @DrawableRes iconRes: Int,
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
        }
    }
}

private fun buildEasyTierRoomShareText(
    context: Context,
    room: EasyTierRoomInfo,
    password: String,
): String {
    val uri = EasyTierRoomShareCodec.buildShareUri(
        roomId = room.roomId,
        description = room.description,
        password = password,
    )
    return buildString {
        append(context.getString(R.string.main_easytier_share_invite_header))
        append('\n')
        append(context.getString(R.string.main_easytier_share_invite_room, room.roomId))
        if (password.isNotEmpty()) {
            append('\n')
            append(context.getString(R.string.main_easytier_share_invite_password, password))
        }
        if (room.description.isNotBlank()) {
            append('\n')
            append(
                context.getString(
                    R.string.main_easytier_share_invite_description,
                    room.description,
                ),
            )
        }
        append('\n')
        append(context.getString(R.string.main_easytier_share_invite_hint))
        append('\n')
        append(uri)
    }
}

private fun copyEasyTierRoomTextToClipboard(context: Context, label: String, value: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
}

internal fun readEasyTierRoomClipboardText(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    if (!clipboard.hasPrimaryClip()) {
        return null
    }
    val clip = clipboard.primaryClip ?: return null
    if (clip.itemCount <= 0) {
        return null
    }
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

private enum class LauncherMainContentMode {
    GAME,
    MODS,
}

data class LauncherUpdateNoticeUiState(
    val currentVersion: String,
    val latestVersion: String,
)

internal fun shouldRequireLauncherUpdateForOnlineLobby(
    currentVersion: String,
    minimumCompatibleVersion: String,
): Boolean = minimumCompatibleVersion.isNotBlank() &&
    LauncherUpdateVersioning.isRemoteNewer(currentVersion, minimumCompatibleVersion)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherMainScreen(
    modifier: Modifier = Modifier,
    viewModel: MainScreenViewModel,
    onOpenFeedback: () -> Unit = {},
    onOpenWorkshop: () -> Unit = {},
    onOpenWorkshopDetails: (ModItemUi) -> Unit = {},
    onOpenAiEditor: (ModItemUi) -> Unit = {},
    updateNotice: LauncherUpdateNoticeUiState? = null,
    feedbackUnreadCount: Int = 0,
    feedbackActiveIssueCount: Int = 0,
    onOpenFeedbackUpdates: () -> Unit = {},
    onOpenFeedbackSubscriptions: () -> Unit = {},
    onOpenBadges: () -> Unit = {},
    onUpdateNoticeClick: () -> Unit = {},
    onEasyTierCompatibilityUpdateClick: () -> Unit = {},
) {
    LauncherMainRoute(
        modifier = modifier,
        viewModel = viewModel,
        onOpenWorkshop = onOpenWorkshop,
        onOpenWorkshopDetails = onOpenWorkshopDetails,
        onOpenAiEditor = onOpenAiEditor,
    ) { routeModifier, uiState, actions ->
        LauncherGameScreenContent(
            modifier = routeModifier,
            uiState = uiState,
            actions = actions,
            onOpenFeedback = onOpenFeedback,
            updateNotice = updateNotice,
            feedbackUnreadCount = feedbackUnreadCount,
            feedbackActiveIssueCount = feedbackActiveIssueCount,
            onOpenFeedbackUpdates = onOpenFeedbackUpdates,
            onOpenFeedbackSubscriptions = onOpenFeedbackSubscriptions,
            onOpenBadges = onOpenBadges,
            onUpdateNoticeClick = onUpdateNoticeClick,
            onEasyTierCompatibilityUpdateClick = onEasyTierCompatibilityUpdateClick,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherModsScreen(
    modifier: Modifier = Modifier,
    viewModel: MainScreenViewModel,
    onOpenFeedback: () -> Unit = {},
    onOpenWorkshop: () -> Unit = {},
    onOpenWorkshopDetails: (ModItemUi) -> Unit = {},
    onOpenAiEditor: (ModItemUi) -> Unit = {},
    feedbackUnreadCount: Int = 0,
    onOpenFeedbackUpdates: () -> Unit = {},
    onBatchSelectionModeChange: (Boolean) -> Unit = {},
    onOpenCommunityPatches: () -> Unit = {},
) {
    val context = LocalContext.current
    val workshopUpdateCheckState by WorkshopUpdateCheckCoordinator.uiState.collectAsState()

    LaunchedEffect(context) {
        WorkshopUpdateCheckCoordinator.bind(context.applicationContext)
    }

    LauncherMainRoute(
        modifier = modifier,
        viewModel = viewModel,
        onOpenWorkshop = onOpenWorkshop,
        onOpenWorkshopDetails = onOpenWorkshopDetails,
        onOpenAiEditor = onOpenAiEditor,
        lastWorkshopCheckCompletedAtMs = workshopUpdateCheckState.lastCompletedAtMs,
    ) { routeModifier, uiState, actions ->
        LauncherModsScreenContent(
            modifier = routeModifier,
            uiState = uiState,
            actions = actions,
            onOpenFeedback = onOpenFeedback,
            onOpenWorkshop = onOpenWorkshop,
            feedbackUnreadCount = feedbackUnreadCount,
            onOpenFeedbackUpdates = onOpenFeedbackUpdates,
            workshopUpdateCheckState = workshopUpdateCheckState,
            onBatchSelectionModeChange = onBatchSelectionModeChange,
            onOpenCommunityPatches = onOpenCommunityPatches,
            onCheckWorkshopUpdates = {
                WorkshopUpdateCheckCoordinator.requestCheck(
                    context = context.applicationContext,
                    force = true,
                    notifyResult = true,
                )
                LauncherTransientNoticeBus.show(UiText.StringResource(R.string.main_workshop_checking_notice))
            },
        )
    }
}

@Composable
fun LauncherCrashRecoveryScreen(
    modifier: Modifier = Modifier,
    viewModel: MainScreenViewModel,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFeedback: () -> Unit,
    onReturnToMainMenu: () -> Unit,
) {
    val context = LocalContext.current
    val hostActivity = context as? Activity
    val uiState = viewModel.uiState
    var effectDialog by remember { mutableStateOf<MainScreenViewModel.Effect.ShowDialog?>(null) }

    LaunchedEffect(viewModel, hostActivity) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is MainScreenViewModel.Effect.ShowSnackbar ->
                    LauncherTransientNoticeBus.show(
                        message = effect.message,
                        duration = effect.duration,
                        actionLabel = effect.actionLabel,
                        onAction = effect.onAction
                    )
                is MainScreenViewModel.Effect.ShowDialog -> effectDialog = effect
                is MainScreenViewModel.Effect.ShowAutoEnabledDependenciesDialog -> Unit
                is MainScreenViewModel.Effect.ShowBlockedModDisableDialog -> Unit
                is MainScreenViewModel.Effect.ShowBatchBlockedModDisableDialog -> Unit
                is MainScreenViewModel.Effect.ShowModNameMigrationFailureDialog -> Unit
                is MainScreenViewModel.Effect.OpenExportModPicker -> Unit
                is MainScreenViewModel.Effect.LaunchIntent -> hostActivity?.startActivity(effect.intent)
            }
        }
    }

    effectDialog?.let { dialog ->
        io.stamethyst.ui.LauncherAlertDialog(
            onDismissRequest = { effectDialog = null },
            title = { Text(dialog.title.resolve()) },
            text = { Text(dialog.message.resolve()) },
            confirmButton = {
                Button(onClick = { effectDialog = null }) {
                    Text(text = stringResource(R.string.common_action_confirm))
                }
            }
        )
    }

    val crashRecovery = uiState.crashRecovery
    if (crashRecovery != null) {
        CrashRecoveryScreen(
            modifier = modifier,
            crashRecovery = crashRecovery,
            onBack = onBack,
            onOpenRecoverySettings = onOpenSettings,
            onOpenFeedback = onOpenFeedback,
            onAskAi = { hostActivity?.let(viewModel::copyCrashRecoveryAiPrompt) },
            onCopyReport = { hostActivity?.let(viewModel::copyCrashRecoveryReport) },
            onShareLogs = { hostActivity?.let(viewModel::shareCrashRecoveryReport) },
            onReturnToMainMenu = onReturnToMainMenu,
            onReinstallResourcePack = LauncherNavigationRequestBus::requestResourcePack,
        )
    } else {
        Box(modifier = modifier.background(MaterialTheme.colorScheme.background))
    }
}

@Composable
internal fun LauncherMainRoute(
    modifier: Modifier,
    viewModel: MainScreenViewModel,
    onOpenWorkshop: () -> Unit,
    onOpenWorkshopDetails: (ModItemUi) -> Unit = {},
    onOpenAiEditor: (ModItemUi) -> Unit = {},
    handleEffects: Boolean = true,
    pollWorkshopDownloads: Boolean = true,
    lastWorkshopCheckCompletedAtMs: Long = 0L,
    content: @Composable (
        modifier: Modifier,
        uiState: MainScreenViewModel.UiState,
        actions: MainScreenActions,
    ) -> Unit,
) {
    val context = LocalContext.current
    val hostActivity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState = viewModel.uiState
    SteamCloudNotificationPermissionEffect(available = hostActivity != null && !uiState.launchInFlight &&
        uiState.steamCloudIndicator.visible && !uiState.steamCloudIndicator.syncDisabled)
    val hasActiveWorkshopDownloads = uiState.optionalMods.any { mod ->
        when (mod.workshop?.state) {
            WorkshopModState.Queued,
            WorkshopModState.Downloading,
            WorkshopModState.Cancelling -> true
            else -> false
        }
    } || WorkshopDownloadCenterStore.tasks.any { task ->
        task.status.isActiveDownload()
    }
    var effectDialog by remember { mutableStateOf<MainScreenViewModel.Effect.ShowDialog?>(null) }
    var autoEnabledDependenciesDialog by remember {
        mutableStateOf<MainScreenViewModel.Effect.ShowAutoEnabledDependenciesDialog?>(null)
    }
    var blockedModDisableDialog by remember {
        mutableStateOf<MainScreenViewModel.Effect.ShowBlockedModDisableDialog?>(null)
    }
    var batchBlockedModDisableDialog by remember {
        mutableStateOf<MainScreenViewModel.Effect.ShowBatchBlockedModDisableDialog?>(null)
    }
    var modNameMigrationFailureDialog by remember {
        mutableStateOf<MainScreenViewModel.Effect.ShowModNameMigrationFailureDialog?>(null)
    }
    var pendingExportModSourcePath by remember { mutableStateOf<String?>(null) }
    val importModsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        ModImportRequestBus.requestImport(uris.orEmpty())
    }
    val exportModLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/java-archive")
    ) { uri ->
        val activity = hostActivity
        val sourcePath = pendingExportModSourcePath
        pendingExportModSourcePath = null
        if (activity != null && sourcePath != null) {
            viewModel.onExportModPicked(activity, sourcePath, uri)
        }
    }
    val exportModsArchiveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val sourcePath = pendingExportModSourcePath
        pendingExportModSourcePath = null
        hostActivity?.let { viewModel.onExportModPicked(it, sourcePath, uri) }
    }
    val easyTierVpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val activity = hostActivity ?: return@rememberLauncherForActivityResult
        viewModel.onEasyTierVpnPermissionResult(
            host = activity,
            granted = result.resultCode == Activity.RESULT_OK,
        )
    }
    val actions = rememberMainScreenActions(
        viewModel = viewModel,
        hostActivity = hostActivity,
        importModsLauncher = importModsLauncher,
        easyTierVpnPermissionLauncher = easyTierVpnPermissionLauncher,
        onOpenWorkshop = onOpenWorkshop,
        onOpenWorkshopDetails = onOpenWorkshopDetails,
        onOpenAiEditor = onOpenAiEditor,
    )

    // Also reconcile after the first scan: a download may finish while its initial
    // filesystem snapshot is being built, before the task overlay has seen it.
    LaunchedEffect(hostActivity, pollWorkshopDownloads, uiState.hasLoadedModSnapshot, lastWorkshopCheckCompletedAtMs) {
        if (hostActivity != null && pollWorkshopDownloads && !viewModel.uiState.launchInFlight) {
            viewModel.refreshWorkshopDownloadCards(hostActivity)
        }
    }

    LaunchedEffect(hostActivity, hasActiveWorkshopDownloads, pollWorkshopDownloads) {
        val activity = hostActivity ?: return@LaunchedEffect
        if (!pollWorkshopDownloads || !hasActiveWorkshopDownloads || viewModel.uiState.launchInFlight) return@LaunchedEffect
        while (true) {
            delay(WORKSHOP_DOWNLOAD_PROGRESS_REFRESH_INTERVAL_MS)
            if (viewModel.uiState.launchInFlight) return@LaunchedEffect
            if (!viewModel.refreshWorkshopDownloadCards(activity)) break
        }
    }

    DisposableEffect(hostActivity, lifecycleOwner) {
        val activity = hostActivity
        if (activity == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    viewModel.refreshIfStale(activity)
                    viewModel.syncModSuggestionsIfNeeded(activity)
                    viewModel.syncSteamCloudIndicatorIfNeeded(activity, force = false)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
    }

    LaunchedEffect(viewModel, hostActivity, handleEffects) {
        if (!handleEffects) {
            return@LaunchedEffect
        }
        viewModel.effects.collect { effect ->
            when (effect) {
                is MainScreenViewModel.Effect.ShowSnackbar ->
                    LauncherTransientNoticeBus.show(
                        message = effect.message,
                        duration = effect.duration,
                        actionLabel = effect.actionLabel,
                        onAction = effect.onAction
                    )
                is MainScreenViewModel.Effect.ShowDialog -> effectDialog = effect
                is MainScreenViewModel.Effect.ShowAutoEnabledDependenciesDialog -> {
                    autoEnabledDependenciesDialog = effect
                }
                is MainScreenViewModel.Effect.ShowBlockedModDisableDialog -> blockedModDisableDialog = effect
                is MainScreenViewModel.Effect.ShowBatchBlockedModDisableDialog -> {
                    batchBlockedModDisableDialog = effect
                }
                is MainScreenViewModel.Effect.ShowModNameMigrationFailureDialog -> {
                    modNameMigrationFailureDialog = effect
                }
                is MainScreenViewModel.Effect.OpenExportModPicker -> {
                    pendingExportModSourcePath = effect.sourcePath
                    if (effect.suggestedName.endsWith(".zip", ignoreCase = true)) {
                        exportModsArchiveLauncher.launch(effect.suggestedName)
                    } else {
                        exportModLauncher.launch(effect.suggestedName)
                    }
                }
                is MainScreenViewModel.Effect.LaunchIntent -> {
                    val activity = hostActivity ?: return@collect
                    activity.startActivity(effect.intent)
                }
            }
        }
    }

    effectDialog?.let { dialog ->
        io.stamethyst.ui.LauncherAlertDialog(
            onDismissRequest = { effectDialog = null },
            title = { Text(dialog.title.resolve()) },
            text = { Text(dialog.message.resolve()) },
            confirmButton = {
                Button(onClick = { effectDialog = null }) {
                    Text(text = stringResource(R.string.common_action_confirm))
                }
            }
        )
    }

    autoEnabledDependenciesDialog?.let { dialog ->
        AutoEnabledDependenciesDialog(
            dialog = dialog,
            onFinish = { undo ->
                if (autoEnabledDependenciesDialog === dialog) {
                    autoEnabledDependenciesDialog = null
                    if (undo) dialog.onUndo()
                    dialog.missingDependenciesDialog?.let { effectDialog = it }
                }
            },
        )
    }

    blockedModDisableDialog?.let { dialog ->
        AlertDialog(
            onDismissRequest = { blockedModDisableDialog = null },
            title = { Text(dialog.title.resolve()) },
            text = { Text(dialog.message.resolve()) },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                blockedModDisableDialog = null
                                dialog.onForceDisable()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                        ) {
                            Text(stringResource(R.string.main_mod_force_disable))
                        }
                        TextButton(onClick = { blockedModDisableDialog = null }) {
                            Text(stringResource(R.string.common_action_confirm))
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            blockedModDisableDialog = null
                            dialog.onDisableDependents()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.main_mod_disable_all_dependents))
                    }
                }
            },
        )
    }

    batchBlockedModDisableDialog?.let { dialog ->
        AlertDialog(
            scrollableText = false,
            onDismissRequest = { batchBlockedModDisableDialog = null },
            title = { Text(dialog.title.resolve()) },
            text = {
                Text(
                    text = dialog.message.resolve(),
                    modifier = Modifier
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { batchBlockedModDisableDialog = null }) {
                            Text(stringResource(R.string.common_action_confirm))
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            batchBlockedModDisableDialog = null
                            dialog.onDisableDependents()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.main_mod_disable_all_dependents))
                    }
                }
            },
        )
    }

    uiState.pendingEasyTierKickDialog?.let { dialog ->
        io.stamethyst.ui.LauncherAlertDialog(
            onDismissRequest = { viewModel.dismissEasyTierKickDialog(context) },
            title = { Text(stringResource(R.string.main_easytier_kicked_dialog_title)) },
            text = {
                Text(
                    dialog.message.ifBlank {
                        stringResource(R.string.main_easytier_summary_session_kicked)
                    }
                )
            },
            confirmButton = {
                Button(onClick = { viewModel.dismissEasyTierKickDialog(context) }) {
                    Text(stringResource(R.string.common_action_confirm))
                }
            },
        )
    }

    modNameMigrationFailureDialog?.let { dialog ->
        val activity = hostActivity
        ModNameMigrationFailureDialog(
            failedMods = dialog.failedMods,
            onRetry = {
                modNameMigrationFailureDialog = null
                if (activity != null) {
                    viewModel.retryFailedModNameMigration(activity)
                }
            },
            onAbandon = {
                modNameMigrationFailureDialog = null
                if (activity != null) {
                    viewModel.abandonFailedModNameMigration(activity)
                }
            }
        )
    }

    if (uiState.showModFileNameRemovalNotice && hostActivity != null) {
        io.stamethyst.ui.LauncherAlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.main_mod_file_name_display_removed_title)) },
            text = { Text(stringResource(R.string.main_mod_file_name_display_removed_message)) },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.onApplyFileNameAliasesForRemovedShowFileName(hostActivity) }
                ) {
                    Text(stringResource(R.string.main_mod_file_name_display_removed_apply))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.onDismissRemovedShowFileNameNotice(hostActivity) }
                ) {
                    Text(stringResource(R.string.main_mod_file_name_display_removed_skip))
                }
            }
        )
    }

    if (uiState.pendingMtsComponentUpdate != null && hostActivity != null) {
        io.stamethyst.ui.LauncherAlertDialog(
            onDismissRequest = viewModel::dismissMtsComponentUpdatePrompt,
            title = { Text(text = stringResource(R.string.main_mts_component_update_title)) },
            text = { Text(text = stringResource(R.string.main_mts_component_update_message)) },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.installMtsComponentUpdate(hostActivity) }
                ) {
                    Text(text = stringResource(R.string.main_mts_component_update_action_update))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissMtsComponentUpdatePrompt) {
                    Text(text = stringResource(R.string.update_dialog_action_later))
                }
            }
        )
    }

    if (uiState.expectedBackExitNoticeVisible) {
        io.stamethyst.ui.LauncherAlertDialog(
            onDismissRequest = viewModel::dismissExpectedBackExitNotice,
            title = { Text(text = stringResource(R.string.main_expected_back_exit_title)) },
            text = { Text(text = stringResource(R.string.main_expected_back_exit_message)) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissExpectedBackExitNotice) {
                    Text(text = stringResource(R.string.common_action_confirm))
                }
            }
        )
    }

    uiState.pendingEnabledModSizeLaunchWarning?.let { warning ->
        val activity = hostActivity
        if (activity != null) {
            EnabledModSizeLaunchWarningDialog(
                totalBytes = warning.totalBytes,
                onDismiss = viewModel::cancelLaunchWithEnabledModSizeWarning,
                onConfirm = { dontRemindAgain ->
                    viewModel.confirmLaunchWithEnabledModSizeWarning(activity, dontRemindAgain)
                },
            )
        }
    }

    uiState.pendingImportPatchUpdateLaunchWarning?.let { warning ->
        val activity = hostActivity
        if (activity != null) {
            ImportPatchUpdateLaunchWarningDialog(
                mods = warning.mods,
                showModFileName = uiState.showModFileName,
                onDismissRequest = {
                    viewModel.dismissImportPatchUpdateWarning(activity, dontShowAgain = false)
                },
                onConfirm = { viewModel.confirmImportPatchUpdateWarning(activity) },
                onDontShowAgain = {
                    viewModel.dismissImportPatchUpdateWarning(activity, dontShowAgain = true)
                },
            )
        }
    }

    uiState.pendingWorkshopJarSelection?.let { selection ->
        val activity = hostActivity
        if (activity != null && selection.candidates.isNotEmpty()) {
            WorkshopJarSelectionDialog(
                selection = selection,
                onConfirm = { selectedCandidateIds ->
                    viewModel.confirmWorkshopJarSelection(
                        host = activity,
                        requestId = selection.requestId,
                        selectedCandidateIds = selectedCandidateIds,
                    )
                },
            )
        }
    }

    content(
        modifier,
        uiState,
        actions,
    )
}

@Composable
private fun ModNameMigrationFailureDialog(
    failedMods: List<MainScreenViewModel.FailedModNameMigrationUi>,
    onRetry: () -> Unit,
    onAbandon: () -> Unit
) {
    io.stamethyst.ui.LauncherAlertDialog(
        onDismissRequest = {},
        title = {
            Text(text = stringResource(R.string.main_mod_name_migration_failed_title))
        },
        scrollableText = false,
        text = {
            Column {
                Text(
                    text = stringResource(
                        R.string.main_mod_name_migration_failed_message,
                        failedMods.size
                    )
                )
                Spacer(modifier = Modifier.height(12.dp))
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        failedMods.forEach { mod ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "- ${mod.displayName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                if (mod.storagePath.isNotBlank()) {
                                    Text(
                                        text = mod.storagePath,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (mod.reason.isNotBlank()) {
                                    Text(
                                        text = stringResource(
                                            R.string.main_mod_name_migration_failed_reason,
                                            mod.reason
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRetry) {
                Text(text = stringResource(R.string.main_mod_name_migration_failed_retry))
            }
        },
        dismissButton = {
            TextButton(onClick = onAbandon) {
                Text(text = stringResource(R.string.main_mod_name_migration_failed_abandon))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview(showBackground = true)
@Composable
private fun LauncherMainScreenPreview() {
    LauncherGameScreenContent(
        uiState = MainScreenViewModel.UiState(
            initializing = false,
            busy = false,
            dependencyMods = listOf(
                ModItemUi(
                    modId = "desktop-1.0.jar",
                    manifestModId = "desktop-1.0.jar",
                    storagePath = "__dependency__/desktop-1.0.jar",
                    name = "desktop-1.0.jar",
                    version = "available",
                    description = "核心运行时 Jar",
                    dependencies = emptyList(),
                    required = true,
                    installed = true,
                    enabled = true,
                    explicitPriority = null,
                    effectivePriority = null
                ),
                ModItemUi(
                    modId = "modthespire",
                    manifestModId = "modthespire",
                    storagePath = "__dependency__/ModTheSpire.jar",
                    name = "ModTheSpire.jar",
                    version = "available",
                    description = "模组加载器",
                    dependencies = emptyList(),
                    required = true,
                    installed = true,
                    enabled = true,
                    explicitPriority = null,
                    effectivePriority = null
                ),
                ModItemUi(
                    modId = "basemod",
                    manifestModId = "BaseMod",
                    storagePath = "__dependency__/BaseMod.jar",
                    name = "BaseMod.jar",
                    version = "available",
                    description = "基础前置模组",
                    dependencies = emptyList(),
                    required = true,
                    installed = true,
                    enabled = true,
                    explicitPriority = null,
                    effectivePriority = null
                ),
                ModItemUi(
                    modId = "stslib",
                    manifestModId = "StSLib",
                    storagePath = "__dependency__/StSLib.jar",
                    name = "StSLib.jar",
                    version = "available",
                    description = "通用库前置模组",
                    dependencies = emptyList(),
                    required = true,
                    installed = true,
                    enabled = true,
                    explicitPriority = null,
                    effectivePriority = null
                )
            ),
            optionalMods = listOf(
                ModItemUi(
                    modId = "samplemod",
                    manifestModId = "SampleMod",
                    storagePath = "C:/mods/SampleMod.jar",
                    name = "Sample Mod",
                    version = "1.0.0",
                    description = "这是一个示例模组",
                    dependencies = listOf("basemod"),
                    required = false,
                    installed = true,
                    enabled = true,
                    explicitPriority = 0,
                    effectivePriority = 0
                )
            ),
            controlsEnabled = true,
            modFolders = listOf(
                MainScreenViewModel.ModFolder(id = "folder-demo", name = "示例文件夹")
            )
        ),
        actions = MainScreenActions(isHostAvailable = true),
        feedbackUnreadCount = 2,
        onOpenFeedbackSubscriptions = {},
    )
}

@Composable
internal fun LauncherGameScreenContent(
    modifier: Modifier = Modifier,
    uiState: MainScreenViewModel.UiState,
    actions: MainScreenActions = MainScreenActions(isHostAvailable = false),
    onOpenFeedback: () -> Unit = {},
    onOpenWorkshop: () -> Unit = {},
    updateNotice: LauncherUpdateNoticeUiState? = null,
    feedbackUnreadCount: Int = 0,
    feedbackActiveIssueCount: Int = 0,
    onOpenFeedbackUpdates: () -> Unit = {},
    onOpenFeedbackSubscriptions: () -> Unit = {},
    onOpenBadges: () -> Unit = {},
    onUpdateNoticeClick: () -> Unit = {},
    onEasyTierCompatibilityUpdateClick: () -> Unit = {},
    gameJarDownloadSnapshot: GameJarDownloadSnapshot = GameJarDownloadSnapshot(),
    onOpenGameJarImportPicker: () -> Unit = {},
    onOpenGameJarTaskSheet: () -> Unit = {},
    onPauseGameJarDownload: () -> Unit = {},
    onResumeGameJarDownload: () -> Unit = {},
    onRetryGameJarDownload: () -> Unit = {},
    onStartSteamLoginGameJarDownload: () -> Unit = {},
    onImportLocalGameJar: () -> Unit = {},
    onOpenFirstRunSetup: () -> Unit = {},
    showSteamCloudBottomSheetHost: Boolean = true,
    tutorialWorkshopDownloadState: (WorkshopItemSummary) -> WorkshopModDownloadState = {
        WorkshopModDownloadState.NotDownloaded
    },
    onOpenTutorialWorkshopDetails: (WorkshopItemSummary) -> Unit = {},
    onDownloadTutorialWorkshopItem: (WorkshopItemSummary) -> Unit = {},
) {
    LauncherMainScreenContent(
        modifier = modifier,
        uiState = uiState,
        actions = actions,
        contentMode = LauncherMainContentMode.GAME,
        onOpenFeedback = onOpenFeedback,
        onOpenWorkshop = onOpenWorkshop,
        updateNotice = updateNotice,
        feedbackUnreadCount = feedbackUnreadCount,
        feedbackActiveIssueCount = feedbackActiveIssueCount,
        onOpenFeedbackUpdates = onOpenFeedbackUpdates,
        onOpenFeedbackSubscriptions = onOpenFeedbackSubscriptions,
        onOpenBadges = onOpenBadges,
        onUpdateNoticeClick = onUpdateNoticeClick,
        onEasyTierCompatibilityUpdateClick = onEasyTierCompatibilityUpdateClick,
        gameJarDownloadSnapshot = gameJarDownloadSnapshot,
        onOpenGameJarImportPicker = onOpenGameJarImportPicker,
        onOpenGameJarTaskSheet = onOpenGameJarTaskSheet,
        onPauseGameJarDownload = onPauseGameJarDownload,
        onResumeGameJarDownload = onResumeGameJarDownload,
        onRetryGameJarDownload = onRetryGameJarDownload,
        onStartSteamLoginGameJarDownload = onStartSteamLoginGameJarDownload,
        onImportLocalGameJar = onImportLocalGameJar,
        onOpenFirstRunSetup = onOpenFirstRunSetup,
        showSteamCloudBottomSheetHost = showSteamCloudBottomSheetHost,
        tutorialWorkshopDownloadState = tutorialWorkshopDownloadState,
        onOpenTutorialWorkshopDetails = onOpenTutorialWorkshopDetails,
        onDownloadTutorialWorkshopItem = onDownloadTutorialWorkshopItem,
    )
}

@Composable
internal fun LauncherModsScreenContent(
    modifier: Modifier = Modifier,
    uiState: MainScreenViewModel.UiState,
    actions: MainScreenActions = MainScreenActions(isHostAvailable = false),
    onOpenFeedback: () -> Unit = {},
    onOpenWorkshop: () -> Unit = {},
    feedbackUnreadCount: Int = 0,
    onOpenFeedbackUpdates: () -> Unit = {},
    workshopUpdateCheckState: WorkshopUpdateCheckUiState = WorkshopUpdateCheckUiState(),
    onBatchSelectionModeChange: (Boolean) -> Unit = {},
    onCheckWorkshopUpdates: () -> Unit = {},
    gameJarDownloadSnapshot: GameJarDownloadSnapshot = GameJarDownloadSnapshot(),
    onOpenGameJarImportPicker: () -> Unit = {},
    onOpenGameJarTaskSheet: () -> Unit = {},
    showSteamCloudBottomSheetHost: Boolean = true,
    onOpenCommunityPatches: () -> Unit = {},
) {
    LauncherMainScreenContent(
        modifier = modifier,
        uiState = uiState,
        actions = actions,
        contentMode = LauncherMainContentMode.MODS,
        onOpenCommunityPatches = onOpenCommunityPatches,
        onOpenFeedback = onOpenFeedback,
        onOpenWorkshop = onOpenWorkshop,
        feedbackUnreadCount = feedbackUnreadCount,
        onOpenFeedbackUpdates = onOpenFeedbackUpdates,
        workshopUpdateCheckState = workshopUpdateCheckState,
        onBatchSelectionModeChange = onBatchSelectionModeChange,
        onCheckWorkshopUpdates = onCheckWorkshopUpdates,
        gameJarDownloadSnapshot = gameJarDownloadSnapshot,
        onOpenGameJarImportPicker = onOpenGameJarImportPicker,
        onOpenGameJarTaskSheet = onOpenGameJarTaskSheet,
        showSteamCloudBottomSheetHost = showSteamCloudBottomSheetHost,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LauncherMainScreenContent(
    modifier: Modifier = Modifier,
    uiState: MainScreenViewModel.UiState,
    actions: MainScreenActions = MainScreenActions(isHostAvailable = false),
    contentMode: LauncherMainContentMode,
    onOpenFeedback: () -> Unit = {},
    onOpenWorkshop: () -> Unit = {},
    updateNotice: LauncherUpdateNoticeUiState? = null,
    feedbackUnreadCount: Int = 0,
    feedbackActiveIssueCount: Int = 0,
    onOpenFeedbackUpdates: () -> Unit = {},
    onOpenFeedbackSubscriptions: () -> Unit = {},
    onOpenBadges: () -> Unit = {},
    onUpdateNoticeClick: () -> Unit = {},
    onEasyTierCompatibilityUpdateClick: () -> Unit = {},
    gameJarDownloadSnapshot: GameJarDownloadSnapshot = GameJarDownloadSnapshot(),
    onOpenGameJarImportPicker: () -> Unit = {},
    onOpenGameJarTaskSheet: () -> Unit = {},
    onPauseGameJarDownload: () -> Unit = {},
    onResumeGameJarDownload: () -> Unit = {},
    onRetryGameJarDownload: () -> Unit = {},
    onStartSteamLoginGameJarDownload: () -> Unit = {},
    onImportLocalGameJar: () -> Unit = {},
    onOpenFirstRunSetup: () -> Unit = {},
    workshopUpdateCheckState: WorkshopUpdateCheckUiState = WorkshopUpdateCheckUiState(),
    onBatchSelectionModeChange: (Boolean) -> Unit = {},
    onCheckWorkshopUpdates: () -> Unit = {},
    showSteamCloudBottomSheetHost: Boolean = true,
    tutorialWorkshopDownloadState: (WorkshopItemSummary) -> WorkshopModDownloadState = {
        WorkshopModDownloadState.NotDownloaded
    },
    onOpenTutorialWorkshopDetails: (WorkshopItemSummary) -> Unit = {},
    onDownloadTutorialWorkshopItem: (WorkshopItemSummary) -> Unit = {},
    onOpenCommunityPatches: () -> Unit = {},
) {
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var showSteamCloudBottomSheet by remember { mutableStateOf(false) }
    var showEnabledModsDialog by remember { mutableStateOf(false) }
    var showModSizeDialog by remember { mutableStateOf(false) }
    val showInitializing = uiState.showModListLoading
    val hazeState = rememberHazeState()
    val pendingLaunchUnreadSuggestionModNames = uiState.pendingLaunchUnreadSuggestionModNames
    val enabledMods = remember(uiState.optionalMods) {
        uiState.optionalMods.filter { mod -> mod.enabled && mod.isSelectableMod && !mod.required }
    }
    val enabledModSizeItems = remember(enabledMods) {
        enabledMods.map { mod ->
            EnabledModSizeItem(
                name = resolveModDisplayName(mod),
                bytes = mod.fileSizeBytes.coerceAtLeast(0L),
            )
        }
    }
    val enabledModNames = remember(enabledModSizeItems) {
        enabledModSizeItems.map { it.name }
    }
    val steamCloudIndicator = uiState.steamCloudIndicator
    val easyTierRoomBrowser = uiState.easyTierRoomBrowser
    val cloudControlSettings by rememberCloudControlSettings()
    val minimumOnlineLobbyCompatibleVersion =
        cloudControlSettings.easyTier.minimumOnlineLobbyCompatibleVersion
    val easyTierLauncherUpdateRequired = shouldRequireLauncherUpdateForOnlineLobby(
        currentVersion = BuildConfig.VERSION_NAME,
        minimumCompatibleVersion = minimumOnlineLobbyCompatibleVersion,
    )
    var showEasyTierBottomSheet by remember { mutableStateOf(false) }
    var showSteamAchievementsBottomSheet by remember { mutableStateOf(false) }
    var showEasyTierCompatibilityUpdateDialog by remember { mutableStateOf(false) }
    // The clipboard invitation popup. `handledClipboardText` suppresses repeat popups for the same
    // clipboard contents and also ignores the invitation this device just copied for someone else.
    var sharedEasyTierRoomInvite by remember { mutableStateOf<EasyTierSharedRoomInvite?>(null) }
    var handledEasyTierClipboardText by remember { mutableStateOf<String?>(null) }
    val clipboardContext = LocalContext.current
    val currentUiState = rememberUpdatedState(uiState)
    val currentActions = rememberUpdatedState(actions)
    val currentFeedbackUnreadCount = rememberUpdatedState(feedbackUnreadCount)
    val currentWorkshopUpdateCheckState = rememberUpdatedState(workshopUpdateCheckState)
    var easyTierRoomLoadBaselineAtOpen by remember { mutableStateOf<Long?>(null) }
    val steamCloudBottomSheetVisible =
        showSteamCloudBottomSheetHost && showSteamCloudBottomSheet
    val easyTierBottomSheetVisible = showEasyTierBottomSheet && uiState.easyTierIndicator.visible
    val easyTierInitialLoadPending = easyTierBottomSheetVisible &&
        easyTierRoomBrowser.lastLoadedAtMs == easyTierRoomLoadBaselineAtOpen
    var batchEditBarState by remember { mutableStateOf<BatchEditBarState?>(null) }
    var batchEditBarHeightPx by remember { mutableIntStateOf(0) }
    val batchSelectionMode = batchEditBarState != null
    val batchEditBarContentPadding = with(density) { batchEditBarHeightPx.toDp() }
    val launcherDockContentPadding = 108.dp

    LaunchedEffect(batchSelectionMode) {
        onBatchSelectionModeChange(batchSelectionMode)
    }

    DisposableEffect(Unit) {
        onDispose { onBatchSelectionModeChange(false) }
    }

    LaunchedEffect(uiState.easyTierIndicator.visible) {
        if (!uiState.easyTierIndicator.visible) {
            showEasyTierBottomSheet = false
        }
    }

    LaunchedEffect(showSteamAchievementsBottomSheet) {
        if (showSteamAchievementsBottomSheet) {
            actions.onRefreshSteamAchievements()
        }
    }

    LaunchedEffect(uiState.launchInFlight, pendingLaunchUnreadSuggestionModNames) {
        if (uiState.launchInFlight || pendingLaunchUnreadSuggestionModNames.isNotEmpty()) {
            showSteamCloudBottomSheet = false
        }
    }

    LaunchedEffect(showEasyTierBottomSheet, lifecycleOwner) {
        if (showEasyTierBottomSheet) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                actions.onRefreshEasyTierRooms()
                while (true) {
                    delay(EASY_TIER_ROOM_AUTO_REFRESH_INTERVAL_MS)
                    actions.onRefreshEasyTierRoomsSilently()
                }
            }
        }
    }

    fun handleEasyTierClipboardText(text: String?) {
        if (text.isNullOrBlank() || text == handledEasyTierClipboardText) {
            return
        }
        val invite = EasyTierRoomShareCodec.parseShareText(text) ?: return
        // Never prompt to join the room this device is already in. This also swallows the
        // invitation this device just copied for someone else, including from the in-game overlay
        // whose `:game` process cannot share Compose state with the launcher.
        val indicator = currentUiState.value.easyTierIndicator
        handledEasyTierClipboardText = text
        if (isEasyTierRoomJoined(indicator, invite.roomId)) {
            return
        }
        sharedEasyTierRoomInvite = invite
    }

    // Android only exposes clipboard contents to a focused app, so the invitation is read when the
    // launcher returns to the foreground, plus once on entry in case it was already resumed.
    DisposableEffect(lifecycleOwner, clipboardContext) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                handleEasyTierClipboardText(readEasyTierRoomClipboardText(clipboardContext))
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(clipboardContext) {
        handleEasyTierClipboardText(readEasyTierRoomClipboardText(clipboardContext))
    }

    if (pendingLaunchUnreadSuggestionModNames.isNotEmpty()) {
        val unreadMessage = buildUnreadSuggestionLaunchWarningMessage(
            pendingLaunchUnreadSuggestionModNames
        )
        io.stamethyst.ui.LauncherAlertDialog(
            scrollableText = false,
            onDismissRequest = actions.onCancelLaunchWithUnreadSuggestions,
            title = { Text(text = stringResource(R.string.main_launch_unread_suggestions_title)) },
            text = {
                UnreadSuggestionLaunchWarningContent(unreadMessage = unreadMessage)
            },
            confirmButton = {
                TextButton(onClick = actions.onConfirmLaunchWithUnreadSuggestions) {
                    Text(text = stringResource(R.string.main_launch_unread_suggestions_continue))
                }
            },
            dismissButton = {
                TextButton(onClick = actions.onCancelLaunchWithUnreadSuggestions) {
                    Text(text = stringResource(R.string.main_launch_unread_suggestions_cancel))
                }
            }
        )
    }

    FolderNameDialog(
        visible = showCreateFolderDialog,
        title = stringResource(R.string.main_folder_dialog_create_title),
        initialText = actions.onSuggestNextFolderName(),
        onDismiss = { showCreateFolderDialog = false },
        onConfirm = { name ->
            actions.onAddFolder(name)
            showCreateFolderDialog = false
        }
    )

    if (showEasyTierCompatibilityUpdateDialog) {
        AlertDialog(
            onDismissRequest = { showEasyTierCompatibilityUpdateDialog = false },
            title = {
                Text(stringResource(R.string.main_easytier_compatibility_update_title))
            },
            text = {
                Text(
                    stringResource(
                        R.string.main_easytier_compatibility_update_message,
                        BuildConfig.VERSION_NAME,
                        minimumOnlineLobbyCompatibleVersion,
                    )
                )
            },
            dismissButton = {
                TextButton(onClick = { showEasyTierCompatibilityUpdateDialog = false }) {
                    Text(stringResource(R.string.main_easytier_compatibility_update_later))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showEasyTierCompatibilityUpdateDialog = false
                        onEasyTierCompatibilityUpdateClick()
                    }
                ) {
                    Text(stringResource(R.string.main_easytier_compatibility_update_action))
                }
            },
        )
    }

    sharedEasyTierRoomInvite?.let { invite ->
        AlertDialog(
            onDismissRequest = { sharedEasyTierRoomInvite = null },
            title = {
                Text(stringResource(R.string.main_easytier_shared_invite_dialog_title))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.main_easytier_shared_invite_dialog_message))
                    Text(
                        stringResource(
                            R.string.main_easytier_shared_invite_dialog_room,
                            invite.roomId,
                        ),
                    )
                    Text(
                        if (invite.password.isEmpty()) {
                            stringResource(R.string.main_easytier_shared_invite_dialog_no_password)
                        } else {
                            stringResource(
                                R.string.main_easytier_shared_invite_dialog_password,
                                invite.password,
                            )
                        },
                    )
                    if (invite.description.isNotBlank()) {
                        Text(
                            stringResource(
                                R.string.main_easytier_shared_invite_dialog_description,
                                invite.description,
                            ),
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { sharedEasyTierRoomInvite = null }) {
                    Text(stringResource(R.string.main_easytier_action_cancel))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val roomId = invite.roomId
                        val password = invite.password
                        sharedEasyTierRoomInvite = null
                        actions.onJoinSharedEasyTierRoom(roomId, password)
                    },
                ) {
                    Text(stringResource(R.string.main_easytier_shared_invite_dialog_join))
                }
            },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { scaffoldPaddingValues ->
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(scaffoldPaddingValues)
        ) {
            when (contentMode) {
                    LauncherMainContentMode.GAME -> {
                        LauncherGamePage(
                            modifier = Modifier.fillMaxSize(),
                            uiState = uiState,
                            actions = actions,
                            updateNotice = updateNotice,
                            feedbackUnreadCount = feedbackUnreadCount,
                            feedbackActiveIssueCount = feedbackActiveIssueCount,
                            gameJarDownloadSnapshot = gameJarDownloadSnapshot,
                            onOpenGameJarImportPicker = onOpenGameJarImportPicker,
                            onOpenGameJarTaskSheet = onOpenGameJarTaskSheet,
                            onPauseGameJarDownload = onPauseGameJarDownload,
                            onResumeGameJarDownload = onResumeGameJarDownload,
                            onRetryGameJarDownload = onRetryGameJarDownload,
                            onStartSteamLoginGameJarDownload = onStartSteamLoginGameJarDownload,
                            onImportLocalGameJar = onImportLocalGameJar,
                            onOpenFirstRunSetup = onOpenFirstRunSetup,
                            onOpenFeedbackUpdates = onOpenFeedbackUpdates,
                            onOpenFeedbackSubscriptions = onOpenFeedbackSubscriptions,
                            onUpdateNoticeClick = onUpdateNoticeClick,
                            onEnabledModsClick = { showEnabledModsDialog = true },
                            onModSizeClick = { showModSizeDialog = true },
                            onSteamCloudClick = {
                                showSteamCloudBottomSheet = true
                            },
                             onEasyTierClick = {
                                if (easyTierLauncherUpdateRequired) {
                                    showEasyTierCompatibilityUpdateDialog = true
                                } else {
                                    easyTierRoomLoadBaselineAtOpen = easyTierRoomBrowser.lastLoadedAtMs
                                    showEasyTierBottomSheet = true
                                 }
                             },
                             onSteamAchievementsClick = {
                                 showSteamAchievementsBottomSheet = true
                             },
                             onBadgesClick = onOpenBadges,
                            onLaunch = {
                                when (actions.onLaunch()) {
                                    LaunchRequestAction.OPEN_STEAM_CLOUD_SHEET -> showSteamCloudBottomSheet = true
                                    LaunchRequestAction.REQUIRE_GAME_JAR -> onOpenGameJarImportPicker()
                                    LaunchRequestAction.NONE -> Unit
                                }
                            },
                        )
                    }

                    LauncherMainContentMode.MODS -> {
                        var modsContentMountReady by remember { mutableStateOf(false) }
                        var modsRefreshing by remember { mutableStateOf(false) }
                        var showEnabledModsOnly by rememberSaveable { mutableStateOf(false) }
                        var showUpdateAvailableModsOnly by rememberSaveable { mutableStateOf(false) }
                        var showModSortDialog by rememberSaveable { mutableStateOf(false) }
                        var showLegacyModMigrationDialog by rememberSaveable { mutableStateOf(false) }
                        val migrationContext = LocalContext.current.applicationContext
                        val migrationQueue = remember(migrationContext) {
                            WorkshopMigrationQueue.get(migrationContext)
                        }
                        val migrationTasks by migrationQueue.tasks.collectAsState()
                        val activeMigrationCount = remember(migrationTasks) {
                            migrationTasks.values.count(WorkshopMigrationQueue.Task::active)
                        }
                        val currentActiveMigrationCount = rememberUpdatedState(activeMigrationCount)
                        val legacyModMigrationEnabled = isLegacyModMigrationEnabled(
                            hostAvailable = actions.isHostAvailable,
                            gameProcessRunning = uiState.gameProcessRunning,
                            launchInFlight = uiState.launchInFlight,
                            hasStorageIssue = uiState.storageIssue != null,
                        )
                        LaunchedEffect(legacyModMigrationEnabled) {
                            if (!legacyModMigrationEnabled) {
                                showLegacyModMigrationDialog = false
                            }
                        }
                        if (showLegacyModMigrationDialog) {
                            LegacyModMigrationDialog(
                                onDismiss = { showLegacyModMigrationDialog = false },
                            )
                        }
                        if (showModSortDialog) {
                            ModSortDialogHost(
                                mods = uiState.optionalMods + uiState.dependencyMods,
                                enabled = uiState.controlsEnabled && actions.isHostAvailable,
                                onDismiss = { showModSortDialog = false },
                            )
                        }
                        val modsPullToRefreshState = rememberPullToRefreshState()
                        val measuredModsHeaderHeight = launcherBannerExpandedHeight(232.dp)
                        val modsHeaderContentTopInset =
                            measuredModsHeaderHeight
                        val modsRefreshIndicatorTopInset =
                            measuredModsHeaderHeight + 8.dp

                        LaunchedEffect(Unit) {
                            delay(MODS_CONTENT_MOUNT_DELAY_MS)
                            modsContentMountReady = true
                        }

                        LaunchedEffect(modsRefreshing) {
                            if (modsRefreshing) {
                                delay(MODS_PULL_REFRESH_MIN_DURATION_MS)
                                modsRefreshing = false
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag(MODS_SCREEN_ROOT_TAG)
                        ) {
                            PullToRefreshBox(
                                isRefreshing = modsRefreshing,
                                onRefresh = {
                                    if (!modsRefreshing && !batchSelectionMode && !uiState.busy) {
                                        modsRefreshing = true
                                        actions.onRefreshMods()
                                    }
                                },
                                state = modsPullToRefreshState,
                                indicator = {
                                    PullToRefreshDefaults.Indicator(
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .padding(top = modsRefreshIndicatorTopInset),
                                        isRefreshing = modsRefreshing,
                                        state = modsPullToRefreshState,
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .hazeSource(state = hazeState),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(start = 16.dp, top = 18.dp, end = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    if (uiState.busy && !uiState.busyOperation.locksInteraction(uiState.busy)) {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        uiState.busyMessage?.let {
                                            Text(text = it.resolve(), style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }

                                    MainContentSwitcher(
                                        uiState = uiState,
                                        showInitializing = showInitializing || !modsContentMountReady,
                                        contentTopInset = modsHeaderContentTopInset,
                                        actionBarBottomPadding = launcherDockContentPadding + batchEditBarContentPadding,
                                        showEnabledModsOnly = showEnabledModsOnly,
                                        showUpdateAvailableModsOnly = showUpdateAvailableModsOnly,
                                        onBatchEditBarStateChange = { batchEditBarState = it },
                                        gameJarDownloadSnapshot = gameJarDownloadSnapshot,
                                        onOpenGameJarImportPicker = onOpenGameJarImportPicker,
                                        onOpenGameJarTaskSheet = onOpenGameJarTaskSheet,
                                        actions = actions
                                    )
                                }
                            }

                            CollapsibleFloatingGlassHeader(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth(),
                                hazeState = hazeState,
                                shape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp),
                                contentPadding = PaddingValues(0.dp),
                                pinnedContent = {
                                    // This slot is rendered in the banner host's composition.
                                    // Observe the latest state here as well, so scan/process state
                                    // updates refresh pinned actions and menu items immediately.
                                    val headerUiState = currentUiState.value
                                    val headerActions = currentActions.value
                                    val headerFeedbackUnreadCount = currentFeedbackUnreadCount.value
                                    val headerWorkshopUpdateCheckState = currentWorkshopUpdateCheckState.value
                                    val headerActiveMigrationCount = currentActiveMigrationCount.value
                                    val headerLegacyModMigrationEnabled = isLegacyModMigrationEnabled(
                                        hostAvailable = headerActions.isHostAvailable,
                                        gameProcessRunning = headerUiState.gameProcessRunning,
                                        launchInFlight = headerUiState.launchInFlight,
                                        hasStorageIssue = headerUiState.storageIssue != null,
                                    )
                                    ModsHeaderPinnedContent(
                                        batchActions = batchEditBarState,
                                        localMods = headerUiState.optionalMods,
                                        folderControlsEnabled = headerUiState.controlsEnabled,
                                        dragLocked = headerUiState.dragLocked,
                                        showEnabledModsOnly = showEnabledModsOnly,
                                        showUpdateAvailableModsOnly = showUpdateAvailableModsOnly,
                                        hostAvailable = headerActions.isHostAvailable,
                                        feedbackUnreadCount = headerFeedbackUnreadCount,
                                        workshopUpdateCheckState = headerWorkshopUpdateCheckState,
                                        migrationEnabled = headerLegacyModMigrationEnabled,
                                        activeMigrationCount = headerActiveMigrationCount,
                                        onMigrateLegacyMods = { showLegacyModMigrationDialog = true },
                                        onToggleDragLocked = headerActions.onToggleDragLocked,
                                        onShowEnabledModsOnlyChange = { showEnabledModsOnly = it },
                                        onShowUpdateAvailableModsOnlyChange = {
                                            showUpdateAvailableModsOnly = it
                                        },
                                        onAddFolderClick = { showCreateFolderDialog = true },
                                        onSortModsClick = { showModSortDialog = true },
                                        onCheckWorkshopUpdates = onCheckWorkshopUpdates,
                                        onOpenFeedbackUpdates = onOpenFeedbackUpdates,
                                        onOpenCommunityPatches = onOpenCommunityPatches,
                                    )
                                },
                                expandedContent = {
                                    // This slot is rendered in the banner host's composition.
                                    // Observe the latest state there as well, so completing a scan
                                    // unlocks profiles without requiring a mod toggle to refresh it.
                                    val headerUiState = currentUiState.value
                                    val headerActions = currentActions.value
                                    val headerBatchSelectionMode = batchEditBarState != null
                                    ModsHeaderExpandedContent(
                                        folderControlsEnabled = headerUiState.controlsEnabled && !headerBatchSelectionMode,
                                        dragLocked = headerUiState.dragLocked,
                                        hostAvailable = headerActions.isHostAvailable,
                                        enabledCount = headerUiState.optionalMods.count { it.enabled },
                                        totalCount = headerUiState.optionalMods.size,
                                        folderCount = headerUiState.modFolders.size,
                                        importEnabled = !headerBatchSelectionMode && !headerUiState.busy && headerUiState.storageIssue == null,
                                        profiles = headerUiState.modLaunchProfiles,
                                        activeProfileId = headerUiState.activeModLaunchProfileId,
                                        profileAutoSave = headerUiState.modLaunchProfileAutoSave,
                                        profileDirty = headerUiState.modLaunchProfileDirty,
                                        profileEnabled = !headerUiState.initializing && !headerBatchSelectionMode && headerActions.isHostAvailable && headerUiState.controlsEnabled && headerUiState.storageIssue == null,
                                        profileMenuEnabled = !headerBatchSelectionMode && headerActions.isHostAvailable &&
                                            headerUiState.storageIssue == null &&
                                            ((!headerUiState.initializing && headerUiState.controlsEnabled) ||
                                                (headerUiState.initializing && headerUiState.modLaunchProfiles.isNotEmpty())),
                                        onImportMods = headerActions.onImportMods,
                                        onSelectProfile = headerActions.onSelectModLaunchProfile,
                                        onAddProfile = headerActions.onAddModLaunchProfile,
                                        onRenameProfile = headerActions.onRenameModLaunchProfile,
                                        onDeleteProfile = headerActions.onDeleteModLaunchProfile,
                                        onSetProfileAutoSave = headerActions.onSetModLaunchProfileAutoSave,
                                        onSaveProfileSelection = headerActions.onSaveModLaunchProfileSelection,
                                        onRestoreProfileSelection = headerActions.onRestoreModLaunchProfileSelection,
                                    )
                                },
                            )
                        }

                        ModBatchEditBottomBar(
                            modifier = Modifier.align(Alignment.BottomCenter),
                            batchEditBarState = batchEditBarState,
                            hazeState = hazeState,
                            onHeightChanged = { batchEditBarHeightPx = it },
                            actionsMenu = { state ->
                                ModsActionsMenu(
                                    batchActions = state,
                                    selectedMods = state.selectedMods,
                                    canEditFolders = uiState.controlsEnabled && actions.isHostAvailable,
                                    dragLocked = uiState.dragLocked,
                                    showEnabledModsOnly = showEnabledModsOnly,
                                    showUpdateAvailableModsOnly = showUpdateAvailableModsOnly,
                                    feedbackUnreadCount = feedbackUnreadCount,
                                    checkingUpdates = workshopUpdateCheckState.checking,
                                    migrationEnabled = legacyModMigrationEnabled,
                                    activeMigrationCount = activeMigrationCount,
                                    onMigrateLegacyMods = { showLegacyModMigrationDialog = true },
                                    onToggleDragLocked = actions.onToggleDragLocked,
                                    onShowEnabledModsOnlyChange = { showEnabledModsOnly = it },
                                    onShowUpdateAvailableModsOnlyChange = { showUpdateAvailableModsOnly = it },
                                    onAddFolderClick = { showCreateFolderDialog = true },
                                    onSortModsClick = { showModSortDialog = true },
                                    onCheckWorkshopUpdates = onCheckWorkshopUpdates,
                                    onOpenFeedbackUpdates = onOpenFeedbackUpdates,
                                    onOpenCommunityPatches = onOpenCommunityPatches,
                                )
                            },
                        )
                    }
            }
        }
    }

    if (steamCloudBottomSheetVisible) {
        SteamCloudStatusSheet(
            state = steamCloudIndicator,
            actions = actions,
            controlsEnabled = actions.isHostAvailable && !uiState.busy && !uiState.launchInFlight,
            onDismiss = { showSteamCloudBottomSheet = false },
            onRequireGameJar = onOpenGameJarImportPicker,
        )
    }

    if (easyTierBottomSheetVisible) {
        LauncherPanelDialog(
            onDismissRequest = {
                showEasyTierBottomSheet = false
            },
        ) {
            EasyTierBottomSheetContent(
                indicator = uiState.easyTierIndicator,
                roomBrowser = easyTierRoomBrowser,
                onRefreshRooms = actions.onRefreshEasyTierRooms,
                onSelectRoom = actions.onSelectEasyTierRoom,
                onCreateRoom = actions.onCreateEasyTierRoom,
                onLockRoom = actions.onLockEasyTierRoom,
                onUnlockRoom = actions.onUnlockEasyTierRoom,
                onCloseRoom = actions.onCloseEasyTierRoom,
                onKickMember = actions.onKickEasyTierRoomMember,
                onConnect = actions.onConnectEasyTier,
                onDisconnect = actions.onDisconnectEasyTier,
                onRoomInviteShared = { shareText -> handledEasyTierClipboardText = shareText },
                tutorialWorkshopDownloadState = tutorialWorkshopDownloadState,
                onOpenTutorialWorkshopDetails = onOpenTutorialWorkshopDetails,
                onDownloadTutorialWorkshopItem = onDownloadTutorialWorkshopItem,
                initialLoading = easyTierInitialLoadPending,
            )
        }
    }

    if (showSteamAchievementsBottomSheet) {
        LauncherPanelDialog(
            onDismissRequest = { showSteamAchievementsBottomSheet = false },
        ) {
            SteamAchievementBottomSheetContent(
                state = uiState.steamAchievements,
                debugModeEnabled = LauncherPreferences.isSteamAchievementDebugModeEnabled(LocalContext.current),
                onRefresh = actions.onRefreshSteamAchievements,
                onSetAchievementUnlocked = actions.onSetSteamAchievementUnlocked,
                 onSyncAchievements = actions.onSyncSteamAchievements,
            )
        }
    }

    if (showEnabledModsDialog) {
        EnabledModsDialog(
            modNames = enabledModNames,
            onDismiss = { showEnabledModsDialog = false }
        )
    }

    if (showModSizeDialog) {
        ModSizeBreakdownDialog(
            items = enabledModSizeItems,
            onDismiss = { showModSizeDialog = false }
        )
    }

}

@Composable
private fun EnabledModSizeLaunchWarningDialog(
    totalBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: (Boolean) -> Unit,
) {
    var dontRemindAgain by remember(totalBytes) { mutableStateOf(false) }

    io.stamethyst.ui.LauncherAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.main_launch_enabled_mod_size_warning_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(
                        R.string.main_launch_enabled_mod_size_warning_message,
                        formatLauncherByteSize(totalBytes)
                    )
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = dontRemindAgain,
                            role = Role.Checkbox,
                            onValueChange = { dontRemindAgain = it },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = dontRemindAgain,
                        onCheckedChange = null,
                    )
                    Text(
                        text = stringResource(R.string.main_launch_enabled_mod_size_warning_dont_remind),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(dontRemindAgain) }) {
                Text(text = stringResource(R.string.main_launch_enabled_mod_size_warning_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.main_launch_enabled_mod_size_warning_cancel))
            }
        }
    )
}

@Composable
private fun WorkshopJarSelectionDialog(
    selection: MainScreenViewModel.PendingWorkshopJarSelection,
    onConfirm: (Set<String>) -> Unit,
) {
    var selectedCandidateIds by remember(selection.requestId) {
        mutableStateOf<Set<String>>(emptySet())
    }

    io.stamethyst.ui.LauncherAlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
        scrollableText = false,
        title = {
            Text(text = stringResource(R.string.main_mod_workshop_jar_selection_title))
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(
                        R.string.main_mod_workshop_jar_selection_message,
                        selection.title,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    selection.candidates.forEach { candidate ->
                        val checked = candidate.id in selectedCandidateIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    selectedCandidateIds = if (checked) {
                                        selectedCandidateIds - candidate.id
                                    } else {
                                        selectedCandidateIds + candidate.id
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedCandidateIds = if (isChecked) {
                                        selectedCandidateIds + candidate.id
                                    } else {
                                        selectedCandidateIds - candidate.id
                                    }
                                },
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = candidate.displayPath,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = formatLauncherByteSize(candidate.sizeBytes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                    }
                }
                if (selectedCandidateIds.isEmpty()) {
                    Text(
                        text = stringResource(R.string.main_mod_workshop_jar_selection_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedCandidateIds) },
                enabled = selectedCandidateIds.isNotEmpty(),
            ) {
                Text(text = stringResource(R.string.main_mod_workshop_jar_selection_confirm))
            }
        },
    )
}

@Composable
private fun EnabledModsDialog(
    modNames: List<String>,
    onDismiss: () -> Unit,
) {
    io.stamethyst.ui.LauncherAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.main_enabled_mods_dialog_title)) },
        scrollableText = false,
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (modNames.isEmpty()) {
                    Text(
                        text = stringResource(R.string.main_enabled_mods_dialog_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    modNames.forEach { modName ->
                        Text(
                            text = "- $modName",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.common_action_close))
            }
        }
    )
}

private data class EnabledModSizeItem(
    val name: String,
    val bytes: Long,
)

@Composable
private fun ModSizeBreakdownDialog(
    items: List<EnabledModSizeItem>,
    onDismiss: () -> Unit,
) {
    val sortedItems = remember(items) {
        items.sortedWith(
            compareByDescending<EnabledModSizeItem> { it.bytes }
                .thenBy { it.name.lowercase(Locale.getDefault()) }
        )
    }
    val totalBytes = sortedItems.sumOf { it.bytes.coerceAtLeast(0L) }
    io.stamethyst.ui.LauncherAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.main_mod_size_dialog_title)) },
        scrollableText = false,
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (sortedItems.isEmpty()) {
                    Text(
                        text = stringResource(R.string.main_mod_size_dialog_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = stringResource(
                            R.string.main_mod_size_dialog_total,
                            formatLauncherByteSize(totalBytes)
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (totalBytes > 0L) {
                        ModSizeStackedProgressBar(
                            items = sortedItems,
                            totalBytes = totalBytes,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.main_mod_size_dialog_zero_total),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        sortedItems.forEachIndexed { index, item ->
                            ModSizeBreakdownRow(
                                item = item,
                                totalBytes = totalBytes,
                                color = modSizeSegmentColor(index),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.common_action_close))
            }
        }
    )
}

@Composable
private fun ModSizeStackedProgressBar(
    items: List<EnabledModSizeItem>,
    totalBytes: Long,
) {
    val positiveItems = items.withIndex().filter { it.value.bytes > 0L }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(18.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        var startX = 0f
        positiveItems.forEachIndexed { index, indexedItem ->
            val item = indexedItem.value
            val width = if (index == positiveItems.lastIndex) {
                size.width - startX
            } else {
                size.width * (item.bytes.toDouble() / totalBytes.toDouble()).toFloat()
            }.coerceAtLeast(0f)
            drawRect(
                color = modSizeSegmentColor(indexedItem.index),
                topLeft = Offset(startX, 0f),
                size = Size(width, size.height),
            )
            startX += width
        }
    }
}

@Composable
private fun ModSizeBreakdownRow(
    item: EnabledModSizeItem,
    totalBytes: Long,
    color: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.size(12.dp),
            shape = CircleShape,
            color = color,
            content = {}
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = formatLauncherByteSize(item.bytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = formatModSizePercent(item.bytes, totalBytes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun modSizeSegmentColor(index: Int): Color {
    val colors = listOf(
        Color(0xFF2E7D32),
        Color(0xFF1565C0),
        Color(0xFFC62828),
        Color(0xFFEF6C00),
        Color(0xFF6A1B9A),
        Color(0xFF00838F),
        Color(0xFFAD1457),
        Color(0xFF558B2F),
        Color(0xFF5D4037),
        Color(0xFF455A64),
        Color(0xFFF9A825),
        Color(0xFF283593),
    )
    return colors[index.floorMod(colors.size)]
}

private fun formatModSizePercent(bytes: Long, totalBytes: Long): String {
    if (bytes <= 0L || totalBytes <= 0L) {
        return "0%"
    }
    val percent = bytes.toDouble() * 100.0 / totalBytes.toDouble()
    return if (percent >= 9.95) {
        String.format(Locale.US, "%.0f%%", percent)
    } else {
        String.format(Locale.US, "%.1f%%", percent)
    }
}

private fun Int.floorMod(modulus: Int): Int {
    return ((this % modulus) + modulus) % modulus
}

internal fun shouldShowSteamCloudBackgroundUploadAction(
    indicator: MainScreenViewModel.SteamCloudIndicatorUi,
): Boolean {
    return indicator.state == MainScreenViewModel.SteamCloudIndicatorState.SYNCING &&
        indicator.syncDirection == SteamCloudSyncDirection.PUSH_LOCAL_TO_CLOUD &&
        indicator.backgroundUploadReady && indicator.plan?.let { plan ->
            plan.conflicts.isEmpty() && plan.remoteOnlyChanges.isEmpty()
        } == true
}

internal fun shouldAutoLaunchAfterSteamCloudUpdate(
    indicator: MainScreenViewModel.SteamCloudIndicatorUi,
): Boolean {
    return indicator.state == MainScreenViewModel.SteamCloudIndicatorState.UP_TO_DATE ||
        shouldShowSteamCloudBackgroundUploadAction(indicator)
}

private const val BOTTOM_BAR_SWITCH_ANIMATION_MS = 220

private const val SUGGESTION_ICON_INLINE_ID = "suggestion_notice_icon"
private const val SUGGESTION_ICON_INLINE_ALTERNATE = "\uFFFC"
private const val SUGGESTION_THIN_SPACE = "\u2009"
private const val SUGGESTION_UNREAD_ILLUSTRATION_ASPECT = 411f / 125f

@Composable
private fun UnreadSuggestionLaunchWarningContent(unreadMessage: String) {
    val inlineContent = remember {
        mapOf(
            SUGGESTION_ICON_INLINE_ID to InlineTextContent(
                placeholder = Placeholder(
                    width = 20.sp,
                    height = 20.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_error_outline),
                        contentDescription = null,
                        modifier = Modifier.padding(3.dp).size(14.dp)
                    )
                }
            }
        )
    }
    val openMarkNotice = stringResource(R.string.main_launch_unread_suggestions_message_outro_open_mark)
    val readBefore = stringResource(R.string.main_launch_unread_suggestions_message_outro_read_before)
    val message = buildAnnotatedString {
        append(unreadMessage)
        append('\n')
        append('\n')
        append(openMarkNotice)
        append(SUGGESTION_THIN_SPACE)
        appendInlineContent(SUGGESTION_ICON_INLINE_ID, SUGGESTION_ICON_INLINE_ALTERNATE)
        append(SUGGESTION_THIN_SPACE)
        append(readBefore)
        append(' ')
        append(stringResource(R.string.main_launch_unread_suggestions_message_outro_options))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = message,
            inlineContent = inlineContent
        )
        Image(
            painter = painterResource(R.drawable.mod_suggestion_unread_illustration),
            contentDescription = stringResource(
                R.string.main_launch_unread_suggestions_illustration_description
            ),
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .aspectRatio(SUGGESTION_UNREAD_ILLUSTRATION_ASPECT)
        )
    }
}

@Composable
private fun buildUnreadSuggestionLaunchWarningMessage(modNames: List<String>): String {
    val visibleNames = modNames.take(5)
    val hiddenCount = (modNames.size - visibleNames.size).coerceAtLeast(0)
    return buildString {
        append(stringResource(R.string.main_launch_unread_suggestions_message_intro))
        append('\n')
        append('\n')
        visibleNames.forEach { modName ->
            append("- ").append(modName).append('\n')
        }
        if (hiddenCount > 0) {
            append(
                stringResource(
                    R.string.main_launch_unread_suggestions_message_more_format,
                    hiddenCount
                )
            )
        }
    }.trimEnd()
}

@Composable
private fun CrashRecoveryScreen(
    modifier: Modifier = Modifier,
    crashRecovery: MainScreenViewModel.CrashRecoveryState,
    onBack: () -> Unit,
    onOpenRecoverySettings: () -> Unit,
    onOpenFeedback: () -> Unit,
    onAskAi: () -> Unit,
    onCopyReport: () -> Unit,
    onShareLogs: () -> Unit,
    onReturnToMainMenu: () -> Unit,
    onReinstallResourcePack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val infoBadges = remember(crashRecovery.code, crashRecovery.isSignal, context, resources) {
        val rendererDecision = RendererBackendResolver.resolve(
            context = context,
            requestedSurfaceBackend = LauncherPreferences.readRenderSurfaceBackend(context),
            selectionMode = LauncherPreferences.readRendererSelectionMode(context),
            manualBackend = LauncherPreferences.readManualRendererBackend(context)
        )
        buildList {
            add(
                resources.getString(
                    R.string.sts_crash_page_chip_renderer_format,
                    rendererDecision.effectiveBackend.displayName
                )
            )
            add(
                resources.getString(
                    R.string.sts_crash_page_chip_android_format,
                    Build.VERSION.RELEASE.orEmpty().ifBlank { "?" },
                    Build.VERSION.SDK_INT
                )
            )
            add(
                resources.getString(
                    R.string.sts_crash_page_chip_build_format,
                    BuildConfig.VERSION_NAME,
                    BuildConfig.BUILD_TYPE
                )
            )
            add(
                if (crashRecovery.isSignal) {
                    resources.getString(
                        R.string.sts_crash_page_chip_signal_format,
                        crashRecovery.code
                    )
                } else {
                    resources.getString(
                        R.string.sts_crash_page_chip_exit_code_format,
                        crashRecovery.code
                    )
                }
            )
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            LauncherTopAppBar(
                title = { Text(stringResource(R.string.sts_crash_page_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.ArrowBack, stringResource(R.string.common_content_desc_back))
                    }
                },
            )
        },
    ) { padding ->
    Column(
        modifier = Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(
            text = stringResource(R.string.sts_crash_page_subtitle),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        CrashRecoveryCard {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        modifier = Modifier.size(56.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        contentColor = MaterialTheme.colorScheme.primary
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "!",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.sts_crash_page_capture_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = crashRecovery.summaryText,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                Text(
                    text = stringResource(
                        if (crashRecovery.isOutOfMemory) {
                            R.string.sts_crash_page_guidance_oom
                        } else {
                            R.string.sts_crash_page_guidance_default
                        }
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isExternalResourcePackFailure(crashRecovery.reportText)) {
                    Button(
                        onClick = onReinstallResourcePack,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.settings_reinstall_resource_pack_title))
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    infoBadges.forEach { label ->
                        CrashInfoChip(text = label)
                    }
                }
            }
        }

        CrashRecoveryCard {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = stringResource(R.string.sts_crash_page_actions_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onOpenRecoverySettings,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.sts_crash_page_action_recovery))
                    }
                    OutlinedButton(
                        onClick = onAskAi,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.sts_crash_page_action_ask_ai))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onShareLogs,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.sts_crash_page_action_share))
                    }
                    OutlinedButton(
                        onClick = onCopyReport,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.sts_crash_page_action_copy))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenFeedback,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.sts_crash_page_action_feedback))
                    }
                    Button(
                        onClick = onReturnToMainMenu,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.sts_crash_page_action_return_main_menu))
                    }
                }
            }
        }

        CrashRecoveryCard {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = stringResource(R.string.sts_crash_page_report_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.sts_crash_page_report_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SelectionContainer {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        )
                    ) {
                        Text(
                            text = crashRecovery.reportText,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        )
                    }
                }
            }
        }
    }
    }
}

private fun isExternalResourcePackFailure(report: String): Boolean {
    val normalized = report.lowercase()
    return (normalized.contains("resource pack") || normalized.contains("external resource")) && (
        normalized.contains("missing") ||
            normalized.contains("incomplete") ||
            normalized.contains("not configured") ||
            normalized.contains("version")
        )
}

@Composable
private fun CrashRecoveryCard(
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.96f),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)
        ),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun CrashInfoChip(text: String) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.64f),
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun MainTopBar(
    modifier: Modifier = Modifier,
    hazeState: HazeState,
    folderControlsEnabled: Boolean,
    dragLocked: Boolean,
    settingsEnabled: Boolean,
    steamCloudEnabled: Boolean,
    hostAvailable: Boolean,
    feedbackUnreadCount: Int,
    steamCloudIndicator: MainScreenViewModel.SteamCloudIndicatorUi,
    onToggleDragLocked: () -> Unit,
    onAddFolderClick: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenWorkshop: () -> Unit,
    onOpenFeedbackUpdates: () -> Unit,
    onSteamCloudClick: () -> Unit,
) {
    FloatingGlassHeader(
        modifier = modifier
            .fillMaxWidth(),
        hazeState = hazeState,
        shape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp),
        contentPadding = PaddingValues(0.dp),
    ) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                actionIconContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface
            ),
            windowInsets = TopAppBarDefaults.windowInsets,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.main_app_title))
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            actions = {
                if (steamCloudIndicator.visible) {
                    SteamCloudCardStatusButton(
                        state = steamCloudIndicator,
                        enabled = steamCloudEnabled,
                        onClick = onSteamCloudClick
                    )
                }
                if (feedbackUnreadCount > 0) {
                    CompactTopBarIconButton(
                        onClick = onOpenFeedbackUpdates,
                        enabled = settingsEnabled
                    ) {
                        NotificationBadge(
                            count = feedbackUnreadCount,
                            badgeShape = RoundedCornerShape(999.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_feedback_updates),
                                contentDescription = stringResource(R.string.main_feedback_updates_content_description)
                            )
                        }
                    }
                }
                CompactTopBarIconButton(
                    onClick = onToggleDragLocked,
                    enabled = folderControlsEnabled && hostAvailable
                ) {
                    DragLockStateIcon(dragLocked = dragLocked)
                }
                CompactTopBarIconButton(
                    onClick = onAddFolderClick,
                    enabled = folderControlsEnabled && hostAvailable
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_folder_add),
                        contentDescription = stringResource(R.string.main_action_add_folder)
                    )
                }
                CompactTopBarIconButton(
                    onClick = onOpenWorkshop,
                    enabled = hostAvailable
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_cloud),
                        contentDescription = stringResource(R.string.main_open_workshop)
                    )
                }
                CompactTopBarIconButton(
                    onClick = onOpenSettings,
                    enabled = settingsEnabled
                ) {
                    Icon(
                        imageVector = Icons.Settings,
                        contentDescription = stringResource(R.string.main_open_settings)
                    )
                }
            }
        )
    }
}

@Composable
private fun DragLockStateIcon(dragLocked: Boolean) {
    val iconRotation by animateFloatAsState(
        targetValue = if (dragLocked) 0f else -12f,
        animationSpec = tween(durationMillis = 220),
        label = "dragLockIconRotation"
    )
    AnimatedContent(
        targetState = dragLocked,
        transitionSpec = {
            (fadeIn(animationSpec = tween(durationMillis = 140)) +
                scaleIn(initialScale = 0.82f, animationSpec = tween(durationMillis = 180))) togetherWith
                (fadeOut(animationSpec = tween(durationMillis = 90)) +
                    scaleOut(targetScale = 0.82f, animationSpec = tween(durationMillis = 90)))
        },
        label = "dragLockIcon"
    ) { locked ->
        Icon(
            painter = painterResource(if (locked) R.drawable.ic_lock else R.drawable.ic_lock_open),
            modifier = Modifier
                .size(26.dp)
                .graphicsLayer {
                    rotationZ = iconRotation
                    scaleX = if (locked) 1f else 1.04f
                    scaleY = if (locked) 1f else 1.04f
                },
            tint = MaterialTheme.colorScheme.onSurface,
            contentDescription = stringResource(
                if (locked) {
                    R.string.main_action_unlock_drag
                } else {
                    R.string.main_action_lock_drag
                }
            )
        )
    }
}

@Composable
private fun CompactTopBarIconButton(
    onClick: () -> Unit,
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp)
    ) {
        content()
    }
}

private fun formatLauncherByteSize(bytes: Long): String {
    if (bytes <= 0L) {
        return "0 B"
    }
    val kib = 1024.0
    val mib = kib * 1024.0
    val gib = mib * 1024.0
    return when {
        bytes >= gib -> String.format(Locale.US, "%.1f GB", bytes / gib)
        bytes >= mib -> String.format(Locale.US, "%.1f MB", bytes / mib)
        bytes >= kib -> String.format(Locale.US, "%.1f KB", bytes / kib)
        else -> "$bytes B"
    }
}

@Composable
internal fun NotificationBadge(
    count: Int,
    badgeShape: Shape,
    containerColor: Color = MaterialTheme.colorScheme.error,
    contentColor: Color = MaterialTheme.colorScheme.onError,
    content: @Composable () -> Unit
) {
    if (count <= 0) {
        content()
        return
    }
    Box {
        content()
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 6.dp, y = (-4).dp)
                .background(
                    color = containerColor,
                    shape = badgeShape
                )
                .padding(horizontal = 5.dp, vertical = 1.dp)
        ) {
            Text(
                text = if (count > 99) "99+" else count.toString(),
                color = contentColor,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
internal fun ModBatchEditBottomBar(
    modifier: Modifier = Modifier,
    batchEditBarState: BatchEditBarState?,
    hazeState: HazeState,
    onHeightChanged: (Int) -> Unit,
    actionsMenu: @Composable (BatchEditBarState) -> Unit = {},
) {
    AnimatedContent(
        targetState = batchEditBarState,
        contentKey = { it != null },
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { onHeightChanged(it.height) },
        transitionSpec = {
            val slideIn = slideInVertically(
                initialOffsetY = { fullHeight -> fullHeight },
                animationSpec = tween(durationMillis = BOTTOM_BAR_SWITCH_ANIMATION_MS)
            )
            val slideOut = slideOutVertically(
                targetOffsetY = { fullHeight -> fullHeight },
                animationSpec = tween(durationMillis = BOTTOM_BAR_SWITCH_ANIMATION_MS)
            )
            slideIn togetherWith slideOut using SizeTransform(clip = false)
        },
        label = "modBatchEditBottomBar"
    ) { state ->
        // Use this transition's snapshot, not the nullable live state: the outgoing
        // toolbar must stay composed until its slide/fade-out has finished.
        if (state != null) {
            BatchEditToolbar(
                state = state,
                hazeState = hazeState,
                actionsMenu = { actionsMenu(state) },
            )
        }
    }
}

@Composable
private fun ColumnScope.MainContentSwitcher(
    uiState: MainScreenViewModel.UiState,
    showInitializing: Boolean,
    contentTopInset: Dp = 0.dp,
    actionBarBottomPadding: Dp,
    showEnabledModsOnly: Boolean,
    showUpdateAvailableModsOnly: Boolean,
    onBatchEditBarStateChange: (BatchEditBarState?) -> Unit,
    gameJarDownloadSnapshot: GameJarDownloadSnapshot = GameJarDownloadSnapshot(),
    onOpenGameJarImportPicker: () -> Unit = {},
    onOpenGameJarTaskSheet: () -> Unit = {},
    actions: MainScreenActions
) {
    DisposableEffect(Unit) {
        onDispose { onBatchEditBarStateChange(null) }
    }
    AnimatedContent(
        targetState = showInitializing,
        transitionSpec = {
            fadeIn(animationSpec = tween(durationMillis = 180, delayMillis = 60)) togetherWith
                fadeOut(animationSpec = tween(durationMillis = 120))
        },
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
        label = "mainLoadingContent"
    ) { loading ->
        if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(MODS_CONTENT_PREPARING_TAG),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = stringResource(R.string.main_loading_mods),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(MODS_CONTENT_READY_TAG),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                uiState.storageIssue?.let { issue ->
                    StorageIssueCard(
                        issue = issue,
                        retryEnabled = actions.isHostAvailable && !uiState.busy,
                        onRetry = actions.onRetryStorageCheck
                    )
                }

                ModFolderSection(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    uiState = uiState,
                    contentTopInset = contentTopInset,
                    contentBottomInset = actionBarBottomPadding,
                    hostAvailable = actions.isHostAvailable,
                    showEnabledModsOnly = showEnabledModsOnly,
                    showUpdateAvailableModsOnly = showUpdateAvailableModsOnly,
                    onBatchEditBarStateChange = onBatchEditBarStateChange,
                    callbacks = ModFolderSectionCallbacks(
                        onToggleMod = actions.onToggleMod,
                        onSetPriority = actions.onSetPriority,
                        onSetModFavorite = actions.onSetModFavorite,
                        onDeleteMod = actions.onDeleteMod,
                        onDeleteMods = actions.onDeleteMods,
                        onExportMod = actions.onExportMod,
                        onShareMod = actions.onShareMod,
                        onExportMods = actions.onExportMods,
                        onShareMods = actions.onShareMods,
                        onRenameModAlias = actions.onRenameModAlias,
                        onRestoreModOriginalName = actions.onRestoreModOriginalName,
                        onPatchWorkshopMod = actions.onPatchWorkshopMod,
                        onRetryWorkshopDownload = actions.onRetryWorkshopDownload,
                        onUpdateWorkshopMod = actions.onUpdateWorkshopMod,
                        onUpgradeWorkshopImportPatches = actions.onUpgradeWorkshopImportPatches,
                         onOpenWorkshopDetails = actions.onOpenWorkshopDetails,
                         onOpenAiEditor = actions.onOpenAiEditor,
                         onSetAgentPatchEnabled = actions.onSetAgentPatchEnabled,
                         onExportAgentPatch = actions.onExportAgentPatch,
                         onShareAgentPatch = actions.onShareAgentPatch,
                         onRenameAgentPatch = actions.onRenameAgentPatch,
                         onRefreshAgentPatchMods = actions.onRefreshMods,
                         onAgentPatchCatalogueRefreshed = actions.onAgentPatchCatalogueRefreshed,
                         onSetImportPatchEnabled = actions.onSetImportPatchEnabled,
                        onAssociateMods = actions.onAssociateMods,
                        onRemoveModAssociation = actions.onRemoveModAssociation,
                        onClearModAssociationGroup = actions.onClearModAssociationGroup,
                        onRenameFolder = actions.onRenameFolder,
                        onDeleteFolder = actions.onDeleteFolder,
                        onMarkModSuggestionRead = actions.onMarkModSuggestionRead,
                        onSetFolderSelected = actions.onSetFolderSelected,
                        onSetUnassignedSelected = actions.onSetUnassignedSelected,
                        onToggleFolderCollapsed = actions.onToggleFolderCollapsed,
                        onToggleUnassignedCollapsed = actions.onToggleUnassignedCollapsed,
                        onToggleDependencyFolderCollapsed = actions.onToggleDependencyFolderCollapsed,
                        onMoveFolderUp = actions.onMoveFolderUp,
                        onMoveFolderDown = actions.onMoveFolderDown,
                        onMoveUnassignedUp = actions.onMoveUnassignedUp,
                        onMoveUnassignedDown = actions.onMoveUnassignedDown,
                        onMoveFolderTokenToIndex = actions.onMoveFolderTokenToIndex,
                        onAssignModToFolder = actions.onAssignModToFolder,
                        onMoveModToUnassigned = actions.onMoveModToUnassigned,
                        onAssignModsToFolder = actions.onAssignModsToFolder,
                        onMoveModsToUnassigned = actions.onMoveModsToUnassigned,
                        onSetModsSelected = actions.onSetModsSelected,
                        onRevealFolderToken = actions.onRevealFolderToken
                    )
                )
            }
        }
    }
}

@Composable
internal fun ModLaunchProfileMenu(
    modifier: Modifier = Modifier,
    profiles: List<ModLaunchProfile>,
    activeProfileId: String,
    enabled: Boolean,
    menuEnabled: Boolean = enabled,
    autoSave: Boolean = true,
    selectionDirty: Boolean = false,
    onSelectProfile: (String, Boolean) -> Unit,
    onAddProfile: (String) -> Unit,
    onRenameProfile: (String, String) -> Unit,
    onDeleteProfile: (String, Boolean) -> Unit,
    onSetAutoSave: (Boolean) -> Unit = {},
    onSaveSelection: () -> Unit = {},
    onRestoreSelection: () -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    var creatingProfile by remember { mutableStateOf(false) }
    var renamingProfile by remember { mutableStateOf<ModLaunchProfile?>(null) }
    var confirmSwitchTo by remember(activeProfileId) { mutableStateOf<String?>(null) }
    var confirmDeleteActive by remember(activeProfileId) { mutableStateOf(false) }
    val canChangeAutoSave = enabled && !selectionDirty
    val activeProfileName = profiles.firstOrNull { it.id == activeProfileId }?.displayName()
        ?: stringResource(R.string.main_mod_launch_profile_default)
    Box(modifier = modifier) {
        TextButton(
            modifier = Modifier.fillMaxSize(),
            onClick = { expanded = true },
            enabled = menuEnabled,
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
        ) {
            Text(
                text = stringResource(R.string.main_mod_launch_profile_button, activeProfileName),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .toggleable(
                        value = autoSave,
                        enabled = canChangeAutoSave,
                        role = Role.Switch,
                        onValueChange = onSetAutoSave,
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.main_mod_launch_profile_auto_save),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (!autoSave) {
                        Text(
                            stringResource(
                                if (selectionDirty) R.string.main_mod_launch_profile_auto_save_guard
                                else R.string.main_mod_launch_profile_manual_hint
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                LauncherSwitch(checked = autoSave, onCheckedChange = null, enabled = canChangeAutoSave)
            }
            if (selectionDirty) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.main_mod_launch_profile_save_selection)) },
                    enabled = enabled,
                    onClick = {
                        expanded = false
                        onSaveSelection()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.main_mod_launch_profile_restore_selection)) },
                    enabled = enabled,
                    onClick = {
                        expanded = false
                        onRestoreSelection()
                    },
                )
            }
            HorizontalDivider()
            profiles.forEach { profile ->
                val profileName = profile.displayName()
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_mod_profile),
                            contentDescription = null,
                            tint = if (profile.id == activeProfileId) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    },
                    text = {
                        Text(
                            text = if (profile.id == activeProfileId) {
                                stringResource(R.string.main_mod_launch_profile_selected_item, profileName)
                            } else {
                                profileName
                            }
                        )
                    },
                    trailingIcon = if (profile.id == DEFAULT_MOD_LAUNCH_PROFILE_ID) {
                        null
                    } else {
                        {
                            Row {
                                IconButton(
                                    onClick = {
                                        expanded = false
                                        renamingProfile = profile
                                    },
                                    enabled = enabled
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_edit),
                                        contentDescription = stringResource(
                                            R.string.main_mod_launch_profile_rename,
                                            profileName
                                        )
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        expanded = false
                                        if (selectionDirty && profile.id == activeProfileId) {
                                            confirmDeleteActive = true
                                        } else {
                                            onDeleteProfile(profile.id, false)
                                        }
                                    },
                                    enabled = enabled
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_delete),
                                        contentDescription = stringResource(
                                            R.string.main_mod_launch_profile_delete,
                                            profileName
                                        )
                                    )
                                }
                            }
                        }
                    },
                    enabled = enabled,
                    onClick = {
                        if (enabled) {
                            expanded = false
                            if (selectionDirty && profile.id != activeProfileId) {
                                confirmSwitchTo = profile.id
                            } else {
                                onSelectProfile(profile.id, false)
                            }
                        }
                    }
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.main_mod_launch_profile_add)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_add_circle),
                        contentDescription = null
                    )
                },
                onClick = {
                    if (enabled) {
                        expanded = false
                        creatingProfile = true
                    }
                },
                enabled = enabled
            )
        }
    }
    confirmSwitchTo?.let { targetId ->
        UnsavedModProfileDialog(
            message = R.string.main_mod_launch_profile_switch_guard,
            confirmLabel = R.string.main_mod_launch_profile_discard_and_switch,
            onDismiss = { confirmSwitchTo = null },
            onConfirm = { onSelectProfile(targetId, true) },
        )
    }
    if (confirmDeleteActive) {
        UnsavedModProfileDialog(
            message = R.string.main_mod_launch_profile_delete_guard,
            confirmLabel = R.string.main_mod_launch_profile_delete_confirm,
            onDismiss = { confirmDeleteActive = false },
            onConfirm = { onDeleteProfile(activeProfileId, true) },
        )
    }
    ProfileNameDialog(
        visible = creatingProfile,
        title = stringResource(R.string.main_mod_launch_profile_create_title),
        initialText = "",
        onDismiss = { creatingProfile = false },
        onConfirm = { name ->
            creatingProfile = false
            onAddProfile(name)
        }
    )
    renamingProfile?.let { profile ->
        ProfileNameDialog(
            visible = true,
            title = stringResource(R.string.main_mod_launch_profile_rename_title),
            initialText = profile.name,
            onDismiss = { renamingProfile = null },
            onConfirm = { name ->
                renamingProfile = null
                onRenameProfile(profile.id, name)
            }
        )
    }
}

@Composable
private fun UnsavedModProfileDialog(
    message: Int,
    confirmLabel: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        title = { Text(stringResource(R.string.main_mod_launch_profile_unsaved)) },
        text = { Text(stringResource(message)) },
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(stringResource(confirmLabel)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.main_folder_dialog_cancel)) }
        },
    )
}

@Composable
private fun ProfileNameDialog(
    visible: Boolean,
    title: String,
    initialText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    FolderNameDialog(
        visible = visible,
        title = title,
        initialText = initialText,
        label = stringResource(R.string.main_mod_launch_profile_name_hint),
        emptyError = stringResource(R.string.main_mod_launch_profile_name_empty),
        onDismiss = onDismiss,
        onConfirm = onConfirm
    )
}

@Composable
private fun ModLaunchProfile.displayName(): String {
    return if (id == DEFAULT_MOD_LAUNCH_PROFILE_ID) {
        stringResource(R.string.main_mod_launch_profile_default)
    } else {
        name
    }
}

@Composable
private fun StorageIssueCard(
    issue: MainScreenViewModel.StorageIssueUi,
    retryEnabled: Boolean,
    onRetry: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        tonalElevation = 0.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SlidingTextSwap(
                text = issue.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            SlidingTextSwap(
                text = issue.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            SlidingTextSwap(
                text = issue.recovery,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Button(
                onClick = onRetry,
                enabled = retryEnabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onErrorContainer,
                    contentColor = MaterialTheme.colorScheme.errorContainer
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(text = stringResource(R.string.main_storage_issue_retry))
            }
        }
    }
}

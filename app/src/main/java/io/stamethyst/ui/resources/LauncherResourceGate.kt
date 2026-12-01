package io.stamethyst.ui.resources

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.graphicsLayer
import io.stamethyst.ui.main.SlidingTextSwap
import io.stamethyst.ui.main.slidingTextStageKey
import io.stamethyst.ui.workshop.WorkshopDownloadMotion
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import io.stamethyst.ui.LauncherAlertDialog as AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stamethyst.R
import io.stamethyst.backend.resources.MirrorLatencySample
import io.stamethyst.backend.resources.MirrorLatencyTier
import io.stamethyst.backend.resources.MirrorProbeStatus
import io.stamethyst.backend.resources.ResourcePackMirrorLatencyProber
import io.stamethyst.backend.launch.StartupProgressCallback
import io.stamethyst.backend.launch.progressText
import io.stamethyst.backend.resources.ExternalResourcePackService
import io.stamethyst.backend.resources.ResourcePackDownloadMirrorSwitchController
import io.stamethyst.backend.resources.ResourcePackSlowDownloadMirrorSwitch
import io.stamethyst.backend.resources.ResourcePackStore
import io.stamethyst.backend.update.GithubMirrorFallback
import io.stamethyst.backend.update.LauncherUpdateService
import io.stamethyst.backend.update.UpdateMirrorManager
import io.stamethyst.backend.update.UpdateSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val QUARK_BROWSER_PACKAGE_NAME = "com.quark.browser"

@Composable
fun LauncherResourceGate(
    modifier: Modifier = Modifier,
    forceReinstall: Boolean = false,
    onResourcesReady: () -> Unit,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val applicationContext = context.applicationContext
    val coroutineScope = rememberCoroutineScope()
    val quarkDownloadUrl = stringResource(R.string.update_dialog_quark_download_url)
    val activeGenerationReady = remember(applicationContext) {
        ResourcePackStore.isQuickStartReady(applicationContext)
    }
    var gateState by remember {
        mutableStateOf<ResourceGateState>(
            if (activeGenerationReady && !forceReinstall) {
                ResourceGateState.Ready
            } else {
                ResourceGateState.Preparing(
                    percent = 0,
                    message = context.progressText(R.string.startup_progress_checking_external_resources)
                )
            }
        )
    }
    var selectedMirror by remember {
        mutableStateOf(UpdateMirrorManager.current(context))
    }
    val mirrorSwitchController = remember { ResourcePackDownloadMirrorSwitchController() }
    var slowDownloadSwitch by remember {
        mutableStateOf<ResourcePackSlowDownloadMirrorSwitch?>(null)
    }
    var retryNonce by remember { mutableIntStateOf(0) }
    var readyNotified by remember { mutableStateOf(false) }
    var resolvingFullRelease by remember { mutableStateOf(false) }

    LaunchedEffect(mirrorSwitchController) {
        val listener: (ResourcePackSlowDownloadMirrorSwitch?) -> Unit = { prompt ->
            coroutineScope.launch {
                slowDownloadSwitch = prompt
            }
        }
        mirrorSwitchController.addSlowDownloadListener(listener)
        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            mirrorSwitchController.removeSlowDownloadListener(listener)
        }
    }

    LaunchedEffect(retryNonce) {
        if (!forceReinstall && retryNonce == 0 && activeGenerationReady) {
            return@LaunchedEffect
        }
        mirrorSwitchController.clearSlowDownloadPrompt()
        slowDownloadSwitch = null
        readyNotified = false
        gateState = ResourceGateState.Preparing(
            percent = 0,
            message = context.progressText(R.string.startup_progress_checking_external_resources)
        )
        runCatching {
            withContext(Dispatchers.IO) {
                ExternalResourcePackService.ensureAvailable(
                    context = applicationContext,
                    progressCallback = StartupProgressCallback { percent, message ->
                        gateState = ResourceGateState.Preparing(
                            percent = percent.coerceIn(0, 100),
                            message = message
                        )
                    },
                    mirrorSwitchController = mirrorSwitchController,
                    forceReinstall = forceReinstall,
                )
            }
        }.fold(
            onSuccess = {
                mirrorSwitchController.clearSlowDownloadPrompt()
                gateState = ResourceGateState.Ready
            },
            onFailure = { error ->
                mirrorSwitchController.clearSlowDownloadPrompt()
                gateState = ResourceGateState.Failed(
                    summary = GithubMirrorFallback.summarize(error)
                        .ifBlank { error.javaClass.simpleName }
                )
            }
        )
    }

    val resourcesReady = gateState is ResourceGateState.Ready
    if (resourcesReady) {
        LaunchedEffect(Unit) {
            if (!readyNotified) {
                readyNotified = true
                onResourcesReady()
            }
        }
    }

    AnimatedContent(
        targetState = resourcesReady,
        modifier = modifier.fillMaxSize(),
        transitionSpec = {
            (fadeIn(
                animationSpec = tween(durationMillis = 220, delayMillis = 100)
            ) + scaleIn(
                initialScale = 0.98f,
                animationSpec = tween(durationMillis = 260, delayMillis = 100)
            )) togetherWith
                (fadeOut(animationSpec = tween(durationMillis = 160)) +
                    slideOutVertically(
                        targetOffsetY = { -it / 8 },
                        animationSpec = tween(durationMillis = 220)
                    )) using SizeTransform(clip = false)
        },
        label = "resource-gate-transition"
    ) { ready ->
        if (ready) {
            content()
        } else {
            ResourcePreparationScreen(
                state = gateState,
                selectedMirror = selectedMirror,
                availableMirrors = remember(context) { UpdateMirrorManager.selectableSources(context) },
                slowDownloadSwitch = slowDownloadSwitch,
                onMirrorSelected = { source ->
                    selectedMirror = source
                    UpdateMirrorManager.saveCurrent(context, source)
                    retryNonce++
                },
                onSlowDownloadMirrorSwitch = {
                    val prompt = slowDownloadSwitch
                    if (prompt != null) {
                        prompt.nextPreferredMirrorSource?.let { nextMirror ->
                            selectedMirror = nextMirror
                            UpdateMirrorManager.saveCurrent(context, nextMirror)
                        }
                        mirrorSwitchController.requestSwitchToNextMirror()
                    }
                },
                onRetry = { retryNonce++ },
                onOpenFullRelease = {
                    if (!resolvingFullRelease) {
                        resolvingFullRelease = true
                        coroutineScope.launch {
                            val downloadTarget = resolveLatestFullReleaseDownloadTarget(
                                context = applicationContext,
                                selectedMirror = selectedMirror
                            )
                            resolvingFullRelease = false
                            when (downloadTarget) {
                                is FullReleaseDownloadTarget.Github -> openExternalUrl(
                                    context,
                                    downloadTarget.url
                                )

                                FullReleaseDownloadTarget.Quark -> copyAndOpenQuarkDownload(
                                    context,
                                    quarkDownloadUrl
                                )
                            }
                        }
                    }
                },
                resolvingFullRelease = resolvingFullRelease,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun ResourcePreparationScreen(
    state: ResourceGateState,
    selectedMirror: UpdateSource,
    availableMirrors: List<UpdateSource>,
    slowDownloadSwitch: ResourcePackSlowDownloadMirrorSwitch?,
    onMirrorSelected: (UpdateSource) -> Unit,
    onSlowDownloadMirrorSwitch: () -> Unit,
    onRetry: () -> Unit,
    onOpenFullRelease: () -> Unit,
    resolvingFullRelease: Boolean,
    modifier: Modifier = Modifier,
) {
    val preparing = state as? ResourceGateState.Preparing
    val failed = state as? ResourceGateState.Failed

    Surface(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 520.dp)
                        .verticalScroll(rememberScrollState())
                        .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ResourcePreparationContent(
                        title = stringResource(R.string.resource_gate_title),
                        progress = preparing?.percent,
                        message = preparing?.message.orEmpty(),
                        failure = failed?.summary,
                        selectedMirror = selectedMirror,
                        availableMirrors = availableMirrors,
                        slowDownloadSwitch = slowDownloadSwitch,
                        onMirrorSelected = onMirrorSelected,
                        onSlowDownloadMirrorSwitch = onSlowDownloadMirrorSwitch,
                        onRetry = onRetry,
                    )
                    AnimatedVisibility(
                        visible = failed != null,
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
                        label = "resourceGateFallbackVisibility",
                    ) {
                        Text(
                            text = stringResource(R.string.resource_gate_full_release_fallback),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Text(
                text = stringResource(R.string.resource_gate_full_release_quick_download),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .padding(top = 12.dp)
                    .clickable(onClick = onOpenFullRelease)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }

    if (resolvingFullRelease) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.resource_gate_fetching_latest_full_release)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = stringResource(R.string.resource_gate_fetching_latest_full_release_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {}
        )
    }
}

/** Shared resource.zip / Web dependency preparation UI; callers own download state and events. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResourcePreparationContent(
    title: String,
    progress: Int?,
    message: String,
    failure: String?,
    selectedMirror: UpdateSource,
    availableMirrors: List<UpdateSource>,
    slowDownloadSwitch: ResourcePackSlowDownloadMirrorSwitch?,
    onMirrorSelected: (UpdateSource) -> Unit,
    onSlowDownloadMirrorSwitch: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val probeScope = rememberCoroutineScope()
    val probeSamples = remember(availableMirrors) {
        mutableStateMapOf<UpdateSource, MirrorLatencySample>()
    }
    var probeNonce by remember { mutableIntStateOf(0) }
    var isProbing by remember { mutableStateOf(false) }

    LaunchedEffect(availableMirrors, probeNonce) {
        if (availableMirrors.size <= 1) {
            probeSamples.clear()
            isProbing = false
            return@LaunchedEffect
        }
        isProbing = true
        availableMirrors.forEach { source ->
            probeSamples[source] = MirrorLatencySample(
                source = source,
                status = MirrorProbeStatus.PROBING,
            )
        }
        try {
            ResourcePackMirrorLatencyProber.probeAll(
                context = context,
                sources = availableMirrors,
                onResult = { sample ->
                    probeScope.launch(Dispatchers.Main.immediate) {
                        probeSamples[sample.source] = sample
                    }
                },
            )
        } finally {
            isProbing = false
        }
    }

    val sampleSnapshot = probeSamples.toMap()
    val recommendedFasterMirror = remember(selectedMirror, sampleSnapshot) {
        ResourcePackMirrorLatencyProber.findRecommendedFasterMirror(selectedMirror, sampleSnapshot)
    }

    var lastKnownProgress by remember { mutableIntStateOf(progress ?: 0) }
    var lastKnownMessage by remember { mutableStateOf(message) }
    var lastKnownFailure by remember { mutableStateOf(failure.orEmpty()) }
    SideEffect {
        if (progress != null) {
            lastKnownProgress = progress
        }
        if (message.isNotEmpty()) {
            lastKnownMessage = message
        }
        if (!failure.isNullOrEmpty()) {
            lastKnownFailure = failure
        }
    }
    val displayProgress = progress ?: lastKnownProgress
    val displayMessage = message.ifEmpty { lastKnownMessage }
    val displayFailure = failure ?: lastKnownFailure

    Column(
        modifier = modifier.animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        AnimatedVisibility(
            visible = progress != null,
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
            label = "resourceGateProgressSectionVisibility",
        ) {
            val isIndeterminate = displayProgress < 0
            val percent = displayProgress.coerceIn(0, 100)
            val animatedProgress by animateFloatAsState(
                targetValue = percent / 100f,
                animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
                label = "resource-gate-progress",
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AnimatedContent(
                    targetState = isIndeterminate,
                    transitionSpec = {
                        fadeIn(tween(200, easing = FastOutSlowInEasing)) togetherWith
                            fadeOut(tween(140, easing = FastOutSlowInEasing))
                    },
                    label = "resourceGateProgressBarMode",
                ) { indeterminate ->
                    if (indeterminate) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                AnimatedVisibility(
                    visible = !isIndeterminate,
                    enter = fadeIn(tween(180)) + expandVertically(expandFrom = Alignment.Top),
                    exit = fadeOut(tween(140)) + shrinkVertically(shrinkTowards = Alignment.Top),
                    label = "resourceGatePercentLabelVisibility",
                ) {
                    Text(
                        stringResource(R.string.resource_gate_progress_percent, percent),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                SlidingTextSwap(
                    text = displayMessage,
                    transitionKey = slidingTextStageKey(displayMessage),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        if (availableMirrors.size > 1) {
            MirrorLatencyCapsuleSection(
                selectedMirror = selectedMirror,
                availableMirrors = availableMirrors,
                samples = sampleSnapshot,
                isProbing = isProbing,
                recommendedFasterMirror = recommendedFasterMirror,
                slowDownloadSwitch = slowDownloadSwitch,
                onSelectMirror = { source ->
                    if (source != selectedMirror) {
                        onMirrorSelected(source)
                    }
                },
                onSlowDownloadMirrorSwitch = onSlowDownloadMirrorSwitch,
                onRetest = {
                    if (!isProbing) {
                        probeNonce++
                    }
                },
            )
        } else {
            MirrorSelectionRow(
                selectedMirror = selectedMirror,
                enabled = false,
                onClick = {},
            )
        }
        AnimatedVisibility(
            visible = failure != null,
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
            label = "resourceGateFailureSectionVisibility",
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.resource_gate_retry))
                }
                Text(
                    stringResource(R.string.resource_gate_failure_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                SelectionContainer {
                    Text(
                        displayFailure,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MirrorLatencyCapsuleSection(
    selectedMirror: UpdateSource,
    availableMirrors: List<UpdateSource>,
    samples: Map<UpdateSource, MirrorLatencySample>,
    isProbing: Boolean,
    recommendedFasterMirror: MirrorLatencySample?,
    slowDownloadSwitch: ResourcePackSlowDownloadMirrorSwitch?,
    onSelectMirror: (UpdateSource) -> Unit,
    onSlowDownloadMirrorSwitch: () -> Unit,
    onRetest: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = scheme.surfaceContainerLow,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.resource_gate_mirror_probe_title),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                )
                TextButton(
                    onClick = onRetest,
                    enabled = !isProbing,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    AnimatedVisibility(
                        visible = isProbing,
                        enter = fadeIn(tween(180)) + expandHorizontally(expandFrom = Alignment.Start),
                        exit = fadeOut(tween(140)) + shrinkHorizontally(shrinkTowards = Alignment.Start),
                        label = "mirrorRetestSpinnerVisibility",
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                    }
                    AnimatedContent(
                        targetState = isProbing,
                        transitionSpec = {
                            fadeIn(tween(180, easing = FastOutSlowInEasing)) togetherWith
                                fadeOut(tween(120, easing = FastOutSlowInEasing)) using
                                SizeTransform(clip = false)
                        },
                        label = "mirrorRetestButtonLabel",
                    ) { probingNow ->
                        Text(
                            text = stringResource(
                                if (probingNow) {
                                    R.string.resource_gate_mirror_probe_testing
                                } else {
                                    R.string.resource_gate_mirror_probe_retest
                                },
                            ),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                availableMirrors.forEach { source ->
                    MirrorLatencyCapsule(
                        source = source,
                        sample = samples[source],
                        selected = source == selectedMirror,
                        onClick = { onSelectMirror(source) },
                    )
                }
            }

            val showSlowBanner = slowDownloadSwitch != null
            val showFasterBanner = !showSlowBanner && recommendedFasterMirror != null
            val currentBannerText = when {
                showSlowBanner -> stringResource(R.string.resource_gate_slow_download_switch_mirror)
                recommendedFasterMirror?.latencyMs != null -> stringResource(
                    R.string.resource_gate_mirror_probe_recommend_banner,
                    recommendedFasterMirror.source.displayName,
                    recommendedFasterMirror.latencyMs,
                )
                else -> ""
            }
            var lastBannerText by remember { mutableStateOf(currentBannerText) }
            SideEffect {
                if (currentBannerText.isNotEmpty()) {
                    lastBannerText = currentBannerText
                }
            }
            AnimatedVisibility(
                visible = showSlowBanner || showFasterBanner,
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
                label = "mirrorFastestSwitchBanner",
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.45f),
                    border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SlidingTextSwap(
                            text = currentBannerText.ifEmpty { lastBannerText },
                            transitionKey = if (showSlowBanner) "slow" else "faster",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = scheme.onSurface,
                        )
                        FilledTonalButton(
                            onClick = {
                                if (showSlowBanner) {
                                    val fastestTarget = recommendedFasterMirror?.source
                                    if (fastestTarget != null && fastestTarget != selectedMirror) {
                                        onSelectMirror(fastestTarget)
                                    } else {
                                        onSlowDownloadMirrorSwitch()
                                    }
                                } else if (recommendedFasterMirror != null) {
                                    onSelectMirror(recommendedFasterMirror.source)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.resource_gate_mirror_probe_switch_fastest),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MirrorLatencyCapsule(
    source: UpdateSource,
    sample: MirrorLatencySample?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val probing = sample == null || sample.status == MirrorProbeStatus.PROBING
    val tier = ResourcePackMirrorLatencyProber.classifyTier(sample)
    val dotTargetColor = when {
        probing -> scheme.outline
        tier == MirrorLatencyTier.FAST -> if (isDark) Color(0xFF4ADE80) else Color(0xFF16A34A)
        tier == MirrorLatencyTier.MEDIUM -> if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
        else -> scheme.error
    }
    val dotColor by animateColorAsState(
        targetValue = dotTargetColor,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "mirrorCapsuleDotColor",
    )
    val probingDotAlpha = if (probing) {
        val pulseTransition = rememberInfiniteTransition(label = "mirrorCapsuleDotPulse")
        pulseTransition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 760, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "mirrorCapsuleDotPulseAlpha",
        ).value
    } else {
        1f
    }
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.65f)
        } else {
            scheme.surfaceContainerHigh
        },
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "mirrorCapsuleContainerColor",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.6f),
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "mirrorCapsuleBorderColor",
    )
    val borderWidth by animateDpAsState(
        targetValue = if (selected) 1.5.dp else 1.dp,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "mirrorCapsuleBorderWidth",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "mirrorCapsuleLabelColor",
    )
    val latencyColor by animateColorAsState(
        targetValue = when {
            probing -> scheme.onSurfaceVariant
            tier == MirrorLatencyTier.UNAVAILABLE -> scheme.error
            else -> dotColor
        },
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "mirrorCapsuleLatencyColor",
    )
    val latencyText = when {
        probing -> "…"
        sample?.latencyMs != null -> stringResource(R.string.resource_gate_mirror_probe_latency_ms, sample.latencyMs)
        else -> stringResource(R.string.resource_gate_mirror_probe_timeout)
    }

    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Row(
            modifier = Modifier
                .animateContentSize(animationSpec = WorkshopDownloadMotion.cardSizeSpring)
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .graphicsLayer { alpha = probingDotAlpha }
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = source.displayName,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            AnimatedContent(
                targetState = latencyText,
                transitionSpec = {
                    fadeIn(tween(180, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(120, easing = FastOutSlowInEasing)) using
                        SizeTransform(clip = false)
                },
                label = "mirrorCapsuleLatencyText",
            ) { displayLatency ->
                Text(
                    text = displayLatency,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = latencyColor,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MirrorSelectionRow(
    selectedMirror: UpdateSource,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
//        Text(
//            text = stringResource(R.string.resource_gate_mirror_title),
//            style = MaterialTheme.typography.labelLarge
//        )
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = selectedMirror.displayName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = stringResource(R.string.resource_gate_mirror_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private sealed interface ResourceGateState {
    data class Preparing(
        val percent: Int,
        val message: String
    ) : ResourceGateState

    data object Ready : ResourceGateState

    data class Failed(
        val summary: String
    ) : ResourceGateState
}

private sealed interface FullReleaseDownloadTarget {
    data class Github(val url: String) : FullReleaseDownloadTarget
    data object Quark : FullReleaseDownloadTarget
}

private suspend fun resolveLatestFullReleaseDownloadTarget(
    context: Context,
    selectedMirror: UpdateSource,
): FullReleaseDownloadTarget {
    return withContext(Dispatchers.IO) {
        runCatching<FullReleaseDownloadTarget> {
            val latestFullRelease = LauncherUpdateService.fetchLatestFullRelease(
                context = context,
                preferredUserSource = selectedMirror
            )
            FullReleaseDownloadTarget.Github(selectedMirror.buildUrl(latestFullRelease.assetDownloadUrl))
        }.getOrDefault(FullReleaseDownloadTarget.Quark)
    }
}

private fun copyAndOpenQuarkDownload(context: Context, url: String) {
    copyToClipboard(context, "quark-download-url", url)
    val quarkIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .setPackage(QUARK_BROWSER_PACKAGE_NAME)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (!tryStartActivity(context, quarkIntent)) {
        openExternalUrl(context, url)
    }
}

private fun openExternalUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    tryStartActivity(context, intent)
}

private fun tryStartActivity(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
} catch (_: IllegalArgumentException) {
    false
}

private fun copyToClipboard(context: Context, label: String, value: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
}

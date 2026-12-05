package io.stamethyst.ui.settings.core

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.stamethyst.R
import io.stamethyst.config.PerformanceMetric
import io.stamethyst.config.PerformanceOverlayOffset
import io.stamethyst.config.PerformanceOverlayPosition
import io.stamethyst.config.PerformanceOverlayPreset
import io.stamethyst.config.PerformanceOverlaySettings
import io.stamethyst.config.capturePerformanceOverlayPercent
import io.stamethyst.config.resolvePerformanceOverlayOffset
import io.stamethyst.config.resolvePerformanceOverlayPercent
import io.stamethyst.navigation.currentNavigator
import io.stamethyst.performance.PerformanceOverlaySnapshot
import io.stamethyst.performance.PerformanceOverlayView
import io.stamethyst.ui.settings.common.SettingsChoiceDialogItem
import io.stamethyst.ui.settings.common.SettingsChoiceSpec
import io.stamethyst.ui.settings.common.SettingsDiscreteSlider
import io.stamethyst.ui.settings.common.SettingsGroup
import io.stamethyst.ui.settings.common.SettingsGroupHeader
import io.stamethyst.ui.settings.common.SettingsLauncherIcons
import io.stamethyst.ui.settings.common.SettingsRouteScaffold
import io.stamethyst.ui.settings.common.SettingsRouteSpec
import io.stamethyst.ui.settings.common.SettingsSwitchItem
import io.stamethyst.ui.settings.common.SettingsSwitchSpec
import io.stamethyst.ui.settings.common.settingsGroupBorderColor
import kotlin.math.roundToInt

@Composable
fun LauncherSettingsPerformanceOverlayScreen(
    viewModel: SettingsScreenViewModel,
    modifier: Modifier = Modifier,
) {
    val activity = requireNotNull(LocalActivity.current)
    val navigator = currentNavigator
    LaunchedEffect(activity) { viewModel.bind(activity) }
    SettingsPerformanceOverlayScreenContent(
        uiState = viewModel.uiState,
        modifier = modifier,
        onGoBack = navigator::goBack,
        onEnabledChanged = { viewModel.onGamePerformanceOverlayChanged(activity, it) },
        onSettingsChanged = { viewModel.onPerformanceOverlaySettingsChanged(activity, it) },
    )
}

@Composable
internal fun SettingsPerformanceOverlayScreenContent(
    uiState: SettingsScreenViewModel.UiState,
    modifier: Modifier = Modifier,
    onGoBack: () -> Unit = {},
    onEnabledChanged: (Boolean) -> Unit = {},
    onSettingsChanged: (PerformanceOverlaySettings) -> Unit = {},
) {
    var draft by remember(uiState.performanceOverlaySettings) { mutableStateOf(uiState.performanceOverlaySettings) }
    var unavailable by rememberSaveable { mutableStateOf(false) }
    val enabled = !uiState.busy && uiState.showGamePerformanceOverlay
    fun save(settings: PerformanceOverlaySettings) {
        draft = settings.normalized()
        onSettingsChanged(draft)
    }
    SettingsRouteScaffold(
        modifier = modifier,
        uiState = uiState,
        spec = SettingsRouteSpec(R.string.settings_performance_overlay_enabled,
            R.string.performance_overlay_entry_desc, R.drawable.ic_speed),
        onGoBack = onGoBack,
    ) {
        item {
            val containerSizeRef = remember { PreviewSizeRef() }
            val hudSizeRef = remember { PreviewSizeRef() }
            var dragging by remember { mutableStateOf(false) }
            var dragX by remember { mutableFloatStateOf(0f) }
            var dragY by remember { mutableFloatStateOf(0f) }
            val latestDraft by rememberUpdatedState(draft)
            val latestSave by rememberUpdatedState<(PerformanceOverlaySettings) -> Unit> { save(it) }
            val grabSlopPx = with(LocalDensity.current) { 16.dp.toPx() }
            Column {
                SettingsGroupHeader(title = stringResource(R.string.performance_overlay_preview))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xff151a1b))
                        .border(BorderStroke(1.dp, settingsGroupBorderColor()), RoundedCornerShape(20.dp))
                        .testTag("performance_overlay_preview_screen")
                        .onSizeChanged { containerSizeRef.value = it }
                        .drawBehind {
                            if (uiState.showGamePerformanceOverlay) {
                                val guideColor = Color.White.copy(alpha = if (dragging) 0.22f else 0.08f)
                                val stroke = 1.dp.toPx()
                                drawLine(
                                    color = guideColor,
                                    start = Offset(size.width / 2f, 0f),
                                    end = Offset(size.width / 2f, size.height),
                                    strokeWidth = stroke,
                                )
                                drawLine(
                                    color = guideColor,
                                    start = Offset(0f, size.height / 2f),
                                    end = Offset(size.width, size.height / 2f),
                                    strokeWidth = stroke,
                                )
                            }
                        }
                        .pointerInput(enabled) {
                            if (!enabled) return@pointerInput
                            var activeDraft = latestDraft
                            var dragMoved = false
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    val cSize = containerSizeRef.value
                                    val hSize = hudSizeRef.value
                                    if (cSize.width <= 0 || cSize.height <= 0 || hSize.width <= 0 || hSize.height <= 0) {
                                        return@detectDragGestures
                                    }
                                    activeDraft = latestDraft
                                    dragMoved = false
                                    val maxX = (cSize.width - hSize.width).coerceAtLeast(0).toFloat()
                                    val maxY = (cSize.height - hSize.height).coerceAtLeast(0).toFloat()
                                    val current = resolvePerformanceOverlayOffset(
                                        settings = activeDraft,
                                        containerWidth = cSize.width,
                                        containerHeight = cSize.height,
                                        overlayWidth = hSize.width,
                                        overlayHeight = hSize.height,
                                    )
                                    val hitHud = startOffset.x in (current.x - grabSlopPx)..(current.x + hSize.width + grabSlopPx) &&
                                        startOffset.y in (current.y - grabSlopPx)..(current.y + hSize.height + grabSlopPx)
                                    dragX = if (hitHud) {
                                        current.x.toFloat()
                                    } else {
                                        (startOffset.x - hSize.width / 2f).coerceIn(0f, maxX)
                                    }
                                    dragY = if (hitHud) {
                                        current.y.toFloat()
                                    } else {
                                        (startOffset.y - hSize.height / 2f).coerceIn(0f, maxY)
                                    }
                                    dragging = true
                                    if (!hitHud) {
                                        val (xPercent, yPercent) = capturePerformanceOverlayPercent(
                                            x = dragX,
                                            y = dragY,
                                            containerWidth = cSize.width,
                                            containerHeight = cSize.height,
                                            overlayWidth = hSize.width,
                                            overlayHeight = hSize.height,
                                            fallbackXPercent = activeDraft.customXPercent,
                                            fallbackYPercent = activeDraft.customYPercent,
                                        )
                                        activeDraft = activeDraft.copy(
                                            position = PerformanceOverlayPosition.CUSTOM,
                                            customXPercent = xPercent,
                                            customYPercent = yPercent,
                                        )
                                        draft = activeDraft
                                        dragMoved = true
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    if (!dragging) return@detectDragGestures
                                    change.consume()
                                    val cSize = containerSizeRef.value
                                    val hSize = hudSizeRef.value
                                    if (cSize.width <= 0 || cSize.height <= 0 || hSize.width <= 0 || hSize.height <= 0) {
                                        return@detectDragGestures
                                    }
                                    val maxX = (cSize.width - hSize.width).coerceAtLeast(0).toFloat()
                                    val maxY = (cSize.height - hSize.height).coerceAtLeast(0).toFloat()
                                    dragX = (dragX + dragAmount.x).coerceIn(0f, maxX)
                                    dragY = (dragY + dragAmount.y).coerceIn(0f, maxY)
                                    val (xPercent, yPercent) = capturePerformanceOverlayPercent(
                                        x = dragX,
                                        y = dragY,
                                        containerWidth = cSize.width,
                                        containerHeight = cSize.height,
                                        overlayWidth = hSize.width,
                                        overlayHeight = hSize.height,
                                        fallbackXPercent = activeDraft.customXPercent,
                                        fallbackYPercent = activeDraft.customYPercent,
                                    )
                                    activeDraft = activeDraft.copy(
                                        position = PerformanceOverlayPosition.CUSTOM,
                                        customXPercent = xPercent,
                                        customYPercent = yPercent,
                                    )
                                    draft = activeDraft
                                    dragMoved = true
                                },
                                onDragEnd = {
                                    if (dragging) {
                                        dragging = false
                                        if (dragMoved) {
                                            latestSave(activeDraft)
                                        }
                                    }
                                },
                                onDragCancel = {
                                    if (dragging) {
                                        dragging = false
                                        if (dragMoved) {
                                            latestSave(activeDraft)
                                        }
                                    }
                                },
                            )
                        }
                ) {
                    if (uiState.showGamePerformanceOverlay) {
                        Layout(
                            content = {
                                AndroidView(
                                    factory = { PerformanceOverlayView(it) },
                                    update = { it.configure(draft, overlayPreviewSnapshot(unavailable)) },
                                    modifier = Modifier
                                        .wrapContentSize()
                                        .onSizeChanged { hudSizeRef.value = it }
                                        .testTag("performance_overlay_preview_hud"),
                                )
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) { measurables, constraints ->
                            val hudPlaceable = measurables[0].measure(
                                constraints.copy(minWidth = 0, minHeight = 0)
                            )
                            val width = constraints.maxWidth
                            val height = constraints.maxHeight
                            val offset = if (dragging) {
                                val maxX = (width - hudPlaceable.width).coerceAtLeast(0)
                                val maxY = (height - hudPlaceable.height).coerceAtLeast(0)
                                PerformanceOverlayOffset(
                                    x = dragX.roundToInt().coerceIn(0, maxX),
                                    y = dragY.roundToInt().coerceIn(0, maxY),
                                )
                            } else {
                                resolvePerformanceOverlayOffset(
                                    settings = draft,
                                    containerWidth = width,
                                    containerHeight = height,
                                    overlayWidth = hudPlaceable.width,
                                    overlayHeight = hudPlaceable.height,
                                )
                            }
                            layout(width, height) {
                                hudPlaceable.place(offset.x, offset.y)
                            }
                        }
                    } else {
                        Text(
                            stringResource(R.string.settings_performance_overlay_disabled),
                            Modifier.align(Alignment.Center),
                            color = Color.LightGray,
                        )
                    }
                }
                if (uiState.showGamePerformanceOverlay) {
                    Text(
                        text = stringResource(R.string.performance_overlay_preview_drag_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp, top = 6.dp, end = 12.dp),
                    )
                }
            }
        }
        item {
            SettingsGroup(
                title = stringResource(R.string.settings_performance_overlay_enabled),
                dividerStartIndent = 50.dp,
            ) {
                item {
                    SettingsSwitchItem(SettingsSwitchSpec(
                        checked = uiState.showGamePerformanceOverlay, enabled = !uiState.busy,
                        title = stringResource(R.string.performance_overlay_enable),
                        leadingIcon = SettingsLauncherIcons.Gauge,
                        onCheckedChange = onEnabledChanged,
                    ))
                }
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(
                                imageVector = SettingsLauncherIcons.Activity,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.38f),
                                modifier = Modifier.size(20.dp),
                            )
                            Text(stringResource(R.string.performance_overlay_information), style = MaterialTheme.typography.bodyLarge)
                        }
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            PerformanceOverlayPreset.entries.forEachIndexed { index, preset ->
                                SegmentedButton(
                                    selected = draft.preset == preset,
                                    onClick = { save(draft.copy(metrics = preset.metrics)) },
                                    enabled = enabled,
                                    shape = SegmentedButtonDefaults.itemShape(index, PerformanceOverlayPreset.entries.size),
                                    icon = {},
                                    label = { Text(stringResource(preset.titleResId), style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                    modifier = Modifier.testTag("performance_overlay_preset_${preset.name}"),
                                )
                            }
                        }
                        var expanded by rememberSaveable { mutableStateOf(false) }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = { expanded = !expanded },
                                enabled = enabled,
                                modifier = Modifier.testTag("performance_overlay_custom"),
                            ) {
                                Text(stringResource(R.string.performance_overlay_custom, draft.metrics.size))
                            }
                        }
                        if (expanded) {
                            val groups = listOf(
                                R.string.performance_overlay_group_fps to listOf(PerformanceMetric.FPS, PerformanceMetric.EXTREMA, PerformanceMetric.GRAPH),
                                R.string.performance_overlay_group_device to listOf(
                                    PerformanceMetric.CPU, PerformanceMetric.FREQUENCY,
                                    PerformanceMetric.CORES, PerformanceMetric.GPU, PerformanceMetric.TEMPERATURE, PerformanceMetric.RAM,
                                ),
                                R.string.performance_overlay_group_extra to listOf(
                                    PerformanceMetric.JVM, PerformanceMetric.MEMORY,
                                    PerformanceMetric.GPU_MEMORY, PerformanceMetric.GC, PerformanceMetric.RENDERER,
                                ),
                            )
                            groups.forEach { (title, metrics) ->
                                Text(stringResource(title), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                metrics.chunked(2).forEach { pair ->
                                    Row(Modifier.fillMaxWidth()) {
                                        pair.forEach { metric ->
                                            val selected = metric in draft.metrics
                                            Row(
                                                Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                                                    .testTag("performance_overlay_metric_${metric.key}")
                                                    .toggleable(
                                                        selected,
                                                        enabled = enabled && (!selected || draft.metrics.size > 1),
                                                        role = Role.Checkbox,
                                                        onValueChange = { save(draft.withMetric(metric, it)) },
                                                    ),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    stringResource(metric.titleResId),
                                                    Modifier.weight(1f).padding(end = 6.dp),
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                                Checkbox(
                                                    checked = selected,
                                                    onCheckedChange = null,
                                                    enabled = enabled && (!selected || draft.metrics.size > 1),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    val positionValueText = if (draft.position == PerformanceOverlayPosition.CUSTOM) {
                        stringResource(
                            R.string.performance_overlay_position_custom_value,
                            draft.customXPercent,
                            draft.customYPercent,
                        )
                    } else {
                        stringResource(draft.position.titleResId)
                    }
                    SettingsChoiceDialogItem(SettingsChoiceSpec(
                        title = stringResource(R.string.performance_overlay_position),
                        valueText = positionValueText, enabled = enabled,
                        selectedValue = draft.position, options = PerformanceOverlayPosition.entries,
                        optionLabel = { stringResource(it.titleResId) },
                        leadingIcon = SettingsLauncherIcons.BootOverlayStyle,
                        onOptionSelected = { selected ->
                            if (selected == PerformanceOverlayPosition.CUSTOM &&
                                draft.position != PerformanceOverlayPosition.CUSTOM &&
                                draft.customXPercent == PerformanceOverlaySettings.DEFAULT_CUSTOM_X_PERCENT &&
                                draft.customYPercent == PerformanceOverlaySettings.DEFAULT_CUSTOM_Y_PERCENT
                            ) {
                                val (x, y) = resolvePerformanceOverlayPercent(draft)
                                save(draft.copy(position = selected, customXPercent = x, customYPercent = y))
                            } else {
                                save(draft.copy(position = selected))
                            }
                        },
                    ))
                }
                if (draft.position == PerformanceOverlayPosition.CUSTOM) {
                    item {
                        OverlaySlider(
                            title = R.string.performance_overlay_custom_x,
                            value = draft.customXPercent,
                            range = 0..100,
                            enabled = enabled,
                            valueSuffix = "%",
                            leadingIcon = SettingsLauncherIcons.MoveHorizontal,
                            onChange = { draft = draft.copy(customXPercent = it) },
                            onFinished = { save(draft) },
                        )
                    }
                    item {
                        OverlaySlider(
                            title = R.string.performance_overlay_custom_y,
                            value = draft.customYPercent,
                            range = 0..100,
                            enabled = enabled,
                            valueSuffix = "%",
                            leadingIcon = SettingsLauncherIcons.MoveVertical,
                            onChange = { draft = draft.copy(customYPercent = it) },
                            onFinished = { save(draft) },
                        )
                    }
                }
                item {
                    OverlaySlider(R.string.performance_overlay_text_size, draft.textSizeSp, 10..22, enabled, " sp",
                        leadingIcon = SettingsLauncherIcons.Type,
                        onChange = { draft = draft.copy(textSizeSp = it) }, onFinished = { save(draft) })
                }
                item {
                    OverlaySlider(R.string.performance_overlay_opacity, draft.backgroundOpacity, 0..100, enabled, "%",
                        leadingIcon = SettingsLauncherIcons.Opacity,
                        onChange = { draft = draft.copy(backgroundOpacity = it) }, onFinished = { save(draft) })
                }
                item {
                    OverlaySlider(R.string.performance_overlay_saturation, draft.saturation, 0..100, enabled, "%",
                        leadingIcon = SettingsLauncherIcons.ThemeColor,
                        onChange = { draft = draft.copy(saturation = it) }, onFinished = { save(draft) })
                }
                item {
                    SettingsSwitchItem(SettingsSwitchSpec(
                        checked = unavailable, enabled = enabled,
                        title = stringResource(R.string.performance_overlay_unavailable_preview),
                        leadingIcon = SettingsLauncherIcons.EyeOff,
                        onCheckedChange = { unavailable = it },
                    ))
                }
                item {
                    Text(
                        stringResource(R.string.performance_overlay_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun OverlaySlider(
    title: Int,
    value: Int,
    range: IntRange,
    enabled: Boolean,
    valueSuffix: String = "",
    leadingIcon: ImageVector,
    onChange: (Int) -> Unit,
    onFinished: () -> Unit,
) {
    val contentAlpha = if (enabled) 1f else 0.38f
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                modifier = Modifier.size(20.dp),
            )
            Text(
                stringResource(title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                modifier = Modifier.weight(1f),
            )
            Text(
                "$value$valueSuffix",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.primary.copy(alpha = contentAlpha),
            )
        }
        Box(modifier = Modifier.fillMaxWidth().padding(start = 34.dp)) {
            SettingsDiscreteSlider(
                value = value.toFloat(),
                onValueChange = { onChange(it.roundToInt()) },
                onValueChangeFinished = onFinished,
                valueRange = range.first.toFloat()..range.last.toFloat(),
                steps = range.last - range.first - 1,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().testTag("performance_overlay_slider_$title"),
            )
        }
    }
}

private class PreviewSizeRef(var value: IntSize = IntSize.Zero)

private fun overlayPreviewSnapshot(unavailable: Boolean) = PerformanceOverlaySnapshot(
    fps = 90f, minFps = 84f, maxFps = 96f, fpsHistory = List(40) { 88f + (it % 4) },
    cpuPercent = if (unavailable) null else 34f, peakCpuPercent = if (unavailable) null else 92f,
    cpuFrequencyGhz = if (unavailable) null else 2.14f, peakCpuFrequencyGhz = if (unavailable) null else 3.2f,
    corePercentages = if (unavailable) emptyList() else listOf(32f, 27f, 50f, 20f, 95f, 52f, 64f, 43f),
    gpuPercent = if (unavailable) null else 82f, gpuTemperatureC = if (unavailable) null else 59f,
    ramUsedBytes = 6657199308, ramTotalBytes = 12884901888,
    heapUsedBytes = 536870912, heapMaxBytes = 2147483648, rssBytes = 1503238553,
    gpuEstimatedBytes = 457179136, gcPerMinute = 2, renderer = "MobileGlues",
)

internal val PerformanceOverlayPreset.titleResId get() = when (this) {
    PerformanceOverlayPreset.FPS -> R.string.performance_overlay_preset_fps
    PerformanceOverlayPreset.DETAIL -> R.string.performance_overlay_preset_detail
    PerformanceOverlayPreset.HARDWARE -> R.string.performance_overlay_preset_hardware
    PerformanceOverlayPreset.FULL -> R.string.performance_overlay_preset_full
}

internal val PerformanceOverlayPosition.titleResId get() = when (this) {
    PerformanceOverlayPosition.TOP_LEFT -> R.string.performance_overlay_top_left
    PerformanceOverlayPosition.TOP_RIGHT -> R.string.performance_overlay_top_right
    PerformanceOverlayPosition.BOTTOM_LEFT -> R.string.performance_overlay_bottom_left
    PerformanceOverlayPosition.BOTTOM_RIGHT -> R.string.performance_overlay_bottom_right
    PerformanceOverlayPosition.CUSTOM -> R.string.performance_overlay_custom_position
}

internal val PerformanceMetric.titleResId get() = when (this) {
    PerformanceMetric.FPS -> R.string.performance_overlay_metric_fps
    PerformanceMetric.EXTREMA -> R.string.performance_overlay_metric_extrema
    PerformanceMetric.GRAPH -> R.string.performance_overlay_metric_graph
    PerformanceMetric.CPU -> R.string.performance_overlay_metric_cpu
    PerformanceMetric.FREQUENCY -> R.string.performance_overlay_metric_frequency
    PerformanceMetric.CORES -> R.string.performance_overlay_metric_cores
    PerformanceMetric.GPU -> R.string.performance_overlay_metric_gpu
    PerformanceMetric.TEMPERATURE -> R.string.performance_overlay_metric_temperature
    PerformanceMetric.RAM -> R.string.performance_overlay_metric_ram
    PerformanceMetric.JVM -> R.string.performance_overlay_metric_jvm
    PerformanceMetric.MEMORY -> R.string.performance_overlay_metric_memory
    PerformanceMetric.GPU_MEMORY -> R.string.performance_overlay_metric_gpu_memory
    PerformanceMetric.GC -> R.string.performance_overlay_metric_gc
    PerformanceMetric.RENDERER -> R.string.performance_overlay_metric_renderer
}

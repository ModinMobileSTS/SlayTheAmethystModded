package io.stamethyst.ui.workshop

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Detail loading never hides the action; only an explicit click starts download preparation. */
@Composable
internal fun WorkshopDetailDownloadActionButton(
    state: WorkshopModDownloadState,
    preparing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    onOpenDownloadCenter: (() -> Unit)? = null,
) {
    WorkshopDownloadActionButton(
        state = state,
        onClick = onClick,
        modifier = modifier,
        preparing = preparing,
        progress = progress,
        onOpenDownloadCenter = onOpenDownloadCenter,
    )
}

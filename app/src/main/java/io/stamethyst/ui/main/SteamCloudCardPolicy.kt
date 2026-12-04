package io.stamethyst.ui.main

import io.stamethyst.ui.main.MainScreenViewModel.SteamCloudIndicatorState
import io.stamethyst.ui.main.MainScreenViewModel.SteamCloudIndicatorUi
import io.stamethyst.backend.steamcloud.SteamCloudSyncPhase

/** A clean return is a new snapshot requirement, even when this Activity is busy or attaching. */
internal fun shouldRequestSteamCloudCheck(returnedLaunch: Long?, busy: Boolean, inFlight: Boolean) =
    returnedLaunch != null || (!busy && !inFlight)

internal fun steamCloudFailureState(cancelled: Boolean, requiresResolution: Boolean): SteamCloudIndicatorState = when {
    cancelled -> SteamCloudIndicatorState.CANCELLED
    requiresResolution -> SteamCloudIndicatorState.RECOVERY_REQUIRED
    else -> SteamCloudIndicatorState.CONNECTION_FAILED
}

internal fun steamCloudCardAvailability(current: SteamCloudIndicatorUi, disabled: Boolean,
    cloudMode: Boolean, authenticated: Boolean): SteamCloudIndicatorUi = when {
    disabled -> SteamCloudIndicatorUi(state = SteamCloudIndicatorState.DISABLED, syncDisabled = true)
    !cloudMode -> SteamCloudIndicatorUi(state = SteamCloudIndicatorState.INDEPENDENT)
    !authenticated -> SteamCloudIndicatorUi(state = SteamCloudIndicatorState.SIGNED_OUT)
    current.state in setOf(SteamCloudIndicatorState.DISABLED, SteamCloudIndicatorState.INDEPENDENT,
        SteamCloudIndicatorState.SIGNED_OUT) -> SteamCloudIndicatorUi(visible = true)
    else -> current.copy(visible = true, syncDisabled = false)
}

internal fun canRefreshSteamCloudCard(state: SteamCloudIndicatorUi): Boolean = !state.operationInFlight &&
    state.state !in setOf(SteamCloudIndicatorState.DISABLED, SteamCloudIndicatorState.INDEPENDENT,
        SteamCloudIndicatorState.SIGNED_OUT, SteamCloudIndicatorState.DEFERRED)

internal fun canResolveSteamCloudCard(state: SteamCloudIndicatorUi): Boolean =
    state.state == SteamCloudIndicatorState.RECOVERY_REQUIRED ||
        (state.state == SteamCloudIndicatorState.CONFLICT && state.plan != null)

/** Presentation only: do not erase recovery evidence or change the service's state. */
internal fun steamCloudCardDisplayState(state: SteamCloudIndicatorUi): SteamCloudIndicatorState = when (state.state) {
    SteamCloudIndicatorState.DEFERRED -> SteamCloudIndicatorState.HIDDEN
    SteamCloudIndicatorState.RECOVERY_REQUIRED -> SteamCloudIndicatorState.CONFLICT
    else -> state.state
}

internal fun canLaunchSteamCloudCard(state: SteamCloudIndicatorUi): Boolean = !state.operationInFlight &&
    state.state in setOf(SteamCloudIndicatorState.UP_TO_DATE, SteamCloudIndicatorState.DISABLED,
        SteamCloudIndicatorState.INDEPENDENT, SteamCloudIndicatorState.SIGNED_OUT)

/**
 * Background sync stays available for unchecked, checking, transfer, cancelling, and cancelled
 * states. Confirmed conflict-free pure uploads launch immediately while uploading in the
 * foreground service; unchecked/checking/downloading/mixed states queue automatic launch once
 * safe (up-to-date, downloaded, or confirmed pure upload) and keep the button disabled with a
 * loading state so the user cannot trigger duplicate requests and the game never starts on stale
 * local saves.
 */
internal fun shouldShowSteamCloudBackgroundSyncAction(state: SteamCloudIndicatorUi): Boolean =
    state.state in setOf(SteamCloudIndicatorState.HIDDEN, SteamCloudIndicatorState.CHECKING,
        SteamCloudIndicatorState.SYNCING, SteamCloudIndicatorState.CANCELLING, SteamCloudIndicatorState.CANCELLED)

internal fun canClickSteamCloudBackgroundSyncAction(state: SteamCloudIndicatorUi): Boolean =
    shouldShowSteamCloudBackgroundSyncAction(state) &&
        state.state != SteamCloudIndicatorState.CANCELLING &&
        !state.backgroundLaunchQueued

internal enum class SteamCloudBackgroundLaunchAction {
    REJECT,
    START_SYNC_AND_QUEUE_LAUNCH,
    QUEUE_LAUNCH,
    LAUNCH_NOW,
}

internal enum class SteamCloudBackgroundLaunchResult {
    REJECTED,
    QUEUED,
    LAUNCHED,
}

internal fun steamCloudBackgroundLaunchAction(state: SteamCloudIndicatorUi): SteamCloudBackgroundLaunchAction = when {
    !canClickSteamCloudBackgroundSyncAction(state) ->
        SteamCloudBackgroundLaunchAction.REJECT
    shouldShowSteamCloudBackgroundUploadAction(state) ->
        SteamCloudBackgroundLaunchAction.LAUNCH_NOW
    state.operationInFlight ->
        SteamCloudBackgroundLaunchAction.QUEUE_LAUNCH
    else ->
        SteamCloudBackgroundLaunchAction.START_SYNC_AND_QUEUE_LAUNCH
}

internal fun performSteamCloudBackgroundLaunch(
    action: SteamCloudBackgroundLaunchAction,
    startSync: () -> Boolean,
    queueLaunch: () -> Unit,
    launchNow: () -> Boolean,
): SteamCloudBackgroundLaunchResult = when (action) {
    SteamCloudBackgroundLaunchAction.REJECT -> SteamCloudBackgroundLaunchResult.REJECTED
    SteamCloudBackgroundLaunchAction.LAUNCH_NOW ->
        if (launchNow()) SteamCloudBackgroundLaunchResult.LAUNCHED else SteamCloudBackgroundLaunchResult.REJECTED
    SteamCloudBackgroundLaunchAction.QUEUE_LAUNCH -> {
        queueLaunch()
        SteamCloudBackgroundLaunchResult.QUEUED
    }
    SteamCloudBackgroundLaunchAction.START_SYNC_AND_QUEUE_LAUNCH -> {
        if (startSync()) {
            queueLaunch()
            SteamCloudBackgroundLaunchResult.QUEUED
        } else {
            SteamCloudBackgroundLaunchResult.REJECTED
        }
    }
}

internal fun shouldHonorSteamCloudLaunchRequest(pending: Boolean, manual: Boolean, autoLaunchEnabled: Boolean): Boolean =
    pending && (manual || autoLaunchEnabled)

/** File counters are explicitly per stage, never an overall synchronization percentage. */
internal fun steamCloudStageFraction(state: SteamCloudIndicatorUi): Float? =
    if (state.state == SteamCloudIndicatorState.SYNCING && state.totalFiles > 0 &&
        state.phase in setOf(SteamCloudSyncPhase.DOWNLOADING, SteamCloudSyncPhase.UPLOADING, SteamCloudSyncPhase.DELETING_REMOTE)) {
        state.completedFiles.coerceIn(0, state.totalFiles).toFloat() / state.totalFiles
    } else null

/** Overall real synchronization progress once the plan is known; null means indeterminate. */
internal fun steamCloudProgressFraction(state: SteamCloudIndicatorUi): Float? =
    if (state.state == SteamCloudIndicatorState.SYNCING) {
        state.progressPercent?.coerceIn(0, 100)?.div(100f) ?: steamCloudStageFraction(state)
    } else null

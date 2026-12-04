package io.stamethyst.ui.main

import io.stamethyst.backend.steamcloud.SteamCloudSyncPhase
import io.stamethyst.backend.steamcloud.SteamCloudSyncDirection
import io.stamethyst.backend.steamcloud.SteamCloudRemoteOnlyChange
import io.stamethyst.backend.steamcloud.SteamCloudRemoteOnlyChangeKind
import io.stamethyst.backend.steamcloud.SteamCloudRootKind
import io.stamethyst.backend.steamcloud.SteamCloudConflict
import io.stamethyst.backend.steamcloud.SteamCloudConflictKind
import io.stamethyst.backend.steamcloud.SteamCloudUploadPlan
import io.stamethyst.ui.main.MainScreenViewModel.SteamCloudIndicatorState as Status
import io.stamethyst.ui.main.MainScreenViewModel.SteamCloudIndicatorUi as State
import org.junit.Assert.*
import org.junit.Test

class SteamCloudCardPolicyTest {
    private val pureUploadPlan = SteamCloudUploadPlan(1, baselineConfigured = true, uploadCandidates = emptyList(),
        conflicts = emptyList(), remoteOnlyChanges = emptyList(), remoteDeleteCandidates = emptyList(), warnings = emptyList())
    private val pureUploadReady = State(state = Status.SYNCING, syncDirection = SteamCloudSyncDirection.PUSH_LOCAL_TO_CLOUD,
        backgroundUploadReady = true, plan = pureUploadPlan)

    @Test fun webDesignBackgroundButtonVisibilityCoversEveryState() {
        val visible = setOf(Status.HIDDEN, Status.CHECKING, Status.SYNCING, Status.CANCELLING, Status.CANCELLED)
        Status.entries.forEach { status ->
            assertEquals(status.name, status in visible, shouldShowSteamCloudBackgroundSyncAction(State(state = status)))
        }
        assertTrue(shouldShowSteamCloudBackgroundSyncAction(pureUploadReady))
    }

    @Test fun presentationDoesNotDiscardSafetyStateOrWarnings() {
        val recovery = State(state = Status.RECOVERY_REQUIRED, errorSummary = "Unverified remote write")
        assertEquals(Status.CONFLICT, steamCloudCardDisplayState(recovery))
        assertTrue(canResolveSteamCloudCard(recovery))
        assertTrue(canRefreshSteamCloudCard(recovery))
        assertFalse(canLaunchSteamCloudCard(recovery))
        assertFalse(shouldShowSteamCloudBackgroundSyncAction(recovery))
        assertEquals("Unverified remote write", recovery.errorSummary)
        val completed = State(state = Status.UP_TO_DATE, warnings = listOf("excluded path"))
        assertEquals(Status.UP_TO_DATE, steamCloudCardDisplayState(completed))
        assertEquals(listOf("excluded path"), completed.warnings)
        assertEquals(Status.HIDDEN, steamCloudCardDisplayState(State(state = Status.DEFERRED)))
    }

    @Test fun directLaunchStatesHideBackgroundSync() {
        Status.entries.forEach { status ->
            val state = State(state = status)
            val launchable = status in setOf(Status.UP_TO_DATE, Status.DISABLED, Status.INDEPENDENT, Status.SIGNED_OUT)
            assertEquals(status.name, launchable, canLaunchSteamCloudCard(state))
            if (launchable) assertFalse(shouldShowSteamCloudBackgroundSyncAction(state))
        }
    }

    @Test fun backgroundButtonQueuesLaunchDuringDownloadOrCheckWithoutLaunchingStaleSaves() {
        val downloading = State(state = Status.SYNCING, syncDirection = SteamCloudSyncDirection.PULL_CLOUD_TO_LOCAL,
            phase = SteamCloudSyncPhase.DOWNLOADING)
        assertTrue(shouldShowSteamCloudBackgroundSyncAction(downloading))
        assertFalse(shouldShowSteamCloudBackgroundUploadAction(downloading))
        assertFalse(shouldAutoLaunchAfterSteamCloudUpdate(downloading))
        assertEquals(SteamCloudBackgroundLaunchAction.QUEUE_LAUNCH, steamCloudBackgroundLaunchAction(downloading))
        assertEquals(SteamCloudBackgroundLaunchAction.QUEUE_LAUNCH, steamCloudBackgroundLaunchAction(State(state = Status.CHECKING)))
        assertEquals(SteamCloudBackgroundLaunchAction.START_SYNC_AND_QUEUE_LAUNCH, steamCloudBackgroundLaunchAction(State(state = Status.HIDDEN)))
    }

    @Test fun backgroundLaunchRoutesEveryStateSafely() {
        Status.entries.forEach { status ->
            val expected = when (status) {
                Status.HIDDEN, Status.CANCELLED -> SteamCloudBackgroundLaunchAction.START_SYNC_AND_QUEUE_LAUNCH
                Status.CHECKING, Status.SYNCING -> SteamCloudBackgroundLaunchAction.QUEUE_LAUNCH
                else -> SteamCloudBackgroundLaunchAction.REJECT
            }
            assertEquals(status.name, expected, steamCloudBackgroundLaunchAction(State(state = status)))
        }
        assertEquals(SteamCloudBackgroundLaunchAction.LAUNCH_NOW, steamCloudBackgroundLaunchAction(pureUploadReady))
    }

    @Test fun explicitBackgroundLaunchOverridesPreferenceButNeverRevivesCancelledIntent() {
        assertTrue(shouldHonorSteamCloudLaunchRequest(true, true, false))
        assertTrue(shouldHonorSteamCloudLaunchRequest(true, true, true))
        assertTrue(shouldHonorSteamCloudLaunchRequest(true, false, true))
        assertFalse(shouldHonorSteamCloudLaunchRequest(true, false, false))
        assertFalse(shouldHonorSteamCloudLaunchRequest(false, true, true))
        assertFalse(shouldHonorSteamCloudLaunchRequest(false, false, true))
    }

    @Test fun immediateLaunchNowRequiresInspectedConflictFreePureUploadPlan() {
        assertEquals(SteamCloudBackgroundLaunchAction.LAUNCH_NOW, steamCloudBackgroundLaunchAction(pureUploadReady))
        assertEquals(SteamCloudBackgroundLaunchAction.QUEUE_LAUNCH, steamCloudBackgroundLaunchAction(pureUploadReady.copy(plan = null)))
        assertFalse(shouldAutoLaunchAfterSteamCloudUpdate(pureUploadReady.copy(plan = null)))
        val remoteDeletion = SteamCloudRemoteOnlyChange("saves/IRONCLAD.autosave", SteamCloudRootKind.SAVES,
            SteamCloudRemoteOnlyChangeKind.REMOTE_FILE_DELETED, null, null)
        val mixed = pureUploadReady.copy(plan = pureUploadPlan.copy(remoteOnlyChanges = listOf(remoteDeletion)))
        assertEquals(SteamCloudBackgroundLaunchAction.QUEUE_LAUNCH, steamCloudBackgroundLaunchAction(mixed))
        assertFalse(shouldAutoLaunchAfterSteamCloudUpdate(mixed))
        val conflict = SteamCloudConflict("saves/IRONCLAD.autosave", SteamCloudRootKind.SAVES,
            SteamCloudConflictKind.BOTH_CHANGED, null, null, null, null)
        assertEquals(SteamCloudBackgroundLaunchAction.QUEUE_LAUNCH,
            steamCloudBackgroundLaunchAction(pureUploadReady.copy(plan = pureUploadPlan.copy(conflicts = listOf(conflict)))))
        assertFalse(shouldAutoLaunchAfterSteamCloudUpdate(pureUploadReady.copy(plan = pureUploadPlan.copy(conflicts = listOf(conflict)))))
        assertEquals(SteamCloudBackgroundLaunchAction.QUEUE_LAUNCH,
            steamCloudBackgroundLaunchAction(pureUploadReady.copy(syncDirection = SteamCloudSyncDirection.PULL_CLOUD_TO_LOCAL)))
        assertFalse(shouldAutoLaunchAfterSteamCloudUpdate(pureUploadReady.copy(syncDirection = SteamCloudSyncDirection.PULL_CLOUD_TO_LOCAL)))
    }

    @Test fun queuedBackgroundLaunchDisablesDuplicateClicksUntilStateClears() {
        val checkingQueued = State(state = Status.CHECKING, backgroundLaunchQueued = true)
        assertTrue(shouldShowSteamCloudBackgroundSyncAction(checkingQueued))
        assertFalse(canClickSteamCloudBackgroundSyncAction(checkingQueued))
        assertEquals(SteamCloudBackgroundLaunchAction.REJECT, steamCloudBackgroundLaunchAction(checkingQueued))

        val downloadingQueued = State(
            state = Status.SYNCING,
            syncDirection = SteamCloudSyncDirection.PULL_CLOUD_TO_LOCAL,
            phase = SteamCloudSyncPhase.DOWNLOADING,
            backgroundLaunchQueued = true,
        )
        assertTrue(shouldShowSteamCloudBackgroundSyncAction(downloadingQueued))
        assertFalse(canClickSteamCloudBackgroundSyncAction(downloadingQueued))
        assertEquals(SteamCloudBackgroundLaunchAction.REJECT, steamCloudBackgroundLaunchAction(downloadingQueued))

        val hiddenReady = State(state = Status.HIDDEN, backgroundLaunchQueued = false)
        assertTrue(canClickSteamCloudBackgroundSyncAction(hiddenReady))
        assertFalse(canClickSteamCloudBackgroundSyncAction(State(state = Status.CANCELLING)))
    }

    @Test fun performBackgroundLaunchDistinguishesStartQueueAndImmediateUploadLaunch() {
        val events = mutableListOf<String>()
        assertEquals(
            SteamCloudBackgroundLaunchResult.QUEUED,
            performSteamCloudBackgroundLaunch(SteamCloudBackgroundLaunchAction.START_SYNC_AND_QUEUE_LAUNCH,
                startSync = { events += "worker-started"; true },
                queueLaunch = { events += "queued" },
                launchNow = { fail("must wait for check/download"); true }),
        )
        assertEquals(listOf("worker-started", "queued"), events)

        events.clear()
        assertEquals(
            SteamCloudBackgroundLaunchResult.REJECTED,
            performSteamCloudBackgroundLaunch(SteamCloudBackgroundLaunchAction.START_SYNC_AND_QUEUE_LAUNCH,
                startSync = { events += "start-rejected"; false },
                queueLaunch = { fail("must not queue launch when sync did not start") },
                launchNow = { fail(); true }),
        )
        assertEquals(listOf("start-rejected"), events)

        events.clear()
        assertEquals(
            SteamCloudBackgroundLaunchResult.QUEUED,
            performSteamCloudBackgroundLaunch(SteamCloudBackgroundLaunchAction.QUEUE_LAUNCH,
                startSync = { fail("must reuse running worker"); true },
                queueLaunch = { events += "queued" },
                launchNow = { fail("must not launch on stale saves"); true }),
        )
        assertEquals(listOf("queued"), events)

        events.clear()
        assertEquals(
            SteamCloudBackgroundLaunchResult.LAUNCHED,
            performSteamCloudBackgroundLaunch(SteamCloudBackgroundLaunchAction.LAUNCH_NOW,
                startSync = { fail("pure upload is already running"); true },
                queueLaunch = { fail("pure upload launches immediately") },
                launchNow = { events += "launched-now"; true }),
        )
        assertEquals(listOf("launched-now"), events)

        assertEquals(
            SteamCloudBackgroundLaunchResult.REJECTED,
            performSteamCloudBackgroundLaunch(SteamCloudBackgroundLaunchAction.LAUNCH_NOW,
                startSync = { fail(); true },
                queueLaunch = { fail() },
                launchNow = { false }),
        )

        assertEquals(
            SteamCloudBackgroundLaunchResult.REJECTED,
            performSteamCloudBackgroundLaunch(SteamCloudBackgroundLaunchAction.REJECT,
                startSync = { fail(); true },
                queueLaunch = { fail() },
                launchNow = { fail(); true }),
        )
    }

    @Test fun allRunningStatesBlockRefreshAndResolution() {
        listOf(Status.CHECKING, Status.SYNCING, Status.CANCELLING).forEach { status ->
            val state = State(state = status)
            assertTrue(state.operationInFlight)
            assertFalse(canRefreshSteamCloudCard(state))
            assertFalse(canResolveSteamCloudCard(state))
        }
    }

    @Test fun cancellationAndRecoveryAreNotConnectionFailures() {
        assertEquals(Status.CANCELLED, steamCloudFailureState(true, false))
        assertEquals(Status.RECOVERY_REQUIRED, steamCloudFailureState(false, true))
        assertEquals(Status.CONNECTION_FAILED, steamCloudFailureState(false, false))
        assertTrue(canResolveSteamCloudCard(State(state = Status.RECOVERY_REQUIRED)))
        assertTrue(canRefreshSteamCloudCard(State(state = Status.CANCELLED)))
        assertFalse(shouldAutoLaunchAfterSteamCloudUpdate(State(state = Status.CANCELLED)))
    }

    @Test fun aConflictWithoutAPlanCanOnlyBeRechecked() {
        val state = State(state = Status.CONFLICT)
        assertFalse(canResolveSteamCloudCard(state))
        assertTrue(canRefreshSteamCloudCard(state))
        val plan = SteamCloudUploadPlan(1, baselineConfigured = false, uploadCandidates = emptyList(),
            conflicts = emptyList(), remoteOnlyChanges = emptyList(), remoteDeleteCandidates = emptyList(), warnings = emptyList())
        assertTrue(canResolveSteamCloudCard(state.copy(plan = plan)))
    }

    @Test fun unavailableStatesExplainWhyThereIsNoSyncAction() {
        listOf(Status.DISABLED, Status.INDEPENDENT, Status.SIGNED_OUT, Status.DEFERRED).forEach {
            val state = State(state = it)
            assertFalse(state.operationInFlight)
            assertFalse(canRefreshSteamCloudCard(state))
            assertFalse(canResolveSteamCloudCard(state))
        }
    }

    @Test fun mixedSyncUsesStageCountersNotOverallPercent() {
        val download = State(state = Status.SYNCING, phase = SteamCloudSyncPhase.DOWNLOADING,
            completedFiles = 3, totalFiles = 3)
        assertEquals(1f, steamCloudStageFraction(download)!!, 0f)
        assertEquals(0f, steamCloudStageFraction(download.copy(phase = SteamCloudSyncPhase.UPLOADING, completedFiles = 0))!!, 0f)
        assertNull(steamCloudStageFraction(download.copy(phase = SteamCloudSyncPhase.VERIFYING_REMOTE)))
        assertNull(steamCloudStageFraction(download.copy(phase = SteamCloudSyncPhase.APPLYING_TO_LOCAL)))
        assertNull(steamCloudStageFraction(download.copy(phase = SteamCloudSyncPhase.FINALIZING)))
        listOf(
            SteamCloudSyncPhase.PREPARING_LOCAL_COMMIT,
            SteamCloudSyncPhase.RECHECKING_REMOTE,
            SteamCloudSyncPhase.WAITING_FOR_LOCAL_ACCESS,
            SteamCloudSyncPhase.RECHECKING_LOCAL,
            SteamCloudSyncPhase.SAVING_SYNC_STATE,
            SteamCloudSyncPhase.CLEANING_UP,
        ).forEach { phase ->
            assertNull(steamCloudStageFraction(download.copy(phase = phase)))
        }
        assertNull(steamCloudStageFraction(download.copy(state = Status.CANCELLING)))
        assertNull(steamCloudStageFraction(download.copy(totalFiles = 0)))
    }

    @Test fun overallProgressFractionUsesReportedPercentAndFallsBackToStageCount() {
        assertEquals(0.42f, steamCloudProgressFraction(State(
            state = Status.SYNCING,
            phase = SteamCloudSyncPhase.UPLOADING,
            progressPercent = 42,
            completedFiles = 1,
            totalFiles = 10,
        ))!!, 0.0001f)
        assertEquals(0.95f, steamCloudProgressFraction(State(
            state = Status.SYNCING,
            phase = SteamCloudSyncPhase.VERIFYING_REMOTE,
            progressPercent = 95,
        ))!!, 0.0001f)
        assertEquals(0.5f, steamCloudProgressFraction(State(
            state = Status.SYNCING,
            phase = SteamCloudSyncPhase.DOWNLOADING,
            progressPercent = null,
            completedFiles = 2,
            totalFiles = 4,
        ))!!, 0.0001f)
        assertNull(steamCloudProgressFraction(State(state = Status.CHECKING, progressPercent = 50)))
        assertNull(steamCloudProgressFraction(State(state = Status.CANCELLING, progressPercent = 50)))
        assertNull(steamCloudProgressFraction(State(state = Status.UP_TO_DATE, progressPercent = 100)))
        assertNull(steamCloudProgressFraction(State(state = Status.SYNCING, progressPercent = null, totalFiles = 0)))
    }

    @Test fun cancellingNeverOffersBackgroundLaunchEvenWithOldReadiness() {
        assertFalse(shouldShowSteamCloudBackgroundUploadAction(State(state = Status.CANCELLING, backgroundUploadReady = true)))
        assertFalse(shouldAutoLaunchAfterSteamCloudUpdate(State(state = Status.CANCELLING, backgroundUploadReady = true)))
    }
    @Test fun republishingOtherGameUiPreservesProgressAndWarnings() {
        val current = State(visible = true, state = Status.SYNCING, phase = SteamCloudSyncPhase.DOWNLOADING,
            completedFiles = 4, totalFiles = 6, warnings = listOf("warning"))
        assertEquals(current, steamCloudCardAvailability(current, false, true, true))
        val disabled = steamCloudCardAvailability(current, true, true, true)
        assertEquals(Status.DISABLED, disabled.state)
        assertEquals(Status.HIDDEN, steamCloudCardAvailability(disabled, false, true, true).state)
        assertEquals(Status.SIGNED_OUT, steamCloudCardAvailability(current, false, true, false).state)
        assertEquals(Status.INDEPENDENT, steamCloudCardAvailability(current, false, false, true).state)
    }
}

package io.stamethyst.ui.main

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.stamethyst.R
import io.stamethyst.StsGameActivity
import io.stamethyst.LauncherActivity
import io.stamethyst.backend.crash.LatestLogCrashDetector
import io.stamethyst.ui.badge.BadgeStateStore
import io.stamethyst.backend.crash.ProcessExitInfoCapture
import io.stamethyst.backend.crash.ProcessExitSummary
import io.stamethyst.backend.crash.SignalCrashDumpReader
import io.stamethyst.backend.diag.LogcatCaptureProcessClient
import io.stamethyst.backend.easytier.EasyTierErrorClassifier
import io.stamethyst.backend.easytier.EasyTierFailureCategory
import io.stamethyst.backend.easytier.EasyTierConnectionSnapshot
import io.stamethyst.backend.easytier.EasyTierConnectionStatus
import io.stamethyst.backend.easytier.EasyTierConfigRepository
import io.stamethyst.backend.easytier.EasyTierCredentialStore
import io.stamethyst.backend.easytier.EasyTierKickAckStore
import io.stamethyst.backend.easytier.EASY_TIER_ROOM_DESCRIPTION_MAX_LENGTH
import io.stamethyst.backend.easytier.EASY_TIER_ROOM_PASSWORD_MAX_LENGTH
import io.stamethyst.backend.easytier.EasyTierRoomApiClient
import io.stamethyst.backend.easytier.EasyTierRoomApiHttpException
import io.stamethyst.backend.easytier.EasyTierRoomInfo
import io.stamethyst.backend.easytier.EasyTierRoomListItem
import io.stamethyst.backend.easytier.EasyTierRoomMember
import io.stamethyst.backend.easytier.EasyTierPeerConnection
import io.stamethyst.backend.easytier.EasyTierNetworkMode
import io.stamethyst.backend.easytier.EasyTierPermissionCoordinator
import io.stamethyst.backend.easytier.EasyTierProcessService
import io.stamethyst.backend.easytier.EasyTierRoomSelectionStore
import io.stamethyst.backend.easytier.EasyTierSessionController
import io.stamethyst.backend.easytier.EasyTierModInventoryReporter
import io.stamethyst.backend.launch.BackExitNotice
import io.stamethyst.backend.launch.CrashReturnPayload
import io.stamethyst.backend.launch.ExpectedGameExitNotice
import io.stamethyst.backend.launch.GameLaunchReturnTracker
import io.stamethyst.backend.launch.LauncherReturnAction
import io.stamethyst.backend.launch.LauncherReturnActionResolver
import io.stamethyst.backend.launch.LauncherReturnSnapshot
import io.stamethyst.backend.launch.MainProcessLaunchPreparationCoordinator
import io.stamethyst.backend.launch.StartupProgressCallback
import io.stamethyst.backend.launch.AutoplayMode
import io.stamethyst.backend.launch.AutoplaySaveMode
import io.stamethyst.backend.launch.StsLaunchSpec
import io.stamethyst.backend.mods.CompatibilitySettings
import io.stamethyst.backend.mods.AgentPatchCatalogueService
import io.stamethyst.backend.mods.ModManager
import io.stamethyst.backend.mods.ModSuggestionService
import io.stamethyst.backend.mods.importing.patches.ImportPatchRegistry
import io.stamethyst.backend.steamcloud.SteamCloudAuthStore
import io.stamethyst.backend.steamcloud.SteamCloudLaunchFence
import io.stamethyst.backend.steamcloud.SteamCloudGameReturn
import io.stamethyst.backend.steamcloud.SteamAchievementService
import io.stamethyst.backend.steamcloud.SteamAchievementSyncService
import io.stamethyst.backend.steamcloud.SteamCloudFailureCategory
import io.stamethyst.backend.steamcloud.SteamCloudNetworkEnvironment
import io.stamethyst.backend.steamcloud.SteamCloudSyncDirection
import io.stamethyst.backend.steamcloud.SteamCloudSyncProcessService
import io.stamethyst.backend.steamcloud.SteamCloudUploadPlan
import io.stamethyst.backend.mods.StsDesktopJarPatcher
import io.stamethyst.backend.mods.StsJarValidator
import io.stamethyst.backend.resources.RuntimeResourceProvider
import io.stamethyst.backend.render.RendererBackend
import io.stamethyst.backend.render.RendererBackendResolver
import io.stamethyst.backend.render.RendererSelectionMode
import io.stamethyst.backend.update.GithubMirrorFallback
import io.stamethyst.backend.update.MtsComponentUpdateProgress
import io.stamethyst.backend.update.MtsComponentUpdateService
import io.stamethyst.backend.update.UpdateMirrorManager
import io.stamethyst.backend.workshop.WorkshopDownloadTaskRecord
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStore
import io.stamethyst.backend.mods.WorkshopMigrationQueue
import io.stamethyst.backend.workshop.WorkshopAutoImporter
import io.stamethyst.backend.workshop.WorkshopAutoImportProgress
import io.stamethyst.backend.workshop.WorkshopAutoImportResult
import io.stamethyst.backend.workshop.WorkshopInstalledContentKind
import io.stamethyst.backend.workshop.WorkshopInstalledModRecord
import io.stamethyst.backend.workshop.WorkshopItemDetails
import io.stamethyst.backend.workshop.WorkshopItemSummary
import io.stamethyst.backend.workshop.WorkshopDownloadProcessService
import io.stamethyst.ui.LauncherTransientNoticeBus
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.backend.workshop.WorkshopModCardState
import io.stamethyst.backend.workshop.WorkshopDownloadBlocklist
import io.stamethyst.backend.workshop.WorkshopService
import io.stamethyst.backend.workshop.allLocalJarPaths
import io.stamethyst.backend.workshop.installationJarPaths
import io.stamethyst.backend.workshop.installationDetails
import io.stamethyst.backend.workshop.WorkshopPendingInstallOperations
import io.stamethyst.backend.workshop.isActiveDownload
import io.stamethyst.config.BackBehavior
import io.stamethyst.config.LauncherConfig
import io.stamethyst.config.RuntimePaths
import io.stamethyst.config.SteamCloudSaveMode
import io.stamethyst.config.StsExternalStorageAccess
import io.stamethyst.model.AgentPatchModUi
import io.stamethyst.model.ModItemUi
import io.stamethyst.model.WorkshopModUi
import io.stamethyst.model.WorkshopModState
import io.stamethyst.ui.LauncherTransientNoticeDuration
import io.stamethyst.ui.UiText
import io.stamethyst.ui.UiBusyOperation
import io.stamethyst.ui.preferences.LauncherPreferences
import io.stamethyst.ui.settings.files.JvmLogShareService
import io.stamethyst.ui.workshop.WorkshopDownloadCenterStore
import io.stamethyst.ui.workshop.WorkshopDownloadTaskUi
import io.stamethyst.ui.workshop.hasSettledWorkshopDownloads
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

@Stable
class MainScreenViewModel : ViewModel() {
    private data class PendingEasyTierRoomCreation(
        val roomId: String,
        val description: String,
        val password: String,
        val allowNewJoins: Boolean,
    )

    private data class PendingEasyTierRoomJoin(
        val roomId: String,
        val password: String,
    )

    private var pendingEasyTierRoomCreation: PendingEasyTierRoomCreation? = null
    private var pendingEasyTierRoomJoin: PendingEasyTierRoomJoin? = null
    data class ModFolder(
        val id: String,
        val name: String
    )

    data class FolderCollapseSnapshot(
        val folderCollapsed: Map<String, Boolean>,
        val unassignedCollapsed: Boolean
    )

    data class StorageIssueUi(
        val title: String,
        val message: String,
        val recovery: String
    )

    data class WorkshopJarSelectionCandidate(
        val id: String,
        val displayPath: String,
        val absolutePath: String,
        val sizeBytes: Long,
    )

    data class PendingWorkshopJarSelection(
        val requestId: Long,
        val appId: UInt,
        val publishedFileId: ULong,
        val title: String,
        val candidates: List<WorkshopJarSelectionCandidate>,
        val details: WorkshopItemDetails? = null,
    )

    data class PendingEnabledModSizeLaunchWarning(
        val totalBytes: Long,
        val launchMode: String,
        val forceJvmCrash: Boolean,
        val forceRuntimeCrash: Boolean,
    )

    data class PendingImportPatchUpdateLaunchWarning(
        val mods: List<ModItemUi>,
        val launchMode: String,
        val forceJvmCrash: Boolean,
        val forceRuntimeCrash: Boolean,
        val skipEnabledModSizeWarning: Boolean,
    )

    data object PendingMtsComponentUpdate

    data class FailedModNameMigrationUi(
        val displayName: String,
        val storagePath: String,
        val reason: String
    )

    data class CrashRecoveryState(
        val code: Int,
        val isSignal: Boolean,
        val summaryText: String,
        val reportText: String,
        val isOutOfMemory: Boolean
    )

    enum class SteamCloudIndicatorState {
        HIDDEN,
        UP_TO_DATE,
        CHECKING,
        CONFLICT,
        SYNCING,
        CONNECTION_FAILED,
        CANCELLING,
        CANCELLED,
        DEFERRED,
        RECOVERY_REQUIRED,
        DISABLED,
        INDEPENDENT,
        SIGNED_OUT,
    }

    data class SteamCloudIndicatorUi(
        val visible: Boolean = false,
        val state: SteamCloudIndicatorState = SteamCloudIndicatorState.HIDDEN,
        val plan: SteamCloudUploadPlan? = null,
        val errorSummary: String = "",
        val failureCategory: SteamCloudFailureCategory? = null,
        val syncDirection: SteamCloudSyncDirection? = null,
        val progressMessage: String = "",
        val progressPercent: Int? = null,
        val progressCurrentPath: String = "",
        val backgroundUploadReady: Boolean = false,
        val backgroundLaunchQueued: Boolean = false,
        val lastCheckedAtMs: Long? = null,
        val syncDisabled: Boolean = false,
        val phase: io.stamethyst.backend.steamcloud.SteamCloudSyncPhase? = null,
        val completedFiles: Int = 0,
        val totalFiles: Int = 0,
        val warnings: List<String> = emptyList(),
        val uploadedFiles: Int = 0,
        val downloadedFiles: Int = 0,
        val deletedFiles: Int = 0,
    ) {
        val operationInFlight: Boolean
            get() = state in setOf(SteamCloudIndicatorState.CHECKING, SteamCloudIndicatorState.SYNCING,
                SteamCloudIndicatorState.CANCELLING)
    }

    enum class EasyTierIndicatorState {
        HIDDEN,
        IDLE,
        PERMISSION_REQUIRED,
        CONNECTING,
        SESSION_READY,
        CONNECTED,
        RECONNECTING,
        DISCONNECTING,
        DISCONNECTED,
        CONNECTION_FAILED,
    }

    data class EasyTierIndicatorUi(
        val visible: Boolean = true,
        val state: EasyTierIndicatorState = EasyTierIndicatorState.IDLE,
        val mode: EasyTierNetworkMode = EasyTierNetworkMode.Room,
        val failureCategory: EasyTierFailureCategory = EasyTierFailureCategory.None,
        val errorSummary: String = "",
        val sessionId: String = "",
        val roomId: String = "",
        val entryNodeUrl: String = "",
        val configServerUrl: String = "",
        val aclGroup: String = "",
        val assignedIpv4Cidr: String = "",
        val peerCount: Int? = null,
        val peerConnections: List<EasyTierPeerConnection> = emptyList(),
        val peerConnectionsValidUntilMs: Long = 0L,
        val relayServerDescription: String = "",
        val lastSessionState: String = "",
        val lastRoomState: String = "",
        val expiresAtEpochSeconds: Long? = null,
        val lastUpdatedAtMs: Long? = null,
        val connectedAtMs: Long? = null,
    ) {
        val operationInFlight: Boolean
            get() = state == EasyTierIndicatorState.CONNECTING ||
                state == EasyTierIndicatorState.SESSION_READY ||
                state == EasyTierIndicatorState.RECONNECTING ||
                state == EasyTierIndicatorState.DISCONNECTING
    }

    data class EasyTierRoomBrowserUi(
        val preferredRoomId: String = "",
        val rooms: List<EasyTierRoomListItem> = emptyList(),
        val selectedRoom: EasyTierRoomInfo? = null,
        val currentPlayerId: String = "",
        val loading: Boolean = false,
        val creating: Boolean = false,
        val creatingRoomId: String = "",
        val mutating: Boolean = false,
        val refreshingRoomInfo: Boolean = false,
        val roomInfoStale: Boolean = false,
        val errorSummary: String = "",
        val lastLoadedAtMs: Long? = null,
    ) {
        val currentUserOwnsSelectedRoom: Boolean
            get() = selectedRoom != null &&
                selectedRoom.ownerPlayerId.isNotBlank() &&
                selectedRoom.ownerPlayerId == currentPlayerId
    }

    data class EasyTierKickDialogUi(
        val message: String,
    )

    data class SteamAchievementUi(
        val accountName: String = "",
        val achievements: List<SteamAchievementService.Achievement> = emptyList(),
        val loading: Boolean = false,
        val errorSummary: String = "",
        val fromCache: Boolean = false,
        val lastLoadedAtMs: Long? = null,
        val pendingUploadCount: Int = 0,
        val localUploadCount: Int = 0,
    ) {
        val unlockedCount: Int get() = achievements.count { it.unlocked }
    }

    private data class ImportedStsJarFingerprint(
        val absolutePath: String,
        val exists: Boolean,
        val length: Long,
        val lastModified: Long
    )

    data class UiState(
        val initializing: Boolean = true,
        val hasImportedStsJar: Boolean = true,
        val busy: Boolean = false,
        val busyOperation: UiBusyOperation = UiBusyOperation.NONE,
        val busyMessage: UiText? = null,
        val busyProgressPercent: Int? = null,
        val dependencyMods: List<ModItemUi> = emptyList(),
        val optionalMods: List<ModItemUi> = emptyList(),
        val storageIssue: StorageIssueUi? = null,
        val crashRecovery: CrashRecoveryState? = null,
        val expectedBackExitNoticeVisible: Boolean = false,
        val controlsEnabled: Boolean = true,
        val gameProcessRunning: Boolean = false,
        val launchInFlight: Boolean = false,
        val showModFileName: Boolean = LauncherPreferences.DEFAULT_SHOW_MOD_FILE_NAME,
        val modSuggestions: Map<String, String> = emptyMap(),
        val readModSuggestionKeys: Set<String> = emptySet(),
        val pendingLaunchUnreadSuggestionModNames: List<String> = emptyList(),
        val modLaunchProfiles: List<ModLaunchProfile> = emptyList(),
        val activeModLaunchProfileId: String = "default",
        val modLaunchProfileAutoSave: Boolean = true,
        val modLaunchProfileDirty: Boolean = false,
        val modFolders: List<ModFolder> = emptyList(),
        val folderAssignments: Map<String, String> = emptyMap(),
        val folderCollapsed: Map<String, Boolean> = emptyMap(),
        val unassignedCollapsed: Boolean = false,
        val dependencyFolderCollapsed: Boolean = true,
        val dragLocked: Boolean = false,
        val unassignedFolderName: String = DEFAULT_UNASSIGNED_FOLDER_NAME,
        val unassignedFolderOrder: Int = 0,
        val favoriteModKeys: Set<String> = emptySet(),
        val modAssociationState: ModAssociationState = ModAssociationState(),
        val showModFileNameRemovalNotice: Boolean = false,
        val steamCloudIndicator: SteamCloudIndicatorUi = SteamCloudIndicatorUi(),
        val steamAchievements: SteamAchievementUi = SteamAchievementUi(),
        val easyTierIndicator: EasyTierIndicatorUi = EasyTierIndicatorUi(),
        val easyTierRoomBrowser: EasyTierRoomBrowserUi = EasyTierRoomBrowserUi(),
        val pendingEasyTierKickDialog: EasyTierKickDialogUi? = null,
        val pendingWorkshopJarSelection: PendingWorkshopJarSelection? = null,
        val pendingEnabledModSizeLaunchWarning: PendingEnabledModSizeLaunchWarning? = null,
        val pendingImportPatchUpdateLaunchWarning: PendingImportPatchUpdateLaunchWarning? = null,
        val pendingMtsComponentUpdate: PendingMtsComponentUpdate? = null,
        val rendererSelectionMode: RendererSelectionMode = RendererSelectionMode.AUTO,
        val effectiveRendererBackend: RendererBackend = RendererBackend.OPENGL_ES_MOBILEGLUES,
        val mobileGluesRendererAvailable: Boolean = true,
        val hasLoadedModSnapshot: Boolean = false,
    ) {
        internal val showModListLoading: Boolean get() = initializing && !hasLoadedModSnapshot
    }

    sealed interface Effect {
        data class ShowSnackbar(
            val message: UiText,
            val duration: LauncherTransientNoticeDuration = LauncherTransientNoticeDuration.SHORT,
            val actionLabel: UiText? = null,
            val onAction: (() -> Unit)? = null
        ) : Effect
        data class ShowDialog(val title: UiText, val message: UiText) : Effect
        data class ShowAutoEnabledDependenciesDialog(
            val rootModName: String?,
            val dependencyNames: List<String>,
            val missingDependenciesDialog: ShowDialog?,
            val onUndo: () -> Unit,
        ) : Effect
        data class ShowBlockedModDisableDialog(
            val title: UiText,
            val message: UiText,
            val onForceDisable: () -> Unit,
            val onDisableDependents: () -> Unit,
        ) : Effect
        data class ShowBatchBlockedModDisableDialog(
            val title: UiText,
            val message: UiText,
            val onDisableDependents: () -> Unit,
        ) : Effect
        data class ShowModNameMigrationFailureDialog(
            val failedMods: List<FailedModNameMigrationUi>
        ) : Effect
        data class OpenExportModPicker(
            val sourcePath: String,
            val suggestedName: String
        ) : Effect
        data class LaunchIntent(val intent: Intent) : Effect
    }

    private val _effects = MutableSharedFlow<Effect>(extraBufferCapacity = 32)
    val effects = _effects.asSharedFlow()
    private val suggestionExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val diagnosticsExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val steamAchievementExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val launchExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val importedStsJarValidationExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val initialRefreshExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val workshopUpdateExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val modNameMigrationExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mtsComponentUpdateExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var currentModSuggestions: Map<String, String> = emptyMap()
    private var currentReadModSuggestionKeys: Set<String> = emptySet()
    private var pendingLaunchUnreadSuggestionModNames: List<String> = emptyList()
    private var modSuggestionSyncInProgress = false
    private var lastSuccessfulModSuggestionSyncSignature: String? = null
    private var validatedImportedStsJarFingerprint: ImportedStsJarFingerprint? = null
    private var validatedImportedStsJarState: Boolean? = null
    private var validatingImportedStsJarFingerprint: ImportedStsJarFingerprint? = null
    @Volatile
    private var steamCloudCheckInFlight = false
    @Volatile
    private var steamCloudSyncInFlight = false
    @Volatile
    private var steamCloudSyncCancelRequested = false
    private val steamCloudEventGate = SteamCloudOperationEventGate()
    private var steamCloudUiGeneration = 0L
    private var steamCloudReturnDispatch: kotlinx.coroutines.Job? = null
    private var dispatchingReturn: Long? = null
    private data class SteamCloudUiEvent(
        val context: Context,
        val code: Int,
        val data: Bundle,
        val query: Boolean,
        val generation: Long,
    ) {
        val operationId: String? = data.getString(SteamCloudSyncProcessService.EXTRA_OPERATION_ID)
        val sequence: Long? = if (data.containsKey(SteamCloudSyncProcessService.EXTRA_EVENT_SEQUENCE))
            data.getLong(SteamCloudSyncProcessService.EXTRA_EVENT_SEQUENCE) else null
        val attachmentRequestId: String? = data.getString(SteamCloudSyncProcessService.EXTRA_ATTACHMENT_REQUEST_ID)
        val allowsAttachment: Boolean get() = query || attachmentRequestId != null
    }
    private var steamCloudUiEvents: SteamCloudUiEventQueue<SteamCloudUiEvent, SteamCloudUiAccess>? = null
    private var lastSteamCloudCheckAtMs: Long? = null
    private var pendingSteamCloudAutoLaunchAfterSync = false
    private var pendingSteamCloudManualBackgroundLaunch = false
    private var steamCloudProcessEventReceiver: BroadcastReceiver? = null
    private var steamCloudProcessEventReceiverContext: Context? = null
    private var steamCloudHostActivityReference: WeakReference<Activity>? = null
    private var easyTierProcessEventReceiver: BroadcastReceiver? = null
    private var easyTierProcessEventReceiverContext: Context? = null
    private var easyTierHostActivityReference: WeakReference<Activity>? = null
    private var lastFullRefreshAtElapsedMs: Long? = null
    private var agentPatchCatalogueSyncInFlight = false
    private var agentPatchCatalogueSynced = false
    private var agentPatchCatalogueHostReference: WeakReference<Activity>? = null
    private var initialRefreshHostReference: WeakReference<Activity>? = null
    @Volatile
    private var launchInFlight = false
    private var preparingCloudLaunch: Pair<Context, String>? = null
    // Acknowledgement is scoped to one launch attempt, not persisted like "Don't show again".
    private var acknowledgedImportPatchUpdateKeys: Set<String> = emptySet()
    @Volatile
    private var initialRefreshInFlight = false
    private var initialRefreshGeneration = 0L
    private var pendingRefreshAfterInitial = false
    private var pendingRepublishAfterInitial = false
    /**
     * Latched when [maybeLaunchFromDebugExtra] sees debug autoplay extras, and consumed in
     * [launchGameActivityInternal] so the autoplay settings flow to [StsGameActivity] without
     * having to thread extra parameters through the long chain of dialog/cleanup steps. Reset
     * after every launch attempt so a follow-up manual launch doesn't inherit script settings.
     */
    @Volatile
    private var pendingAutoplay: Boolean = false
    @Volatile
    private var pendingAutoplaySaveMode: AutoplaySaveMode = AutoplaySaveMode.DEFAULT
    @Volatile
    private var pendingAutoplayMode: AutoplayMode = AutoplayMode.DEFAULT
    @Volatile
    private var pendingAutoplaySingleRoomSpecPath: String = ""
    @Volatile
    private var pendingAutoplayChoiceDelayMs: Long = 0L
    @Volatile
    private var pendingCardObtainEffectOwnershipCompatEnabled: Boolean = true
    @Volatile
    private var modNameMigrationInFlight = false
    private var modNameMigrationInsufficientNoticeShown = false
    private var modNameMigrationFailureSuppressed = false
    private var pendingFailedModNameMigrationResult: ModManifestNameMigrationResult? = null
    private var nextWorkshopJarSelectionRequestId = 1L
    @Volatile
    private var mtsComponentUpdateCheckInFlight = false
    @Volatile
    private var mtsComponentUpdateDismissedForSession = false
    @Volatile
    private var easyTierRoomBrowserLoadInFlight = false
    @Volatile
    private var easyTierRoomBrowserReloadPending = false
    @Volatile
    private var easyTierRoomBrowserReloadPendingShowLoading = false
    private var lastQueuedEasyTierKickKey = ""
    private var lastEasyTierFailureNoticeKey = ""
    @Volatile
    private var steamAchievementLoadInFlight = false

    var uiState by mutableStateOf(UiState())
        private set

    internal fun replaceUiStateForBenchmark(state: UiState) {
        uiState = state
    }

    private val modManagementController = MainModManagementController(
        object : MainModManagementController.Host {
            override fun canEditMainScreenState(): Boolean {
                return this@MainScreenViewModel.canEditMainScreenState()
            }

            override fun isBusy(): Boolean {
                return uiState.busy
            }

            override fun setBusy(
                busy: Boolean,
                message: UiText?,
                operation: UiBusyOperation,
                progressPercent: Int?
            ) {
                this@MainScreenViewModel.setBusy(busy, message, operation, progressPercent)
            }

            override fun republish(host: Activity) {
                this@MainScreenViewModel.republish(host)
            }

            override fun emitEffect(effect: Effect) {
                _effects.tryEmit(effect)
            }
        }
    )

    fun refresh(host: Activity) {
        if (initialRefreshInFlight) {
            initialRefreshHostReference = WeakReference(host)
            pendingRefreshAfterInitial = true
            return
        }
        refreshNow(host)
    }

    fun setQuickRendererBackend(host: Activity, backend: RendererBackend) {
        if (uiState.busy || uiState.gameProcessRunning || uiState.launchInFlight) {
            return
        }
        val decision = RendererBackendResolver.resolve(
            context = host,
            requestedSurfaceBackend = LauncherPreferences.readRenderSurfaceBackend(host),
            selectionMode = LauncherPreferences.readRendererSelectionMode(host),
            manualBackend = LauncherPreferences.readManualRendererBackend(host),
        )
        if (decision.availableBackends.none { it.backend == backend && it.available }) {
            _effects.tryEmit(
                Effect.ShowSnackbar(UiText.StringResource(R.string.main_renderer_quick_unavailable)),
            )
            republish(host)
            return
        }
        LauncherPreferences.saveManualRendererBackend(host, backend)
        LauncherPreferences.saveRendererSelectionMode(host, RendererSelectionMode.MANUAL)
        republish(host)
    }

    fun restoreQuickRendererAuto(host: Activity) {
        if (uiState.busy || uiState.gameProcessRunning || uiState.launchInFlight) {
            return
        }
        LauncherPreferences.saveRendererSelectionMode(host, RendererSelectionMode.AUTO)
        republish(host)
    }

    internal fun syncQuickRendererState(host: Activity) {
        uiState = uiState.withCurrentRenderer(host)
    }

    private fun refreshNow(host: Activity) {
        if (!launchInFlight) clearLaunchInFlightState(clearPendingEnabledModSizeWarning = false)
        startInitialRefreshInBackground(host)
    }

    private fun maybeSyncAgentPatchCatalogue(host: Activity, storageAccessible: Boolean) {
        agentPatchCatalogueHostReference = WeakReference(host)
        if (!storageAccessible || agentPatchCatalogueSyncInFlight || agentPatchCatalogueSynced) return
        agentPatchCatalogueSyncInFlight = true
        val appContext = host.applicationContext
        viewModelScope.launch {
            try {
                val changed = AgentPatchCatalogueService.refreshIndex(appContext)
                agentPatchCatalogueSynced = true
                if (changed) {
                    agentPatchCatalogueHostReference?.get()
                        ?.takeUnless { it.isFinishing || it.isDestroyed }
                        ?.let(::refreshAgentPatchCatalogueAvailability)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(LOGCAT_TAG, "AI patch catalogue sync failed; keeping the cached index", error)
            } finally {
                agentPatchCatalogueSyncInFlight = false
            }
        }
    }

    /** Catalogue changes only affect badges, never the list's initialization/lifetime. */
    fun refreshAgentPatchCatalogueAvailability(host: Activity) {
        val appContext = host.applicationContext
        viewModelScope.launch {
            val parents = withContext(Dispatchers.IO) {
                AgentPatchCatalogueService.readCachedParentModIds(appContext)
            }
            modManagementController.refreshAgentPatchCatalogueAvailability(parents)
            uiState = uiState.withAgentPatchCatalogueAvailability(parents)
        }
    }

    fun refreshIfStale(host: Activity) {
        val gameProcessRunning = GameLaunchReturnTracker.isGameProcessRunning(host)
        if (uiState.gameProcessRunning != gameProcessRunning) {
            uiState = uiState.copy(gameProcessRunning = gameProcessRunning)
        }
        if (uiState.initializing) {
            startInitialRefreshInBackground(host)
            return
        }
        val now = SystemClock.elapsedRealtime()
        val lastRefreshAt = lastFullRefreshAtElapsedMs
        if (lastRefreshAt != null && now - lastRefreshAt < PASSIVE_REFRESH_DEBOUNCE_MS) {
            return
        }
        refresh(host)
    }

    fun onGameReturnAnalysisSettled(host: Activity, clearLaunchInFlight: Boolean = true) {
        if (clearLaunchInFlight) {
            clearLaunchInFlightState()
        }
        val gameProcessRunning = GameLaunchReturnTracker.isGameProcessRunning(host)
        if (uiState.gameProcessRunning != gameProcessRunning) {
            uiState = uiState.copy(gameProcessRunning = gameProcessRunning)
        }
    }

    private data class InitialRefreshPreparation(
        val storageIssue: StorageIssueUi?,
        val dependencyAvailability: DependencyAvailabilitySnapshot,
        val modSuggestions: Map<String, String>,
        val readModSuggestionKeys: Set<String>,
    )

    private fun startInitialRefreshInBackground(host: Activity) {
        if (initialRefreshInFlight || host.isFinishing || host.isDestroyed) {
            if (initialRefreshInFlight) {
                initialRefreshHostReference = WeakReference(host)
                pendingRefreshAfterInitial = true
            }
            return
        }
        initialRefreshInFlight = true
        initialRefreshHostReference = WeakReference(host)
        val generation = ++initialRefreshGeneration
        val previewSavedProfiles = !uiState.hasLoadedModSnapshot
        uiState = uiState.copy(initializing = true, controlsEnabled = false)
        initialRefreshExecutor.execute {
            // Publish persisted labels before any storage preparation or mod scan. Do not
            // acquire the controller monitor or prune against an incomplete scan.
            if (previewSavedProfiles) {
                runCatching { ModLaunchProfileStore().readOnly(host) }
                    .onSuccess { profiles ->
                        host.runOnUiThread {
                            if (generation == initialRefreshGeneration && initialRefreshInFlight) {
                                uiState = uiState.copy(
                                    modLaunchProfiles = profiles.profiles,
                                    activeModLaunchProfileId = profiles.activeProfileId,
                                    modLaunchProfileAutoSave = profiles.autoSave,
                                )
                            }
                        }
                    }
                    .onFailure { Log.w(LOGCAT_TAG, "Failed to preview saved mod profiles", it) }
            }
            val preparationResult = runCatching {
                val storageIssue = detectStorageIssue(host)
                val dependencyAvailability = resolveDependencyAvailability(host)
                InitialRefreshPreparation(
                    storageIssue = storageIssue,
                    dependencyAvailability = dependencyAvailability,
                    modSuggestions = ModSuggestionService.loadCachedSuggestionMap(host),
                    readModSuggestionKeys = ModSuggestionReadStateStore.loadReadKeys(host),
                )
            }
            val refreshFailure = preparationResult.fold(
                onSuccess = { preparation ->
                    runCatching {
                        modManagementController.refresh(
                            host = host,
                            storageAccessible = preparation.storageIssue == null,
                        )
                    }.exceptionOrNull()
                },
                onFailure = { it },
            )
            host.runOnUiThread {
                val activeHost = initialRefreshHostReference?.get()
                    ?.takeUnless { it.isFinishing || it.isDestroyed }
                    ?: host.takeUnless { it.isFinishing || it.isDestroyed }
                if (generation != initialRefreshGeneration) {
                    return@runOnUiThread
                }
                initialRefreshInFlight = false
                if (activeHost == null) {
                    // A configuration change can destroy the launching Activity while the
                    // snapshot is being built. Leave the VM restartable for the replacement UI.
                    uiState = uiState.copy(initializing = true, controlsEnabled = false)
                    return@runOnUiThread
                }
                if (refreshFailure != null) {
                    pendingRefreshAfterInitial = false
                    pendingRepublishAfterInitial = false
                    Log.e(LOGCAT_TAG, "Background mod refresh failed", refreshFailure)
                    // Keep the last good snapshot; a later explicit refresh can retry.
                    uiState = uiState.copy(initializing = false, controlsEnabled = uiState.storageIssue == null)
                    _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString(
                        refreshFailure.message ?: "Mod refresh failed",
                    )))
                    return@runOnUiThread
                }

                val preparation = preparationResult.getOrThrow()
                currentModSuggestions = preparation.modSuggestions
                currentReadModSuggestionKeys = preparation.readModSuggestionKeys
                initialRefreshHostReference = null

                val shouldRefreshAgain = pendingRefreshAfterInitial
                val shouldRepublish = pendingRepublishAfterInitial
                pendingRefreshAfterInitial = false
                pendingRepublishAfterInitial = false
                publishUiState(
                    host = activeHost,
                    hasJar = preparation.dependencyAvailability.hasJar,
                    hasMts = preparation.dependencyAvailability.hasMts,
                    hasBaseMod = preparation.dependencyAvailability.hasBaseMod,
                    hasStsLib = preparation.dependencyAvailability.hasStsLib,
                    hasRuntimeCompat = preparation.dependencyAvailability.hasRuntimeCompat,
                    hasFloatingTools = preparation.dependencyAvailability.hasFloatingTools,
                    hasRamSaver = preparation.dependencyAvailability.hasRamSaver,
                    storageIssue = preparation.storageIssue,
                    hasLoadedModSnapshot = true,
                )
                refreshSteamAchievementCache(activeHost)
                syncEasyTierProcessEventReceiver(activeHost)
                syncEasyTierRoomSelection(activeHost)
                lastFullRefreshAtElapsedMs = SystemClock.elapsedRealtime()
                maybeStartStoredModNameMigration(activeHost)
                maybePromptPendingWorkshopJarSelection(activeHost)
                maybeSyncAgentPatchCatalogue(activeHost, storageAccessible = preparation.storageIssue == null)
                when {
                    shouldRefreshAgain -> refreshNow(activeHost)
                    shouldRepublish -> republish(activeHost)
                }
            }
        }
    }

    fun syncEasyTierUi(host: Activity) {
        syncEasyTierProcessEventReceiver(host)
        syncEasyTierRoomSelection(host)
        val indicator = resolveEasyTierIndicatorAvailability(host)
        uiState = uiState.copy(
            easyTierIndicator = indicator,
        )
    }

    fun dismissEasyTierKickDialog(context: Context) {
        if (uiState.pendingEasyTierKickDialog == null) {
            return
        }
        uiState = uiState.copy(pendingEasyTierKickDialog = null)
        // Record the acknowledgement so the persisted kicked snapshot does not re-open this dialog
        // on the next cold start.
        runCatching {
            EasyTierKickAckStore.writeAcknowledgedEventKey(context, lastQueuedEasyTierKickKey)
        }.onFailure { failure ->
            Log.w(LOGCAT_TAG, "Failed to persist EasyTier kick dialog acknowledgement", failure)
        }
    }

    suspend fun refreshWorkshopDownloadCards(host: Activity): Boolean {
        val (loadedTasks, workshopRecords) = withContext(Dispatchers.IO) {
            val tasks = WorkshopDownloadCenterStore.loadLauncherCardTasksWithRecovery(host)
            // Read after task recovery so completion which the market has already seen is
            // still detected from disk even when the shared task store has no active entry.
            tasks to WorkshopMetadataStore(host).list()
        }
        val hasSettledDownload = hasSettledWorkshopDownloads(WorkshopDownloadCenterStore.tasks, loadedTasks)
        WorkshopDownloadCenterStore.replaceLauncherCardTasksInMemory(loadedTasks)

        val update = updateWorkshopModCards(uiState.optionalMods, loadedTasks)
        if (update.mods != uiState.optionalMods) {
            uiState = uiState.copy(optionalMods = update.mods)
        }
        if (uiState.hasLoadedModSnapshot && uiState.storageIssue == null &&
            (update.needsInstalledModsRefresh || hasSettledDownload ||
                hasUnscannedWorkshopRecords(modManagementController.scannedWorkshopRecords, workshopRecords, loadedTasks))
        ) {
            refresh(host)
        }
        return update.hasActiveDownloads
    }

    private fun clearNewlyImportedHighlights(host: Activity) {
        if (uiState.optionalMods.none { it.newlyImported }) {
            return
        }
        modManagementController.clearNewlyImportedHighlights(host)
        republish(host)
    }

    fun syncModSuggestionsIfNeeded(host: Activity) {
        val cachedSuggestions = ModSuggestionService.loadCachedSuggestionMap(host)
        if (cachedSuggestions != currentModSuggestions) {
            currentModSuggestions = cachedSuggestions
            uiState = uiState.copy(modSuggestions = currentModSuggestions)
        }

        val selectedSource = UpdateMirrorManager.current(host)
        val syncSignature = "${ModSuggestionService.currentLocaleKey(host)}|${selectedSource.id}"
        if (modSuggestionSyncInProgress || lastSuccessfulModSuggestionSyncSignature == syncSignature) {
            return
        }

        modSuggestionSyncInProgress = true
        suggestionExecutor.execute {
            val result = runCatching {
                ModSuggestionService.sync(host, selectedSource)
            }.getOrNull()
            host.runOnUiThread {
                modSuggestionSyncInProgress = false
                if (host.isFinishing || host.isDestroyed || result == null) {
                    return@runOnUiThread
                }

                lastSuccessfulModSuggestionSyncSignature = syncSignature
                currentModSuggestions = result.snapshot.suggestions
                uiState = uiState.copy(modSuggestions = currentModSuggestions)
                if (result.contentChanged) {
                    _effects.tryEmit(
                        Effect.ShowDialog(
                            title = UiText.StringResource(R.string.main_mod_suggestion_update_title),
                            message = UiText.StringResource(R.string.main_mod_suggestion_update_message)
                        )
                    )
                }
            }
        }
    }

    fun syncSteamCloudIndicatorIfNeeded(
        host: Activity,
        force: Boolean = false,
        userInitiated: Boolean = force,
    ): Boolean {
        steamCloudUiEvents?.retry()
        val pending = SteamCloudGameReturn.pending(host)
        if (!isSteamCloudSaveModeEnabled(host)) {
            pending?.let { SteamCloudGameReturn.consume(host, it.launch) }
            clearSteamCloudIndicatorState(syncDisabled = LauncherPreferences.isSteamCloudSyncDisabled(host),
                unavailableState = SteamCloudIndicatorState.INDEPENDENT)
            return false
        }
        ensureSteamCloudProcessEventReceiverRegistered(host)
        if (!shouldRequestSteamCloudCheck(pending?.launch, uiState.busy, steamCloudCheckInFlight || steamCloudSyncInFlight)) return false
        if (pending != null) {
            dispatchSteamCloudReturn(host, pending)
            return true
        }
        val authRead = SteamCloudAuthStore.readCmAuthMaterialWithStatus(host)
        if (authRead.readFailed) return false
        val authMaterial = authRead.material
        if (authMaterial == null) {
            clearSteamCloudIndicatorState()
            return false
        }
        if (!force && !isSteamCloudStatusRefreshDue(
                lastCheckedAtMs = resolveRecentSteamCloudCheckAtMs(host),
                nowMs = System.currentTimeMillis(),
                refreshIntervalMs = STEAM_CLOUD_STATUS_REFRESH_INTERVAL_MS,
            )
        ) {
            return false
        }

        return startSteamCloudCheck(host, authMaterial.steamId64, userInitiated, null)
    }

    private fun startSteamCloudCheck(host: Activity, steamId: String, userInitiated: Boolean,
        pending: SteamCloudGameReturn.Pending?): Boolean {
        steamCloudCheckInFlight = true
        steamCloudSyncInFlight = false
        if (pending == null) {
            steamCloudSyncCancelRequested = false
            pendingSteamCloudManualBackgroundLaunch = false
        }
        val receiver = buildSteamCloudSyncReceiver(host)
        uiState = uiState.copy(
            steamCloudIndicator = SteamCloudIndicatorUi(
                visible = true,
                state = if (steamCloudSyncCancelRequested) SteamCloudIndicatorState.CANCELLING else SteamCloudIndicatorState.CHECKING,
                plan = null,
                errorSummary = "",
                failureCategory = null,
                syncDirection = null,
                progressMessage = "",
                progressPercent = null,
                progressCurrentPath = "",
                backgroundUploadReady = false,
                backgroundLaunchQueued = pendingSteamCloudManualBackgroundLaunch,
            )
        )
        val started = SteamCloudSyncProcessService.startCheckAndSync(
            context = host,
            expectedSteamId = steamId,
            returnedLaunch = pending?.launch,
            returnScope = pending?.scope,
            userInitiated = userInitiated,
            // Freeze managed saves before planning so regular and background uploads never read
            // live files after a game JVM is allowed to take their lease.
            allowBackgroundUpload = true,
            receiver = receiver,
        )
        // startCheckAndSync reports foreground-service launch rejection through the same receiver.
        // Keep this session current so that failure event can replace CHECKING with FAILED.
        return started
    }

    fun onEasyTierVpnPermissionRequired(host: Activity) {
        if (uiState.busy) {
            return
        }
        publishEasyTierPermissionRequired(
            host = host,
            extraLines = listOf("vpn_permission_request_started_from_ui=true"),
        )
    }

    fun onEasyTierVpnPermissionResult(host: Activity, granted: Boolean) {
        if (granted && EasyTierPermissionCoordinator.hasVpnPermission(host)) {
            val pendingCreation = pendingEasyTierRoomCreation
            val pendingJoin = pendingEasyTierRoomJoin
            pendingEasyTierRoomCreation = null
            pendingEasyTierRoomJoin = null
            when {
                pendingCreation != null -> createEasyTierRoom(
                    host,
                    pendingCreation.roomId,
                    pendingCreation.description,
                    pendingCreation.password,
                    pendingCreation.allowNewJoins,
                )
                pendingJoin != null -> joinEasyTierSharedRoom(
                    host,
                    roomId = pendingJoin.roomId,
                    password = pendingJoin.password,
                )
                else -> onConnectEasyTier(host)
            }
            return
        }
        val deniedSummary = host.getString(R.string.main_easytier_vpn_permission_denied)
        pendingEasyTierRoomCreation = null
        pendingEasyTierRoomJoin = null
        clearEasyTierRoomCreation(
            host = host,
            errorSummary = deniedSummary,
        )
        publishEasyTierPermissionRequired(
            host = host,
            summaryOverride = deniedSummary,
            extraLines = listOf("vpn_permission_denied_from_ui=true"),
        )
        emitEasyTierFailureNotice(host, deniedSummary)
    }

    fun queueEasyTierRoomCreation(
        roomId: String,
        description: String,
        password: String,
        allowNewJoins: Boolean,
    ) {
        val normalizedRoomId = roomId.trim()
        pendingEasyTierRoomCreation = PendingEasyTierRoomCreation(
            roomId = normalizedRoomId,
            description = description.trim().take(EASY_TIER_ROOM_DESCRIPTION_MAX_LENGTH),
            // Not trimmed: the server preserves whitespace in passwords.
            password = password.take(EASY_TIER_ROOM_PASSWORD_MAX_LENGTH),
            allowNewJoins = allowNewJoins,
        )
        uiState = uiState.copy(
            easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                creating = true,
                creatingRoomId = normalizedRoomId,
                roomInfoStale = false,
                errorSummary = "",
            )
        )
    }

    /**
     * Starts joining a room that arrived as a shared clipboard invitation. The password travels
     * with the invitation, so the normal password prompt is skipped when one is present.
     */
    fun joinEasyTierSharedRoom(host: Activity, roomId: String, password: String) {
        val normalizedRoomId = roomId.trim()
        if (normalizedRoomId.isBlank()) {
            return
        }
        selectEasyTierRoom(host, normalizedRoomId)
        onConnectEasyTier(
            host = host,
            roomIdOverride = normalizedRoomId,
            password = password.take(EASY_TIER_ROOM_PASSWORD_MAX_LENGTH),
        )
    }

    /** Remembers a shared-room join to resume after the system VPN permission dialog returns. */
    fun queueEasyTierSharedRoomJoin(roomId: String, password: String) {
        pendingEasyTierRoomJoin = PendingEasyTierRoomJoin(
            roomId = roomId.trim(),
            password = password.take(EASY_TIER_ROOM_PASSWORD_MAX_LENGTH),
        )
    }

    fun queueEasyTierRoomConnection(host: Activity, password: String?) {
        val roomId = resolveRequestedEasyTierRoomId(
            host,
            EasyTierSessionController.currentSnapshot(host),
        )
        queueEasyTierSharedRoomJoin(
            roomId,
            password ?: EasyTierCredentialStore.roomPassword(host, roomId),
        )
    }

    fun onConnectEasyTier(
        host: Activity,
        roomIdOverride: String? = null,
        roomDescriptionWhenCreating: String = "",
        allowNewJoinsWhenCreating: Boolean? = null,
        createOnly: Boolean = false,
        password: String? = null,
    ) {
        if (uiState.busy) {
            return
        }
        val config = EasyTierConfigRepository.current()
        if (!config.canConnect) {
            val snapshot = EasyTierSessionController.persistSnapshot(
                context = host,
                snapshot = EasyTierSessionController.buildInitialSnapshot(host, config),
                extraLines = listOf("connect_blocked_from_ui=config_unavailable"),
            )
            publishEasyTierIndicator(host, snapshot)
            clearEasyTierRoomCreation(
                host = host,
                errorSummary = host.getString(R.string.main_easytier_config_missing),
            )
            emitEasyTierFailureNotice(host, host.getString(R.string.main_easytier_config_missing))
            return
        }

        syncEasyTierProcessEventReceiver(host)
        if (!EasyTierPermissionCoordinator.hasVpnPermission(host)) {
            publishEasyTierPermissionRequired(
                host = host,
                extraLines = listOf("vpn_prepare_required_before_connect_from_ui=true"),
            )
            return
        }

        val current = EasyTierSessionController.currentSnapshot(host)
        val requestedRoomId = roomIdOverride?.trim().orEmpty()
            .ifBlank { resolveRequestedEasyTierRoomId(host, current) }
        val connectingSnapshot = EasyTierSessionController.persistSnapshot(
            context = host,
            snapshot = EasyTierSessionController.buildConnectingSnapshot(
                config = config,
                mode = config.defaultMode,
                roomId = requestedRoomId,
                userInitiated = true,
            ),
            extraLines = listOf("connect_requested_from_ui=true"),
        )
        publishEasyTierIndicator(host, connectingSnapshot)
        EasyTierSessionController.requestConnect(
            context = host,
            mode = config.defaultMode,
            roomId = requestedRoomId,
            userInitiated = true,
            receiver = buildEasyTierConnectionReceiver(host),
            roomDescriptionWhenCreating = roomDescriptionWhenCreating,
            allowNewJoinsWhenCreating = allowNewJoinsWhenCreating,
            createOnly = createOnly,
            // A null password means "use whatever was remembered for this room"; an explicit value
            // comes from the prompt and takes precedence.
            password = password
                ?: EasyTierCredentialStore.roomPassword(host, requestedRoomId),
        )
    }

    fun refreshEasyTierRooms(
        host: Activity,
        forceRoomInfoReload: Boolean = false,
        showLoading: Boolean = true,
    ) {
        val config = EasyTierConfigRepository.current()
        if (config.roomApiBaseUrl.isBlank()) {
            uiState = uiState.copy(
                easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                    currentPlayerId = resolveEasyTierCurrentPlayerId(host),
                    rooms = emptyList(),
                    selectedRoom = null,
                    loading = false,
                    refreshingRoomInfo = false,
                    roomInfoStale = false,
                    errorSummary = host.getString(R.string.main_easytier_config_missing),
                    lastLoadedAtMs = System.currentTimeMillis(),
                )
            )
            return
        }
        if (easyTierRoomBrowserLoadInFlight) {
            easyTierRoomBrowserReloadPending = easyTierRoomBrowserReloadPending || forceRoomInfoReload
            easyTierRoomBrowserReloadPendingShowLoading =
                easyTierRoomBrowserReloadPendingShowLoading || showLoading
            return
        }
        easyTierRoomBrowserLoadInFlight = true
        val previous = uiState.easyTierRoomBrowser
        uiState = uiState.copy(
            easyTierRoomBrowser = previous.copy(
                currentPlayerId = resolveEasyTierCurrentPlayerId(host),
                loading = previous.loading || showLoading,
                errorSummary = "",
            )
        )
        diagnosticsExecutor.execute {
            val result = runCatching {
                val client = EasyTierRoomApiClient(host)
                val rooms = client.listRooms().filter { room -> room.closedAtMs <= 0L }
                val rawSelectedRoomId = previous.preferredRoomId
                    .ifBlank { resolveRequestedEasyTierRoomId(host, EasyTierSessionController.currentSnapshot(host)) }
                val listedRoomIds = rooms.map { room -> room.roomId }.toSet()
                val selectedRoomId = rawSelectedRoomId.takeIf { roomId ->
                    roomId.isNotBlank() && listedRoomIds.contains(roomId)
                }.orEmpty()
                val shouldLoadSelected = forceRoomInfoReload ||
                    previous.selectedRoom?.roomId != selectedRoomId
                val selectedRoom = if (selectedRoomId.isNotBlank() && shouldLoadSelected) {
                    client.fetchRoomInfo(selectedRoomId)
                } else if (previous.selectedRoom?.roomId == selectedRoomId) {
                    previous.selectedRoom
                } else {
                    null
                }
                val snapshot = EasyTierSessionController.currentSnapshot(host)
                val preserveActiveSelection = previous.selectedRoom != null &&
                    previous.selectedRoom.roomId == snapshot.roomId.trim() &&
                    snapshot.status !in setOf(
                        EasyTierConnectionStatus.IDLE,
                        EasyTierConnectionStatus.PERMISSION_REQUIRED,
                        EasyTierConnectionStatus.DISCONNECTED,
                        EasyTierConnectionStatus.FAILED,
                    )
                val effectiveSelectedRoomId = selectedRoomId.ifBlank {
                    previous.selectedRoom?.roomId.takeIf { preserveActiveSelection }.orEmpty()
                }
                Triple(
                    rooms,
                    effectiveSelectedRoomId,
                    selectedRoom ?: previous.selectedRoom.takeIf { preserveActiveSelection },
                )
            }
            host.runOnUiThread {
                easyTierRoomBrowserLoadInFlight = false
                val selectionChangedDuringLoad =
                    uiState.easyTierRoomBrowser.preferredRoomId != previous.preferredRoomId
                result.onSuccess { (rooms, selectedRoomId, selectedRoom) ->
                    val preservedActiveSelection = selectedRoomId.isNotBlank() &&
                        rooms.none { room -> room.roomId == selectedRoomId } &&
                        selectedRoom?.roomId == selectedRoomId
                    val currentBrowser = uiState.easyTierRoomBrowser
                    uiState = uiState.copy(
                        easyTierRoomBrowser = currentBrowser.copy(
                            currentPlayerId = resolveEasyTierCurrentPlayerId(host),
                            preferredRoomId = if (selectionChangedDuringLoad) {
                                currentBrowser.preferredRoomId
                            } else {
                                selectedRoomId
                            },
                            rooms = rooms,
                            selectedRoom = if (selectionChangedDuringLoad) {
                                currentBrowser.selectedRoom
                            } else {
                                selectedRoom?.takeIf { room -> room.closedAtMs <= 0L }
                            },
                            loading = false,
                            refreshingRoomInfo = if (selectionChangedDuringLoad) {
                                currentBrowser.refreshingRoomInfo
                            } else {
                                false
                            },
                            roomInfoStale = if (selectionChangedDuringLoad) {
                                currentBrowser.roomInfoStale
                            } else {
                                preservedActiveSelection
                            },
                            errorSummary = if (selectionChangedDuringLoad) {
                                currentBrowser.errorSummary
                            } else if (preservedActiveSelection) {
                                host.getString(R.string.main_easytier_room_info_stale)
                            } else {
                                ""
                            },
                            lastLoadedAtMs = System.currentTimeMillis(),
                        )
                    )
                }.onFailure { error ->
                    val currentBrowser = uiState.easyTierRoomBrowser
                    val activeSnapshot = EasyTierSessionController.currentSnapshot(host)
                    val preserveSelectedRoom = currentBrowser.selectedRoom?.let { room ->
                        shouldPreserveEasyTierRoomSelection(
                            selectedRoomId = room.roomId,
                            activeRoomId = activeSnapshot.roomId,
                            activeState = activeSnapshot.status,
                            errorStatusCode = (error as? EasyTierRoomApiHttpException)?.statusCode,
                        )
                    } == true
                    if (!selectionChangedDuringLoad && !preserveSelectedRoom) {
                        persistEasyTierRoomSelection(host, "")
                    }
                    uiState = uiState.copy(
                        easyTierRoomBrowser = currentBrowser.copy(
                            currentPlayerId = resolveEasyTierCurrentPlayerId(host),
                            preferredRoomId = if (selectionChangedDuringLoad || preserveSelectedRoom) {
                                currentBrowser.preferredRoomId
                            } else {
                                ""
                            },
                            selectedRoom = if (selectionChangedDuringLoad || preserveSelectedRoom) {
                                currentBrowser.selectedRoom
                            } else {
                                null
                            },
                            loading = false,
                            refreshingRoomInfo = if (selectionChangedDuringLoad) {
                                currentBrowser.refreshingRoomInfo
                            } else {
                                false
                            },
                            roomInfoStale = if (selectionChangedDuringLoad) {
                                currentBrowser.roomInfoStale
                            } else {
                                preserveSelectedRoom
                            },
                            errorSummary = easyTierRoomErrorMessage(host, error),
                            lastLoadedAtMs = System.currentTimeMillis(),
                        )
                    )
                }
                if (easyTierRoomBrowserReloadPending) {
                    easyTierRoomBrowserReloadPending = false
                    val pendingShowLoading = easyTierRoomBrowserReloadPendingShowLoading
                    easyTierRoomBrowserReloadPendingShowLoading = false
                    refreshEasyTierRooms(
                        host,
                        forceRoomInfoReload = true,
                        showLoading = pendingShowLoading,
                    )
                }
            }
        }
    }

    fun refreshSteamAchievements(host: Activity) {
        if (steamAchievementLoadInFlight) return
        val auth = SteamCloudAuthStore.readAuthMaterial(host)
        if (auth == null || auth.steamId64.isBlank()) {
            uiState = uiState.copy(
                steamAchievements = uiState.steamAchievements.copy(
                    accountName = "",
                    loading = false,
                    errorSummary = host.getString(R.string.main_steam_achievements_sign_in_required),
                    localUploadCount = 0,
                )
            )
            return
        }
        val previous = uiState.steamAchievements
        val cached = SteamAchievementService.readCached(host.applicationContext, auth.steamId64)
        val initialAchievements = when {
            previous.accountName == auth.accountName && previous.achievements.isNotEmpty() ->
                previous.achievements
            cached != null -> cached.achievements
            else -> SteamAchievementService.buildSnapshot(
                steamId64 = auth.steamId64,
                unlockedApiNames = emptySet(),
                fetchedAtMs = 0L,
                fromCache = false,
            ).achievements
        }
        steamAchievementLoadInFlight = true
        uiState = uiState.copy(
            steamAchievements = previous.copy(
                accountName = auth.accountName,
                achievements = initialAchievements,
                loading = true,
                errorSummary = "",
                fromCache = cached != null || previous.fromCache,
                lastLoadedAtMs = cached?.fetchedAtMs ?: previous.lastLoadedAtMs,
                pendingUploadCount = SteamAchievementSyncService.pendingIds(host).size,
            )
        )
        steamAchievementExecutor.execute {
            val cmResult = runCatching {
                SteamAchievementService.fetchViaCm(
                    context = host.applicationContext,
                    accountName = auth.accountName,
                    refreshToken = auth.refreshToken,
                    steamId64 = auth.steamId64,
                )
            }
            val cached = if (cmResult.isFailure) {
                SteamAchievementService.readCached(host.applicationContext, auth.steamId64)
            } else null
            val localUploadCount = cmResult.getOrNull()?.let { snapshot ->
                val remoteUnlocked = snapshot.achievements
                    .asSequence()
                    .filter { it.unlocked }
                    .map { it.apiName }
                    .toSet()
                SteamAchievementSyncService.localAchievementsMissingFromSteam(
                    host.applicationContext,
                    remoteUnlocked,
                ).size
            } ?: 0
            host.runOnUiThread {
                steamAchievementLoadInFlight = false
                val current = uiState.steamAchievements
                cmResult.onSuccess { snapshot ->
                    uiState = uiState.copy(
                        steamAchievements = current.copy(
                            accountName = auth.accountName,
                            achievements = snapshot.achievements,
                            loading = false,
                            errorSummary = "",
                            fromCache = false,
                            lastLoadedAtMs = snapshot.fetchedAtMs,
                            pendingUploadCount = SteamAchievementSyncService.pendingIds(host).size,
                            localUploadCount = localUploadCount,
                        )
                    )
                }.onFailure { error ->
                    if (cached != null) {
                        uiState = uiState.copy(
                            steamAchievements = current.copy(
                                accountName = auth.accountName,
                                achievements = cached.achievements,
                                loading = false,
                                errorSummary = host.getString(
                                    R.string.main_steam_achievements_cache_refresh_failed,
                                    steamAchievementErrorMessage(error),
                                ),
                                fromCache = true,
                                lastLoadedAtMs = cached.fetchedAtMs,
                                pendingUploadCount = SteamAchievementSyncService.pendingIds(host).size,
                                localUploadCount = 0,
                            )
                        )
                    } else {
                        uiState = uiState.copy(
                            steamAchievements = current.copy(
                                accountName = auth.accountName,
                                loading = false,
                                errorSummary = error.message ?: host.getString(R.string.main_steam_achievements_load_failed),
                                fromCache = false,
                                pendingUploadCount = SteamAchievementSyncService.pendingIds(host).size,
                                localUploadCount = 0,
                            )
                        )
                    }
                }
            }
        }
    }

    private fun refreshSteamAchievementCache(host: Activity) {
        val auth = SteamCloudAuthStore.readAuthMaterial(host)
        if (auth == null || auth.steamId64.isBlank()) {
            val emptySnapshot = SteamAchievementService.buildSnapshot(
                steamId64 = "",
                unlockedApiNames = emptySet(),
                fetchedAtMs = 0L,
                fromCache = false,
            )
            uiState = uiState.copy(
                steamAchievements = SteamAchievementUi(
                    achievements = emptySnapshot.achievements,
                    errorSummary = host.getString(R.string.main_steam_achievements_sign_in_required),
                ),
            )
            return
        }
        val cached = SteamAchievementService.readCached(host.applicationContext, auth.steamId64)
        val snapshot = cached ?: SteamAchievementService.buildSnapshot(
            steamId64 = auth.steamId64,
            unlockedApiNames = emptySet(),
            fetchedAtMs = 0L,
            fromCache = false,
        )
        val current = uiState.steamAchievements
        uiState = uiState.copy(
            steamAchievements = current.copy(
                accountName = auth.accountName,
                achievements = snapshot.achievements,
                errorSummary = "",
                fromCache = cached != null,
                lastLoadedAtMs = cached?.fetchedAtMs,
            ),
        )
    }

    fun syncSteamAchievements(host: Activity) {
        if (steamAchievementLoadInFlight) return
        steamAchievementLoadInFlight = true
        uiState = uiState.copy(steamAchievements = uiState.steamAchievements.copy(loading = true, errorSummary = ""))
        SteamAchievementSyncService.syncAllLocalAchievementsAsync(host.applicationContext) { error ->
            host.runOnUiThread {
                steamAchievementLoadInFlight = false
                if (error != null) {
                    LauncherTransientNoticeBus.show(
                        host,
                        R.string.achievement_sync_failed,
                        Toast.LENGTH_LONG,
                    )
                }
                uiState = uiState.copy(
                    steamAchievements = uiState.steamAchievements.copy(
                        loading = false,
                        pendingUploadCount = SteamAchievementSyncService.pendingIds(host).size,
                    )
                )
                refreshSteamAchievements(host)
            }
        }
    }

    fun setSteamAchievementUnlocked(host: Activity, apiName: String, unlocked: Boolean) {
        if (steamAchievementLoadInFlight) return
        val auth = SteamCloudAuthStore.readAuthMaterial(host)
        if (
            auth == null ||
            auth.accountName.isBlank() ||
            auth.refreshToken.isBlank() ||
            auth.steamId64.isBlank()
        ) {
            uiState = uiState.copy(
                steamAchievements = uiState.steamAchievements.copy(
                    accountName = "",
                    loading = false,
                    errorSummary = host.getString(R.string.main_steam_achievements_sign_in_required),
                ),
            )
            return
        }
        val previous = uiState.steamAchievements
        steamAchievementLoadInFlight = true
        uiState = uiState.copy(
            steamAchievements = previous.copy(
                accountName = auth.accountName,
                loading = true,
                errorSummary = "",
            ),
        )
        steamAchievementExecutor.execute {
            val result = runCatching {
                SteamAchievementSyncService.setAchievementUnlocked(
                    context = host.applicationContext,
                    expectedAuth = auth,
                    apiName = apiName,
                    unlocked = unlocked,
                )
            }
            host.runOnUiThread {
                steamAchievementLoadInFlight = false
                val current = uiState.steamAchievements
                result.onSuccess { snapshot ->
                    uiState = uiState.copy(
                        steamAchievements = current.copy(
                            accountName = auth.accountName,
                            achievements = snapshot.achievements,
                            loading = false,
                            errorSummary = host.getString(
                                if (unlocked) {
                                    R.string.main_steam_achievements_debug_unlock_succeeded
                                } else {
                                    R.string.main_steam_achievements_debug_lock_succeeded
                                },
                            ),
                            fromCache = false,
                            lastLoadedAtMs = snapshot.fetchedAtMs,
                        ),
                    )
                }.onFailure { error ->
                    uiState = uiState.copy(
                        steamAchievements = current.copy(
                            accountName = auth.accountName,
                            loading = false,
                            errorSummary = error.message
                                ?: host.getString(R.string.main_steam_achievements_debug_mutation_failed),
                            fromCache = false,
                        ),
                    )
                }
            }
        }
    }

    private fun steamAchievementErrorMessage(error: Throwable): String {
        val message = error.message?.trim().orEmpty()
        return message.ifBlank { error::class.java.simpleName }
    }

    fun selectEasyTierRoom(host: Activity, roomId: String) {
        val normalized = roomId.trim()
        persistEasyTierRoomSelection(host, normalized)
        uiState = uiState.copy(
            easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                currentPlayerId = resolveEasyTierCurrentPlayerId(host),
                preferredRoomId = normalized,
                selectedRoom = null,
                refreshingRoomInfo = normalized.isNotBlank(),
                roomInfoStale = false,
                errorSummary = "",
            )
        )
        if (normalized.isBlank()) {
            uiState = uiState.copy(
                easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                    currentPlayerId = resolveEasyTierCurrentPlayerId(host),
                    selectedRoom = null,
                    refreshingRoomInfo = false,
                )
            )
            return
        }
        diagnosticsExecutor.execute {
            val result = runCatching { EasyTierRoomApiClient(host).fetchRoomInfo(normalized) }
            host.runOnUiThread {
                result.onSuccess { room ->
                    if (uiState.easyTierRoomBrowser.preferredRoomId == normalized) {
                        uiState = uiState.copy(
                            easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                                currentPlayerId = resolveEasyTierCurrentPlayerId(host),
                                selectedRoom = room,
                                refreshingRoomInfo = false,
                                roomInfoStale = false,
                                errorSummary = "",
                            )
                        )
                    }
                }.onFailure { error ->
                    if (uiState.easyTierRoomBrowser.preferredRoomId == normalized) {
                        persistEasyTierRoomSelection(host, "")
                        uiState = uiState.copy(
                            easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                                currentPlayerId = resolveEasyTierCurrentPlayerId(host),
                                preferredRoomId = "",
                                selectedRoom = null,
                                refreshingRoomInfo = false,
                                roomInfoStale = false,
                                errorSummary = easyTierRoomErrorMessage(host, error),
                            )
                        )
                    }
                }
            }
        }
    }

    fun createEasyTierRoom(
        host: Activity,
        roomId: String,
        description: String = "",
        password: String = "",
        allowNewJoins: Boolean = true,
    ) {
        val normalized = roomId.trim()
        if (normalized.isBlank()) {
            val message = host.getString(R.string.main_easytier_create_room_missing_id)
            uiState = uiState.copy(
                easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                    currentPlayerId = resolveEasyTierCurrentPlayerId(host),
                    creating = false,
                    creatingRoomId = "",
                    roomInfoStale = false,
                    errorSummary = message,
                )
            )
            _effects.tryEmit(
                Effect.ShowSnackbar(
                    message = UiText.DynamicString(message),
                    duration = LauncherTransientNoticeDuration.LONG,
                )
            )
            return
        }
        val previous = uiState.easyTierRoomBrowser
        uiState = uiState.copy(
            easyTierRoomBrowser = previous.copy(
                currentPlayerId = resolveEasyTierCurrentPlayerId(host),
                creating = true,
                creatingRoomId = normalized,
                roomInfoStale = false,
                errorSummary = "",
            )
        )
        val currentPlayerId = resolveEasyTierCurrentPlayerId(host)
        persistEasyTierRoomSelection(host, normalized)
        uiState = uiState.copy(
            easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                currentPlayerId = currentPlayerId,
                preferredRoomId = normalized,
                selectedRoom = null,
                refreshingRoomInfo = false,
                roomInfoStale = false,
            )
        )
        onConnectEasyTier(
            host = host,
            roomIdOverride = normalized,
            roomDescriptionWhenCreating = description
                .trim()
                .take(EASY_TIER_ROOM_DESCRIPTION_MAX_LENGTH),
            allowNewJoinsWhenCreating = allowNewJoins,
            createOnly = true,
            password = password.take(EASY_TIER_ROOM_PASSWORD_MAX_LENGTH),
        )
    }

    fun lockEasyTierRoom(host: Activity) {
        mutateEasyTierRoom(host, "lock")
    }

    fun unlockEasyTierRoom(host: Activity) {
        mutateEasyTierRoom(host, "unlock")
    }

    fun closeEasyTierRoom(host: Activity) {
        mutateEasyTierRoom(host, "close")
    }

    fun kickEasyTierRoomMember(
        host: Activity,
        targetPlayerId: String,
        message: String = "",
    ) {
        mutateEasyTierRoom(
            host = host,
            action = "kick",
            targetPlayerId = targetPlayerId,
            kickMessage = message,
        )
    }

    private fun mutateEasyTierRoom(
        host: Activity,
        action: String,
        targetPlayerId: String = "",
        kickMessage: String = "",
        fallbackToLocalDisconnectWhenUnauthorized: Boolean = false,
    ) {
        val selectedRoom = uiState.easyTierRoomBrowser.selectedRoom ?: return
        val currentPlayerId = resolveEasyTierCurrentPlayerId(host)
        if (selectedRoom.ownerPlayerId.trim() != currentPlayerId) {
            return
        }
        val targetMember = if (action == "kick") {
            selectedRoom.members.firstOrNull { member ->
                member.playerId.trim() == targetPlayerId.trim() &&
                    member.playerId.trim() != currentPlayerId
            } ?: return
        } else {
            null
        }
        uiState = uiState.copy(
            easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                currentPlayerId = currentPlayerId,
                mutating = true,
                errorSummary = "",
            )
        )
        diagnosticsExecutor.execute {
            val result = runCatching {
                val client = EasyTierRoomApiClient(host)
                val ownerToken = EasyTierCredentialStore.ownerToken(host, selectedRoom.roomId)
                val sessionToken = EasyTierCredentialStore.sessionToken(
                    host,
                    selectedRoom.roomId,
                    currentPlayerId,
                )
                if (action == "close" &&
                    fallbackToLocalDisconnectWhenUnauthorized &&
                    !hasEasyTierRoomOwnerCredential(ownerToken, sessionToken)
                ) {
                    host.runOnUiThread {
                        uiState = uiState.copy(
                            easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                                mutating = false,
                                errorSummary = "",
                            )
                        )
                        disconnectEasyTierLocally(host)
                    }
                    return@execute
                }
                when (action) {
                    "lock" -> client.lockRoom(
                        selectedRoom.roomId,
                        ownerToken,
                        sessionToken,
                    )
                    "unlock" -> client.unlockRoom(
                        selectedRoom.roomId,
                        ownerToken,
                        sessionToken,
                    )
                    "close" -> client.closeRoom(
                        selectedRoom.roomId,
                        ownerToken,
                        sessionToken,
                    )
                    "kick" -> client.kickMember(
                        roomId = selectedRoom.roomId,
                        ownerToken = ownerToken,
                        sessionToken = sessionToken,
                        targetPlayerId = targetMember?.playerId.orEmpty(),
                        message = kickMessage,
                    )
                    else -> error("Unsupported room action: $action")
                }
            }
            host.runOnUiThread {
                result.onSuccess { room ->
                    if (action == "close") {
                        EasyTierCredentialStore.clearRoom(host, room.roomId, currentPlayerId)
                    }
                    uiState = uiState.copy(
                        easyTierRoomBrowser = if (action == "close") {
                            persistEasyTierRoomSelection(host, "")
                            uiState.easyTierRoomBrowser.copy(
                                currentPlayerId = currentPlayerId,
                                preferredRoomId = "",
                                selectedRoom = null,
                                rooms = uiState.easyTierRoomBrowser.rooms.filterNot { item ->
                                    item.roomId == room.roomId
                                },
                                mutating = false,
                                roomInfoStale = false,
                                errorSummary = "",
                                lastLoadedAtMs = System.currentTimeMillis(),
                            )
                        } else {
                            uiState.easyTierRoomBrowser.copy(
                                currentPlayerId = currentPlayerId,
                                selectedRoom = room.takeIf { it.closedAtMs <= 0L },
                                mutating = false,
                                roomInfoStale = false,
                                errorSummary = "",
                                lastLoadedAtMs = System.currentTimeMillis(),
                            )
                        }
                    )
                    refreshEasyTierRooms(host, forceRoomInfoReload = true)
                    if (action == "close" &&
                        uiState.easyTierIndicator.roomId.trim() == room.roomId.trim() &&
                        shouldDisconnectEasyTierUiState(uiState.easyTierIndicator.state)
                    ) {
                        onDisconnectEasyTier(host)
                    }
                    val successMessage = if (action == "kick") {
                        host.getString(
                            R.string.main_easytier_member_kicked_success,
                            targetMember?.displayName?.ifBlank { targetMember.playerId }.orEmpty(),
                        )
                    } else {
                        val messageResId = when (action) {
                            "lock" -> R.string.main_easytier_room_locked_success
                            "unlock" -> R.string.main_easytier_room_unlocked_success
                            else -> R.string.main_easytier_room_closed_success
                        }
                        host.getString(messageResId, room.roomId)
                    }
                    _effects.tryEmit(
                        Effect.ShowSnackbar(
                            message = UiText.DynamicString(successMessage)
                        )
                    )
                }.onFailure { error ->
                    if (action == "close" &&
                        error is EasyTierRoomApiHttpException &&
                        error.statusCode in setOf(404, 410)
                    ) {
                        EasyTierCredentialStore.clearRoom(host, selectedRoom.roomId, currentPlayerId)
                        persistEasyTierRoomSelection(host, "")
                        uiState = uiState.copy(
                            easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                                currentPlayerId = currentPlayerId,
                                preferredRoomId = "",
                                selectedRoom = null,
                                rooms = uiState.easyTierRoomBrowser.rooms.filterNot { item ->
                                    item.roomId == selectedRoom.roomId
                                },
                                mutating = false,
                                roomInfoStale = false,
                                errorSummary = "",
                                lastLoadedAtMs = System.currentTimeMillis(),
                            )
                        )
                        refreshEasyTierRooms(host, forceRoomInfoReload = true)
                        disconnectEasyTierLocally(host)
                        return@onFailure
                    }
                    uiState = uiState.copy(
                        easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                            currentPlayerId = currentPlayerId,
                            mutating = false,
                            errorSummary = easyTierRoomErrorMessage(host, error),
                        )
                    )
                    _effects.tryEmit(
                        Effect.ShowSnackbar(
                            message = UiText.DynamicString(
                                easyTierRoomErrorMessage(host, error)
                            ),
                            duration = LauncherTransientNoticeDuration.LONG,
                        )
                    )
                }
            }
        }
    }

    fun onDisconnectEasyTier(host: Activity) {
        if (uiState.busy) {
            return
        }
        syncEasyTierProcessEventReceiver(host)
        val current = EasyTierSessionController.currentSnapshot(host)
        if (current.status == EasyTierConnectionStatus.DISCONNECTING) {
            return
        }
        val selectedRoom = uiState.easyTierRoomBrowser.selectedRoom
        val currentPlayerId = resolveEasyTierCurrentPlayerId(host)
        val canCloseSelectedRoom = selectedRoom?.let { room ->
            hasEasyTierRoomOwnerCredential(
                ownerToken = EasyTierCredentialStore.ownerToken(host, room.roomId),
                sessionToken = EasyTierCredentialStore.sessionToken(
                    host,
                    room.roomId,
                    currentPlayerId,
                ),
            )
        } == true
        if (!uiState.easyTierRoomBrowser.mutating &&
            shouldCloseEasyTierRoomWhenOwnerLeaves(
                state = current.status,
                activeRoomId = current.roomId,
                selectedRoomId = selectedRoom?.roomId.orEmpty(),
                ownerPlayerId = selectedRoom?.ownerPlayerId.orEmpty(),
                currentPlayerId = currentPlayerId,
            ) && canCloseSelectedRoom
        ) {
            mutateEasyTierRoom(
                host = host,
                action = "close",
                fallbackToLocalDisconnectWhenUnauthorized = true,
            )
            return
        }
        disconnectEasyTierLocally(host)
    }

    private fun disconnectEasyTierLocally(host: Activity) {
        val current = EasyTierSessionController.currentSnapshot(host)
        val disconnectingSnapshot = EasyTierSessionController.persistSnapshot(
            context = host,
            snapshot = current.copy(
                status = EasyTierConnectionStatus.DISCONNECTING,
                lastUpdatedAtMs = System.currentTimeMillis(),
                lastErrorSummary = "",
            ),
            extraLines = listOf("disconnect_requested_from_ui=true"),
        )
        publishEasyTierIndicator(host, disconnectingSnapshot)
        EasyTierSessionController.requestDisconnect(
            context = host,
            receiver = buildEasyTierConnectionReceiver(host),
        )
    }

    fun cancelSteamCloudCheck(host: Activity) {
        if (!steamCloudCheckInFlight) {
            return
        }
        steamCloudSyncCancelRequested = true
        pendingSteamCloudAutoLaunchAfterSync = false
        pendingSteamCloudManualBackgroundLaunch = false
        uiState = uiState.copy(steamCloudIndicator = uiState.steamCloudIndicator.copy(
            state = SteamCloudIndicatorState.CANCELLING,
            backgroundUploadReady = false,
            backgroundLaunchQueued = false,
        ))
        SteamCloudSyncProcessService.cancel(host)
    }

    fun cancelSteamCloudSync(host: Activity) {
        if (!steamCloudSyncInFlight) {
            return
        }
        steamCloudSyncCancelRequested = true
        pendingSteamCloudAutoLaunchAfterSync = false
        pendingSteamCloudManualBackgroundLaunch = false
        uiState = uiState.copy(steamCloudIndicator = uiState.steamCloudIndicator.copy(
            state = SteamCloudIndicatorState.CANCELLING,
            backgroundUploadReady = false,
            backgroundLaunchQueued = false,
        ))
        SteamCloudSyncProcessService.cancel(host)
    }

    internal fun onLaunchRequested(host: Activity): LaunchRequestAction {
        if (uiState.initializing || uiState.busy || launchInFlight) {
            return LaunchRequestAction.NONE
        }
        if (!uiState.hasImportedStsJar && !StsJarValidator.isValid(RuntimePaths.importedStsJar(host))) {
            return LaunchRequestAction.REQUIRE_GAME_JAR
        }
        if (steamCloudCheckInFlight || steamCloudSyncInFlight) {
            if (!pendingSteamCloudManualBackgroundLaunch) {
                pendingSteamCloudAutoLaunchAfterSync =
                    LauncherPreferences.isSteamCloudAutoLaunchAfterSyncEnabled(host)
            }
            return LaunchRequestAction.OPEN_STEAM_CLOUD_SHEET
        }
        if (LauncherPreferences.isSteamCloudSyncDisabled(host)) {
            clearSteamCloudIndicatorState(syncDisabled = true)
        }
        if (uiState.steamCloudIndicator.visible &&
            uiState.steamCloudIndicator.state in setOf(SteamCloudIndicatorState.CONNECTION_FAILED,
                SteamCloudIndicatorState.CONFLICT, SteamCloudIndicatorState.RECOVERY_REQUIRED,
                SteamCloudIndicatorState.CANCELLED)
        ) {
            pendingSteamCloudAutoLaunchAfterSync = false
            pendingSteamCloudManualBackgroundLaunch = false
            return LaunchRequestAction.OPEN_STEAM_CLOUD_SHEET
        }
        pendingSteamCloudAutoLaunchAfterSync = false
        pendingSteamCloudManualBackgroundLaunch = false
        onLaunch(host)
        return LaunchRequestAction.NONE
    }

    fun onLaunchAfterSteamCloudError(host: Activity) {
        if (uiState.busy || launchInFlight || steamCloudCheckInFlight || steamCloudSyncInFlight) {
            return
        }
        pendingSteamCloudAutoLaunchAfterSync = false
        pendingSteamCloudManualBackgroundLaunch = false
        onLaunch(host)
    }

    fun onUseLocalSteamCloudProgress(host: Activity, expectedPlan: SteamCloudUploadPlan? = uiState.steamCloudIndicator.plan) {
        if (uiState.busy || steamCloudCheckInFlight || steamCloudSyncInFlight) {
            return
        }
        if (!isSteamCloudSaveModeEnabled(host)) {
            clearSteamCloudIndicatorState(syncDisabled = LauncherPreferences.isSteamCloudSyncDisabled(host),
                unavailableState = SteamCloudIndicatorState.INDEPENDENT)
            return
        }
        val authMaterial = runCatching { SteamCloudAuthStore.readAuthMaterial(host) }.getOrNull()
        if (authMaterial == null) {
            clearSteamCloudIndicatorState()
            return
        }
        ensureSteamCloudProcessEventReceiverRegistered(host)

        beginSteamCloudSync()
        publishSteamCloudIndicatorSyncing(
            direction = SteamCloudSyncDirection.PUSH_LOCAL_TO_CLOUD,
            progressMessage = host.getString(R.string.main_steam_cloud_progress_preparing_local_override),
            progressPercent = null,
            currentPath = "",
        )
        SteamCloudSyncProcessService.startUseLocal(
            context = host,
            expectedSteamId = authMaterial.steamId64,
            receiver = buildSteamCloudSyncReceiver(host),
            expectedPlan = expectedPlan,
        )
    }

    fun onBackgroundUseLocalSteamCloudProgressAndLaunch(host: Activity) {
        onBackgroundSteamCloudSyncAndLaunch(host)
    }

    /**
     * Launch immediately when a conflict-free pure upload from a frozen snapshot is already
     * underway (returns `true` so the sheet can dismiss); otherwise start/keep syncing, queue
     * automatic launch once safe, and keep the sheet open with the background-sync button disabled
     * in a loading state (returns `false`).
     */
    fun onBackgroundSteamCloudSyncAndLaunch(host: Activity): Boolean {
        val indicator = uiState.steamCloudIndicator
        if (uiState.initializing || uiState.busy || launchInFlight || steamCloudSyncCancelRequested) return false
        steamCloudHostActivityReference = WeakReference(host)
        val action = steamCloudBackgroundLaunchAction(indicator)
        val result = performSteamCloudBackgroundLaunch(
            action = action,
            startSync = { syncSteamCloudIndicatorIfNeeded(host, force = true) },
            queueLaunch = {
                pendingSteamCloudAutoLaunchAfterSync = true
                pendingSteamCloudManualBackgroundLaunch = true
                uiState = uiState.copy(
                    steamCloudIndicator = uiState.steamCloudIndicator.copy(backgroundLaunchQueued = true)
                )
            },
            launchNow = {
                pendingSteamCloudAutoLaunchAfterSync = false
                pendingSteamCloudManualBackgroundLaunch = false
                uiState = uiState.copy(
                    steamCloudIndicator = uiState.steamCloudIndicator.copy(backgroundLaunchQueued = false)
                )
                prepareSteamCloudBackgroundLaunch(host) {
                    dismissCrashRecovery()
                    beginLaunchFlow(
                        host = host,
                        launchMode = StsLaunchSpec.LAUNCH_MODE_MTS,
                        forceJvmCrash = false,
                        skipEnabledModSizeWarning = true,
                    )
                }
            },
        )
        return result == SteamCloudBackgroundLaunchResult.LAUNCHED
    }

    private fun launchWithSteamCloudUpload(host: Activity): Boolean {
        if (uiState.initializing || uiState.busy || launchInFlight) {
            return false
        }
        val indicator = uiState.steamCloudIndicator
        if (steamCloudSyncCancelRequested || !steamCloudSyncInFlight ||
            !shouldShowSteamCloudBackgroundUploadAction(indicator)) {
            return false
        }
        pendingSteamCloudAutoLaunchAfterSync = false
        pendingSteamCloudManualBackgroundLaunch = false
        uiState = uiState.copy(
            steamCloudIndicator = uiState.steamCloudIndicator.copy(backgroundLaunchQueued = false)
        )
        return prepareSteamCloudBackgroundLaunch(host) {
            dismissCrashRecovery()
            beginLaunchFlow(
                host = host,
                launchMode = StsLaunchSpec.LAUNCH_MODE_MTS,
                forceJvmCrash = false,
                skipEnabledModSizeWarning = true,
            )
        }
    }

    /** Reserve the launch on main, persist its safety fence on IO, then continue on main. */
    private fun prepareSteamCloudBackgroundLaunch(host: Activity, launch: suspend () -> Unit): Boolean {
        if (!tryBeginLaunchRequest()) return false
        val owner = host.applicationContext to SteamCloudLaunchFence.token()
        preparingCloudLaunch = owner
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { SteamCloudLaunchFence.acquire(owner.first, owner.second) }
                if (preparingCloudLaunch != owner) SteamCloudLaunchFence.release(owner.first, owner.second)
                else if (host.isFinishing || host.isDestroyed) {
                    clearLaunchInFlightState()
                } else launch()
            } catch (error: Exception) {
                SteamCloudLaunchFence.release(owner.first, owner.second)
                if (preparingCloudLaunch == owner) clearLaunchInFlightState()
                if (error is kotlinx.coroutines.CancellationException) throw error
                Log.w(LOGCAT_TAG, "Cannot prepare Steam Cloud background launch", error)
                _effects.tryEmit(Effect.ShowSnackbar(
                    message = UiText.DynamicString(error.message ?: "Cannot prepare Steam Cloud background launch"),
                    duration = LauncherTransientNoticeDuration.LONG,
                ))
            }
        }
        return true
    }

    fun onUseCloudSteamCloudProgress(host: Activity, expectedPlan: SteamCloudUploadPlan? = uiState.steamCloudIndicator.plan) {
        if (uiState.busy || steamCloudCheckInFlight || steamCloudSyncInFlight) {
            return
        }
        if (!isSteamCloudSaveModeEnabled(host)) {
            clearSteamCloudIndicatorState(syncDisabled = LauncherPreferences.isSteamCloudSyncDisabled(host),
                unavailableState = SteamCloudIndicatorState.INDEPENDENT)
            return
        }
        val authMaterial = runCatching { SteamCloudAuthStore.readAuthMaterial(host) }.getOrNull()
        if (authMaterial == null) {
            clearSteamCloudIndicatorState()
            return
        }
        ensureSteamCloudProcessEventReceiverRegistered(host)

        beginSteamCloudSync()
        publishSteamCloudIndicatorSyncing(
            direction = SteamCloudSyncDirection.PULL_CLOUD_TO_LOCAL,
            progressMessage = host.getString(R.string.main_steam_cloud_progress_preparing_cloud_override),
            progressPercent = null,
            currentPath = "",
        )
        SteamCloudSyncProcessService.startUseCloud(
            context = host,
            expectedSteamId = authMaterial.steamId64,
            receiver = buildSteamCloudSyncReceiver(host),
            expectedPlan = expectedPlan,
        )
    }

    fun onDeleteMod(host: Activity, mod: ModItemUi) {
        modManagementController.onDeleteMod(host, mod)
    }

    fun onDeleteMods(host: Activity, mods: List<ModItemUi>) {
        modManagementController.onDeleteMods(host, mods)
    }

    fun onExportMod(host: Activity, mod: ModItemUi) {
        modManagementController.onExportMod(host, mod)
    }

    fun onExportModPicked(host: Activity, sourcePath: String?, uri: Uri?) {
        modManagementController.onExportModPicked(host, sourcePath, uri)
    }

    fun onShareMod(host: Activity, mod: ModItemUi) {
        modManagementController.onShareMod(host, mod)
    }

    fun onExportMods(host: Activity, mods: List<ModItemUi>) {
        modManagementController.onExportMods(host, mods)
    }

    fun onShareMods(host: Activity, mods: List<ModItemUi>) {
        modManagementController.onShareMods(host, mods)
    }

    fun onRenameModAlias(host: Activity, mod: ModItemUi, aliasInput: String) {
        modManagementController.onRenameModAlias(host, mod, aliasInput)
    }

    fun onRestoreModOriginalName(host: Activity, mod: ModItemUi) {
        modManagementController.onRestoreModOriginalName(host, mod)
    }

    fun onApplyFileNameAliasesForRemovedShowFileName(host: Activity) {
        if (uiState.busy) {
            return
        }
        modNameMigrationInsufficientNoticeShown = false
        maybeStartStoredModNameMigration(host)
    }

    fun retryFailedModNameMigration(host: Activity) {
        if (uiState.busy) {
            return
        }
        pendingFailedModNameMigrationResult = null
        modNameMigrationFailureSuppressed = false
        modNameMigrationInsufficientNoticeShown = false
        maybeStartStoredModNameMigration(host)
    }

    fun abandonFailedModNameMigration(host: Activity) {
        if (uiState.busy) {
            return
        }
        val result = pendingFailedModNameMigrationResult ?: return
        runCatching {
            ModManifestNameMigration.abandonFailedStoredNameMigrations(host, result)
        }.onSuccess { abandonedCount ->
            pendingFailedModNameMigrationResult = null
            modNameMigrationFailureSuppressed = false
            modNameMigrationInsufficientNoticeShown = false
            refresh(host)
            _effects.tryEmit(
                Effect.ShowSnackbar(
                    UiText.StringResource(
                        R.string.main_mod_name_migration_abandoned,
                        abandonedCount
                    )
                )
            )
        }.onFailure { error ->
            _effects.tryEmit(
                Effect.ShowSnackbar(
                    message = UiText.StringResource(
                        R.string.main_mod_rename_failed,
                        error.message ?: host.getString(R.string.feedback_unknown_error)
                    ),
                    duration = LauncherTransientNoticeDuration.LONG
                )
            )
        }
    }

    fun onDismissRemovedShowFileNameNotice(host: Activity) {
        LauncherPreferences.saveShowModFileName(host, false)
        ModAliasStore.markShowFileNameRemovalNoticeHandled(host)
        uiState = uiState.copy(showModFileName = false, showModFileNameRemovalNotice = false)
    }

    fun onToggleMod(host: Activity, mod: ModItemUi, enabled: Boolean) {
        modManagementController.onToggleMod(host, mod, enabled)
        if (enabled && modManagementController.clearEnabledNewlyImportedHighlights(host)) {
            republish(host)
        }
    }

    fun onSetImportPatchEnabled(
        host: Activity,
        mod: ModItemUi,
        moduleId: String,
        enabled: Boolean
    ) {
        if (!ImportPatchRegistry.setEnabled(host, moduleId, enabled)) {
            _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString("找不到导入修补：$moduleId")))
            return
        }
        refresh(host)
    }

    fun onSetAgentPatchEnabled(
        host: Activity,
        mod: ModItemUi,
        patch: AgentPatchModUi,
        enabled: Boolean,
    ) {
        modManagementController.onSetAgentPatchEnabled(host, mod, patch, enabled)
        // The controller publishes the changed patch state. A full refresh switches the
        // mod list to its loading content and disposes the card that owns the dialog.
    }

    fun onExportAgentPatch(host: Activity, patch: AgentPatchModUi) {
        modManagementController.onExportAgentPatch(host, patch)
    }

    fun onShareAgentPatch(host: Activity, patch: AgentPatchModUi) {
        modManagementController.onShareAgentPatch(host, patch)
    }

    fun onRenameAgentPatch(host: Activity, mod: ModItemUi, patch: AgentPatchModUi, name: String, description: String) {
        modManagementController.onRenameAgentPatch(host, mod, patch, name, description)
        refresh(host)
    }

    fun associateMods(host: Activity, source: ModItemUi, target: ModItemUi) {
        modManagementController.associateMods(host, source, target)
    }

    fun removeModAssociation(host: Activity, source: ModItemUi, target: ModItemUi) {
        modManagementController.removeModAssociation(host, source, target)
    }

    fun clearModAssociationGroup(host: Activity, mod: ModItemUi) {
        modManagementController.clearModAssociationGroup(host, mod)
    }

    fun shouldPromptSteamCloudDirectMode(host: Activity): Boolean {
        return SteamCloudNetworkEnvironment.shouldPromptForDirectMode(host)
    }

    fun switchSteamCloudDirectMode(host: Activity) {
        SteamCloudNetworkEnvironment.switchToDirectMode(host)
    }

    fun onPatchWorkshopMod(host: Activity, mod: ModItemUi) {
        val workshop = mod.workshop ?: return
        if (uiState.busy || WorkshopDownloadTaskStore(host).find(workshop.publishedFileId)?.status?.isActiveDownload() == true) return
        val record = WorkshopMetadataStore(host).findByPublishedFileId(workshop.appId, workshop.publishedFileId)
        val jarCandidates = resolveWorkshopJarCandidates(host, workshop, record)
        val details = record?.takeIf { it.pendingInstall != null }?.installationDetails()
            ?: WorkshopDownloadTaskStore(host).find(workshop.publishedFileId)?.details
            ?: record?.toWorkshopItemDetails()
        if (jarCandidates.isEmpty()) {
            _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString("未找到已下载的工坊 jar 文件")))
            return
        }
        if (jarCandidates.size > 1) {
            uiState = uiState.copy(
                pendingWorkshopJarSelection = createPendingWorkshopJarSelection(
                    appId = workshop.appId,
                    publishedFileId = workshop.publishedFileId,
                    title = mod.name.ifBlank { record?.title ?: workshop.publishedFileId.toString() },
                    candidates = jarCandidates,
                    details = details,
                )
            )
            return
        }
        startWorkshopJarMarketImport(
            host = host,
            pending = createPendingWorkshopJarSelection(
                appId = workshop.appId,
                publishedFileId = workshop.publishedFileId,
                title = mod.name.ifBlank { record?.title ?: workshop.publishedFileId.toString() },
                candidates = jarCandidates,
                details = details,
            ),
            selectedFiles = jarCandidates.map { it.file },
        )
    }

    fun confirmWorkshopJarSelection(
        host: Activity,
        requestId: Long,
        selectedCandidateIds: Set<String>,
    ) {
        val pending = uiState.pendingWorkshopJarSelection
            ?.takeIf { it.requestId == requestId }
            ?: return
        if (selectedCandidateIds.isEmpty()) {
            _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString("请选择至少一个 jar 文件")))
            return
        }
        val selectedCandidates = pending.candidates.filter { candidate -> candidate.id in selectedCandidateIds }
        val selectedFiles = selectedCandidates
            .map { candidate -> File(candidate.absolutePath) }
            .distinctBy { file -> file.absolutePath }
        if (selectedCandidates.size != selectedCandidateIds.size || selectedFiles.isEmpty() || selectedFiles.any { file -> !file.isFile }) {
            markWorkshopJarSelectionNotImported(
                host = host,
                pending = pending,
                statusText = "已下载但未导入：选择的 jar 文件不可用",
            )
            return
        }
        startWorkshopJarMarketImport(
            host = host,
            pending = pending,
            selectedFiles = selectedFiles,
        )
    }

    private data class ResolvedWorkshopJarCandidate(
        val file: File,
        val displayPath: String,
        val sizeBytes: Long,
    ) {
        val id: String = file.absolutePath
    }

    private fun resolveWorkshopJarCandidates(
        host: Activity,
        workshop: WorkshopModUi,
        record: WorkshopInstalledModRecord?,
    ): List<ResolvedWorkshopJarCandidate> {
        return resolveWorkshopJarCandidates(
            host = host,
            appId = workshop.appId,
            publishedFileId = workshop.publishedFileId,
            localJarPaths = record?.installationJarPaths().orEmpty().ifEmpty { listOf(workshop.localJarPath) },
        )
    }

    private fun resolveWorkshopJarCandidates(
        host: Activity,
        record: WorkshopInstalledModRecord,
    ): List<ResolvedWorkshopJarCandidate> {
        return resolveWorkshopJarCandidates(
            host = host,
            appId = record.appId,
            publishedFileId = record.publishedFileId,
            localJarPaths = record.installationJarPaths(),
        )
    }

    private fun resolveWorkshopJarCandidates(
        host: Activity,
        appId: UInt,
        publishedFileId: ULong,
        localJarPaths: List<String>,
    ): List<ResolvedWorkshopJarCandidate> {
        return localJarPaths
            .asSequence()
            .map { path -> path.trim() }
            .filter { path -> path.isNotEmpty() }
            .mapNotNull { path ->
                val pathFile = File(path)
                val file = if (pathFile.isAbsolute) {
                    pathFile
                } else {
                    RuntimePaths.workshopItemDirs(host, appId, publishedFileId)
                        .map { directory -> File(directory, path) }
                        .firstOrNull(File::exists)
                        ?: File(RuntimePaths.workshopItemDir(host, appId, publishedFileId), path)
                }.absoluteFile
                if (!file.isFile) {
                    null
                } else {
                    ResolvedWorkshopJarCandidate(
                        file = file,
                        displayPath = if (pathFile.isAbsolute) file.name else path,
                        sizeBytes = file.length().coerceAtLeast(0L),
                    )
                }
            }
            .distinctBy { candidate -> candidate.file.absolutePath }
            .toList()
    }

    private fun createPendingWorkshopJarSelection(
        appId: UInt,
        publishedFileId: ULong,
        title: String,
        candidates: List<ResolvedWorkshopJarCandidate>,
        details: WorkshopItemDetails?,
    ): PendingWorkshopJarSelection {
        return PendingWorkshopJarSelection(
            requestId = nextWorkshopJarSelectionRequestId++,
            appId = appId,
            publishedFileId = publishedFileId,
            title = title,
            candidates = candidates.map { candidate ->
                WorkshopJarSelectionCandidate(
                    id = candidate.id,
                    displayPath = candidate.displayPath,
                    absolutePath = candidate.file.absolutePath,
                    sizeBytes = candidate.sizeBytes,
                )
            },
            details = details,
        )
    }

    private fun maybePromptPendingWorkshopJarSelection(host: Activity) {
        if (uiState.pendingWorkshopJarSelection != null || uiState.busy) return
        val metadataStore = WorkshopMetadataStore(host)
        val records = metadataStore.load()
        val taskStore = WorkshopDownloadTaskStore(host)
        records.firstNotNullOfOrNull { record ->
            if (!record.shouldAutoPromptWorkshopJarSelection()) return@firstNotNullOfOrNull null
            val candidates = resolveWorkshopJarCandidates(host, record)
            if (candidates.size <= 1) return@firstNotNullOfOrNull null
            val details = taskStore.find(record.publishedFileId)?.details ?: record.toWorkshopItemDetails()
            createPendingWorkshopJarSelection(
                appId = record.appId,
                publishedFileId = record.publishedFileId,
                title = record.title.ifBlank { record.publishedFileId.toString() },
                candidates = candidates,
                details = details,
            )
        }?.let { pending ->
            uiState = uiState.copy(pendingWorkshopJarSelection = pending)
        }
    }

    private fun maybeCheckMtsComponentUpdate(host: Activity) {
        if (mtsComponentUpdateDismissedForSession ||
            mtsComponentUpdateCheckInFlight ||
            uiState.busy ||
            uiState.pendingMtsComponentUpdate != null
        ) {
            return
        }
        mtsComponentUpdateCheckInFlight = true
        mtsComponentUpdateExecutor.execute {
            val isOutdated = runCatching {
                MtsComponentUpdateService.isBundledMtsOutdated(host.applicationContext)
            }.getOrDefault(false)
            host.runOnUiThread {
                mtsComponentUpdateCheckInFlight = false
                if (host.isFinishing || host.isDestroyed) {
                    return@runOnUiThread
                }
                if (
                    isOutdated &&
                    !mtsComponentUpdateDismissedForSession &&
                    uiState.pendingMtsComponentUpdate == null
                ) {
                    uiState = uiState.copy(
                        pendingMtsComponentUpdate = PendingMtsComponentUpdate
                    )
                }
            }
        }
    }

    fun dismissMtsComponentUpdatePrompt() {
        mtsComponentUpdateDismissedForSession = true
        if (uiState.pendingMtsComponentUpdate != null) {
            uiState = uiState.copy(pendingMtsComponentUpdate = null)
        }
    }

    fun installMtsComponentUpdate(host: Activity) {
        if (uiState.busy || uiState.pendingMtsComponentUpdate == null) {
            return
        }
        uiState = uiState.copy(pendingMtsComponentUpdate = null)
        setBusy(
            busy = true,
            message = UiText.StringResource(R.string.main_mts_component_update_downloading),
            operation = UiBusyOperation.MTS_COMPONENT_UPDATE,
            progressPercent = 0,
        )
        val preferredSource = UpdateMirrorManager.current(host)
        mtsComponentUpdateExecutor.execute {
            try {
                val result = MtsComponentUpdateService.installUpdate(
                    context = host.applicationContext,
                    preferredUserSource = preferredSource,
                ) { progress ->
                    host.runOnUiThread {
                        if (!uiState.busy ||
                            uiState.busyOperation != UiBusyOperation.MTS_COMPONENT_UPDATE
                        ) {
                            return@runOnUiThread
                        }
                        setBusy(
                            busy = true,
                            message = UiText.DynamicString(
                                buildMtsComponentUpdateProgressMessage(host, progress)
                            ),
                            operation = UiBusyOperation.MTS_COMPONENT_UPDATE,
                            progressPercent = progress.progressPercent,
                        )
                    }
                }
                mtsComponentUpdateDismissedForSession = true
                host.runOnUiThread {
                    setBusy(false, null)
                    _effects.tryEmit(
                        Effect.ShowSnackbar(
                            message = UiText.StringResource(
                                R.string.main_mts_component_update_completed,
                                result.source.displayName
                            ),
                            duration = LauncherTransientNoticeDuration.SHORT,
                        )
                    )
                    refresh(host)
                }
            } catch (error: Throwable) {
                val summary = GithubMirrorFallback.summarize(error)
                mtsComponentUpdateDismissedForSession = true
                host.runOnUiThread {
                    setBusy(false, null)
                    _effects.tryEmit(
                        Effect.ShowSnackbar(
                            message = UiText.StringResource(
                                R.string.main_mts_component_update_failed,
                                summary
                            ),
                            duration = LauncherTransientNoticeDuration.LONG,
                        )
                    )
                }
            }
        }
    }

    private fun buildMtsComponentUpdateProgressMessage(
        host: Activity,
        progress: MtsComponentUpdateProgress,
    ): String {
        val downloadedText = formatMtsComponentUpdateByteSize(progress.downloadedBytes)
        val totalText = progress.totalBytes?.let { formatMtsComponentUpdateByteSize(it) }
        return if (totalText != null) {
            host.getString(
                R.string.main_mts_component_update_downloading_with_total,
                progress.source.displayName,
                downloadedText,
                totalText,
            )
        } else {
            host.getString(
                R.string.main_mts_component_update_downloading_without_total,
                progress.source.displayName,
                downloadedText,
            )
        }
    }

    private fun formatMtsComponentUpdateByteSize(bytes: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB")
        var value = bytes.coerceAtLeast(0L).toDouble()
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return if (unitIndex == 0) {
            "${value.toLong()} ${units[unitIndex]}"
        } else {
            String.format(Locale.US, "%.1f %s", value, units[unitIndex])
        }
    }

    private fun startWorkshopJarMarketImport(
        host: Activity,
        pending: PendingWorkshopJarSelection,
        selectedFiles: List<File>,
    ) {
        val importFiles = selectedFiles
            .filter { file -> file.isFile }
            .distinctBy { file -> file.absolutePath }
        if (importFiles.isEmpty()) {
            markWorkshopJarSelectionNotImported(
                host = host,
                pending = pending,
                statusText = "已下载但未导入：选择的 jar 文件不可用",
            )
            return
        }
        uiState = uiState.copy(pendingWorkshopJarSelection = null)
        setBusy(
            busy = true,
            message = UiText.DynamicString("正在导入市场模组：${pending.title}"),
            operation = UiBusyOperation.MOD_IMPORT,
            progressPercent = 0,
        )
        workshopUpdateExecutor.execute {
            val appContext = host.applicationContext
            val metadataStore = WorkshopMetadataStore(appContext)
            val taskStore = WorkshopDownloadTaskStore(appContext)
            WorkshopPendingInstallOperations.started(pending.publishedFileId)
            try {
            val existingRecord = metadataStore.findByPublishedFileId(
                appId = pending.appId,
                publishedFileId = pending.publishedFileId,
            )
            val existingTask = taskStore.find(pending.publishedFileId)
            val details = pending.details
                ?: existingTask?.details
                ?: existingRecord?.toWorkshopItemDetails()
                ?: pending.toWorkshopItemDetails()
            val startMessage = "正在导入修补（0%）：等待开始"
            metadataStore.updateState(
                appId = pending.appId,
                publishedFileId = pending.publishedFileId,
                state = WorkshopModCardState.Downloading,
                statusText = startMessage,
            )
            taskStore.upsertOrUpdateWorkshopImportTask(
                details = details,
                status = WorkshopDownloadTaskStatus.Downloading,
                message = startMessage,
                progressPercent = 0,
            )
            taskStore.appendLog(pending.publishedFileId, "用户已选择 ${importFiles.size} 个 jar，进入市场导入修补")
            host.runOnUiThread { refresh(host) }
            var lastProgressMessage = ""
            var lastPhaseMessage = ""
            var lastTaskPersistAtMillis = 0L
            var lastMetadataPersistAtMillis = 0L
            val importResult = WorkshopAutoImporter.importDownloadedJars(
                context = appContext,
                details = details,
                jarFiles = importFiles,
                onProgress = { progress ->
                    val now = System.currentTimeMillis()
                    val clampedPercent = progress.percent.coerceIn(0, 100)
                    val progressMessage = progress.toWorkshopImportStatusMessage()
                    val phaseChanged = progress.message != lastPhaseMessage
                    val shouldPersistTask = lastTaskPersistAtMillis == 0L ||
                        clampedPercent >= 100 ||
                        phaseChanged ||
                        now - lastTaskPersistAtMillis >= 500L
                    if (shouldPersistTask) {
                        taskStore.upsertOrUpdateWorkshopImportTask(
                            details = details,
                            status = WorkshopDownloadTaskStatus.Downloading,
                            message = progressMessage,
                            progressPercent = clampedPercent,
                        )
                        lastTaskPersistAtMillis = now
                    }
                    val shouldPersistMetadata = lastMetadataPersistAtMillis == 0L ||
                        (phaseChanged && now - lastMetadataPersistAtMillis >= 1_500L)
                    if (shouldPersistMetadata) {
                        metadataStore.updateState(
                            appId = pending.appId,
                            publishedFileId = pending.publishedFileId,
                            state = WorkshopModCardState.Downloading,
                            statusText = progressMessage,
                        )
                        lastMetadataPersistAtMillis = now
                    }
                    if (phaseChanged || (clampedPercent >= 100 && progressMessage != lastProgressMessage)) {
                        taskStore.appendLog(pending.publishedFileId, progressMessage)
                        lastProgressMessage = progressMessage
                    }
                    if (phaseChanged) {
                        lastPhaseMessage = progress.message
                    }
                    host.runOnUiThread {
                        setBusy(
                            busy = true,
                            message = UiText.DynamicString(progressMessage),
                            operation = UiBusyOperation.MOD_IMPORT,
                            progressPercent = clampedPercent,
                        )
                    }
                },
            )
            when (importResult) {
                is WorkshopAutoImportResult.Imported -> {
                    val importedSummary = importResult.formatImportedSummary()
                    val message = "下载完成，已导入 $importedSummary"
                    metadataStore.markPatched(
                        appId = pending.appId,
                        publishedFileId = pending.publishedFileId,
                        localJarPaths = importResult.storagePaths,
                        statusText = "已安装 $importedSummary",
                    )
                    cleanWorkshopDownloadedContent(appContext, pending.appId, pending.publishedFileId)
                    taskStore.upsertOrUpdateWorkshopImportTask(
                        details = details,
                        status = WorkshopDownloadTaskStatus.Completed,
                        message = message,
                        progressPercent = 100,
                    )
                    taskStore.appendLog(pending.publishedFileId, message)
                    host.runOnUiThread {
                        setBusy(false, null)
                        _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString("已导入 $importedSummary")))
                        refresh(host)
                    }
                }
                is WorkshopAutoImportResult.Failed -> {
                    val message = "已下载但未导入：市场导入失败：${importResult.message}"
                    metadataStore.markImportFailed(
                        appId = pending.appId,
                        publishedFileId = pending.publishedFileId,
                        statusText = message,
                    )
                    taskStore.upsertOrUpdateWorkshopImportTask(
                        details = details,
                        status = WorkshopDownloadTaskStatus.Completed,
                        message = message,
                        progressPercent = 100,
                    )
                    taskStore.appendLog(pending.publishedFileId, message)
                    host.runOnUiThread {
                        setBusy(false, null)
                        _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString(message)))
                        refresh(host)
                    }
                }
            }
            } catch (error: Throwable) {
                val message = "已下载但未导入：市场导入异常：${error.message ?: error.javaClass.simpleName}"
                val details = pending.details
                    ?: taskStore.find(pending.publishedFileId)?.details
                    ?: pending.toWorkshopItemDetails()
                runCatching {
                    metadataStore.markImportFailed(
                        appId = pending.appId,
                        publishedFileId = pending.publishedFileId,
                        statusText = message,
                    )
                    taskStore.upsertOrUpdateWorkshopImportTask(
                        details = details,
                        status = WorkshopDownloadTaskStatus.Completed,
                        message = message,
                        progressPercent = 100,
                    )
                    taskStore.appendLog(pending.publishedFileId, message)
                    taskStore.appendLog(pending.publishedFileId, error.stackTraceToString())
                }
                host.runOnUiThread {
                    setBusy(false, null)
                    _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString(message)))
                    refresh(host)
                }
            } finally {
                WorkshopPendingInstallOperations.finished(pending.publishedFileId)
            }
        }
    }

    private fun markWorkshopJarSelectionNotImported(
        host: Activity,
        pending: PendingWorkshopJarSelection,
        statusText: String,
    ) {
        WorkshopMetadataStore(host).markImportFailed(
            appId = pending.appId,
            publishedFileId = pending.publishedFileId,
            statusText = statusText,
        )
        uiState = uiState.copy(pendingWorkshopJarSelection = null)
        _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString(statusText)))
        refresh(host)
    }

    fun onRetryWorkshopDownload(host: Activity, mod: ModItemUi) {
        val workshop = mod.workshop ?: return
        if (workshop.downloadBlocked || WorkshopDownloadBlocklist.isBlocked(workshop.publishedFileId)) {
            // The launcher ships and manages these itself. Without this guard the retry request
            // reaches WorkshopDownloadProcessService, gets silently cancelled by cancelBlockedTask,
            // and the button looks broken.
            _effects.tryEmit(
                Effect.ShowSnackbar(
                    UiText.StringResource(
                        R.string.workshop_download_task_message_blocked,
                    )
                )
            )
            return
        }
        workshopUpdateExecutor.execute {
            val store = WorkshopMetadataStore(host)
            val record = store.findByPublishedFileId(workshop.appId, workshop.publishedFileId)
            if (record == null) {
                _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString("未找到创意工坊下载记录")))
                return@execute
            }
            val taskStore = WorkshopDownloadTaskStore(host)
            val existingTask = taskStore.find(record.publishedFileId)
            val preservePartialDownload = when (workshop.state) {
                WorkshopModState.DownloadPaused,
                WorkshopModState.DownloadFailed -> true
                else -> false
            }
            if (existingTask == null || existingTask.status == WorkshopDownloadTaskStatus.Completed) {
                taskStore.upsert(record.toWorkshopDownloadTaskRecord().copy(preservePartialDownload = preservePartialDownload))
            } else {
                taskStore.update(record.publishedFileId) { task ->
                    task.copy(
                        status = WorkshopDownloadTaskStatus.Queued,
                        message = "等待下载",
                        updatedAtMillis = System.currentTimeMillis(),
                        progressPercent = if (preservePartialDownload) task.progressPercent else null,
                        downloadedBytes = if (preservePartialDownload) task.downloadedBytes else 0L,
                        completedFiles = if (preservePartialDownload) task.completedFiles else null,
                        completedChunks = if (preservePartialDownload) task.completedChunks else null,
                        errorClass = "",
                        errorMessage = "",
                        errorStackTrace = "",
                        preservePartialDownload = preservePartialDownload,
                    )
                }
            }
            store.updateState(
                appId = record.appId,
                publishedFileId = record.publishedFileId,
                state = WorkshopModCardState.Downloading,
                statusText = "等待下载",
            )
            WorkshopDownloadProcessService.startNextQueued(host.applicationContext)
            host.runOnUiThread { refresh(host) }
        }
    }

    fun onUpdateWorkshopMod(host: Activity, mod: ModItemUi) {
        queueWorkshopUpdate(host, mod, forceAutoImport = false)
    }

    fun onUpgradeWorkshopImportPatches(host: Activity, mod: ModItemUi) {
        if (
            !mod.needsImportPatchUpdate ||
            mod.workshop == null
        ) {
            return
        }
        queueWorkshopUpdate(host, mod, forceAutoImport = true)
    }

    private fun queueWorkshopUpdate(
        host: Activity,
        mod: ModItemUi,
        forceAutoImport: Boolean,
    ) {
        val workshop = mod.workshop ?: return
        workshopUpdateExecutor.execute {
            val store = WorkshopMetadataStore(host)
            val record = store.findByPublishedFileId(workshop.appId, workshop.publishedFileId)
            if (record == null) {
                _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString("未找到创意工坊下载记录")))
                return@execute
            }
            val taskStore = WorkshopDownloadTaskStore(host)
            if (taskStore.find(record.publishedFileId)?.status?.isActiveDownload() == true) {
                _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString("该模组已在更新队列中")))
                return@execute
            }
            val existingTask = taskStore.find(record.publishedFileId)
            val preparingMessage = if (forceAutoImport) "正在准备修补升级" else "正在准备更新"
            val waitingMessage = if (forceAutoImport) "等待下载并自动修补" else "等待更新"
            taskStore.upsert(
                record.toWorkshopUpdatePlaceholderTaskRecord(
                    message = preparingMessage,
                    forceAutoImport = forceAutoImport,
                )
            )
            host.runOnUiThread { refresh(host) }
            try {
                val details = runBlocking {
                    WorkshopService(host.applicationContext)
                        .getDetails(
                            appId = record.appId,
                            publishedFileId = record.publishedFileId,
                            includeCommunityData = false,
                            includeDependencyData = false,
                        )
                }
                val task = details.toWorkshopDownloadTaskRecord(message = waitingMessage).copy(
                    forceAutoImport = forceAutoImport,
                )
                taskStore.upsert(task)
                store.updateState(
                    appId = record.appId,
                    publishedFileId = record.publishedFileId,
                    state = WorkshopModCardState.Downloading,
                    statusText = waitingMessage,
                )
                WorkshopDownloadProcessService.startNextQueued(host.applicationContext)
                host.runOnUiThread {
                    val queuedMessage = if (forceAutoImport) {
                        "已加入修补升级队列：${record.title}"
                    } else {
                        "已加入更新队列：${record.title}"
                    }
                    _effects.tryEmit(Effect.ShowSnackbar(UiText.DynamicString(queuedMessage)))
                    refresh(host)
                }
            } catch (error: Throwable) {
                store.updateState(
                    appId = record.appId,
                    publishedFileId = record.publishedFileId,
                    state = WorkshopModCardState.UpdateAvailable,
                    statusText = "准备更新失败：${error.message ?: error.javaClass.simpleName}",
                )
                if (existingTask == null) {
                    taskStore.remove(record.publishedFileId)
                } else {
                    taskStore.upsert(existingTask)
                }
                host.runOnUiThread {
                    _effects.tryEmit(
                        Effect.ShowSnackbar(
                            UiText.DynamicString("准备更新失败：${error.message ?: error.javaClass.simpleName}")
                        )
                    )
                    refresh(host)
                }
            }
        }
    }

    private fun WorkshopInstalledModRecord.toWorkshopDownloadTaskRecord(): WorkshopDownloadTaskRecord {
        val summary = WorkshopItemSummary(
            appId = appId,
            publishedFileId = publishedFileId,
            title = title,
            previewUrl = previewUrl,
            description = description,
            updatedAtMillis = updatedAtMillis,
        )
        return WorkshopDownloadTaskRecord(
            publishedFileId = publishedFileId,
            title = title,
            status = WorkshopDownloadTaskStatus.Queued,
            message = "等待下载",
            details = WorkshopItemDetails(summary = summary),
            previewUrl = previewUrl,
            description = description,
            fileSizeBytes = 0L,
        )
    }

    private fun WorkshopInstalledModRecord.toWorkshopUpdatePlaceholderTaskRecord(
        message: String,
        forceAutoImport: Boolean,
    ): WorkshopDownloadTaskRecord {
        val summary = WorkshopItemSummary(
            appId = appId,
            publishedFileId = publishedFileId,
            title = title,
            previewUrl = previewUrl,
            description = description,
            updatedAtMillis = updatedAtMillis,
        )
        return WorkshopDownloadTaskRecord(
            publishedFileId = publishedFileId,
            title = title,
            status = WorkshopDownloadTaskStatus.Queued,
            message = message,
            details = WorkshopItemDetails(summary = summary),
            previewUrl = previewUrl,
            description = description,
            fileSizeBytes = 0L,
            forceAutoImport = forceAutoImport,
        )
    }

    private fun WorkshopItemDetails.toWorkshopDownloadTaskRecord(message: String): WorkshopDownloadTaskRecord {
        return WorkshopDownloadTaskRecord(
            publishedFileId = summary.publishedFileId,
            title = summary.title,
            status = WorkshopDownloadTaskStatus.Queued,
            message = message,
            details = this,
            previewUrl = summary.previewUrl,
            description = summary.description,
            authorName = summary.authorName,
            fileSizeBytes = summary.fileSizeBytes,
            progressPercent = null,
            downloadedBytes = 0L,
            totalBytes = summary.fileSizeBytes.takeIf { it > 0L },
            completedFiles = null,
            completedChunks = null,
            errorClass = "",
            errorMessage = "",
            errorStackTrace = "",
        )
    }

    private fun WorkshopInstalledModRecord.toWorkshopItemDetails(): WorkshopItemDetails {
        return installationDetails()
    }

    private fun PendingWorkshopJarSelection.toWorkshopItemDetails(): WorkshopItemDetails {
        return WorkshopItemDetails(
            summary = WorkshopItemSummary(
                appId = appId,
                publishedFileId = publishedFileId,
                title = title,
                previewUrl = "",
                description = "",
            ),
        )
    }

    private fun WorkshopInstalledModRecord.shouldAutoPromptWorkshopJarSelection(): Boolean {
        return contentKind == WorkshopInstalledContentKind.JarMod &&
            cardState == WorkshopModCardState.ImportedUnpatched &&
            statusText.contains("选择要导入")
    }

    private fun WorkshopDownloadTaskStore.upsertOrUpdateWorkshopImportTask(
        details: WorkshopItemDetails,
        status: WorkshopDownloadTaskStatus,
        message: String,
        progressPercent: Int?,
    ) {
        val publishedFileId = details.summary.publishedFileId
        val existing = find(publishedFileId)
        if (existing == null) {
            upsert(
                WorkshopDownloadTaskRecord(
                    publishedFileId = publishedFileId,
                    title = details.summary.title,
                    status = status,
                    message = message,
                    details = details,
                    progressPercent = progressPercent,
                    downloadedBytes = details.summary.fileSizeBytes.coerceAtLeast(0L),
                    totalBytes = details.summary.fileSizeBytes.takeIf { it > 0L },
                    completedFiles = null,
                    completedChunks = null,
                    preservePartialDownload = false,
                )
            )
        } else {
            update(publishedFileId) { task ->
                task.copy(
                    status = status,
                    message = message,
                    progressPercent = progressPercent,
                    downloadedBytes = (task.totalBytes ?: task.downloadedBytes).coerceAtLeast(task.downloadedBytes),
                    completedFiles = task.totalFiles ?: task.completedFiles,
                    updatedAtMillis = System.currentTimeMillis(),
                    preservePartialDownload = false,
                )
            }
        }
    }

    private fun WorkshopAutoImportProgress.toWorkshopImportStatusMessage(): String {
        val progressText = if (totalSteps > 0) {
            val step = when {
                percent >= 100 -> totalSteps
                currentStep < totalSteps -> currentStep + 1
                else -> currentStep
            }.coerceIn(1, totalSteps)
            "（$step/$totalSteps，${percent.coerceIn(0, 100)}%）"
        } else {
            "（${percent.coerceIn(0, 100)}%）"
        }
        return "正在导入修补$progressText：$message"
    }

    private fun WorkshopAutoImportResult.Imported.formatImportedSummary(): String {
        val names = modNames
        return when {
            names.isEmpty() -> "${storagePaths.size} 个模组"
            names.size == 1 -> names.single()
            else -> "${names.size} 个模组：${names.joinToString("、")}"
        }
    }

    private fun cleanWorkshopDownloadedContent(context: Context, appId: UInt, publishedFileId: ULong) {
        RuntimePaths.workshopItemDirs(context, appId, publishedFileId).forEach { outputDir ->
            if (!outputDir.isDirectory) return@forEach
            outputDir.listFiles().orEmpty().forEach { file ->
                if (!file.name.startsWith("preview.", ignoreCase = true)) {
                    file.deleteRecursively()
                }
            }
        }
    }

    fun addModLaunchProfile(host: Activity, name: String) {
        modManagementController.addModLaunchProfile(host, name)
    }

    fun renameModLaunchProfile(host: Activity, profileId: String, name: String) {
        modManagementController.renameModLaunchProfile(host, profileId, name)
    }

    fun selectModLaunchProfile(host: Activity, profileId: String, discardUnsaved: Boolean) {
        modManagementController.selectModLaunchProfile(host, profileId, discardUnsaved)
    }

    fun deleteModLaunchProfile(host: Activity, profileId: String, discardUnsaved: Boolean) {
        modManagementController.deleteModLaunchProfile(host, profileId, discardUnsaved)
    }

    fun setModLaunchProfileAutoSave(host: Activity, autoSave: Boolean) =
        modManagementController.setModLaunchProfileAutoSave(host, autoSave)

    fun saveModLaunchProfileSelection(host: Activity) =
        modManagementController.saveModLaunchProfileSelection(host)

    fun restoreModLaunchProfileSelection(host: Activity) =
        modManagementController.restoreModLaunchProfileSelection(host)

    fun setModsSelected(host: Activity, mods: List<ModItemUi>, selected: Boolean) {
        modManagementController.setModsSelected(host, mods, selected)
        if (selected && modManagementController.clearEnabledNewlyImportedHighlights(host)) {
            republish(host)
        }
    }

    fun onSetPriority(host: Activity, mod: ModItemUi, priority: Int?) {
        modManagementController.onSetPriority(host, mod, priority)
    }

    fun onSetModFavorite(host: Activity, mod: ModItemUi, favorite: Boolean) {
        modManagementController.setModFavorite(host, mod, favorite)
    }

    fun onLaunch(host: Activity) {
        if (uiState.initializing || steamCloudSyncInFlight) {
            return
        }
        if (!tryBeginLaunchRequest()) {
            return
        }
        val unreadSuggestionModNames = collectPendingLaunchUnreadSuggestionModNames()
        if (unreadSuggestionModNames.isNotEmpty()) {
            pendingLaunchUnreadSuggestionModNames = unreadSuggestionModNames
            uiState = uiState.copy(pendingLaunchUnreadSuggestionModNames = unreadSuggestionModNames)
            return
        }
        dismissCrashRecovery()
        beginLaunchFlow(
            host = host,
            launchMode = StsLaunchSpec.LAUNCH_MODE_MTS,
            forceJvmCrash = false,
        )
    }

    fun confirmLaunchWithUnreadSuggestions(host: Activity) {
        if (pendingLaunchUnreadSuggestionModNames.isEmpty()) {
            return
        }
        if (!launchInFlight && !tryBeginLaunchRequest()) {
            return
        }
        clearPendingLaunchUnreadSuggestionDialog()
        dismissCrashRecovery()
        beginLaunchFlow(
            host = host,
            launchMode = StsLaunchSpec.LAUNCH_MODE_MTS,
            forceJvmCrash = false,
        )
    }

    fun cancelLaunchWithUnreadSuggestions() {
        clearPendingLaunchUnreadSuggestionDialog()
        clearLaunchInFlightState()
    }

    fun confirmImportPatchUpdateWarning(host: Activity) {
        val pending = uiState.pendingImportPatchUpdateLaunchWarning ?: return
        if (!launchInFlight && !tryBeginLaunchRequest()) {
            return
        }
        uiState = uiState.copy(pendingImportPatchUpdateLaunchWarning = null)
        acknowledgedImportPatchUpdateKeys = acknowledgedImportPatchUpdateKeys +
            ImportPatchUpdateIgnoreStore.collectUpdateKeys(pending.mods)
        dismissCrashRecovery()
        prepareAndLaunch(
            host = host,
            launchMode = pending.launchMode,
            forceJvmCrash = pending.forceJvmCrash,
            forceRuntimeCrash = pending.forceRuntimeCrash,
            skipEnabledModSizeWarning = pending.skipEnabledModSizeWarning,
        )
    }

    fun dismissImportPatchUpdateWarning(host: Activity, dontShowAgain: Boolean) {
        val pending = uiState.pendingImportPatchUpdateLaunchWarning ?: return
        if (dontShowAgain) {
            ImportPatchUpdateIgnoreStore.rememberIgnoredUpdates(host, pending.mods)
        }
        uiState = uiState.copy(pendingImportPatchUpdateLaunchWarning = null)
        clearLaunchInFlightState()
    }

    private fun collectPendingLaunchUnreadSuggestionModNames(): List<String> {
        return collectEnabledUnreadSuggestionModDisplayNames(
            mods = modManagementController.currentOptionalMods(),
            suggestions = currentModSuggestions,
            readSuggestionKeys = currentReadModSuggestionKeys,
        )
    }

    fun confirmLaunchWithEnabledModSizeWarning(host: Activity, dontRemindAgain: Boolean) {
        val pending = uiState.pendingEnabledModSizeLaunchWarning ?: return
        if (!launchInFlight && !tryBeginLaunchRequest()) {
            return
        }
        if (dontRemindAgain) {
            LauncherPreferences.setEnabledModSizeWarningDismissed(host, true)
        }
        uiState = uiState.copy(pendingEnabledModSizeLaunchWarning = null)
        prepareAndLaunch(
            host = host,
            launchMode = pending.launchMode,
            forceJvmCrash = pending.forceJvmCrash,
            forceRuntimeCrash = pending.forceRuntimeCrash,
            skipEnabledModSizeWarning = true,
        )
    }

    fun cancelLaunchWithEnabledModSizeWarning() {
        if (uiState.pendingEnabledModSizeLaunchWarning != null) {
            uiState = uiState.copy(pendingEnabledModSizeLaunchWarning = null)
        }
        clearLaunchInFlightState()
    }

    fun dismissCrashRecovery() {
        if (uiState.crashRecovery == null) {
            return
        }
        uiState = uiState.copy(crashRecovery = null)
    }

    fun dismissExpectedBackExitNotice() {
        if (!uiState.expectedBackExitNoticeVisible) {
            return
        }
        uiState = uiState.copy(expectedBackExitNoticeVisible = false)
    }

    fun retryLaunchAfterCrash(host: Activity) {
        dismissCrashRecovery()
        onLaunch(host)
    }

    fun copyCrashRecoveryReport(host: Activity) {
        val crashRecovery = uiState.crashRecovery ?: return
        val clipboard = host.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(
            ClipData.newPlainText("sts-crash-report", crashRecovery.reportText)
        )
        _effects.tryEmit(
            Effect.ShowSnackbar(
                message = UiText.StringResource(R.string.sts_crash_page_copy_success),
                duration = LauncherTransientNoticeDuration.SHORT
            )
        )
    }

    fun shareCrashRecoveryReport(host: Activity) {
        val crashRecovery = uiState.crashRecovery ?: return
        shareCrashLogs(
            host = host,
            code = crashRecovery.code,
            isSignal = crashRecovery.isSignal,
            detail = crashRecovery.reportText
        )
    }

    fun suggestNextFolderName(): String {
        return modManagementController.suggestNextFolderName()
    }

    fun addFolder(host: Activity, name: String) {
        modManagementController.addFolder(host, name)
    }

    fun renameFolder(host: Activity, folderId: String, newName: String) {
        modManagementController.renameFolder(host, folderId, newName)
    }

    fun deleteFolder(host: Activity, folderId: String) {
        modManagementController.deleteFolder(host, folderId)
    }

    fun assignModToFolder(host: Activity, modId: String, folderId: String) {
        modManagementController.assignModToFolder(host, modId, folderId)
    }

    fun assignModToFolder(host: Activity, mod: ModItemUi, folderId: String) {
        modManagementController.assignModToFolder(host, mod, folderId)
    }

    fun assignModsToFolder(host: Activity, mods: List<ModItemUi>, folderId: String) {
        modManagementController.assignModsToFolder(host, mods, folderId)
    }

    fun moveModToUnassigned(host: Activity, modId: String) {
        modManagementController.moveModToUnassigned(host, modId)
    }

    fun moveModToUnassigned(host: Activity, mod: ModItemUi) {
        modManagementController.moveModToUnassigned(host, mod)
    }

    fun moveModsToUnassigned(host: Activity, mods: List<ModItemUi>) {
        modManagementController.moveModsToUnassigned(host, mods)
    }

    fun setFolderSelected(host: Activity, folderId: String, selected: Boolean) {
        modManagementController.setFolderSelected(host, folderId, selected)
        if (selected && modManagementController.clearEnabledNewlyImportedHighlights(host)) {
            republish(host)
        }
    }

    fun setUnassignedSelected(host: Activity, selected: Boolean) {
        modManagementController.setUnassignedSelected(host, selected)
        if (selected && modManagementController.clearEnabledNewlyImportedHighlights(host)) {
            republish(host)
        }
    }

    fun toggleFolderCollapsed(host: Activity, folderId: String) {
        modManagementController.toggleFolderCollapsed(host, folderId)
    }

    fun setFolderCollapsed(host: Activity, folderId: String, collapsed: Boolean) {
        modManagementController.setFolderCollapsed(host, folderId, collapsed)
    }

    fun toggleUnassignedCollapsed(host: Activity) {
        modManagementController.toggleUnassignedCollapsed(host)
    }

    fun setUnassignedCollapsed(host: Activity, collapsed: Boolean) {
        modManagementController.setUnassignedCollapsed(host, collapsed)
    }

    fun toggleDependencyFolderCollapsed(host: Activity) {
        modManagementController.toggleDependencyFolderCollapsed(host)
    }

    fun setDependencyFolderCollapsed(host: Activity, collapsed: Boolean) {
        modManagementController.setDependencyFolderCollapsed(host, collapsed)
    }

    fun toggleDragLocked(host: Activity) {
        modManagementController.toggleDragLocked(host)
    }

    fun moveFolderUp(host: Activity, folderId: String) {
        modManagementController.moveFolderUp(host, folderId)
    }

    fun moveFolderDown(host: Activity, folderId: String) {
        modManagementController.moveFolderDown(host, folderId)
    }

    fun moveUnassignedUp(host: Activity) {
        modManagementController.moveUnassignedUp(host)
    }

    fun moveUnassignedDown(host: Activity) {
        modManagementController.moveUnassignedDown(host)
    }

    fun moveFolderTokenToIndex(host: Activity, draggedFolderId: String, targetIndex: Int) {
        modManagementController.moveFolderTokenToIndex(host, draggedFolderId, targetIndex)
    }

    fun revealFolderToken(host: Activity, folderTokenId: String) {
        modManagementController.revealFolderToken(host, folderTokenId)
    }

    fun handleIncomingIntent(host: Activity, intent: Intent?): Boolean {
        val safeIntent = intent ?: return false
        maybeLaunchFromDebugExtra(host, safeIntent)
        return false
    }

    private fun canEditMainScreenState(): Boolean {
        return !initialRefreshInFlight && !uiState.initializing &&
            resolveControlsEnabled(uiState.busy, uiState.busyOperation, uiState.storageIssue != null)
    }

    private data class DependencyAvailabilitySnapshot(
        val hasJar: Boolean,
        val hasMts: Boolean,
        val hasBaseMod: Boolean,
        val hasStsLib: Boolean,
        val hasRuntimeCompat: Boolean,
        val hasFloatingTools: Boolean,
        val hasRamSaver: Boolean
    )

    private fun resolveDependencyAvailability(host: Activity): DependencyAvailabilitySnapshot {
        val importedStsJarFingerprint = buildImportedStsJarFingerprint(host)
        val hasJar = resolveImportedStsJarStateForUi(importedStsJarFingerprint)
        if (importedStsJarFingerprint.exists) {
            ensureImportedStsJarValidation(host, importedStsJarFingerprint)
        } else {
            cacheImportedStsJarValidation(importedStsJarFingerprint, false)
        }
        return DependencyAvailabilitySnapshot(
            hasJar = hasJar,
            hasMts = RuntimePaths.importedMtsJar(host).exists() ||
                hasBundledAsset(host, "components/mods/ModTheSpire.jar"),
            hasBaseMod = isRequiredModAvailable(host, ModManager.MOD_ID_BASEMOD),
            hasStsLib = isRequiredModAvailable(host, ModManager.MOD_ID_STSLIB),
            hasRuntimeCompat = isRequiredModAvailable(host, ModManager.MOD_ID_AMETHYST_RUNTIME_COMPAT),
            hasFloatingTools = isRequiredModAvailable(host, ModManager.MOD_ID_AMETHYST_FLOATING_TOOLS),
            hasRamSaver = isRequiredModAvailable(host, ModManager.MOD_ID_RAM_SAVER)
        )
    }

    private fun buildImportedStsJarFingerprint(host: Activity): ImportedStsJarFingerprint {
        val jarFile = RuntimePaths.importedStsJar(host)
        return buildImportedStsJarFingerprint(jarFile)
    }

    private fun buildImportedStsJarFingerprint(jarFile: File): ImportedStsJarFingerprint {
        val exists = jarFile.isFile
        return ImportedStsJarFingerprint(
            absolutePath = jarFile.absolutePath,
            exists = exists,
            length = if (exists) jarFile.length() else -1L,
            lastModified = if (exists) jarFile.lastModified() else -1L
        )
    }

    private fun resolveImportedStsJarStateForUi(
        importedStsJarFingerprint: ImportedStsJarFingerprint
    ): Boolean {
        if (!importedStsJarFingerprint.exists) {
            return false
        }
        val validatedState = validatedImportedStsJarState
        if (validatedImportedStsJarFingerprint == importedStsJarFingerprint && validatedState != null) {
            return validatedState
        }
        val currentDisplayedState = uiState.dependencyMods
            .firstOrNull { it.storagePath == "__dependency__/desktop-1.0.jar" }
            ?.installed
        return currentDisplayedState ?: true
    }

    private fun ensureImportedStsJarValidation(
        host: Activity,
        importedStsJarFingerprint: ImportedStsJarFingerprint
    ) {
        if (validatedImportedStsJarFingerprint == importedStsJarFingerprint) {
            return
        }
        if (validatingImportedStsJarFingerprint == importedStsJarFingerprint) {
            return
        }
        validatingImportedStsJarFingerprint = importedStsJarFingerprint
        importedStsJarValidationExecutor.execute {
            val isValid = StsJarValidator.isValid(File(importedStsJarFingerprint.absolutePath))
            host.runOnUiThread {
                if (validatingImportedStsJarFingerprint == importedStsJarFingerprint) {
                    validatingImportedStsJarFingerprint = null
                }
                cacheImportedStsJarValidation(importedStsJarFingerprint, isValid)
                if (host.isFinishing || host.isDestroyed) {
                    return@runOnUiThread
                }
                if (initialRefreshInFlight) {
                    pendingRepublishAfterInitial = true
                    return@runOnUiThread
                }
                val currentFingerprint = buildImportedStsJarFingerprint(host)
                if (currentFingerprint != importedStsJarFingerprint) {
                    republish(host)
                    return@runOnUiThread
                }
                val currentDisplayedState = uiState.dependencyMods
                    .firstOrNull { it.storagePath == "__dependency__/desktop-1.0.jar" }
                    ?.installed
                if (uiState.initializing || currentDisplayedState != isValid) {
                    republish(host)
                }
            }
        }
    }

    fun markModSuggestionRead(host: Activity, mod: ModItemUi, suggestionText: String) {
        val readKey = resolveModSuggestionReadKey(mod, suggestionText) ?: return
        val stored = ModSuggestionReadStateStore.markRead(host, readKey)
        if (!stored && currentReadModSuggestionKeys.contains(readKey)) {
            return
        }
        currentReadModSuggestionKeys = currentReadModSuggestionKeys + readKey
        uiState = uiState.copy(readModSuggestionKeys = currentReadModSuggestionKeys)
    }

    private fun cacheImportedStsJarValidation(
        importedStsJarFingerprint: ImportedStsJarFingerprint,
        isValid: Boolean
    ) {
        validatedImportedStsJarFingerprint = importedStsJarFingerprint
        validatedImportedStsJarState = isValid
    }

    private fun clearPendingLaunchUnreadSuggestionDialog() {
        if (pendingLaunchUnreadSuggestionModNames.isEmpty() &&
            uiState.pendingLaunchUnreadSuggestionModNames.isEmpty()
        ) {
            return
        }
        pendingLaunchUnreadSuggestionModNames = emptyList()
        uiState = uiState.copy(pendingLaunchUnreadSuggestionModNames = emptyList())
    }

    fun handleGameProcessExitAnalysis(
        host: Activity,
        intent: Intent?,
        launchStartedAtMs: Long,
        allowProcessExitCrashFallback: Boolean = true
    ): Boolean {
        LogcatCaptureProcessClient.stopCapture(host)
        val action = LauncherReturnActionResolver.resolve(
            buildLauncherReturnSnapshot(
                host = host,
                intent = intent,
                launchStartedAtMs = launchStartedAtMs,
                allowProcessExitCrashFallback = allowProcessExitCrashFallback
            )
        )
        return when (action) {
            LauncherReturnAction.None -> false
            LauncherReturnAction.ExpectedBackExit -> {
                GameLaunchReturnTracker.terminateTrackedGameProcess(host, includeCached = true)
                syncSteamCloudAfterGameReturn(host, launchStartedAtMs)
                BackExitNotice.consumeExpectedBackExitIfRecent(host)
                ExpectedGameExitNotice.consumeExpectedGameExitIfRecent(host, launchStartedAtMs)
                suppressFutureProcessExitCrashFallback(host, launchStartedAtMs)
                clearLaunchInFlightState()
                dismissCrashRecovery()
                showExpectedBackExitNotice()
                true
            }

            LauncherReturnAction.ExpectedCleanShutdown -> {
                GameLaunchReturnTracker.terminateTrackedGameProcess(host, includeCached = true)
                syncSteamCloudAfterGameReturn(host, launchStartedAtMs)
                BackExitNotice.consumeExpectedBackExitIfRecent(host)
                ExpectedGameExitNotice.consumeExpectedGameExitIfRecent(host, launchStartedAtMs)
                if (intent != null) {
                    clearCrashExtras(intent)
                }
                suppressFutureProcessExitCrashFallback(host, launchStartedAtMs)
                clearLaunchInFlightState()
                dismissCrashRecovery()
                true
            }

            LauncherReturnAction.HeapPressureWarning -> {
                BackExitNotice.consumeExpectedBackExitIfRecent(host)
                ExpectedGameExitNotice.consumeExpectedGameExitIfRecent(host, launchStartedAtMs)
                clearLaunchInFlightState()
                dismissCrashRecovery()
                maybeShowHeapPressureDialog(host, intent ?: return false)
            }

            is LauncherReturnAction.ExplicitCrash -> {
                BackExitNotice.consumeExpectedBackExitIfRecent(host)
                ExpectedGameExitNotice.consumeExpectedGameExitIfRecent(host, launchStartedAtMs)
                intent?.let(::clearCrashExtras)
                suppressFutureProcessExitCrashFallback(host, launchStartedAtMs)
                clearLaunchInFlightState()
                showCrashRecovery(
                    host = host,
                    code = action.payload.code,
                    isSignal = action.payload.isSignal,
                    detail = action.payload.detail,
                    fallbackMessage = buildCrashDialogMessage(host, action.payload)
                )
                true
            }

            is LauncherReturnAction.ProcessExitCrash -> {
                BackExitNotice.consumeExpectedBackExitIfRecent(host)
                ExpectedGameExitNotice.consumeExpectedGameExitIfRecent(host, launchStartedAtMs)
                ProcessExitInfoCapture.markLatestInterestingProcessExitInfoHandled(host, launchStartedAtMs)
                clearLaunchInFlightState()
                val detail = buildProcessExitCrashDetail(host, action.summary)
                val code = action.summary.status.takeIf { it != 0 } ?: -1
                showCrashRecovery(
                    host = host,
                    code = code,
                    isSignal = action.summary.isSignal,
                    detail = detail,
                    fallbackMessage = host.getString(R.string.sts_crash_detail_format, detail)
                )
                true
            }
        }
    }

    private fun buildLauncherReturnSnapshot(
        host: Activity,
        intent: Intent?,
        launchStartedAtMs: Long,
        allowProcessExitCrashFallback: Boolean
    ): LauncherReturnSnapshot {
        val explicitCrash = buildExplicitCrashPayload(intent)
        val logFile = RuntimePaths.latestLog(host)
        // Never turn a previous session's latest.log into a crash for this launch.
        val latestLogCrash = if (launchStartedAtMs > 0L && logFile.lastModified() >= launchStartedAtMs) {
            LatestLogCrashDetector.detect(logFile)?.let {
                CrashReturnPayload(code = -1, isSignal = false, detail = it.detail)
            }
        } else {
            null
        }
        val expectedCleanShutdown = explicitCrash == null &&
            latestLogCrash == null &&
            ExpectedGameExitNotice.isExpectedGameExitRecent(host, launchStartedAtMs)
        val processExitCrash = if (allowProcessExitCrashFallback && !expectedCleanShutdown &&
            explicitCrash == null && latestLogCrash == null) {
            ProcessExitInfoCapture.peekLatestInterestingProcessExitInfo(host, launchStartedAtMs)
        } else {
            null
        }
        val heapPressureWarning = intent?.getBooleanExtra(LauncherActivity.EXTRA_HEAP_PRESSURE_WARNING, false) == true
        return LauncherReturnSnapshot(
            explicitCrash = explicitCrash,
            processExitCrash = processExitCrash,
            heapPressureWarning = heapPressureWarning,
            expectedBackExitRecent = BackExitNotice.isExpectedBackExitRecent(host),
            expectedCleanShutdown = expectedCleanShutdown,
            latestLogCrash = latestLogCrash
        )
    }

    private fun buildExplicitCrashPayload(intent: Intent?): CrashReturnPayload? {
        if (intent == null || !intent.getBooleanExtra(LauncherActivity.EXTRA_CRASH_OCCURRED, false)) {
            return null
        }
        return CrashReturnPayload(
            code = intent.getIntExtra(LauncherActivity.EXTRA_CRASH_CODE, -1),
            isSignal = intent.getBooleanExtra(LauncherActivity.EXTRA_CRASH_IS_SIGNAL, false),
            detail = intent.getStringExtra(LauncherActivity.EXTRA_CRASH_DETAIL)
        )
    }

    private fun buildDependencyFolderMods(
        host: Activity,
        requiredMods: List<ModItemUi>,
        hasJar: Boolean,
        hasMts: Boolean,
        hasBaseMod: Boolean,
        hasStsLib: Boolean,
        hasRuntimeCompat: Boolean,
        hasFloatingTools: Boolean,
        hasRamSaver: Boolean
    ): List<ModItemUi> {
        val requiredModsById = requiredMods.associateBy { normalizeModId(it.modId) }
        val baseMod = requiredModsById[ModManager.MOD_ID_BASEMOD]
            ?.copy(enabled = hasBaseMod)
            ?: buildSyntheticDependencyMod(
                storageKey = "__dependency__/BaseMod.jar",
                modId = ModManager.MOD_ID_BASEMOD,
                displayName = "BaseMod.jar",
                version = host.getString(
                    if (hasBaseMod) {
                        R.string.settings_status_available
                    } else {
                        R.string.settings_status_missing
                    }
                ),
                description = host.getString(R.string.main_dependency_basemod_description),
                installed = hasBaseMod
            )
        val stsLib = requiredModsById[ModManager.MOD_ID_STSLIB]
            ?.copy(enabled = hasStsLib)
            ?: buildSyntheticDependencyMod(
                storageKey = "__dependency__/StSLib.jar",
                modId = ModManager.MOD_ID_STSLIB,
                displayName = "StSLib.jar",
                version = host.getString(
                    if (hasStsLib) {
                        R.string.settings_status_available
                    } else {
                        R.string.settings_status_missing
                    }
                ),
                description = host.getString(R.string.main_dependency_stslib_description),
                installed = hasStsLib
            )
        val runtimeCompat = requiredModsById[ModManager.MOD_ID_AMETHYST_RUNTIME_COMPAT]
            ?.copy(enabled = hasRuntimeCompat)
            ?: buildSyntheticDependencyMod(
                storageKey = "__dependency__/AmethystRuntimeCompat.jar",
                modId = ModManager.MOD_ID_AMETHYST_RUNTIME_COMPAT,
                displayName = "AmethystRuntimeCompat.jar",
                version = host.getString(
                    if (hasRuntimeCompat) {
                        R.string.settings_status_available
                    } else {
                        R.string.settings_status_missing
                    }
                ),
                description = host.getString(R.string.main_dependency_runtime_compat_description),
                installed = hasRuntimeCompat
            )
        val floatingTools = requiredModsById[ModManager.MOD_ID_AMETHYST_FLOATING_TOOLS]
            ?.copy(enabled = hasFloatingTools)
            ?: buildSyntheticDependencyMod(
                storageKey = "__dependency__/AmethystFloatingTools.jar",
                modId = ModManager.MOD_ID_AMETHYST_FLOATING_TOOLS,
                displayName = "AmethystFloatingTools.jar",
                version = host.getString(
                    if (hasFloatingTools) {
                        R.string.settings_status_available
                    } else {
                        R.string.settings_status_missing
                    }
                ),
                description = host.getString(R.string.main_dependency_floating_tools_description),
                installed = hasFloatingTools
            )
        val ramSaver = requiredModsById[ModManager.MOD_ID_RAM_SAVER]
            ?.copy(enabled = hasRamSaver)
            ?: buildSyntheticDependencyMod(
                storageKey = "__dependency__/RamSaver.jar",
                modId = ModManager.MOD_ID_RAM_SAVER,
                displayName = "RamSaver.jar",
                version = host.getString(
                    if (hasRamSaver) {
                        R.string.settings_status_available
                    } else {
                        R.string.settings_status_missing
                    }
                ),
                description = host.getString(R.string.main_dependency_ram_saver_description),
                installed = hasRamSaver
            )
        return listOf(
            buildSyntheticDependencyMod(
                storageKey = "__dependency__/desktop-1.0.jar",
                modId = "desktop-1.0.jar",
                displayName = "desktop-1.0.jar",
                version = host.getString(
                    if (hasJar) {
                        R.string.settings_status_available
                    } else {
                        R.string.settings_status_missing
                    }
                ),
                description = host.getString(R.string.main_dependency_desktop_description),
                installed = hasJar
            ),
            buildSyntheticDependencyMod(
                storageKey = "__dependency__/ModTheSpire.jar",
                modId = "modthespire",
                displayName = "ModTheSpire.jar",
                version = host.getString(
                    if (hasMts) {
                        R.string.settings_status_available
                    } else {
                        R.string.settings_status_missing
                    }
                ),
                description = host.getString(R.string.main_dependency_mts_description),
                installed = hasMts
            ),
            baseMod,
            stsLib,
            runtimeCompat,
            floatingTools,
            ramSaver
        )
    }

    private fun buildSyntheticDependencyMod(
        storageKey: String,
        modId: String,
        displayName: String,
        version: String,
        description: String,
        installed: Boolean
    ): ModItemUi {
        return ModItemUi(
            modId = modId,
            manifestModId = modId,
            storagePath = storageKey,
            name = displayName,
            version = version,
            description = description,
            dependencies = emptyList(),
            required = true,
            installed = installed,
            enabled = installed,
            explicitPriority = null,
            effectivePriority = null
        )
    }

    private fun maybeLaunchFromDebugExtra(host: Activity, intent: Intent) {
        val debugLaunchMode = intent.getStringExtra(LauncherActivity.EXTRA_DEBUG_LAUNCH_MODE)
        val forceJvmCrash = intent.getBooleanExtra(LauncherActivity.EXTRA_DEBUG_FORCE_JVM_CRASH, false)
        val forceRuntimeCrash = intent.getBooleanExtra(
            LauncherActivity.EXTRA_DEBUG_FORCE_RUNTIME_CRASH,
            false
        )
        val autoplay = intent.getBooleanExtra(LauncherActivity.EXTRA_DEBUG_AUTOPLAY, false)
        val autoplaySaveMode = AutoplaySaveMode.fromPersistedValue(
            intent.getStringExtra(LauncherActivity.EXTRA_DEBUG_AUTOPLAY_SAVE_MODE)
        )
        val autoplayMode = AutoplayMode.fromPersistedValue(
            intent.getStringExtra(LauncherActivity.EXTRA_DEBUG_AUTOPLAY_MODE)
        )
        val autoplaySingleRoomSpecPath =
            intent.getStringExtra(LauncherActivity.EXTRA_DEBUG_AUTOPLAY_SINGLE_ROOM_SPEC)
                .orEmpty()
        val autoplayChoiceDelayMs = intent.getLongExtra(
            LauncherActivity.EXTRA_DEBUG_AUTOPLAY_CHOICE_DELAY_MS,
            0L
        ).coerceAtLeast(0L)
        val cardObtainEffectOwnershipCompatEnabled = !intent.getBooleanExtra(
            LauncherActivity.EXTRA_DEBUG_DISABLE_CARD_OBTAIN_EFFECT_OWNERSHIP_COMPAT,
            false
        )
        if (debugLaunchMode != StsLaunchSpec.LAUNCH_MODE_VANILLA &&
            !StsLaunchSpec.isMtsLaunchMode(debugLaunchMode)
        ) {
            return
        }

        if (!tryBeginLaunchRequest()) {
            return
        }
        // Stash the autoplay flag on the ViewModel so it survives the long chain of
        // dialog/cleanup steps between here and StsGameActivity.launch() without having to
        // thread an extra parameter through every method in the launch pipeline.
        // Consumed (and cleared) in launchGameActivityInternal.
        pendingAutoplay = autoplay
        pendingAutoplaySaveMode = autoplaySaveMode
        pendingAutoplayMode = autoplayMode
        pendingAutoplaySingleRoomSpecPath = autoplaySingleRoomSpecPath
        pendingAutoplayChoiceDelayMs = autoplayChoiceDelayMs
        pendingCardObtainEffectOwnershipCompatEnabled = cardObtainEffectOwnershipCompatEnabled
        beginLaunchFlow(
            host,
            debugLaunchMode ?: StsLaunchSpec.LAUNCH_MODE_VANILLA,
            forceJvmCrash = forceJvmCrash,
            forceRuntimeCrash = forceRuntimeCrash,
        )
    }

    fun copyCrashRecoveryAiPrompt(host: Activity) {
        val crashRecovery = uiState.crashRecovery ?: return
        val clipboard = host.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(
            ClipData.newPlainText(
                "sts-crash-ai-prompt",
                host.getString(R.string.sts_crash_page_ai_prompt_format, crashRecovery.reportText)
            )
        )
        _effects.tryEmit(
            Effect.ShowSnackbar(
                message = UiText.StringResource(R.string.sts_crash_page_ai_prompt_copy_success),
                duration = LauncherTransientNoticeDuration.SHORT
            )
        )
    }

    private fun tryBeginLaunchRequest(): Boolean {
        if (uiState.busy || launchInFlight) {
            return false
        }
        val activeMigrations = WorkshopMigrationQueue.activeTaskCount()
        if (activeMigrations > 0) {
            _effects.tryEmit(
                Effect.ShowSnackbar(
                    UiText.StringResource(R.string.main_mod_migration_wait_launch_count, activeMigrations)
                )
            )
            return false
        }
        acknowledgedImportPatchUpdateKeys = emptySet()
        markLaunchInFlight()
        return true
    }

    private fun beginLaunchFlow(
        host: Activity,
        launchMode: String,
        forceJvmCrash: Boolean,
        forceRuntimeCrash: Boolean = false,
        skipEnabledModSizeWarning: Boolean = false,
    ) {
        if (GameLaunchReturnTracker.isGameProcessRunning(host, includeCached = true)) {
            cleanupResidualGameProcessAndLaunch(
                host = host,
                launchMode = launchMode,
                forceJvmCrash = forceJvmCrash,
                forceRuntimeCrash = forceRuntimeCrash,
                skipEnabledModSizeWarning = skipEnabledModSizeWarning,
            )
            return
        }
        prepareAndLaunch(
            host = host,
            launchMode = launchMode,
            forceJvmCrash = forceJvmCrash,
            forceRuntimeCrash = forceRuntimeCrash,
            skipEnabledModSizeWarning = skipEnabledModSizeWarning,
        )
    }

    private fun cleanupResidualGameProcessAndLaunch(
        host: Activity,
        launchMode: String,
        forceJvmCrash: Boolean,
        forceRuntimeCrash: Boolean,
        skipEnabledModSizeWarning: Boolean = false,
    ) {
        setBusy(
            busy = true,
            message = UiText.StringResource(R.string.main_launch_game_cleanup_busy),
            operation = UiBusyOperation.GAME_PROCESS_CLEANUP
        )
        launchExecutor.execute {
            val previousLaunch = GameLaunchReturnTracker.readPendingGameLaunchStartedAt(host)
            val cleaned = GameLaunchReturnTracker.terminateTrackedGameProcessAndWait(host)
            host.runOnUiThread {
                setBusy(false, null)
                if (host.isFinishing || host.isDestroyed) {
                    clearLaunchInFlightState()
                    return@runOnUiThread
                }
                if (!cleaned) {
                    notifyResidualGameProcessCleanupFailed(host)
                    return@runOnUiThread
                }
                GameLaunchReturnTracker.clearPendingGameLaunch(host, previousLaunch)
                markLaunchInFlight()
                prepareAndLaunch(
                    host = host,
                    launchMode = launchMode,
                    forceJvmCrash = forceJvmCrash,
                    forceRuntimeCrash = forceRuntimeCrash,
                    skipEnabledModSizeWarning = skipEnabledModSizeWarning,
                )
            }
        }
    }

    private fun prepareAndLaunch(
        host: Activity,
        launchMode: String,
        forceJvmCrash: Boolean,
        forceRuntimeCrash: Boolean = false,
        skipEnabledModSizeWarning: Boolean = false,
    ) {
        if (GameLaunchReturnTracker.isGameProcessRunning(host, includeCached = true)) {
            notifyResidualGameProcessCleanupFailed(host)
            return
        }
        if (StsLaunchSpec.isMtsLaunchMode(launchMode)) {
            if (showLegacyDesktopJarReimportDialogIfNeeded(host)) {
                clearLaunchInFlightState()
                return
            }
            val optionalMods = modManagementController.currentOptionalMods()
            val importPatchUpdateMods = ImportPatchUpdateIgnoreStore.collectUpdateMods(optionalMods)
            if (ImportPatchUpdateIgnoreStore.hasUnignoredUpdates(
                    host, importPatchUpdateMods, acknowledgedImportPatchUpdateKeys,
                )
            ) {
                uiState = uiState.copy(
                    pendingImportPatchUpdateLaunchWarning = PendingImportPatchUpdateLaunchWarning(
                        mods = importPatchUpdateMods,
                        launchMode = launchMode,
                        forceJvmCrash = forceJvmCrash,
                        forceRuntimeCrash = forceRuntimeCrash,
                        skipEnabledModSizeWarning = skipEnabledModSizeWarning,
                    )
                )
                return
            }
            val duplicateGroups = modManagementController.findEnabledDuplicateModIdGroups(optionalMods)
            if (duplicateGroups.isNotEmpty()) {
                showDuplicateModIdDialog(host, duplicateGroups)
                clearLaunchInFlightState()
                return
            }
            val invalidMods = modManagementController.findEnabledMtsLaunchValidationIssues(optionalMods)
            if (invalidMods.isNotEmpty()) {
                showMtsLaunchValidationDialog(host, invalidMods)
                clearLaunchInFlightState()
                return
            }
            if (!skipEnabledModSizeWarning &&
                !LauncherPreferences.isEnabledModSizeWarningDismissed(host)
            ) {
                val enabledModTotalBytes = calculateEnabledOptionalModTotalBytes(optionalMods)
                if (enabledModTotalBytes > ENABLED_MOD_SIZE_WARNING_THRESHOLD_BYTES) {
                    showEnabledModSizeLaunchDialog(
                        host = host,
                        launchMode = launchMode,
                        forceJvmCrash = forceJvmCrash,
                        forceRuntimeCrash = forceRuntimeCrash,
                        totalBytes = enabledModTotalBytes,
                    )
                    return
                }
            }
        }
        try {
            modManagementController.applyPendingSelection(host)
        } catch (error: Throwable) {
            _effects.tryEmit(
                Effect.ShowSnackbar(
                    message = UiText.DynamicString(
                        StsExternalStorageAccess.buildFailureMessage(
                            host,
                            "Failed to apply mod selection",
                            error
                        )
                    ),
                    duration = LauncherTransientNoticeDuration.LONG
                )
            )
            clearLaunchInFlightState()
            return
        }
        val backBehavior = readBackBehaviorSelection(host)
        val manualDismissBootOverlay = readManualDismissBootOverlaySelection(host)
        val launcherSettingsSynced = try {
            LauncherPreferences.syncLauncherPrefsToDisk(host)
        } catch (_: Throwable) {
            false
        }
        if (!launcherSettingsSynced) {
            _effects.tryEmit(
                Effect.ShowSnackbar(
                    message = UiText.StringResource(R.string.main_launch_settings_sync_failed),
                    duration = LauncherTransientNoticeDuration.LONG
                )
            )
            clearLaunchInFlightState()
            return
        }

        if (shouldShowRamSaverResidencyLaunchWarning(host, launchMode)) {
            showRamSaverResidencyLaunchDialog(
                host = host,
                launchMode = launchMode,
                backBehavior = backBehavior,
                manualDismissBootOverlay = manualDismissBootOverlay,
                forceJvmCrash = forceJvmCrash,
                forceRuntimeCrash = forceRuntimeCrash,
            )
            return
        }

        launchGameActivity(
            host = host,
            launchMode = launchMode,
            backBehavior = backBehavior,
            manualDismissBootOverlay = manualDismissBootOverlay,
            forceJvmCrash = forceJvmCrash,
            forceRuntimeCrash = forceRuntimeCrash,
        )
    }

    private fun launchGameActivity(
        host: Activity,
        launchMode: String,
        backBehavior: BackBehavior,
        manualDismissBootOverlay: Boolean,
        forceJvmCrash: Boolean,
        forceRuntimeCrash: Boolean,
    ) {
        EasyTierModInventoryReporter.reportCurrentSessionAsync(host.applicationContext)
        prepareLaunchAndLaunch(
            host = host,
            launchMode = launchMode,
            backBehavior = backBehavior,
            manualDismissBootOverlay = manualDismissBootOverlay,
            forceJvmCrash = forceJvmCrash,
            forceRuntimeCrash = forceRuntimeCrash,
        )
    }

    private fun prepareLaunchAndLaunch(
        host: Activity,
        launchMode: String,
        backBehavior: BackBehavior,
        manualDismissBootOverlay: Boolean,
        forceJvmCrash: Boolean,
        forceRuntimeCrash: Boolean,
    ) {
        val progressPublisher = DelayedLaunchPreparationProgressPublisher(host)
        launchExecutor.execute {
            try {
                val launchModIds = MainProcessLaunchPreparationCoordinator.prepareBeforeLaunch(
                    context = host.applicationContext,
                    launchMode = launchMode,
                    progressCallback = StartupProgressCallback { percent, message ->
                        progressPublisher.onProgress(percent, message)
                    }
                )
                host.runOnUiThread {
                    progressPublisher.cancel()
                    setBusy(false, null)
                    if (host.isFinishing || host.isDestroyed) {
                        clearLaunchInFlightState()
                        return@runOnUiThread
                    }
                    launchGameActivityInternal(
                        host = host,
                        launchMode = launchMode,
                        launchModIds = launchModIds,
                        backBehavior = backBehavior,
                        manualDismissBootOverlay = manualDismissBootOverlay,
                        forceJvmCrash = forceJvmCrash,
                        forceRuntimeCrash = forceRuntimeCrash
                    )
                }
            } catch (error: Throwable) {
                Log.e(LOGCAT_TAG, "Game launch preparation failed before launch", error)
                writePreGameLaunchFailureEvent(
                    host = host,
                    message = "Game launch preparation failed before launch: " +
                        (error.message ?: error.javaClass.simpleName)
                )
                host.runOnUiThread {
                    progressPublisher.cancel()
                    setBusy(false, null)
                    if (host.isFinishing || host.isDestroyed) {
                        clearLaunchInFlightState()
                        return@runOnUiThread
                    }
                    _effects.tryEmit(
                        Effect.ShowSnackbar(
                            message = UiText.StringResource(
                                R.string.main_launch_game_failed,
                                error.message ?: error.javaClass.simpleName
                            ),
                            duration = LauncherTransientNoticeDuration.LONG
                        )
                    )
                    clearLaunchInFlightState()
                }
            }
        }
    }

    private inner class DelayedLaunchPreparationProgressPublisher(
        private val host: Activity
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private var showScheduled = false
        private var visible = false
        private var cancelled = false
        private var latestProgressPercent = 0
        private var latestMessage = ""
        private val showRunnable = Runnable {
            showScheduled = false
            if (!canPublish()) {
                return@Runnable
            }
            visible = true
            publishLatest()
        }

        fun onProgress(percent: Int, message: String) {
            handler.post {
                if (cancelled) {
                    return@post
                }
                latestProgressPercent = percent.coerceIn(0, 100)
                latestMessage = message
                if (visible) {
                    publishLatest()
                } else if (!showScheduled) {
                    showScheduled = true
                    handler.postDelayed(
                        showRunnable,
                        MTS_LAUNCH_PREPARATION_BUSY_OVERLAY_DELAY_MS
                    )
                }
            }
        }

        fun cancel() {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                cancelOnMain()
            } else {
                handler.post { cancelOnMain() }
            }
        }

        private fun cancelOnMain() {
            cancelled = true
            showScheduled = false
            handler.removeCallbacks(showRunnable)
        }

        private fun canPublish(): Boolean {
            return !cancelled && !host.isFinishing && !host.isDestroyed && launchInFlight
        }

        private fun publishLatest() {
            if (!canPublish()) {
                return
            }
            setBusy(
                busy = true,
                message = UiText.DynamicString(latestMessage),
                operation = UiBusyOperation.GAME_STARTUP_WARMUP,
                progressPercent = latestProgressPercent
            )
        }
    }

    private fun writePreGameLaunchFailureEvent(host: Activity, message: String) {
        try {
            val eventsFile = RuntimePaths.bootBridgeEventsLog(host)
            val parent = eventsFile.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val safeMessage = message
                .replace('\t', ' ')
                .replace('\r', ' ')
                .replace('\n', ' ')
            FileOutputStream(eventsFile, true).use { output ->
                output.write("FAIL\t-1\t$safeMessage\n".toByteArray(Charsets.UTF_8))
                output.flush()
            }
        } catch (_: Throwable) {
        }
    }

    private fun launchGameActivityInternal(
        host: Activity,
        launchMode: String,
        launchModIds: List<String>,
        backBehavior: BackBehavior,
        manualDismissBootOverlay: Boolean,
        forceJvmCrash: Boolean,
        forceRuntimeCrash: Boolean
    ) {
        val launchStartedAtMs = System.currentTimeMillis()
        // One-shot consume: every launch attempt drains the autoplay latch so a follow-up
        // manual press of "Play" doesn't accidentally run autoplay again.
        val autoplay = pendingAutoplay
        val autoplaySaveMode = pendingAutoplaySaveMode
        val autoplayMode = pendingAutoplayMode
        val autoplaySingleRoomSpecPath = pendingAutoplaySingleRoomSpecPath
        val autoplayChoiceDelayMs = pendingAutoplayChoiceDelayMs
        val cardObtainEffectOwnershipCompatEnabled = pendingCardObtainEffectOwnershipCompatEnabled
        pendingAutoplay = false
        pendingAutoplaySaveMode = AutoplaySaveMode.DEFAULT
        pendingAutoplayMode = AutoplayMode.DEFAULT
        pendingAutoplaySingleRoomSpecPath = ""
        pendingAutoplayChoiceDelayMs = 0L
        pendingCardObtainEffectOwnershipCompatEnabled = true
        try {
            GameLaunchReturnTracker.markGameLaunchStarted(host, launchStartedAtMs, preparingCloudLaunch?.second)
            ExpectedGameExitNotice.clearExpectedGameExit(host)
            if (LauncherPreferences.isLogcatCaptureEnabled(host)) LogcatCaptureProcessClient.startCapture(host, launchStartedAtMs)
            else LogcatCaptureProcessClient.stopAndClearCapture(host)
            (host as? LauncherActivity)?.let { launcher ->
                launcher.markBackgroundForGameLaunch()
                // The game session capture below already covers every app process, and the launcher
                // capture's idle guard can never fire while the launcher process is alive.
                launcher.stopLauncherLogcatCaptureForGameLaunch()
            }
            StsGameActivity.launch(
                host,
                launchMode,
                backBehavior,
                manualDismissBootOverlay,
                forceJvmCrash,
                forceRuntimeCrash,
                autoplay,
                autoplaySaveMode,
                autoplayMode,
                autoplaySingleRoomSpecPath,
                autoplayChoiceDelayMs,
                cardObtainEffectOwnershipCompatEnabled,
                launchModIds = launchModIds,
            )
            preparingCloudLaunch = null // pending_game_launch owns it until this game's return
        } catch (error: Throwable) {
            (host as? LauncherActivity)?.let { launcher ->
                launcher.clearBackgroundForGameLaunch()
                launcher.restoreLauncherLogcatCaptureAfterFailedGameLaunch()
            }
            LogcatCaptureProcessClient.stopCapture(host)
            GameLaunchReturnTracker.clearPendingGameLaunch(host, launchStartedAtMs)
            _effects.tryEmit(
                Effect.ShowSnackbar(
                    message = UiText.StringResource(
                        R.string.main_launch_game_failed,
                        error.message ?: error.javaClass.simpleName
                    ),
                    duration = LauncherTransientNoticeDuration.LONG
                )
            )
            clearLaunchInFlightState()
            return
        }
        clearNewlyImportedHighlights(host)
    }

    private fun buildSteamCloudSyncReceiver(
        host: Activity,
    ): ResultReceiver {
        val appContext = host.applicationContext
        return object : SteamCloudSyncProcessService.OperationReceiver(Handler(Looper.getMainLooper())) {
            init {
                steamCloudUiGeneration++
                steamCloudEventGate.begin(operationId)
                steamCloudUiEvents?.retry()
            }
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                enqueueSteamCloudProcessEvent(appContext, resultCode, resultData ?: Bundle.EMPTY)
            }
        }
    }

    private fun ensureSteamCloudProcessEventReceiverRegistered(host: Activity) {
        steamCloudHostActivityReference = WeakReference(host)
        val appContext = host.applicationContext
        if (steamCloudProcessEventReceiver != null && steamCloudProcessEventReceiverContext === appContext) {
            return
        }
        unregisterSteamCloudProcessEventReceiver()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != SteamCloudSyncProcessService.ACTION_SYNC_EVENT) {
                    return
                }
                val extras = intent.extras ?: Bundle.EMPTY
                if (!extras.containsKey(SteamCloudSyncProcessService.EXTRA_EVENT_RESULT_CODE)) {
                    return
                }
                enqueueSteamCloudProcessEvent(
                    appContext = appContext,
                    resultCode = extras.getInt(SteamCloudSyncProcessService.EXTRA_EVENT_RESULT_CODE),
                    data = Bundle(extras),
                )
            }
        }
        val filter = IntentFilter(SteamCloudSyncProcessService.ACTION_SYNC_EVENT)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(
                    receiver,
                    filter,
                    Context.RECEIVER_NOT_EXPORTED
                )
            } else {
                @Suppress("DEPRECATION")
                appContext.registerReceiver(receiver, filter)
            }
            steamCloudProcessEventReceiver = receiver
            steamCloudProcessEventReceiverContext = appContext
            querySteamCloudState(host)
        } catch (error: Throwable) {
            Log.w(LOGCAT_TAG, "Failed to register Steam Cloud process event receiver", error)
        }
    }

    private fun querySteamCloudState(host: Activity) {
        val app = host.applicationContext
        SteamCloudSyncProcessService.queryState(host, object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                resultData?.let { enqueueSteamCloudProcessEvent(app, resultCode, it, query = true) }
            }
        })
    }

    private fun unregisterSteamCloudProcessEventReceiver() {
        val receiver = steamCloudProcessEventReceiver ?: return
        val receiverContext = steamCloudProcessEventReceiverContext
        steamCloudProcessEventReceiver = null
        steamCloudProcessEventReceiverContext = null
        if (receiverContext == null) {
            return
        }
        try {
            receiverContext.unregisterReceiver(receiver)
        } catch (_: Throwable) {
        }
    }

    private fun activeSteamCloudHostActivity(): Activity? =
        steamCloudHostActivityReference?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    private fun syncEasyTierProcessEventReceiver(host: Activity) {
        easyTierHostActivityReference = WeakReference(host)
        ensureEasyTierProcessEventReceiverRegistered(host.applicationContext)
    }

    private fun ensureEasyTierProcessEventReceiverRegistered(appContext: Context) {
        if (easyTierProcessEventReceiver != null && easyTierProcessEventReceiverContext === appContext) {
            return
        }
        unregisterEasyTierProcessEventReceiver()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != EasyTierProcessService.ACTION_CONNECTION_EVENT) {
                    return
                }
                val extras = intent.extras ?: Bundle.EMPTY
                if (!extras.containsKey(EasyTierProcessService.EXTRA_EVENT_RESULT_CODE)) {
                    return
                }
                handleEasyTierProcessEvent(
                    appContext = appContext,
                    resultCode = extras.getInt(EasyTierProcessService.EXTRA_EVENT_RESULT_CODE),
                    data = Bundle(extras),
                )
            }
        }
        val filter = IntentFilter(EasyTierProcessService.ACTION_CONNECTION_EVENT)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(
                    receiver,
                    filter,
                    Context.RECEIVER_NOT_EXPORTED
                )
            } else {
                @Suppress("DEPRECATION")
                appContext.registerReceiver(receiver, filter)
            }
            easyTierProcessEventReceiver = receiver
            easyTierProcessEventReceiverContext = appContext
        } catch (error: Throwable) {
            Log.w(LOGCAT_TAG, "Failed to register EasyTier process event receiver", error)
        }
    }

    private fun unregisterEasyTierProcessEventReceiver() {
        val receiver = easyTierProcessEventReceiver ?: return
        val receiverContext = easyTierProcessEventReceiverContext
        easyTierProcessEventReceiver = null
        easyTierProcessEventReceiverContext = null
        if (receiverContext == null) {
            return
        }
        try {
            receiverContext.unregisterReceiver(receiver)
        } catch (_: Throwable) {
        }
    }

    private fun handleEasyTierProcessEvent(
        appContext: Context,
        resultCode: Int,
        data: Bundle,
        hostActivity: Activity? = null,
    ) {
        val snapshot = data.easyTierSnapshotOrNull()
            ?: EasyTierSessionController.currentSnapshot(appContext)
        if (shouldPublishEasyTierIndicatorForResultCode(resultCode)) {
            publishEasyTierIndicator(appContext, snapshot)
            maybeShowEasyTierFailureNotice(
                context = hostActivity ?: easyTierHostActivityReference?.get() ?: appContext,
                snapshot = snapshot,
                resultCode = resultCode,
            )
        }
        updateEasyTierRoomCreationState(
            host = appContext,
            snapshot = snapshot,
            hostActivity = hostActivity ?: easyTierHostActivityReference?.get(),
        )
    }

    private fun updateEasyTierRoomCreationState(
        host: Context,
        snapshot: EasyTierConnectionSnapshot,
        hostActivity: Activity?,
    ) {
        val roomBrowser = uiState.easyTierRoomBrowser
        val creatingRoomId = roomBrowser.creatingRoomId.trim()
        if (!roomBrowser.creating) {
            return
        }
        when (resolveEasyTierRoomCreationOutcome(creatingRoomId, snapshot)) {
            EasyTierRoomCreationOutcome.COMPLETED -> {
                uiState = uiState.copy(
                    easyTierRoomBrowser = roomBrowser.copy(
                        creating = false,
                        creatingRoomId = "",
                        roomInfoStale = false,
                        errorSummary = "",
                    )
                )
                hostActivity?.let { activity ->
                    refreshEasyTierRooms(activity, forceRoomInfoReload = true)
                }
            }

            EasyTierRoomCreationOutcome.FAILED -> {
                clearEasyTierRoomCreation(
                    host = host,
                    errorSummary = snapshot.lastErrorSummary,
                )
            }

            EasyTierRoomCreationOutcome.PENDING -> Unit
        }
    }

    private fun clearEasyTierRoomCreation(
        host: Context,
        errorSummary: String,
    ) {
        val roomBrowser = uiState.easyTierRoomBrowser
        val creatingRoomId = roomBrowser.creatingRoomId.trim()
        if (!roomBrowser.creating) {
            return
        }
        if (creatingRoomId.isNotBlank() && roomBrowser.preferredRoomId == creatingRoomId) {
            persistEasyTierRoomSelection(host, "")
        }
        uiState = uiState.copy(
            easyTierRoomBrowser = roomBrowser.copy(
                preferredRoomId = roomBrowser.preferredRoomId.takeUnless { it == creatingRoomId }.orEmpty(),
                selectedRoom = roomBrowser.selectedRoom?.takeUnless { it.roomId == creatingRoomId },
                creating = false,
                creatingRoomId = "",
                roomInfoStale = false,
                errorSummary = errorSummary,
            )
        )
    }

    private fun buildEasyTierConnectionReceiver(host: Activity): ResultReceiver {
        val appContext = host.applicationContext
        return object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                handleEasyTierProcessEvent(
                    appContext = appContext,
                    resultCode = resultCode,
                    data = resultData ?: Bundle.EMPTY,
                    hostActivity = host,
                )
            }
        }
    }

    private fun isSteamCloudUiEventRelevant(event: SteamCloudUiEvent): Boolean =
        event.generation == steamCloudUiGeneration && event.operationId != null && event.sequence != null &&
            (steamCloudEventGate.canAccept(event.operationId, event.sequence) ||
                event.allowsAttachment && steamCloudEventGate.canAttach(event.attachmentRequestId))

    private fun enqueueSteamCloudProcessEvent(appContext: Context, resultCode: Int, data: Bundle, query: Boolean = false) {
        val queue = steamCloudUiEvents ?: SteamCloudUiEventQueue(
            scope = viewModelScope,
            isRelevant = ::isSteamCloudUiEventRelevant,
            validate = { event: SteamCloudUiEvent ->
                withContext(Dispatchers.IO) {
                    // The control lock can cover a whole fsynced save transaction. Never wait for
                    // it (or Android KeyStore decryption) in a BroadcastReceiver/main callback.
                    val controls = LauncherConfig.readSteamCloudControls(event.context)
                    val accountId = event.data.getString(SteamCloudSyncProcessService.EXTRA_ACCOUNT_STEAM_ID).orEmpty()
                    val scope = event.data.getString(SteamCloudSyncProcessService.EXTRA_RETURN_SCOPE)
                    if (scope != null && scope != SteamCloudGameReturn.scope(event.context)) SteamCloudUiAccess(false, controls.disabled, false)
                    else validateSteamCloudEvent(controls, accountId) { SteamCloudAuthStore.readCmAuthMaterialWithStatus(event.context) }
                }
            },
            apply = { event, access ->
                if (access.cloudMode && access.accountMatches) {
                    if (event.allowsAttachment && steamCloudEventGate.attach(requireNotNull(event.operationId), event.attachmentRequestId)) {
                        restoreSteamCloudOperationFlags(event.code)
                    }
                    handleSteamCloudProcessEvent(event.context, event.code, event.data, access.disabled, activeSteamCloudHostActivity())
                } else if ((!SteamCloudSyncProcessService.isActiveEvent(event.code) &&
                    steamCloudEventGate.canAccept(event.operationId, event.sequence)) ||
                    (event.attachmentRequestId != null && steamCloudEventGate.canAttach(event.attachmentRequestId))) {
                    // A switch while the service waited on the operation lock invalidates
                    // this bound request. Release its flags without rendering the old account's
                    // result or accepting an unrelated query as the current operation.
                    clearSteamCloudIndicatorState(syncDisabled = access.disabled,
                        unavailableState = if (!access.cloudMode) SteamCloudIndicatorState.INDEPENDENT else SteamCloudIndicatorState.HIDDEN)
                }
            },
            onFailure = { error -> Log.w(LOGCAT_TAG, "Cannot validate Steam Cloud UI event", error) },
        ).also { steamCloudUiEvents = it }
        queue.offer(SteamCloudUiEvent(appContext, resultCode, Bundle(data), query, steamCloudUiGeneration))
    }

    private fun handleSteamCloudProcessEvent(
        appContext: Context,
        resultCode: Int,
        data: Bundle,
        syncDisabled: Boolean,
        hostActivity: Activity? = null,
    ) {
        if (!acceptSteamCloudEvent(data)) return
        if (syncDisabled) {
            clearSteamCloudIndicatorState(syncDisabled = true)
            return
        }
        when (resultCode) {
            SteamCloudSyncProcessService.RESULT_CHECKING -> {
                // A later snapshot in the same logical operation starts in CHECKING even if
                // the preceding frozen upload had already reached SYNCING.
                steamCloudCheckInFlight = true
                steamCloudSyncInFlight = false
                if (!steamCloudSyncCancelRequested) uiState = uiState.copy(steamCloudIndicator =
                    SteamCloudIndicatorUi(
                        visible = true,
                        state = SteamCloudIndicatorState.CHECKING,
                        backgroundLaunchQueued = pendingSteamCloudManualBackgroundLaunch,
                    ))
            }

            SteamCloudSyncProcessService.RESULT_PLAN_READY -> {
                val checkedAtMs = data.steamCloudLongOrNull(
                    SteamCloudSyncProcessService.EXTRA_CHECKED_AT_MS
                ) ?: System.currentTimeMillis()
                val plan = data.steamCloudUploadPlanOrNull()
                if (plan == null) {
                    steamCloudCheckInFlight = false
                    pendingSteamCloudAutoLaunchAfterSync = false
                    pendingSteamCloudManualBackgroundLaunch = false
                    lastSteamCloudCheckAtMs = checkedAtMs
                    publishSteamCloudIndicatorFailure("Steam Cloud upload plan missing.", checkedAtMs)
                    return
                }
                steamCloudCheckInFlight = false
                steamCloudSyncInFlight = false
                steamCloudSyncCancelRequested = false
                lastSteamCloudCheckAtMs = checkedAtMs
                publishSteamCloudIndicatorPlan(plan, checkedAtMs)
                if (plan.conflicts.isNotEmpty()) {
                    pendingSteamCloudAutoLaunchAfterSync = false
                    pendingSteamCloudManualBackgroundLaunch = false
                }
                hostActivity?.let(::maybeAutoLaunchAfterSteamCloudUpdate)
            }

            SteamCloudSyncProcessService.RESULT_SYNC_STARTED -> {
                if (steamCloudSyncCancelRequested) return
                if (steamCloudCheckInFlight) {
                    steamCloudCheckInFlight = false
                    beginSteamCloudSync()
                } else if (!steamCloudSyncInFlight || steamCloudSyncCancelRequested) {
                    return
                }
                data.steamCloudLongOrNull(SteamCloudSyncProcessService.EXTRA_CHECKED_AT_MS)?.let { checkedAtMs ->
                    lastSteamCloudCheckAtMs = checkedAtMs
                }
                val currentIndicator = uiState.steamCloudIndicator
                uiState = uiState.copy(steamCloudIndicator = currentIndicator.copy(
                    visible = true,
                    state = SteamCloudIndicatorState.SYNCING,
                    syncDirection = data.steamCloudSyncDirectionOrNull(
                        SteamCloudSyncProcessService.EXTRA_SYNC_DIRECTION
                    ) ?: currentIndicator.syncDirection ?: SteamCloudSyncDirection.PUSH_LOCAL_TO_CLOUD,
                    progressMessage = data.getString(SteamCloudSyncProcessService.EXTRA_PROGRESS_MESSAGE)
                        ?.takeIf { it.isNotBlank() }
                        ?: currentIndicator.progressMessage.takeIf { it.isNotBlank() }
                        ?: appContext.getString(R.string.main_steam_cloud_progress_preparing_auto_sync),
                    progressPercent = data.steamCloudIntOrNull(SteamCloudSyncProcessService.EXTRA_PROGRESS_PERCENT),
                    backgroundUploadReady = data.getBoolean(SteamCloudSyncProcessService.EXTRA_BACKGROUND_UPLOAD_READY,
                        false),
                    backgroundLaunchQueued = pendingSteamCloudManualBackgroundLaunch,
                    plan = data.steamCloudUploadPlanOrNull(),
                    warnings = data.steamCloudWarnings()))
                hostActivity?.let(::maybeAutoLaunchAfterSteamCloudUpdate)
            }

            SteamCloudSyncProcessService.RESULT_PROGRESS -> {
                if (steamCloudSyncCancelRequested) {
                    return
                }
                // Even a no-change plan can finalize its baseline without a SYNC_STARTED event.
                steamCloudCheckInFlight = false
                steamCloudSyncInFlight = true
                val currentIndicator = uiState.steamCloudIndicator
                uiState = uiState.copy(steamCloudIndicator = currentIndicator.copy(
                    visible = true,
                    state = SteamCloudIndicatorState.SYNCING,
                    syncDirection = data.steamCloudSyncDirectionOrNull(
                        SteamCloudSyncProcessService.EXTRA_PROGRESS_DIRECTION
                    ) ?: currentIndicator.syncDirection ?: SteamCloudSyncDirection.PUSH_LOCAL_TO_CLOUD,
                    progressMessage = data.getString(SteamCloudSyncProcessService.EXTRA_PROGRESS_MESSAGE)
                        ?.takeIf { it.isNotBlank() }
                        ?: currentIndicator.progressMessage,
                    progressPercent = data.steamCloudIntOrNull(SteamCloudSyncProcessService.EXTRA_PROGRESS_PERCENT),
                    progressCurrentPath = data.getString(
                        SteamCloudSyncProcessService.EXTRA_PROGRESS_CURRENT_PATH
                    ).orEmpty(),
                    backgroundUploadReady = data.getBoolean(SteamCloudSyncProcessService.EXTRA_BACKGROUND_UPLOAD_READY,
                        currentIndicator.backgroundUploadReady),
                    backgroundLaunchQueued = pendingSteamCloudManualBackgroundLaunch,
                    phase = data.getString(SteamCloudSyncProcessService.EXTRA_PROGRESS_PHASE)?.let {
                        runCatching { io.stamethyst.backend.steamcloud.SteamCloudSyncPhase.valueOf(it) }.getOrNull()
                    },
                    completedFiles = data.getInt(SteamCloudSyncProcessService.EXTRA_PROGRESS_COMPLETED_FILES),
                    totalFiles = data.getInt(SteamCloudSyncProcessService.EXTRA_PROGRESS_TOTAL_FILES),
                    plan = data.steamCloudUploadPlanOrNull() ?: currentIndicator.plan,
                    warnings = data.steamCloudWarnings()))
                hostActivity?.let(::maybeAutoLaunchAfterSteamCloudUpdate)
            }

            SteamCloudSyncProcessService.RESULT_UP_TO_DATE -> {
                if (!steamCloudCheckInFlight) {
                    return
                }
                val checkedAtMs = data.steamCloudLongOrNull(
                    SteamCloudSyncProcessService.EXTRA_CHECKED_AT_MS
                ) ?: System.currentTimeMillis()
                steamCloudCheckInFlight = false
                lastSteamCloudCheckAtMs = checkedAtMs
                uiState = uiState.copy(
                    steamCloudIndicator = SteamCloudIndicatorUi(
                        visible = true,
                        state = SteamCloudIndicatorState.UP_TO_DATE,
                        lastCheckedAtMs = checkedAtMs,
                    )
                )
                hostActivity?.let(::maybeAutoLaunchAfterSteamCloudUpdate)
            }

            SteamCloudSyncProcessService.RESULT_DEFERRED -> {
                if (!steamCloudCheckInFlight && !steamCloudSyncInFlight) {
                    return
                }
                steamCloudCheckInFlight = false
                steamCloudSyncInFlight = false
                steamCloudSyncCancelRequested = false
                lastSteamCloudCheckAtMs = null
                pendingSteamCloudAutoLaunchAfterSync = false
                pendingSteamCloudManualBackgroundLaunch = false
                uiState = uiState.copy(steamCloudIndicator = SteamCloudIndicatorUi(
                    visible = true, state = SteamCloudIndicatorState.DEFERRED,
                    plan = data.steamCloudUploadPlanOrNull(),
                    errorSummary = data.getString(SteamCloudSyncProcessService.EXTRA_ERROR_SUMMARY).orEmpty(),
                    warnings = data.steamCloudWarnings()))
            }

            SteamCloudSyncProcessService.RESULT_AUTO_SYNC_COMPLETED,
            SteamCloudSyncProcessService.RESULT_LOCAL_OVERRIDE_COMPLETED,
            SteamCloudSyncProcessService.RESULT_CLOUD_OVERRIDE_COMPLETED -> {
                // The operation-ID/sequence gate, not optimistic UI flags, owns terminal ordering.
                // A successful commit racing a cancel request must still be displayed as success.
                val completedAtMs = data.steamCloudLongOrNull(
                    SteamCloudSyncProcessService.EXTRA_COMPLETED_AT_MS
                ) ?: System.currentTimeMillis()
                completeSteamCloudSyncAndMaybeLaunch(hostActivity, completedAtMs)
                uiState = uiState.copy(steamCloudIndicator = uiState.steamCloudIndicator.copy(
                    warnings = data.steamCloudWarnings(),
                    uploadedFiles = data.getInt(SteamCloudSyncProcessService.EXTRA_UPLOADED_FILE_COUNT),
                    downloadedFiles = data.getInt(SteamCloudSyncProcessService.EXTRA_APPLIED_FILE_COUNT),
                    deletedFiles = data.getInt(SteamCloudSyncProcessService.EXTRA_DELETED_REMOTE_FILE_COUNT)))
                if (data.getBoolean(SteamCloudSyncProcessService.EXTRA_USER_INITIATED, false)) {
                    _effects.tryEmit(Effect.ShowSnackbar(
                        message = UiText.StringResource(R.string.main_steam_cloud_auto_sync_succeeded),
                        duration = LauncherTransientNoticeDuration.SHORT,
                    ))
                }
            }

            SteamCloudSyncProcessService.RESULT_FAILURE,
            SteamCloudSyncProcessService.RESULT_CANCELLED -> {
                handleSteamCloudServiceFailure(
                    appContext = appContext,
                    data = data,
                    userInitiated = data.getBoolean(SteamCloudSyncProcessService.EXTRA_USER_INITIATED, false),
                    isCancellation = resultCode == SteamCloudSyncProcessService.RESULT_CANCELLED,
                )
            }
        }
    }

    private fun handleSteamCloudServiceFailure(
        appContext: android.content.Context,
        data: Bundle,
        userInitiated: Boolean,
        isCancellation: Boolean,
    ) {
        val wasSyncing = steamCloudSyncInFlight
        val failedAtMs = data.steamCloudLongOrNull(SteamCloudSyncProcessService.EXTRA_CHECKED_AT_MS)
            ?: System.currentTimeMillis()
        val summary = data.getString(SteamCloudSyncProcessService.EXTRA_ERROR_SUMMARY)
            ?.takeIf { it.isNotBlank() }
            ?: if (isCancellation) {
                appContext.getString(R.string.main_steam_cloud_sync_cancelled_summary)
            } else {
                ""
            }
        val failureCategory = if (isCancellation) SteamCloudFailureCategory.CANCELLED
            else data.steamCloudFailureCategoryOrNull() ?: SteamCloudFailureCategory.UNKNOWN
        steamCloudCheckInFlight = false
        steamCloudSyncInFlight = false
        steamCloudSyncCancelRequested = false
        pendingSteamCloudAutoLaunchAfterSync = false
        pendingSteamCloudManualBackgroundLaunch = false
        lastSteamCloudCheckAtMs = failedAtMs
        // Terminal snapshots report status only. CM logon rejections have their own
        // account/revision-scoped notice at the authentication boundary.
        publishSteamCloudIndicatorFailure(summary, failedAtMs, failureCategory)
        uiState = uiState.copy(steamCloudIndicator = uiState.steamCloudIndicator.copy(
            state = steamCloudFailureState(isCancellation, data.getBoolean(SteamCloudSyncProcessService.EXTRA_REQUIRES_RESOLUTION)),
            warnings = data.steamCloudWarnings()))
        if (userInitiated && !isCancellation) {
            _effects.tryEmit(
                Effect.ShowSnackbar(
                    message = UiText.StringResource(
                        if (wasSyncing) {
                            R.string.main_steam_cloud_override_failed
                        } else {
                            R.string.main_steam_cloud_indicator_check_failed
                        },
                        summary
                    ),
                    duration = LauncherTransientNoticeDuration.LONG,
                )
            )
        }
    }

    private fun completeSteamCloudSync(completedAtMs: Long) {
        steamCloudCheckInFlight = false
        steamCloudSyncInFlight = false
        steamCloudSyncCancelRequested = false
        pendingSteamCloudAutoLaunchAfterSync = false
        pendingSteamCloudManualBackgroundLaunch = false
        lastSteamCloudCheckAtMs = completedAtMs
        uiState = uiState.copy(
            steamCloudIndicator = SteamCloudIndicatorUi(
                visible = true,
                state = SteamCloudIndicatorState.UP_TO_DATE,
                lastCheckedAtMs = completedAtMs,
            )
        )
    }

    private fun completeSteamCloudSyncAndMaybeLaunch(
        host: Activity?,
        completedAtMs: Long,
    ) {
        val shouldAutoLaunch = pendingSteamCloudAutoLaunchAfterSync
        val shouldManuallyLaunch = pendingSteamCloudManualBackgroundLaunch
        completeSteamCloudSync(completedAtMs)
        val activeHost = host?.takeUnless { it.isFinishing || it.isDestroyed }
        if (shouldAutoLaunch && activeHost != null) {
            pendingSteamCloudAutoLaunchAfterSync = true
            pendingSteamCloudManualBackgroundLaunch = shouldManuallyLaunch
            maybeAutoLaunchAfterSteamCloudUpdate(activeHost)
        }
    }

    @Suppress("DEPRECATION")
    private fun Bundle.steamCloudUploadPlanOrNull(): SteamCloudUploadPlan? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getSerializable(
                SteamCloudSyncProcessService.EXTRA_PLAN,
                SteamCloudUploadPlan::class.java
            )
        } else {
            getSerializable(SteamCloudSyncProcessService.EXTRA_PLAN) as? SteamCloudUploadPlan
        }
    }

    private fun Bundle.steamCloudSyncDirectionOrNull(key: String): SteamCloudSyncDirection? {
        return getString(key)?.let { value ->
            runCatching { SteamCloudSyncDirection.valueOf(value) }.getOrNull()
        }
    }

    private fun Bundle.steamCloudLongOrNull(key: String): Long? {
        return if (containsKey(key)) {
            getLong(key)
        } else {
            null
        }
    }

    private fun acceptSteamCloudEvent(data: Bundle): Boolean {
        return steamCloudEventGate.accept(data.getString(SteamCloudSyncProcessService.EXTRA_OPERATION_ID),
            data.steamCloudLongOrNull(SteamCloudSyncProcessService.EXTRA_EVENT_SEQUENCE))
    }

    private fun restoreSteamCloudOperationFlags(resultCode: Int) {
        // A delayed attachment may have been validated while the user pressed Cancel.
        // Do not let an older active snapshot clear that request.
        if (steamCloudSyncCancelRequested) return
        steamCloudCheckInFlight = resultCode in setOf(SteamCloudSyncProcessService.RESULT_CHECKING,
            SteamCloudSyncProcessService.RESULT_PLAN_READY, SteamCloudSyncProcessService.RESULT_UP_TO_DATE,
            SteamCloudSyncProcessService.RESULT_FAILURE, SteamCloudSyncProcessService.RESULT_CANCELLED,
            SteamCloudSyncProcessService.RESULT_DEFERRED)
        steamCloudSyncInFlight = !steamCloudCheckInFlight
        steamCloudSyncCancelRequested = false
    }

    @Suppress("DEPRECATION")
    private fun Bundle.steamCloudIntOrNull(key: String): Int? {
        if (!containsKey(key)) return null
        return when (val value = get(key)) {
            is Int -> value
            is Number -> value.toInt()
            else -> null
        }
    }

    private fun Bundle.steamCloudFailureCategoryOrNull(): SteamCloudFailureCategory? =
        getString(SteamCloudSyncProcessService.EXTRA_FAILURE_CATEGORY)?.let { value ->
            runCatching { SteamCloudFailureCategory.valueOf(value) }.getOrNull()
        }

    private fun Bundle.steamCloudWarnings(): List<String> =
        getString(SteamCloudSyncProcessService.EXTRA_WARNINGS).orEmpty().lines().filter { it.isNotBlank() }

    private fun Bundle.easyTierSnapshotOrNull(): EasyTierConnectionSnapshot? {
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getSerializable(
                EasyTierProcessService.EXTRA_STATE_SNAPSHOT,
                EasyTierConnectionSnapshot::class.java
            )
        } else {
            getSerializable(EasyTierProcessService.EXTRA_STATE_SNAPSHOT) as? EasyTierConnectionSnapshot
        }
    }

    private fun publishSteamCloudIndicatorPlan(
        plan: SteamCloudUploadPlan,
        checkedAtMs: Long,
    ) {
        uiState = uiState.copy(
            steamCloudIndicator = SteamCloudIndicatorUi(
                visible = true,
                state = if (plan.conflicts.isNotEmpty()) {
                    SteamCloudIndicatorState.CONFLICT
                } else {
                    SteamCloudIndicatorState.UP_TO_DATE
                },
                plan = plan,
                warnings = plan.warnings,
                lastCheckedAtMs = checkedAtMs,
            )
        )
    }

    private fun publishSteamCloudIndicatorFailure(summary: String) {
        uiState = uiState.copy(
            steamCloudIndicator = SteamCloudIndicatorUi(
                visible = true,
                state = SteamCloudIndicatorState.CONNECTION_FAILED,
                errorSummary = summary,
                lastCheckedAtMs = uiState.steamCloudIndicator.lastCheckedAtMs,
            )
        )
    }

    private fun publishSteamCloudIndicatorFailure(
        summary: String,
        checkedAtMs: Long,
        failureCategory: SteamCloudFailureCategory = SteamCloudFailureCategory.UNKNOWN,
    ) {
        uiState = uiState.copy(
            steamCloudIndicator = SteamCloudIndicatorUi(
                visible = true,
                state = SteamCloudIndicatorState.CONNECTION_FAILED,
                errorSummary = summary,
                failureCategory = failureCategory,
                lastCheckedAtMs = checkedAtMs,
            )
        )
    }

    private fun publishSteamCloudIndicatorSyncing(
        direction: SteamCloudSyncDirection,
        progressMessage: String,
        progressPercent: Int?,
        currentPath: String,
        backgroundUploadReady: Boolean = uiState.steamCloudIndicator.backgroundUploadReady,
    ) {
        uiState = uiState.copy(
            steamCloudIndicator = SteamCloudIndicatorUi(
                visible = true,
                state = SteamCloudIndicatorState.SYNCING,
                syncDirection = direction,
                progressMessage = progressMessage,
                progressPercent = progressPercent?.coerceIn(0, 100),
                progressCurrentPath = currentPath,
                backgroundUploadReady = backgroundUploadReady,
                backgroundLaunchQueued = pendingSteamCloudManualBackgroundLaunch,
                lastCheckedAtMs = uiState.steamCloudIndicator.lastCheckedAtMs,
                plan = uiState.steamCloudIndicator.plan,
                warnings = uiState.steamCloudIndicator.warnings,
            )
        )
    }

    private fun maybeAutoLaunchAfterSteamCloudUpdate(host: Activity) {
        if (!pendingSteamCloudAutoLaunchAfterSync) return
        if (!shouldHonorSteamCloudLaunchRequest(pendingSteamCloudAutoLaunchAfterSync,
                pendingSteamCloudManualBackgroundLaunch, pendingSteamCloudManualBackgroundLaunch ||
                    LauncherPreferences.isSteamCloudAutoLaunchAfterSyncEnabled(host))) {
            return
        }
        if (!shouldAutoLaunchAfterSteamCloudUpdate(uiState.steamCloudIndicator)) {
            return
        }
        if (uiState.initializing || uiState.busy || launchInFlight || host.isFinishing || host.isDestroyed) return
        if (shouldShowSteamCloudBackgroundUploadAction(uiState.steamCloudIndicator)) {
            launchWithSteamCloudUpload(host)
        } else {
            pendingSteamCloudAutoLaunchAfterSync = false
            pendingSteamCloudManualBackgroundLaunch = false
            dismissCrashRecovery()
            onLaunch(host)
        }
    }

    private fun isSteamCloudSaveModeEnabled(host: Activity): Boolean {
        return LauncherPreferences.readSteamCloudSaveMode(host) == SteamCloudSaveMode.STEAM_CLOUD &&
            !LauncherPreferences.isSteamCloudSyncDisabled(host)
    }

    private fun clearSteamCloudIndicatorState(syncDisabled: Boolean = false,
        unavailableState: SteamCloudIndicatorState = SteamCloudIndicatorState.SIGNED_OUT) {
        steamCloudUiGeneration++
        steamCloudEventGate.clear()
        steamCloudUiEvents?.retry()
        steamCloudCheckInFlight = false
        steamCloudSyncInFlight = false
        steamCloudSyncCancelRequested = false
        pendingSteamCloudAutoLaunchAfterSync = false
        pendingSteamCloudManualBackgroundLaunch = false
        lastSteamCloudCheckAtMs = null
        uiState = uiState.copy(steamCloudIndicator = SteamCloudIndicatorUi(syncDisabled = syncDisabled,
            state = if (syncDisabled) SteamCloudIndicatorState.DISABLED else unavailableState))
    }

    private fun beginSteamCloudSync() {
        steamCloudSyncCancelRequested = false
        steamCloudSyncInFlight = true
    }

    private fun shouldShowRamSaverResidencyLaunchWarning(
        host: Activity,
        launchMode: String
    ): Boolean {
        if (!StsLaunchSpec.isMtsLaunchMode(launchMode)) {
            return false
        }
        if (!CompatibilitySettings.isTextureResidencyManagerCompatEnabled(host)) {
            return false
        }
        return ModManager.isRamSaverEnabled(host)
    }

    private fun showRamSaverResidencyLaunchDialog(
        host: Activity,
        launchMode: String,
        backBehavior: BackBehavior,
        manualDismissBootOverlay: Boolean,
        forceJvmCrash: Boolean,
        forceRuntimeCrash: Boolean,
    ) {
        var proceed = false
        val dialog = io.stamethyst.ui.LauncherLegacyAlertDialog.Builder(host)
            .setTitle(R.string.main_ram_saver_texture_residency_title)
            .setMessage(host.getString(R.string.main_ram_saver_texture_residency_message))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.main_ram_saver_texture_residency_continue, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                proceed = true
                dialog.dismiss()
                launchGameActivity(
                    host = host,
                    launchMode = launchMode,
                    backBehavior = backBehavior,
                    manualDismissBootOverlay = manualDismissBootOverlay,
                    forceJvmCrash = forceJvmCrash,
                    forceRuntimeCrash = forceRuntimeCrash,
                )
            }
        }
        dialog.setOnDismissListener {
            if (!proceed) {
                clearLaunchInFlightState()
            }
        }
        dialog.show()
    }

    private fun calculateEnabledOptionalModTotalBytes(optionalMods: List<ModItemUi>): Long {
        return optionalMods.asSequence()
            .filter { mod -> mod.enabled && mod.installed && !mod.required }
            .map { mod -> File(mod.storagePath) }
            .filter { file -> file.isFile }
            .sumOf { file -> file.length().coerceAtLeast(0L) }
    }

    private fun showEnabledModSizeLaunchDialog(
        host: Activity,
        launchMode: String,
        forceJvmCrash: Boolean,
        forceRuntimeCrash: Boolean,
        totalBytes: Long,
    ) {
        uiState = uiState.copy(
            pendingEnabledModSizeLaunchWarning = PendingEnabledModSizeLaunchWarning(
                totalBytes = totalBytes,
                launchMode = launchMode,
                forceJvmCrash = forceJvmCrash,
                forceRuntimeCrash = forceRuntimeCrash,
            )
        )
    }

    private fun notifyResidualGameProcessCleanupFailed(host: Activity) {
        clearLaunchInFlightState()
        refresh(host)
        _effects.tryEmit(
            Effect.ShowSnackbar(
                message = UiText.StringResource(R.string.main_launch_game_cleanup_failed),
                duration = LauncherTransientNoticeDuration.LONG
            )
        )
    }

    private fun showLegacyDesktopJarReimportDialogIfNeeded(host: Activity): Boolean {
        StsDesktopJarPatcher.detectLegacyWholeClassUiPatch(
            stsJar = RuntimePaths.importedStsJar(host),
            patchJar = RuntimePaths.gdxPatchJar(host)
        ) ?: return false
        io.stamethyst.ui.LauncherLegacyAlertDialog.Builder(host)
            .setTitle(R.string.settings_reimport_sts_jar_title)
            .setMessage(host.getString(R.string.startup_failure_legacy_patched_desktop_jar_requires_reimport))
            .setPositiveButton(android.R.string.ok, null)
            .show()
        return true
    }

    private fun isEnabledRamSaverMod(mod: ModItemUi): Boolean {
        if (!mod.enabled || mod.required) {
            return false
        }
        return isRamSaverModId(mod.modId) ||
            isRamSaverModId(mod.manifestModId) ||
            looksLikeRamSaverName(mod.name) ||
            looksLikeRamSaverName(resolveModFileName(mod.storagePath))
    }

    private fun isRamSaverModId(value: String?): Boolean {
        return ModManager.normalizeModId(value) == ModManager.MOD_ID_RAM_SAVER
    }

    private fun looksLikeRamSaverName(value: String?): Boolean {
        val normalized = value
            .orEmpty()
            .trim()
            .lowercase(Locale.ROOT)
            .removeSuffix(".jar")
            .replace(" ", "")
            .replace("_", "")
            .replace("-", "")
        return normalized == "ramsaver"
    }

    private fun showDuplicateModIdDialog(host: Activity, duplicateGroups: Map<String, List<ModItemUi>>) {
        if (duplicateGroups.isEmpty()) {
            return
        }
        val message = buildString {
            append(host.getString(R.string.main_duplicate_modid_message_intro))
            append('\n')
            duplicateGroups.forEach { (modId, mods) ->
                append("\nmodid: ").append(modId).append('\n')
                mods.forEach { mod ->
                    append("- ").append(resolveModDisplayName(mod))
                    val fileName = resolveModFileName(mod.storagePath)
                    if (fileName.isNotBlank()) {
                        append(" [").append(fileName).append("]")
                    }
                    append('\n')
                }
            }
            append('\n')
            append(host.getString(R.string.main_duplicate_modid_message_footer))
        }.trimEnd()
        io.stamethyst.ui.LauncherLegacyAlertDialog.Builder(host)
            .setTitle(R.string.main_duplicate_modid_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showMtsLaunchValidationDialog(host: Activity, issues: List<MainMtsLaunchValidationIssue>) {
        if (issues.isEmpty()) {
            return
        }
        val message = buildString {
            append(host.getString(R.string.main_mts_validation_message_intro))
            append('\n')
            issues.forEach { issue ->
                append("\n- ").append(resolveModDisplayName(issue.mod))
                val fileName = resolveModFileName(issue.mod.storagePath)
                if (fileName.isNotBlank()) {
                    append(" [").append(fileName).append("]")
                }
                append("\n  ")
                append(host.getString(R.string.main_mts_validation_reason, issue.reason))
            }
            append("\n\n")
            append(host.getString(R.string.main_mts_validation_footer_1))
            append('\n')
            append(host.getString(R.string.main_mts_validation_footer_2))
        }.trimEnd()
        io.stamethyst.ui.LauncherLegacyAlertDialog.Builder(host)
            .setTitle(R.string.main_mts_validation_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun buildCrashDialogMessage(host: Activity, payload: CrashReturnPayload): String {
        val detail = payload.detail
        return if (isOutOfMemoryCrash(payload.code, detail)) {
            host.getString(R.string.sts_oom_exit)
        } else if (!detail.isNullOrBlank()) {
            host.getString(R.string.sts_crash_detail_format, detail.trim())
        } else {
            val messageId = if (payload.isSignal) R.string.sts_signal_exit else R.string.sts_normal_exit
            host.getString(messageId, payload.code)
        }
    }

    private fun buildProcessExitCrashDetail(host: Activity, exitSummary: ProcessExitSummary): String {
        val latestCrash = LatestLogCrashDetector.detect(host)
        val lastLogLine = LatestLogCrashDetector.readLastNonBlankLine(host)
        val signalDumpSummary = SignalCrashDumpReader.readSummary(host)
        return buildString {
            if (latestCrash != null) {
                append(latestCrash.detail.trim())
                append("\n\n")
            } else {
                append(host.getString(R.string.sts_process_exit_detected))
                append('\n')
            }
            append(host.getString(R.string.sts_process_exit_reason, exitSummary.reasonName))
            val statusLabel = if (exitSummary.isSignal) {
                host.getString(R.string.sts_process_exit_signal, exitSummary.status)
            } else {
                host.getString(R.string.sts_process_exit_status, exitSummary.status)
            }
            append('\n')
            append(statusLabel)
            if (exitSummary.description.isNotBlank()) {
                append('\n')
                append(host.getString(R.string.sts_process_exit_description, exitSummary.description))
            }
            if (!lastLogLine.isNullOrBlank()) {
                append('\n')
                append(host.getString(R.string.sts_process_exit_last_log, lastLogLine))
            }
            if (!signalDumpSummary.isNullOrBlank()) {
                append("\n\n")
                append(host.getString(R.string.sts_process_exit_signal_dump, signalDumpSummary))
            }
        }.trim()
    }

    private fun showCrashRecovery(
        host: Activity,
        code: Int,
        isSignal: Boolean,
        detail: String?,
        fallbackMessage: String
    ) {
        val report = CrashRecoveryReportFormatter.format(detail, fallbackMessage)
        BadgeStateStore.recordCrash(host)
        uiState = uiState.copy(
            crashRecovery = CrashRecoveryState(
                code = code,
                isSignal = isSignal,
                summaryText = report.summaryText,
                reportText = report.reportText,
                isOutOfMemory = isOutOfMemoryCrash(code, detail)
            )
        )
    }

    private fun maybeShowHeapPressureDialog(
        host: Activity,
        intent: Intent
    ): Boolean {
        if (!intent.getBooleanExtra(LauncherActivity.EXTRA_HEAP_PRESSURE_WARNING, false)) {
            return false
        }

        val peakHeapUsedBytes = intent.getLongExtra(
            LauncherActivity.EXTRA_HEAP_PRESSURE_PEAK_USED_BYTES,
            -1L
        )
        val peakHeapMaxBytes = intent.getLongExtra(
            LauncherActivity.EXTRA_HEAP_PRESSURE_HEAP_MAX_BYTES,
            -1L
        )
        val currentHeapMaxMb = intent.getIntExtra(
            LauncherActivity.EXTRA_HEAP_PRESSURE_CURRENT_HEAP_MB,
            -1
        )
        val suggestedHeapMaxMb = intent.getIntExtra(
            LauncherActivity.EXTRA_HEAP_PRESSURE_SUGGESTED_HEAP_MB,
            -1
        )

        clearHeapPressureExtras(intent)

        if (peakHeapUsedBytes <= 0L || peakHeapMaxBytes <= 0L) {
            return false
        }

        val peakHeapUsedMb = bytesToMegabytesRoundedUp(peakHeapUsedBytes)
        val peakHeapMaxMb = bytesToMegabytesRoundedUp(peakHeapMaxBytes)
        val usagePercent = ((peakHeapUsedBytes * 100L) / peakHeapMaxBytes)
            .coerceIn(0L, 999L)
            .toInt()
        val safeCurrentHeapMaxMb = currentHeapMaxMb
            .takeIf { it > 0 }
            ?: peakHeapMaxMb.toInt()
        val safeSuggestedHeapMaxMb = suggestedHeapMaxMb
            .takeIf { it > 0 }
            ?: safeCurrentHeapMaxMb

        val message = if (safeSuggestedHeapMaxMb > safeCurrentHeapMaxMb) {
            host.getString(
                R.string.heap_pressure_dialog_message_recommend,
                peakHeapUsedMb,
                peakHeapMaxMb,
                usagePercent,
                safeCurrentHeapMaxMb,
                safeSuggestedHeapMaxMb
            )
        } else {
            host.getString(
                R.string.heap_pressure_dialog_message_at_limit,
                peakHeapUsedMb,
                peakHeapMaxMb,
                usagePercent,
                safeCurrentHeapMaxMb
            )
        }

        io.stamethyst.ui.LauncherLegacyAlertDialog.Builder(host)
            .setTitle(R.string.heap_pressure_dialog_title)
            .setView(createScrollableDialogMessageView(host, message))
            .setPositiveButton(android.R.string.ok, null)
            .show()
        return true
    }

    private fun createScrollableDialogMessageView(host: Activity, message: String): ScrollView {
        val density = host.resources.displayMetrics.density
        val horizontalPaddingPx = (24f * density).toInt()
        val verticalPaddingPx = (12f * density).toInt()
        val minHeightPx = (120f * density).toInt()
        val maxHeightPx = (320f * density).toInt()

        val textView = TextView(host).apply {
            text = message
            setTextIsSelectable(true)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setLineSpacing(0f, 1.1f)
        }

        return ScrollView(host).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(horizontalPaddingPx, verticalPaddingPx, horizontalPaddingPx, verticalPaddingPx)
            addView(
                textView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            minimumHeight = minHeightPx
            if (layoutParams is ViewGroup.MarginLayoutParams) {
                (layoutParams as ViewGroup.MarginLayoutParams).bottomMargin = verticalPaddingPx
            }
            post {
                if (height > maxHeightPx) {
                    layoutParams = layoutParams.apply {
                        height = maxHeightPx
                    }
                }
            }
        }
    }

    private fun shareCrashLogs(host: Activity, code: Int, isSignal: Boolean, detail: String?) {
        if (uiState.busy) {
            return
        }
        setBusy(
            busy = true,
            message = UiText.StringResource(
                R.string.common_busy_preparing_jvm_log_bundle_progress,
                0
            ),
            operation = UiBusyOperation.EXPORT_ARCHIVE,
            progressPercent = 0
        )
        diagnosticsExecutor.execute {
            runCatching {
                val payload = JvmLogShareService.prepareCrashSharePayload(
                    host,
                    code,
                    isSignal,
                    detail,
                    exportArchiveProgressReporter(host)
                )
                val shareIntent = JvmLogShareService.buildShareIntent(host, payload)
                Intent.createChooser(
                    shareIntent,
                    host.getString(R.string.sts_share_crash_chooser_title)
                )
            }.onSuccess { chooserIntent ->
                host.runOnUiThread {
                    setBusy(false, null)
                    if (host.isFinishing || host.isDestroyed) {
                        return@runOnUiThread
                    }
                    _effects.tryEmit(Effect.LaunchIntent(chooserIntent))
                }
            }.onFailure {
                host.runOnUiThread {
                    setBusy(false, null)
                    if (host.isFinishing || host.isDestroyed) {
                        return@runOnUiThread
                    }
                    _effects.tryEmit(
                        Effect.ShowSnackbar(
                            message = UiText.StringResource(R.string.sts_share_crash_report_failed),
                            duration = LauncherTransientNoticeDuration.LONG
                        )
                    )
                }
            }
        }
    }

    /**
     * Progress arrives on the main looper from the diagnostics process; keep it resilient by
     * ignoring updates that race with a finished or unrelated operation.
     */
    private fun exportArchiveProgressReporter(host: Activity): (Int) -> Unit {
        return { percent ->
            val clamped = percent.coerceIn(0, 100)
            host.runOnUiThread {
                if (uiState.busy && uiState.busyOperation == UiBusyOperation.EXPORT_ARCHIVE) {
                    setBusy(
                        busy = true,
                        message = UiText.StringResource(
                            R.string.common_busy_preparing_jvm_log_bundle_progress,
                            clamped
                        ),
                        operation = UiBusyOperation.EXPORT_ARCHIVE,
                        progressPercent = clamped
                    )
                }
            }
        }
    }

    private fun clearCrashExtras(intent: Intent) {
        intent.removeExtra(LauncherActivity.EXTRA_CRASH_OCCURRED)
        intent.removeExtra(LauncherActivity.EXTRA_CRASH_CODE)
        intent.removeExtra(LauncherActivity.EXTRA_CRASH_IS_SIGNAL)
        intent.removeExtra(LauncherActivity.EXTRA_CRASH_DETAIL)
    }

    private fun suppressFutureProcessExitCrashFallback(host: Activity, launchStartedAtMs: Long) {
        ProcessExitInfoCapture.markLatestInterestingProcessExitInfoHandled(host, launchStartedAtMs)
        host.window.decorView.postDelayed({
            if (!host.isFinishing && !host.isDestroyed) {
                ProcessExitInfoCapture.markLatestInterestingProcessExitInfoHandled(
                    host,
                    launchStartedAtMs
                )
            }
        }, 1200L)
    }

    private fun clearHeapPressureExtras(intent: Intent) {
        intent.removeExtra(LauncherActivity.EXTRA_HEAP_PRESSURE_WARNING)
        intent.removeExtra(LauncherActivity.EXTRA_HEAP_PRESSURE_PEAK_USED_BYTES)
        intent.removeExtra(LauncherActivity.EXTRA_HEAP_PRESSURE_HEAP_MAX_BYTES)
        intent.removeExtra(LauncherActivity.EXTRA_HEAP_PRESSURE_CURRENT_HEAP_MB)
        intent.removeExtra(LauncherActivity.EXTRA_HEAP_PRESSURE_SUGGESTED_HEAP_MB)
    }

    private fun bytesToMegabytesRoundedUp(bytes: Long): Long {
        if (bytes <= 0L) {
            return 0L
        }
        val oneMegabyte = 1024L * 1024L
        return (bytes + oneMegabyte - 1L) / oneMegabyte
    }

    private fun isOutOfMemoryCrash(code: Int, detail: String?): Boolean {
        if (code == -8) {
            return true
        }
        if (detail.isNullOrBlank()) {
            return false
        }
        val lower = detail.lowercase(Locale.ROOT)
        return lower.contains("outofmemoryerror") ||
            lower.contains("java heap space") ||
            lower.contains("gc overhead limit exceeded")
    }

    private fun showExpectedBackExitNotice() {
        uiState = uiState.copy(expectedBackExitNoticeVisible = true)
    }

    private fun resolveModDisplayName(mod: ModItemUi): String {
        return io.stamethyst.ui.main.resolveModDisplayName(mod)
    }

    private fun resolveModFileName(storagePath: String): String {
        val normalized = storagePath.trim()
        if (normalized.isEmpty()) {
            return ""
        }
        return java.io.File(normalized).name.trim()
    }

    private fun readBackBehaviorSelection(host: Activity): BackBehavior {
        return LauncherPreferences.readBackBehavior(host)
    }

    private fun readManualDismissBootOverlaySelection(host: Activity): Boolean {
        return LauncherPreferences.readManualDismissBootOverlay(host)
    }

    private fun republish(host: Activity) {
        if (initialRefreshInFlight) {
            pendingRepublishAfterInitial = true
            return
        }
        val dependencyAvailability = resolveDependencyAvailability(host)
        publishUiState(
            host = host,
            hasJar = dependencyAvailability.hasJar,
            hasMts = dependencyAvailability.hasMts,
            hasBaseMod = dependencyAvailability.hasBaseMod,
            hasStsLib = dependencyAvailability.hasStsLib,
            hasRuntimeCompat = dependencyAvailability.hasRuntimeCompat,
            hasFloatingTools = dependencyAvailability.hasFloatingTools,
            hasRamSaver = dependencyAvailability.hasRamSaver,
            storageIssue = detectStorageIssue(host)
        )
    }

    private fun publishUiState(
        host: Activity,
        hasJar: Boolean,
        hasMts: Boolean,
        hasBaseMod: Boolean,
        hasStsLib: Boolean,
        hasRuntimeCompat: Boolean,
        hasFloatingTools: Boolean,
        hasRamSaver: Boolean,
        storageIssue: StorageIssueUi?,
        hasLoadedModSnapshot: Boolean = uiState.hasLoadedModSnapshot,
    ) {
        val snapshot = modManagementController.snapshot()
        val currentBusy = uiState.busy
        val currentBusyOperation = uiState.busyOperation
        val currentBusyMessage = uiState.busyMessage
        val currentBusyProgressPercent = uiState.busyProgressPercent
        val currentSteamCloudIndicator = resolveSteamCloudIndicatorAvailability(host)
        val currentEasyTierIndicator = resolveEasyTierIndicatorAvailability(host)
        val currentEasyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
            currentPlayerId = resolveEasyTierCurrentPlayerId(host),
            preferredRoomId = uiState.easyTierRoomBrowser.preferredRoomId
                .ifBlank { EasyTierRoomSelectionStore.read(host).preferredRoomId }
        )
        val gameProcessRunning = GameLaunchReturnTracker.isGameProcessRunning(host)
        uiState = uiState.copy(
            initializing = false,
            hasImportedStsJar = hasJar,
            hasLoadedModSnapshot = hasLoadedModSnapshot,
            busy = currentBusy,
            busyOperation = if (currentBusy) currentBusyOperation else UiBusyOperation.NONE,
            busyMessage = if (currentBusy) currentBusyMessage else null,
            busyProgressPercent = if (currentBusy) currentBusyProgressPercent else null,
            dependencyMods = buildDependencyFolderMods(
                host = host,
                requiredMods = snapshot.requiredMods,
                hasJar = hasJar,
                hasMts = hasMts,
                hasBaseMod = hasBaseMod,
                hasStsLib = hasStsLib,
                hasRuntimeCompat = hasRuntimeCompat,
                hasFloatingTools = hasFloatingTools,
                hasRamSaver = hasRamSaver
            ),
            optionalMods = snapshot.optionalMods,
            storageIssue = storageIssue,
            controlsEnabled = resolveControlsEnabled(currentBusy, currentBusyOperation, storageIssue != null),
            gameProcessRunning = gameProcessRunning,
            launchInFlight = launchInFlight,
            showModFileName = false,
            modSuggestions = currentModSuggestions,
            readModSuggestionKeys = currentReadModSuggestionKeys,
            pendingLaunchUnreadSuggestionModNames = pendingLaunchUnreadSuggestionModNames,
            modLaunchProfiles = snapshot.modLaunchProfiles,
            activeModLaunchProfileId = snapshot.activeModLaunchProfileId,
            modLaunchProfileAutoSave = snapshot.modLaunchProfileAutoSave,
            modLaunchProfileDirty = snapshot.modLaunchProfileDirty,
            modFolders = snapshot.modFolders,
            folderAssignments = snapshot.folderAssignments,
            folderCollapsed = snapshot.folderCollapsed,
            unassignedCollapsed = snapshot.unassignedCollapsed,
            dependencyFolderCollapsed = snapshot.dependencyFolderCollapsed,
            dragLocked = snapshot.dragLocked,
            unassignedFolderName = snapshot.unassignedFolderName,
            unassignedFolderOrder = snapshot.unassignedFolderOrder,
            favoriteModKeys = snapshot.favoriteModKeys,
            modAssociationState = snapshot.modAssociationState,
            showModFileNameRemovalNotice = false,
            steamCloudIndicator = currentSteamCloudIndicator,
            easyTierIndicator = currentEasyTierIndicator,
            easyTierRoomBrowser = currentEasyTierRoomBrowser,
        ).withCurrentRenderer(host)
    }

    private fun UiState.withCurrentRenderer(host: Activity): UiState {
        val rendererDecision = RendererBackendResolver.resolve(
            context = host,
            requestedSurfaceBackend = LauncherPreferences.readRenderSurfaceBackend(host),
            selectionMode = LauncherPreferences.readRendererSelectionMode(host),
            manualBackend = LauncherPreferences.readManualRendererBackend(host),
        )
        return copy(
            rendererSelectionMode = rendererDecision.selectionMode,
            effectiveRendererBackend = rendererDecision.effectiveBackend,
            mobileGluesRendererAvailable = rendererDecision.availableBackends.any {
                it.backend == RendererBackend.OPENGL_ES_MOBILEGLUES && it.available
            },
        )
    }

    private fun maybeStartStoredModNameMigration(host: Activity) {
        if (modNameMigrationInFlight ||
            modNameMigrationFailureSuppressed ||
            uiState.busy ||
            uiState.storageIssue != null
        ) {
            return
        }
        val spaceCheck = runCatching {
            ModManifestNameMigration.evaluateStoredNameMigrationSpace(host)
        }.getOrNull() ?: return
        if (!spaceCheck.hasPendingMigration) {
            return
        }
        if (!spaceCheck.hasEnoughSpace) {
            showModNameMigrationStorageInsufficientNotice(host, spaceCheck)
            return
        }

        modNameMigrationInFlight = true
        setBusy(
            busy = true,
            message = UiText.StringResource(R.string.main_mod_name_migration_busy),
            operation = UiBusyOperation.MOD_NAME_MIGRATION,
            progressPercent = 0
        )
        modNameMigrationExecutor.execute {
            val outcome = runCatching {
                ModManifestNameMigration.migrateStoredNamesIfNeeded(
                    context = host,
                    requireSufficientSpace = true,
                    onProgress = { progress ->
                        host.runOnUiThread {
                            if (!modNameMigrationInFlight || host.isFinishing || host.isDestroyed) {
                                return@runOnUiThread
                            }
                            setBusy(
                                busy = true,
                                message = buildModNameMigrationProgressText(progress),
                                operation = UiBusyOperation.MOD_NAME_MIGRATION,
                                progressPercent = progress.progressPercent
                            )
                        }
                    }
                )
            }
            host.runOnUiThread {
                modNameMigrationInFlight = false
                setBusy(false, null)
                if (host.isFinishing || host.isDestroyed) {
                    return@runOnUiThread
                }
                outcome.onSuccess { result ->
                    modNameMigrationInsufficientNoticeShown = false
                    if (result.failedCount > 0) {
                        modNameMigrationFailureSuppressed = true
                        pendingFailedModNameMigrationResult = result
                        _effects.tryEmit(
                            Effect.ShowModNameMigrationFailureDialog(
                                failedMods = result.failedItems.map { failure ->
                                    FailedModNameMigrationUi(
                                        displayName = failure.displayName,
                                        storagePath = failure.storagePath,
                                        reason = failure.reason
                                    )
                                }
                            )
                        )
                    } else {
                        pendingFailedModNameMigrationResult = null
                    }
                    refresh(host)
                    if (result.failedCount == 0 && result.appliedCount > 0) {
                        _effects.tryEmit(
                            Effect.ShowSnackbar(
                                UiText.StringResource(
                                    R.string.main_mod_name_migration_done,
                                    result.appliedCount
                                )
                            )
                        )
                    }
                }.onFailure { error ->
                    if (error is ModManifestNameMigrationStorageException) {
                        showModNameMigrationStorageInsufficientNotice(host, error.spaceCheck)
                    } else {
                        modNameMigrationFailureSuppressed = true
                        pendingFailedModNameMigrationResult = null
                        _effects.tryEmit(
                            Effect.ShowSnackbar(
                                message = UiText.StringResource(
                                    R.string.main_mod_rename_failed,
                                    error.message ?: host.getString(R.string.feedback_unknown_error)
                                ),
                                duration = LauncherTransientNoticeDuration.LONG
                            )
                        )
                    }
                }
            }
        }
    }

    private fun buildModNameMigrationProgressText(progress: ModManifestNameMigrationProgress): UiText {
        return UiText.StringResource(
            R.string.main_mod_name_migration_progress,
            progress.currentIndex,
            progress.totalCount,
            progress.currentModName
        )
    }

    private fun showModNameMigrationStorageInsufficientNotice(
        host: Activity,
        spaceCheck: ModManifestNameMigrationSpaceCheck
    ) {
        if (modNameMigrationInsufficientNoticeShown) {
            return
        }
        modNameMigrationInsufficientNoticeShown = true
        _effects.tryEmit(
            Effect.ShowDialog(
                title = UiText.StringResource(R.string.main_mod_name_migration_storage_insufficient_title),
                message = UiText.StringResource(
                    R.string.main_mod_name_migration_storage_insufficient_message,
                    formatMigrationByteSize(spaceCheck.requiredExtraBytes),
                    formatMigrationByteSize(spaceCheck.availableBytes)
                )
            )
        )
    }

    private fun formatMigrationByteSize(bytes: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.coerceAtLeast(0L).toDouble()
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return if (unitIndex == 0) {
            "${value.toLong()} ${units[unitIndex]}"
        } else {
            String.format(Locale.US, "%.1f %s", value, units[unitIndex])
        }
    }

    private fun resolveSteamCloudIndicatorAvailability(host: Activity): SteamCloudIndicatorUi {
        val auth = SteamCloudAuthStore.readCmAuthMaterialWithStatus(host)
        return steamCloudCardAvailability(uiState.steamCloudIndicator,
            disabled = LauncherPreferences.isSteamCloudSyncDisabled(host),
            cloudMode = LauncherPreferences.readSteamCloudSaveMode(host) == SteamCloudSaveMode.STEAM_CLOUD,
            authenticated = auth.material != null || (auth.readFailed &&
                uiState.steamCloudIndicator.state != SteamCloudIndicatorState.SIGNED_OUT))
    }

    private fun resolveRecentSteamCloudCheckAtMs(host: Activity): Long? {
        lastSteamCloudCheckAtMs?.let { return it }
        return runCatching {
            // This snapshot is read without waiting for the operation mutex, unlike the baseline.
            // It is used only to throttle automatic checks, never as proof that local and cloud
            // saves are currently identical.
            SteamCloudAuthStore.readSnapshot(host).lastManifestAtMs?.takeIf { it > 0L }
        }.getOrNull()
    }

    private fun syncSteamCloudAfterGameReturn(host: Activity, launchStartedAtMs: Long) {
        if (!isSteamCloudSaveModeEnabled(host)) return
        val pending = GameLaunchReturnTracker.cleanReturn(host, launchStartedAtMs) ?: return
        dispatchSteamCloudReturn(host, pending)
    }

    private fun dispatchSteamCloudReturn(host: Activity, pending: SteamCloudGameReturn.Pending) {
        ensureSteamCloudProcessEventReceiverRegistered(host)
        if (dispatchingReturn == pending.launch && steamCloudReturnDispatch?.isActive == true) return
        steamCloudReturnDispatch?.cancel()
        dispatchingReturn = pending.launch
        // While the account is unreadable, an old query must not reinstate "up to date".
        steamCloudUiGeneration++
        steamCloudEventGate.begin("return:${pending.launch}")
        steamCloudUiEvents?.retry()
        steamCloudCheckInFlight = true
        uiState = uiState.copy(steamCloudIndicator = SteamCloudIndicatorUi(visible = true, state = SteamCloudIndicatorState.CHECKING))
        steamCloudReturnDispatch = viewModelScope.launch {
            val delivered = SteamCloudGameReturn.dispatch(host.applicationContext, pending) { steamId ->
                activeSteamCloudHostActivity()?.let { startSteamCloudCheck(it, steamId, false, pending) }
            }
            if (!delivered) {
                if (SteamCloudGameReturn.pending(host) == pending) {
                    // Don't unbind the gate and let a stale success/query replace this failure.
                    steamCloudCheckInFlight = false
                    steamCloudSyncInFlight = false
                    publishSteamCloudIndicatorFailure(host.getString(R.string.main_steam_cloud_button_failed))
                } else {
                    clearSteamCloudIndicatorState(unavailableState = SteamCloudIndicatorState.HIDDEN)
                    // Another launcher instance may already have delivered it. Subscribe to
                    // the actual operation rather than waiting for broadcasts with an unbound ID.
                    activeSteamCloudHostActivity()?.let { querySteamCloudState(it) }
                }
            }
        }
    }

    private fun resolveEasyTierIndicatorAvailability(host: Activity): EasyTierIndicatorUi {
        val snapshot = EasyTierSessionController.currentSnapshot(host)
        maybeQueueEasyTierKickDialog(host, snapshot)
        return EasyTierIndicatorUi(
            visible = true,
            state = easyTierIndicatorState(snapshot.status),
            mode = snapshot.mode,
            failureCategory = EasyTierErrorClassifier.classify(snapshot),
            errorSummary = snapshot.lastErrorSummary,
            sessionId = snapshot.sessionId,
            roomId = snapshot.roomId,
            entryNodeUrl = snapshot.entryNodeUrl,
            configServerUrl = snapshot.configServerUrl,
            aclGroup = snapshot.aclGroup,
            assignedIpv4Cidr = snapshot.assignedIpv4Cidr,
            peerCount = snapshot.peerCount,
            peerConnections = snapshot.peerConnections,
            peerConnectionsValidUntilMs = snapshot.peerConnectionsValidUntilMs,
            relayServerDescription = snapshot.relayServerDescription,
            lastSessionState = snapshot.lastSessionState,
            lastRoomState = snapshot.lastRoomState,
            expiresAtEpochSeconds = snapshot.expiresAtEpochSeconds,
            lastUpdatedAtMs = snapshot.lastUpdatedAtMs.takeIf { it > 0L },
            connectedAtMs = snapshot.connectedAtMs,
        )
    }

    private fun setBusy(
        busy: Boolean,
        message: UiText?,
        operation: UiBusyOperation = UiBusyOperation.OTHER_BUSY,
        progressPercent: Int? = null
    ) {
        val hasStorageIssue = uiState.storageIssue != null
        uiState = if (busy) {
            uiState.copy(
                busy = true,
                busyOperation = operation,
                busyMessage = message,
                busyProgressPercent = progressPercent?.coerceIn(0, 100),
                controlsEnabled = resolveControlsEnabled(true, operation, hasStorageIssue)
            )
        } else {
            uiState.copy(
                busy = false,
                busyOperation = UiBusyOperation.NONE,
                busyMessage = null,
                busyProgressPercent = null,
                controlsEnabled = resolveControlsEnabled(false, UiBusyOperation.NONE, hasStorageIssue)
            )
        }
    }

    private fun publishEasyTierPermissionRequired(
        host: Activity,
        summaryOverride: String? = null,
        extraLines: List<String> = emptyList(),
    ) {
        val config = EasyTierConfigRepository.current()
        val current = EasyTierSessionController.currentSnapshot(host)
        val base = if (current.status == EasyTierConnectionStatus.IDLE ||
            current.status == EasyTierConnectionStatus.DISCONNECTED ||
            current.status == EasyTierConnectionStatus.FAILED
        ) {
            EasyTierSessionController.buildConnectingSnapshot(
                config = config,
                mode = config.defaultMode,
                roomId = current.roomId,
                userInitiated = true,
            )
        } else {
            current
        }
        val snapshot = EasyTierSessionController.persistSnapshot(
            context = host,
            snapshot = EasyTierSessionController.buildPermissionRequiredSnapshot(
                context = host,
                previous = base,
            ).let { permissionSnapshot ->
                if (summaryOverride.isNullOrBlank()) {
                    permissionSnapshot
                } else {
                    permissionSnapshot.copy(
                        failureCategory = EasyTierErrorClassifier.classifyFromSummary(summaryOverride)
                            .takeUnless { it == EasyTierFailureCategory.None }
                            ?: permissionSnapshot.failureCategory,
                        lastErrorSummary = summaryOverride,
                    )
                }
            },
            extraLines = extraLines,
        )
        publishEasyTierIndicator(host, snapshot)
    }

    private fun publishEasyTierIndicator(context: Context, snapshot: EasyTierConnectionSnapshot) {
        maybeQueueEasyTierKickDialog(context, snapshot)
        uiState = uiState.copy(
            easyTierIndicator = EasyTierIndicatorUi(
                visible = true,
                state = easyTierIndicatorState(snapshot.status),
                mode = snapshot.mode,
                failureCategory = EasyTierErrorClassifier.classify(snapshot),
                errorSummary = snapshot.lastErrorSummary,
                sessionId = snapshot.sessionId,
                roomId = snapshot.roomId,
                entryNodeUrl = snapshot.entryNodeUrl,
                configServerUrl = snapshot.configServerUrl,
                aclGroup = snapshot.aclGroup,
                assignedIpv4Cidr = snapshot.assignedIpv4Cidr,
                peerCount = snapshot.peerCount,
                peerConnections = snapshot.peerConnections,
                peerConnectionsValidUntilMs = snapshot.peerConnectionsValidUntilMs,
                relayServerDescription = snapshot.relayServerDescription,
                lastSessionState = snapshot.lastSessionState,
                lastRoomState = snapshot.lastRoomState,
                expiresAtEpochSeconds = snapshot.expiresAtEpochSeconds,
                lastUpdatedAtMs = snapshot.lastUpdatedAtMs.takeIf { it > 0L },
                connectedAtMs = snapshot.connectedAtMs,
            )
        )
    }

    private fun maybeQueueEasyTierKickDialog(
        context: Context,
        snapshot: EasyTierConnectionSnapshot,
    ) {
        val key = easyTierKickDialogEventKey(snapshot) ?: return
        val acknowledgedKey = EasyTierKickAckStore.readAcknowledgedEventKey(context)
        if (!shouldQueueEasyTierKickDialog(key, lastQueuedEasyTierKickKey, acknowledgedKey)) {
            lastQueuedEasyTierKickKey = key
            return
        }
        lastQueuedEasyTierKickKey = key
        uiState = uiState.copy(
            pendingEasyTierKickDialog = EasyTierKickDialogUi(
                message = snapshot.lastErrorSummary.trim(),
            ),
        )
    }

    private fun easyTierIndicatorState(status: EasyTierConnectionStatus): EasyTierIndicatorState =
        when (status) {
            EasyTierConnectionStatus.IDLE -> EasyTierIndicatorState.IDLE
            EasyTierConnectionStatus.PERMISSION_REQUIRED -> EasyTierIndicatorState.PERMISSION_REQUIRED
            EasyTierConnectionStatus.CONNECTING -> EasyTierIndicatorState.CONNECTING
            EasyTierConnectionStatus.SESSION_READY -> EasyTierIndicatorState.SESSION_READY
            EasyTierConnectionStatus.CONNECTED -> EasyTierIndicatorState.CONNECTED
            EasyTierConnectionStatus.RECONNECTING -> EasyTierIndicatorState.RECONNECTING
            EasyTierConnectionStatus.DISCONNECTING -> EasyTierIndicatorState.DISCONNECTING
            EasyTierConnectionStatus.DISCONNECTED -> EasyTierIndicatorState.DISCONNECTED
            EasyTierConnectionStatus.FAILED -> EasyTierIndicatorState.CONNECTION_FAILED
        }

    /**
     * Surfaces a connection failure as a transient, copyable snackbar.
     *
     * The overview card deliberately no longer renders [EasyTierConnectionSnapshot.lastErrorSummary]:
     * that summary is persisted to disk and would keep showing a stale error after a restart, which
     * reads as a live failure. The error is delivered once per failure event here instead, where the
     * user can copy the exact text for a bug report.
     */
    private fun maybeShowEasyTierFailureNotice(
        context: Context,
        snapshot: EasyTierConnectionSnapshot,
        resultCode: Int,
    ) {
        val state = easyTierIndicatorState(snapshot.status)
        val category = EasyTierErrorClassifier.classify(snapshot, resultCode)
        if (!shouldShowEasyTierFailureNotice(state, category)) {
            return
        }
        val key = easyTierFailureNoticeEventKey(snapshot, category)
        // One failure is delivered twice: to the per-request ResultReceiver and as a package-scoped
        // broadcast. Only the first delivery becomes a snackbar.
        if (key == lastEasyTierFailureNoticeKey) {
            return
        }
        lastEasyTierFailureNoticeKey = key
        val message = snapshot.lastErrorSummary.trim().ifBlank {
            easyTierTroubleshootingMessageResId(state, category, snapshot.lastErrorSummary)
                ?.let { resId -> context.getString(resId) }
                .orEmpty()
        }
        emitEasyTierFailureNotice(context, message)
    }

    private fun emitEasyTierFailureNotice(context: Context, message: String) {
        val resolved = message.trim().ifBlank {
            context.getString(R.string.main_easytier_unknown_error)
        }
        _effects.tryEmit(
            Effect.ShowSnackbar(
                message = UiText.DynamicString(resolved),
                duration = LauncherTransientNoticeDuration.LONG,
                actionLabel = UiText.StringResource(R.string.main_easytier_failure_copy),
                onAction = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                        ClipData.newPlainText("stamethyst-easytier-error", resolved)
                    )
                },
            )
        )
    }

    private fun syncEasyTierRoomSelection(host: Activity) {
        val selected = EasyTierRoomSelectionStore.read(host).preferredRoomId
        val currentPlayerId = resolveEasyTierCurrentPlayerId(host)
        if (selected == uiState.easyTierRoomBrowser.preferredRoomId &&
            currentPlayerId == uiState.easyTierRoomBrowser.currentPlayerId
        ) {
            return
        }
        uiState = uiState.copy(
            easyTierRoomBrowser = uiState.easyTierRoomBrowser.copy(
                preferredRoomId = selected,
                currentPlayerId = currentPlayerId,
            )
        )
    }

    private fun persistEasyTierRoomSelection(host: Context, roomId: String) {
        runCatching {
            EasyTierRoomSelectionStore.write(
                host,
                io.stamethyst.backend.easytier.EasyTierRoomSelectionSnapshot(
                    preferredRoomId = roomId.trim()
                )
            )
        }
    }

    private fun resolveRequestedEasyTierRoomId(
        host: Activity,
        current: EasyTierConnectionSnapshot,
    ): String {
        val preferred = uiState.easyTierRoomBrowser.preferredRoomId
            .ifBlank { EasyTierRoomSelectionStore.read(host).preferredRoomId }
            .trim()
        return preferred.ifBlank { current.roomId.trim() }
    }

    private fun resolveEasyTierCurrentPlayerId(host: Activity): String {
        return io.stamethyst.backend.presence.GamePresenceClient
            .resolveIdentityPayload(host)
            .deviceId
            .trim()
    }

    private fun easyTierRoomErrorMessage(host: Activity, error: Throwable): String {
        val apiError = error as? EasyTierRoomApiHttpException
        return when {
            // Server error codes are checked before the message-substring fallbacks: they are
            // stable, whereas the messages are prose that changes with translation.
            apiError?.errorCode == "lan_room_password_required" ->
                host.getString(R.string.main_easytier_error_room_password_required)
            apiError?.errorCode == "lan_room_password_invalid" ->
                host.getString(R.string.main_easytier_error_room_password_invalid)
            apiError?.errorCode == "lan_room_password_throttled" ->
                host.getString(R.string.main_easytier_error_room_password_throttled)
            apiError?.errorCode == "lan_client_version_unsupported" || apiError?.statusCode == 426 ->
                host.getString(R.string.main_easytier_error_client_version_unsupported)
            apiError?.statusCode == 403 &&
                apiError.message.orEmpty().contains("Existing player credential", ignoreCase = true) ->
                host.getString(R.string.main_easytier_error_existing_session)
            apiError?.statusCode == 403 &&
                apiError.message.orEmpty().contains("not accepting new joins", ignoreCase = true) ->
                host.getString(R.string.main_easytier_error_room_locked)
            apiError?.statusCode == 409 &&
                apiError.message.orEmpty().contains("room already exists", ignoreCase = true) ->
                host.getString(R.string.main_easytier_error_room_exists)
            apiError?.statusCode == 404 || apiError?.statusCode == 410 ->
                host.getString(R.string.main_easytier_error_room_unavailable)
            else -> error.message?.trim()?.takeUnless { it.isNullOrBlank() }
                ?: host.getString(R.string.main_easytier_unknown_error)
        }
    }

    private fun markLaunchInFlight() {
        launchInFlight = true
        if (!uiState.launchInFlight) {
            uiState = uiState.copy(launchInFlight = true)
        }
    }

    private fun clearLaunchInFlightState(clearPendingEnabledModSizeWarning: Boolean = true) {
        preparingCloudLaunch?.let { (context, token) -> SteamCloudLaunchFence.release(context, token) }
        preparingCloudLaunch = null
        launchInFlight = false
        acknowledgedImportPatchUpdateKeys = emptySet()
        // Drop the autoplay latch too — if we're aborting a launch, the next user-triggered
        // launch shouldn't silently inherit autoplay from the cancelled debug intent.
        pendingAutoplay = false
        pendingAutoplaySaveMode = AutoplaySaveMode.DEFAULT
        pendingAutoplayMode = AutoplayMode.DEFAULT
        pendingAutoplaySingleRoomSpecPath = ""
        pendingAutoplayChoiceDelayMs = 0L
        pendingCardObtainEffectOwnershipCompatEnabled = true
        if (uiState.launchInFlight || uiState.pendingImportPatchUpdateLaunchWarning != null ||
            (clearPendingEnabledModSizeWarning && uiState.pendingEnabledModSizeLaunchWarning != null)
        ) {
            uiState = uiState.copy(
                launchInFlight = false,
                pendingImportPatchUpdateLaunchWarning = null,
                pendingEnabledModSizeLaunchWarning = if (clearPendingEnabledModSizeWarning) {
                    null
                } else {
                    uiState.pendingEnabledModSizeLaunchWarning
                },
            )
        }
    }

    private fun detectStorageIssue(host: Activity): StorageIssueUi? {
        val issue = StsExternalStorageAccess.buildUiModel(host) ?: return null
        return StorageIssueUi(
            title = issue.title,
            message = issue.message,
            recovery = issue.recovery
        )
    }

    private fun resolveControlsEnabled(
        busy: Boolean,
        operation: UiBusyOperation,
        hasStorageIssue: Boolean
    ): Boolean {
        return !hasStorageIssue && (!busy || operation.locksInteraction(busy))
    }

    private fun isRequiredModAvailable(host: Activity, modId: String): Boolean {
        return when (modId) {
            ModManager.MOD_ID_BASEMOD ->
                RuntimePaths.importedBaseModJar(host).exists() || hasBundledAsset(host, "components/mods/BaseMod.jar")

            ModManager.MOD_ID_STSLIB ->
                RuntimePaths.importedStsLibJar(host).exists() || hasBundledAsset(host, "components/mods/StSLib.jar")

            ModManager.MOD_ID_AMETHYST_RUNTIME_COMPAT ->
                RuntimePaths.importedAmethystRuntimeCompatJar(host).exists() ||
                    hasBundledAsset(host, "components/mods/AmethystRuntimeCompat.jar")

            ModManager.MOD_ID_AMETHYST_FLOATING_TOOLS ->
                RuntimePaths.importedAmethystFloatingToolsJar(host).exists() ||
                    hasBundledAsset(host, "components/mods/AmethystFloatingTools.jar")

            ModManager.MOD_ID_RAM_SAVER ->
                RuntimePaths.importedRamSaverJar(host).exists() || hasBundledAsset(host, "components/mods/RamSaver.jar")

            else -> true
        }
    }

    private fun hasBundledAsset(host: Activity, assetPath: String): Boolean {
        return RuntimeResourceProvider(host).exists(assetPath)
    }

    companion object {
        private const val LOGCAT_TAG = "STS-MainScreenVM"
        private const val PASSIVE_REFRESH_DEBOUNCE_MS = 750L
        private const val STEAM_CLOUD_STATUS_REFRESH_INTERVAL_MS = 60_000L
        private const val MTS_LAUNCH_PREPARATION_BUSY_OVERLAY_DELAY_MS = 500L
        private const val BYTES_PER_MIB = 1024L * 1024L
        private const val ENABLED_MOD_SIZE_WARNING_THRESHOLD_BYTES = 1024L * BYTES_PER_MIB
        private val DEFAULT_UNASSIGNED_FOLDER_NAME: String = if (Locale.getDefault().language.startsWith("zh")) {
            "未分类"
        } else {
            "Uncategorized"
        }
    }

    override fun onCleared() {
        preparingCloudLaunch?.let { (context, token) -> SteamCloudLaunchFence.release(context, token) }
        preparingCloudLaunch = null
        steamCloudUiEvents?.close()
        initialRefreshGeneration++
        initialRefreshInFlight = false
        initialRefreshHostReference = null
        steamCloudHostActivityReference = null
        easyTierHostActivityReference = null
        unregisterEasyTierProcessEventReceiver()
        unregisterSteamCloudProcessEventReceiver()
        importedStsJarValidationExecutor.shutdownNow()
        initialRefreshExecutor.shutdownNow()
        launchExecutor.shutdownNow()
        diagnosticsExecutor.shutdownNow()
        suggestionExecutor.shutdownNow()
        workshopUpdateExecutor.shutdownNow()
        modNameMigrationExecutor.shutdown()
        mtsComponentUpdateExecutor.shutdown()
        steamAchievementExecutor.shutdownNow()
        modManagementController.shutdown()
        super.onCleared()
    }
}

internal fun easyTierKickDialogEventKey(snapshot: EasyTierConnectionSnapshot): String? {
    if (EasyTierErrorClassifier.classify(snapshot) != EasyTierFailureCategory.SessionKicked) {
        return null
    }
    return listOf(
        snapshot.roomId.trim(),
        snapshot.lastUpdatedAtMs,
        snapshot.lastErrorSummary.trim(),
    ).joinToString("|")
}

/**
 * Decides whether a kicked event should open the dialog.
 *
 * [acknowledgedEventKey] is the on-disk record of an already-dismissed kick. The kicked snapshot is
 * persisted, so without this check a cold start re-queues the identical event and the player sees
 * "removed from room" every time the launcher restarts.
 */
internal fun shouldQueueEasyTierKickDialog(
    eventKey: String?,
    lastQueuedEventKey: String,
    acknowledgedEventKey: String,
): Boolean = eventKey != null &&
    eventKey != lastQueuedEventKey &&
    eventKey != acknowledgedEventKey

internal fun shouldCloseEasyTierRoomWhenOwnerLeaves(
    state: EasyTierConnectionStatus,
    activeRoomId: String,
    selectedRoomId: String,
    ownerPlayerId: String,
    currentPlayerId: String,
): Boolean {
    return activeRoomId.isNotBlank() &&
        activeRoomId.trim() == selectedRoomId.trim() &&
        ownerPlayerId.isNotBlank() &&
        ownerPlayerId.trim() == currentPlayerId.trim() &&
        state != EasyTierConnectionStatus.IDLE &&
        state != EasyTierConnectionStatus.PERMISSION_REQUIRED &&
        state != EasyTierConnectionStatus.DISCONNECTED &&
        state != EasyTierConnectionStatus.FAILED
}

internal fun hasEasyTierRoomOwnerCredential(
    ownerToken: String,
    sessionToken: String,
): Boolean {
    return ownerToken.isNotBlank() || sessionToken.isNotBlank()
}

internal fun shouldPreserveEasyTierRoomSelection(
    selectedRoomId: String,
    activeRoomId: String,
    activeState: EasyTierConnectionStatus,
    errorStatusCode: Int?,
): Boolean {
    if (selectedRoomId.isBlank()) {
        return false
    }
    val activeSelection = selectedRoomId.trim() == activeRoomId.trim() &&
        activeState !in setOf(
            EasyTierConnectionStatus.IDLE,
            EasyTierConnectionStatus.PERMISSION_REQUIRED,
            EasyTierConnectionStatus.DISCONNECTED,
            EasyTierConnectionStatus.FAILED,
        )
    return activeSelection || errorStatusCode !in setOf(404, 410)
}

internal enum class EasyTierRoomCreationOutcome {
    PENDING,
    COMPLETED,
    FAILED,
}

internal fun resolveEasyTierRoomCreationOutcome(
    creatingRoomId: String,
    snapshot: EasyTierConnectionSnapshot,
): EasyTierRoomCreationOutcome {
    if (creatingRoomId.trim().isBlank() || snapshot.roomId.trim() != creatingRoomId.trim()) {
        return EasyTierRoomCreationOutcome.PENDING
    }
    return when (snapshot.status) {
        EasyTierConnectionStatus.CONNECTED -> EasyTierRoomCreationOutcome.COMPLETED
        EasyTierConnectionStatus.FAILED,
        EasyTierConnectionStatus.DISCONNECTED,
        EasyTierConnectionStatus.PERMISSION_REQUIRED -> EasyTierRoomCreationOutcome.FAILED
        else -> EasyTierRoomCreationOutcome.PENDING
    }
}

internal fun shouldPublishEasyTierIndicatorForResultCode(resultCode: Int): Boolean {
    return when (resultCode) {
        EasyTierProcessService.RESULT_CONNECTING,
        EasyTierProcessService.RESULT_CONNECTED,
        EasyTierProcessService.RESULT_RECONNECTING,
        EasyTierProcessService.RESULT_DISCONNECTED,
        EasyTierProcessService.RESULT_FAILURE,
        EasyTierProcessService.RESULT_PERMISSION_REQUIRED,
        EasyTierProcessService.RESULT_SESSION_READY -> true
        else -> false
    }
}

internal fun shouldDisconnectEasyTierUiState(
    state: MainScreenViewModel.EasyTierIndicatorState,
): Boolean {
    return state == MainScreenViewModel.EasyTierIndicatorState.CONNECTING ||
        state == MainScreenViewModel.EasyTierIndicatorState.SESSION_READY ||
        state == MainScreenViewModel.EasyTierIndicatorState.CONNECTED ||
        state == MainScreenViewModel.EasyTierIndicatorState.RECONNECTING ||
        state == MainScreenViewModel.EasyTierIndicatorState.DISCONNECTING
}

/**
 * Decides whether a snapshot state should surface a transient failure snackbar.
 *
 * Kicked sessions are excluded because they already own the [MainScreenViewModel.EasyTierKickDialogUi]
 * dialog, and a clean disconnect carries no failure context worth reporting.
 */
internal fun shouldShowEasyTierFailureNotice(
    state: MainScreenViewModel.EasyTierIndicatorState,
    failureCategory: EasyTierFailureCategory,
): Boolean = when (state) {
    MainScreenViewModel.EasyTierIndicatorState.CONNECTION_FAILED,
    MainScreenViewModel.EasyTierIndicatorState.PERMISSION_REQUIRED -> true
    MainScreenViewModel.EasyTierIndicatorState.DISCONNECTED ->
        failureCategory != EasyTierFailureCategory.None &&
            failureCategory != EasyTierFailureCategory.SessionKicked
    else -> false
}

internal fun easyTierFailureNoticeEventKey(
    snapshot: EasyTierConnectionSnapshot,
    failureCategory: EasyTierFailureCategory,
): String = listOf(
    snapshot.roomId.trim(),
    snapshot.status.name,
    failureCategory.name,
    snapshot.lastUpdatedAtMs.toString(),
    snapshot.lastErrorSummary.trim(),
).joinToString("|")

internal fun isSteamCloudStatusRefreshDue(
    lastCheckedAtMs: Long?,
    nowMs: Long,
    refreshIntervalMs: Long,
): Boolean {
    if (lastCheckedAtMs == null || lastCheckedAtMs <= 0L) {
        return true
    }
    return nowMs < lastCheckedAtMs || nowMs - lastCheckedAtMs >= refreshIntervalMs
}

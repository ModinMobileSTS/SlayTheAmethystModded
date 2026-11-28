package io.stamethyst.ui.main

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.appcompat.app.AlertDialog
import io.stamethyst.R
import io.stamethyst.backend.file_interactive.FileShareCompat
import io.stamethyst.backend.file_interactive.SafFileExporter
import io.stamethyst.backend.mods.AgentPatchModManager
import io.stamethyst.backend.mods.AgentPatchCatalogueService
import io.stamethyst.backend.mods.ImportedModPatchRegistry
import io.stamethyst.backend.mods.ModManager
import io.stamethyst.backend.mods.ModJarSupport
import io.stamethyst.backend.mods.ModManifestNameRewriter
import io.stamethyst.backend.mods.MtsLaunchManifestValidator
import io.stamethyst.backend.mods.importing.patches.ImportPatchRegistry
import io.stamethyst.backend.mods.importing.patches.ImportPatchModuleState
import io.stamethyst.backend.resources.RuntimeResourceProvider
import io.stamethyst.backend.workshop.WorkshopContentPackageSelectionStore
import io.stamethyst.backend.workshop.WorkshopDownloadProcessService
import io.stamethyst.backend.workshop.WorkshopDownloadBlocklist
import io.stamethyst.backend.workshop.WorkshopDownloadTaskRecord
import io.stamethyst.backend.workshop.WorkshopDownloadTaskStore
import io.stamethyst.backend.workshop.WorkshopInstalledContentKind
import io.stamethyst.backend.workshop.WorkshopInstalledModRecord
import io.stamethyst.backend.workshop.WorkshopMetadataStore
import io.stamethyst.backend.workshop.WorkshopModCardState
import io.stamethyst.backend.workshop.WorkshopModStateResolver
import io.stamethyst.backend.workshop.WorkshopResolvedModState
import io.stamethyst.backend.workshop.WorkshopResolvedModStateKind
import io.stamethyst.backend.workshop.allLocalJarPaths
import io.stamethyst.backend.workshop.isActiveDownload
import io.stamethyst.backend.workshop.shouldShowOnLauncherCards
import io.stamethyst.config.RuntimePaths
import io.stamethyst.model.AgentPatchModUi
import io.stamethyst.model.ModItemUi
import io.stamethyst.backend.mods.ModSelectionReplacementStore
import io.stamethyst.backend.mods.LegacyModLibraryMigration
import io.stamethyst.backend.mods.rebindReplacedModSelection
import io.stamethyst.model.ModImportPatchUi
import io.stamethyst.model.WorkshopModState
import io.stamethyst.model.WorkshopModUi
import io.stamethyst.ui.LauncherTransientNoticeDuration
import io.stamethyst.ui.UiText
import io.stamethyst.ui.UiBusyOperation
import io.stamethyst.ui.settings.files.SettingsFileService
import io.stamethyst.ui.workshop.WorkshopDownloadCenterStore
import io.stamethyst.ui.workshop.toRecord
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import android.widget.Toast

internal data class MainMtsLaunchValidationIssue(
    val mod: ModItemUi,
    val reason: String
)

internal class MainModManagementController(
    private val hostCallbacks: Host,
    private val loadImportPatchStates: (Activity) -> List<ImportPatchModuleState> =
        { ImportPatchRegistry.moduleStates(it) },
) {
    interface Host {
        fun canEditMainScreenState(): Boolean
        fun isBusy(): Boolean
        fun setBusy(
            busy: Boolean,
            message: UiText?,
            operation: UiBusyOperation = UiBusyOperation.OTHER_BUSY,
            progressPercent: Int? = null
        )

        fun republish(host: Activity)
        fun emitEffect(effect: MainScreenViewModel.Effect)
    }

    data class Snapshot(
        val optionalMods: List<ModItemUi>,
        val requiredMods: List<ModItemUi>,
        val modLaunchProfiles: List<ModLaunchProfile>,
        val activeModLaunchProfileId: String,
        val modLaunchProfileAutoSave: Boolean,
        val modLaunchProfileDirty: Boolean,
        val modFolders: List<MainScreenViewModel.ModFolder>,
        val folderAssignments: Map<String, String>,
        val folderCollapsed: Map<String, Boolean>,
        val unassignedCollapsed: Boolean,
        val dependencyFolderCollapsed: Boolean,
        val dragLocked: Boolean,
        val unassignedFolderName: String,
        val unassignedFolderOrder: Int,
        val favoriteModKeys: Set<String>,
        val modAssociationState: ModAssociationState
    )

    private data class DependencyEnableResult(
        val autoEnabledDependencies: Map<String, String>,
        val autoEnabledAssociationModNames: List<String>,
        val missingDependencies: List<String>
    )

    private data class AssociationDisableResult(
        val autoDisabledAssociationModNames: List<String>,
        val blockedDependentModNames: List<String>
    )

    private class DependencyEnableChanges {
        val newlyEnabled = LinkedHashMap<String, String>()
        val dependencyIds = HashSet<String>()
        val missingDependencies = LinkedHashSet<String>()

        fun result(explicitIds: Set<String>): DependencyEnableResult {
            val autoEnabled = newlyEnabled - explicitIds
            return DependencyEnableResult(
                autoEnabledDependencies = autoEnabled.filterKeys { it in dependencyIds },
                autoEnabledAssociationModNames = autoEnabled.filterKeys { it !in dependencyIds }.values.distinct(),
                missingDependencies = missingDependencies.toList(),
            )
        }
    }

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val refreshLock = Any()
    private val requiredModsSnapshot = ArrayList<ModItemUi>()
    private val optionalModsSnapshot = ArrayList<ModItemUi>()
    @Volatile
    var scannedWorkshopRecords: List<WorkshopInstalledModRecord> = emptyList()
        private set
    private var optionalModsWithPendingSelectionCache: List<ModItemUi> = emptyList()
    private var optionalModsWithPendingSelectionDirty = true
    private val pendingEnabledOptionalModIds = LinkedHashSet<String>()
    private var pendingSelectionInitialized = false
    private val profileStore = ModLaunchProfileStore()
    private var profileState = ModLaunchProfileStore.State(emptyList(), DEFAULT_MOD_LAUNCH_PROFILE_ID)
    private val folderStateStore = MainFolderStateStore()
    private val associationStore = ModAssociationStore()
    private val favoriteModKeys = LinkedHashSet<String>()
    private val modFolders: MutableList<MainScreenViewModel.ModFolder>
        get() = folderStateStore.folders
    private val folderAssignments: MutableMap<String, String>
        get() = folderStateStore.assignments
    private val folderCollapsed: MutableMap<String, Boolean>
        get() = folderStateStore.collapsedMap
    private var unassignedCollapsed: Boolean
        get() = folderStateStore.unassignedIsCollapsed
        set(value) {
            folderStateStore.unassignedIsCollapsed = value
        }
    private var dependencyFolderCollapsed: Boolean
        get() = folderStateStore.dependencyFolderIsCollapsed
        set(value) {
            folderStateStore.dependencyFolderIsCollapsed = value
        }
    private var dragLocked: Boolean
        get() = folderStateStore.isDragLocked
        set(value) {
            folderStateStore.isDragLocked = value
        }
    private var unassignedFolderName: String
        get() = folderStateStore.unassignedName
        set(value) {
            folderStateStore.unassignedName = value
        }
    private var unassignedFolderOrder: Int
        get() = folderStateStore.unassignedOrder
        set(value) {
            folderStateStore.unassignedOrder = value
        }

    fun shutdown() {
        executor.shutdownNow()
    }

    fun refresh(host: Activity, storageAccessible: Boolean) {
        synchronized(refreshLock) { refreshSnapshot(host, storageAccessible) }
    }

    private fun refreshSnapshot(host: Activity, storageAccessible: Boolean) {
        // Build filesystem-backed cards outside the state monitor. UI snapshots stay readable.
        var migratedContentPackageKeys: Set<String> = emptySet()
        val (workshopRecords, mods, workshopCards) = if (storageAccessible) {
            LegacyModLibraryMigration.withStableStorage(host) {
                val workshopPaths = HashMap<WorkshopInstalledModRecord, List<String>>()
                val records = WorkshopMetadataStore(host).let { store ->
                    store.markMissingFiles()
                    store.list()
                }
                val tasks = loadDownloadCenterTaskRecords(host)
                val items = loadModItems(host, AgentPatchCatalogueService.readCachedParentModIds(host), workshopPaths, records, tasks)
                val rawWorkshopCards = loadWorkshopCardItems(
                    host = host,
                    installedMods = items.filterNot { it.required },
                    workshopPaths = workshopPaths,
                    workshopRecords = records,
                    downloadTasksByPublishedFileId = tasks,
                    enabledContentPackageKeys = emptySet(),
                    aliases = ModAliasStore.loadAliases(host),
                )
                val toggleableContentPackageKeys = rawWorkshopCards
                    .filter { it.isToggleableContentPackage }
                    .mapNotNull(::resolveStoredOptionalModId)
                if (!WorkshopContentPackageSelectionStore.isInitialized(host)) {
                    migratedContentPackageKeys = runCatching {
                        WorkshopContentPackageSelectionStore.initializeIfNeeded(host, toggleableContentPackageKeys)
                    }.getOrDefault(emptySet())
                }
                val enabledContentPackageKeys = WorkshopContentPackageSelectionStore.readEnabledKeys(host)
                val resolvedWorkshopCards = rawWorkshopCards.map { card ->
                    if (card.isToggleableContentPackage) {
                        val key = resolveStoredOptionalModId(card)
                        card.copy(enabled = key != null && key in enabledContentPackageKeys)
                    } else {
                        card
                    }
                }
                Triple(records, items, resolvedWorkshopCards)
            }
        } else Triple(emptyList(), emptyList(), emptyList())
        synchronized(this) {
        folderStateStore.reload(host)
        associationStore.reload(host)
        favoriteModKeys.clear()
        favoriteModKeys.addAll(FavoriteModStore.loadFavoriteKeys(host))
        NewlyImportedModHighlightStore.reload(host)
        if (!storageAccessible) {
            return
        }
        requiredModsSnapshot.clear()
        requiredModsSnapshot.addAll(mods.filter { it.required }.map { it.copy(enabled = it.installed) })
        val optionalMods = mods.filter { !it.required }
        val selectableMods = optionalMods + workshopCards.filter { it.isToggleableContentPackage }
        if (!pendingSelectionInitialized) {
            initializePendingSelection(selectableMods)
            pendingSelectionInitialized = true
        }
        if (migratedContentPackageKeys.isNotEmpty()) {
            pendingEnabledOptionalModIds.addAll(migratedContentPackageKeys)
        }
        val selectionReplacements = ModSelectionReplacementStore(host).load()
        val installedKeys = selectableMods.mapNotNull(::resolveStoredOptionalModId).toSet()
        val reboundSelection = rebindReplacedModSelection(pendingEnabledOptionalModIds, installedKeys, selectionReplacements)
        pendingEnabledOptionalModIds.clear()
        pendingEnabledOptionalModIds.addAll(reboundSelection)
        optionalModsSnapshot.clear()
        optionalModsSnapshot.addAll(
            (optionalMods + workshopCards).map { mod ->
                val highlighted = mod.newlyImported && !isPendingOptionalModEnabled(mod)
                mod.copy(enabled = false, newlyImported = highlighted)
            }
        )
        val folderOrganizableMods = optionalMods + workshopCards.filter { it.canUseFolderOrganization() }
        markOptionalModsWithPendingSelectionDirty()
        prunePendingSelectionToInstalled()
        profileState = profileStore.load(host, pendingEnabledOptionalModIds)
        if (migratedContentPackageKeys.isNotEmpty()) {
            val migratedProfiles = profileState.profiles.map { profile ->
                profile.copy(
                    enabledModKeys = LinkedHashSet(profile.enabledModKeys).apply {
                        addAll(migratedContentPackageKeys)
                    }
                )
            }
            profileState = profileState.copy(profiles = migratedProfiles)
        }
        profileState = profileStore.sanitizeSelections(host, profileState, collectInstalledOptionalModKeys(), selectionReplacements)
        MainFolderAssignmentHandoffStore.consumePendingAssignments(host, folderStateStore)
        sanitizeFolderAssignments(folderOrganizableMods)
        associationStore.sanitize(host, selectableMods, selectionReplacements)
        ModDisplayOrder(host).rebindInstalledPaths(installedKeys, selectionReplacements)
        persistFolderState(host)
        scannedWorkshopRecords = workshopRecords
        }
    }

    @Synchronized
    fun snapshot(): Snapshot {
        return Snapshot(
            optionalMods = resolveOptionalModsWithPendingSelection(),
            requiredMods = ArrayList(requiredModsSnapshot),
            modLaunchProfiles = profileState.profiles,
            activeModLaunchProfileId = profileState.activeProfileId,
            modLaunchProfileAutoSave = profileState.autoSave,
            modLaunchProfileDirty = profileState.hasUnsavedSelection(pendingEnabledOptionalModIds),
            modFolders = ArrayList(modFolders),
            folderAssignments = LinkedHashMap(folderAssignments),
            folderCollapsed = LinkedHashMap(folderCollapsed),
            unassignedCollapsed = unassignedCollapsed,
            dependencyFolderCollapsed = dependencyFolderCollapsed,
            dragLocked = dragLocked,
            unassignedFolderName = unassignedFolderName,
            unassignedFolderOrder = unassignedFolderOrder.coerceIn(0, modFolders.size),
            favoriteModKeys = LinkedHashSet(favoriteModKeys),
            modAssociationState = associationStore.snapshot()
        )
    }

    fun currentOptionalMods(): List<ModItemUi> {
        return resolveOptionalModsWithPendingSelection()
    }

    @Synchronized
    fun refreshAgentPatchCatalogueAvailability(parents: Set<String>) {
        fun update(mod: ModItemUi) = mod.withAgentPatchCatalogueAvailability(parents)
        for (index in requiredModsSnapshot.indices) requiredModsSnapshot[index] = update(requiredModsSnapshot[index])
        for (index in optionalModsSnapshot.indices) optionalModsSnapshot[index] = update(optionalModsSnapshot[index])
        optionalModsWithPendingSelectionDirty = true
    }

    @Synchronized
    fun addModLaunchProfile(host: Activity, name: String) {
        if (!canEditLaunchProfiles()) {
            return
        }
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            emitSnackbar(UiText.StringResource(R.string.main_mod_launch_profile_name_empty))
            return
        }
        val next = profileStore.addProfile(autoSavedProfileState(), pendingEnabledOptionalModIds, trimmedName) ?: return
        persistProfileState(host, next)
        emitSnackbar(UiText.StringResource(R.string.main_mod_launch_profile_created, trimmedName))
        hostCallbacks.republish(host)
    }

    @Synchronized
    fun renameModLaunchProfile(host: Activity, profileId: String, name: String) {
        if (!canEditLaunchProfiles()) {
            return
        }
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            emitSnackbar(UiText.StringResource(R.string.main_mod_launch_profile_name_empty))
            return
        }
        val next = profileStore.renameProfile(autoSavedProfileState(), profileId, trimmedName) ?: return
        persistProfileState(host, next)
        emitSnackbar(UiText.StringResource(R.string.main_mod_launch_profile_renamed, trimmedName))
        hostCallbacks.republish(host)
    }

    @Synchronized
    fun selectModLaunchProfile(host: Activity, profileId: String, discardUnsaved: Boolean = false) {
        if (!canEditLaunchProfiles() || profileId == profileState.activeProfileId ||
            (!discardUnsaved && profileState.hasUnsavedSelection(pendingEnabledOptionalModIds))
        ) {
            return
        }
        val next = profileStore.selectProfile(autoSavedProfileState(), profileId) ?: return
        val target = next.activeProfile ?: return
        if (!replaceWorkingSelection(host, target.enabledModKeys)) return
        persistProfileState(host, next)
        emitSnackbar(
            UiText.StringResource(R.string.main_mod_launch_profile_selected, profileDisplayName(target))
        )
        hostCallbacks.republish(host)
    }

    @Synchronized
    fun deleteModLaunchProfile(host: Activity, profileId: String, discardUnsaved: Boolean = false) {
        if (!canEditLaunchProfiles()) {
            return
        }
        val deletedProfile = profileState.profiles.firstOrNull { it.id == profileId } ?: return
        val next = profileStore.deleteProfile(autoSavedProfileState(), profileId) ?: return
        if (next.activeProfileId != profileState.activeProfileId) {
            if (!discardUnsaved && profileState.hasUnsavedSelection(pendingEnabledOptionalModIds)) return
            val target = next.activeProfile ?: return
            if (!replaceWorkingSelection(host, target.enabledModKeys)) return
        }
        persistProfileState(host, next)
        emitSnackbar(
            UiText.StringResource(R.string.main_mod_launch_profile_deleted, profileDisplayName(deletedProfile))
        )
        hostCallbacks.republish(host)
    }

    @Synchronized
    fun setModLaunchProfileAutoSave(host: Activity, autoSave: Boolean) {
        if (!canEditLaunchProfiles() || autoSave == profileState.autoSave) return
        if (autoSave && profileState.hasUnsavedSelection(pendingEnabledOptionalModIds)) {
            emitSnackbar(UiText.StringResource(R.string.main_mod_launch_profile_auto_save_guard))
            return
        }
        persistProfileState(host, profileState.copy(autoSave = autoSave))
        hostCallbacks.republish(host)
    }

    @Synchronized
    fun saveModLaunchProfileSelection(host: Activity) {
        if (!canEditLaunchProfiles() || !profileState.hasUnsavedSelection(pendingEnabledOptionalModIds)) return
        persistProfileState(host, profileStore.updateActiveSelection(profileState, pendingEnabledOptionalModIds))
        hostCallbacks.republish(host)
    }

    @Synchronized
    fun restoreModLaunchProfileSelection(host: Activity) {
        if (!canEditLaunchProfiles() || !profileState.hasUnsavedSelection(pendingEnabledOptionalModIds)) return
        val target = profileState.activeProfile ?: return
        if (!replaceWorkingSelection(host, target.enabledModKeys)) return
        hostCallbacks.republish(host)
    }

    fun applyPendingSelection(host: Activity) {
        if (!pendingSelectionInitialized) {
            return
        }
        val snapshot = LinkedHashSet(pendingEnabledOptionalModIds)
        val contentPackageKeys = snapshot.filterTo(LinkedHashSet()) {
            WorkshopContentPackageSelectionStore.isContentPackageKey(it)
        }
        val jarModKeys = snapshot.filterNotTo(LinkedHashSet()) {
            WorkshopContentPackageSelectionStore.isContentPackageKey(it)
        }
        ModManager.replaceEnabledOptionalModIds(host, jarModKeys)
        WorkshopContentPackageSelectionStore.replaceEnabledKeys(host, contentPackageKeys)
    }

    fun clearEnabledNewlyImportedHighlights(host: Activity): Boolean {
        var changed = false
        resolveOptionalModsWithPendingSelection().forEach { mod ->
            if (mod.enabled && mod.newlyImported) {
                changed = clearNewlyImportedHighlightForMod(host, mod) || changed
            }
        }
        if (changed) {
            markOptionalModsWithPendingSelectionDirty()
        }
        return changed
    }

    fun clearNewlyImportedHighlights(host: Activity) {
        if (NewlyImportedModHighlightStore.clearAll(host)) {
            markOptionalModsWithPendingSelectionDirty()
        }
    }

    fun setModFavorite(host: Activity, mod: ModItemUi, favorite: Boolean) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        val favoriteKey = resolveStoredOptionalModId(mod) ?: return
        if (!FavoriteModStore.setFavorite(host, favoriteKey, favorite)) {
            return
        }
        if (favorite) {
            favoriteModKeys.add(favoriteKey)
            emitSnackbar(host.getString(R.string.main_mod_favorite_added))
        } else {
            favoriteModKeys.remove(favoriteKey)
            emitSnackbar(host.getString(R.string.main_mod_favorite_removed))
        }
        markOptionalModsWithPendingSelectionDirty()
        hostCallbacks.republish(host)
    }

    fun associateMods(host: Activity, source: ModItemUi, target: ModItemUi) {
        if (!hostCallbacks.canEditMainScreenState() ||
            source.required ||
            target.required ||
            !source.isSelectableMod ||
            !target.isSelectableMod
        ) {
            return
        }
        val sourceKey = resolveModAssociationKey(source) ?: return
        val targetKey = resolveModAssociationKey(target) ?: return
        if (sourceKey == targetKey) {
            return
        }

        val previousSelection = snapshotPendingSelection()
        val shouldEnableGroup = isPendingOptionalModEnabled(source) || isPendingOptionalModEnabled(target)
        if (!associationStore.associate(host, source, target)) {
            return
        }
        if (shouldEnableGroup) {
            try {
                val enabledRoot = if (isPendingOptionalModEnabled(source)) source else target
                val result = enableModWithDependencies(
                    host = host,
                    rootMod = enabledRoot,
                    optionalMods = resolveOptionalModsWithPendingSelection()
                )
                if (persistPendingSelection(host)) {
                    emitAutoEnabledNotices(host, result, enabledRoot)
                } else {
                    restorePendingSelection(previousSelection)
                }
            } catch (error: Throwable) {
                restorePendingSelection(previousSelection)
                emitSnackbar(
                    host.getString(
                        R.string.main_mod_toggle_failed,
                        error.message ?: host.getString(R.string.feedback_unknown_error)
                    )
                )
            }
        }
        emitSnackbar(
            host.getString(
                R.string.main_mod_association_added,
                resolveModDisplayName(source),
                resolveModDisplayName(target)
            )
        )
        hostCallbacks.republish(host)
    }

    fun removeModAssociation(host: Activity, source: ModItemUi, target: ModItemUi) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        if (!associationStore.removeAssociation(host, source, target)) {
            return
        }
        emitSnackbar(host.getString(R.string.main_mod_association_removed, resolveModDisplayName(target)))
        hostCallbacks.republish(host)
    }

    fun clearModAssociationGroup(host: Activity, mod: ModItemUi) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        if (!associationStore.clearGroup(host, mod)) {
            return
        }
        emitSnackbar(host.getString(R.string.main_mod_association_group_cleared, resolveModDisplayName(mod)))
        hostCallbacks.republish(host)
    }

    @Synchronized
    fun suggestNextFolderName(): String {
        return buildNextFolderName()
    }

    fun addFolder(host: Activity, name: String) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        ensureFolderStateLoaded(host)
        val input = name.trim()
        if (input.isEmpty()) {
            emitSnackbar(UiText.StringResource(R.string.main_folder_dialog_name_empty))
            return
        }
        val uniqueName = ensureUniqueFolderName(input)
        modFolders.add(MainScreenViewModel.ModFolder(id = UUID.randomUUID().toString(), name = uniqueName))
        folderCollapsed[modFolders.last().id] = false
        persistFolderState(host)
        hostCallbacks.republish(host)
    }

    fun renameFolder(host: Activity, folderId: String, newName: String) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        ensureFolderStateLoaded(host)
        val input = newName.trim()
        if (input.isEmpty()) {
            emitSnackbar(UiText.StringResource(R.string.main_folder_dialog_name_empty))
            return
        }
        if (folderId == UNASSIGNED_FOLDER_ID) {
            if (input == unassignedFolderName) {
                return
            }
            unassignedFolderName = input
            persistFolderState(host)
            hostCallbacks.republish(host)
            return
        }
        val folderIndex = modFolders.indexOfFirst { it.id == folderId }
        if (folderIndex < 0) {
            return
        }
        val uniqueName = ensureUniqueFolderName(input, excludeFolderId = folderId)
        if (uniqueName == modFolders[folderIndex].name) {
            return
        }
        modFolders[folderIndex] = modFolders[folderIndex].copy(name = uniqueName)
        persistFolderState(host)
        hostCallbacks.republish(host)
    }

    fun deleteFolder(host: Activity, folderId: String) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        ensureFolderStateLoaded(host)
        val folder = modFolders.firstOrNull { it.id == folderId } ?: return
        modFolders.removeAll { it.id == folderId }
        folderAssignments.entries.removeIf { it.value == folderId }
        folderCollapsed.remove(folderId)
        unassignedFolderOrder = unassignedFolderOrder.coerceIn(0, modFolders.size)
        persistFolderState(host)
        emitSnackbar(host.getString(R.string.main_folder_deleted, folder.name))
        hostCallbacks.republish(host)
    }

    fun assignModToFolder(host: Activity, modId: String, folderId: String) {
        val target = findOptionalModByAnyId(modId) ?: return
        assignModToFolder(host, target, folderId)
    }

    fun assignModToFolder(host: Activity, mod: ModItemUi, folderId: String) {
        moveModToFolderToken(host, mod, folderId, emitUndoSnackbar = true)
    }

    fun assignModsToFolder(host: Activity, mods: List<ModItemUi>, folderId: String) {
        moveModsToFolderToken(host, mods, folderId)
    }

    fun moveModToUnassigned(host: Activity, modId: String) {
        val target = findOptionalModByAnyId(modId) ?: return
        moveModToUnassigned(host, target)
    }

    fun moveModToUnassigned(host: Activity, mod: ModItemUi) {
        moveModToFolderToken(host, mod, targetFolderId = null, emitUndoSnackbar = true)
    }

    fun moveModsToUnassigned(host: Activity, mods: List<ModItemUi>) {
        moveModsToFolderToken(host, mods, targetFolderId = null)
    }

    fun setFolderSelected(host: Activity, folderId: String, selected: Boolean) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        ensureFolderStateLoaded(host)
        val targetMods = resolveOptionalModsWithPendingSelection().filter {
            resolveAssignedFolderId(it) == folderId
        }
        if (targetMods.isEmpty()) {
            emitSnackbar(host.getString(R.string.main_folder_empty))
            return
        }
        val previousSelection = snapshotPendingSelection()
        if (selected) {
            batchEnableMods(host, targetMods)
        } else {
            batchDisableMods(host, targetMods)
        }
        if (!persistPendingSelection(host)) {
            restorePendingSelection(previousSelection)
        }
        hostCallbacks.republish(host)
    }

    fun setUnassignedSelected(host: Activity, selected: Boolean) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        ensureFolderStateLoaded(host)
        val targetMods = resolveOptionalModsWithPendingSelection().filter {
            resolveAssignedFolderId(it) == null
        }
        if (targetMods.isEmpty()) {
            emitSnackbar(host.getString(R.string.main_folder_unassigned_empty_snackbar))
            return
        }
        val previousSelection = snapshotPendingSelection()
        if (selected) {
            batchEnableMods(host, targetMods)
        } else {
            batchDisableMods(host, targetMods)
        }
        if (!persistPendingSelection(host)) {
            restorePendingSelection(previousSelection)
        }
        hostCallbacks.republish(host)
    }

    fun toggleFolderCollapsed(host: Activity, folderId: String) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        if (modFolders.none { it.id == folderId }) {
            return
        }
        setFolderCollapsed(host, folderId, !(folderCollapsed[folderId] == true))
    }

    fun setFolderCollapsed(host: Activity, folderId: String, collapsed: Boolean) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        ensureFolderStateLoaded(host)
        if (modFolders.none { it.id == folderId }) {
            return
        }
        if ((folderCollapsed[folderId] == true) == collapsed) {
            return
        }
        folderCollapsed[folderId] = collapsed
        persistFolderState(host)
        hostCallbacks.republish(host)
    }

    fun toggleUnassignedCollapsed(host: Activity) {
        setUnassignedCollapsed(host, !unassignedCollapsed)
    }

    fun setUnassignedCollapsed(host: Activity, collapsed: Boolean) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        ensureFolderStateLoaded(host)
        if (unassignedCollapsed == collapsed) {
            return
        }
        unassignedCollapsed = collapsed
        persistFolderState(host)
        hostCallbacks.republish(host)
    }

    fun toggleDependencyFolderCollapsed(host: Activity) {
        setDependencyFolderCollapsed(host, !dependencyFolderCollapsed)
    }

    fun setDependencyFolderCollapsed(host: Activity, collapsed: Boolean) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        ensureFolderStateLoaded(host)
        if (dependencyFolderCollapsed == collapsed) {
            return
        }
        dependencyFolderCollapsed = collapsed
        persistFolderState(host)
        hostCallbacks.republish(host)
    }

    fun setDragLocked(host: Activity, locked: Boolean) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        ensureFolderStateLoaded(host)
        if (dragLocked == locked) {
            return
        }
        dragLocked = locked
        persistFolderState(host)
        hostCallbacks.republish(host)
    }

    fun toggleDragLocked(host: Activity) {
        setDragLocked(host, !dragLocked)
    }

    fun moveFolderUp(host: Activity, folderId: String) {
        moveFolderToken(host, folderId, -1)
    }

    fun moveFolderDown(host: Activity, folderId: String) {
        moveFolderToken(host, folderId, 1)
    }

    fun moveUnassignedUp(host: Activity) {
        moveFolderToken(host, UNASSIGNED_FOLDER_ID, -1)
    }

    fun moveUnassignedDown(host: Activity) {
        moveFolderToken(host, UNASSIGNED_FOLDER_ID, 1)
    }

    fun moveFolderTokenToIndex(host: Activity, draggedFolderId: String, targetIndex: Int) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        ensureFolderStateLoaded(host)
        val tokens = buildFolderOrderTokens().toMutableList()
        val fromIndex = tokens.indexOf(draggedFolderId)
        if (fromIndex < 0) {
            return
        }
        val clampedTargetIndex = targetIndex.coerceIn(0, tokens.lastIndex)
        if (fromIndex == clampedTargetIndex) {
            return
        }
        val movingToken = tokens.removeAt(fromIndex)
        val insertIndex = clampedTargetIndex.coerceIn(0, tokens.size)
        tokens.add(insertIndex, movingToken)
        applyFolderOrderTokens(tokens)
        persistFolderState(host)
        hostCallbacks.republish(host)
    }

    fun revealFolderToken(host: Activity, folderTokenId: String) {
        if (folderTokenId == UNASSIGNED_FOLDER_ID) {
            setUnassignedCollapsed(host, false)
        } else {
            setFolderCollapsed(host, folderTokenId, false)
        }
    }

    fun onDeleteMod(host: Activity, mod: ModItemUi) {
        if (hostCallbacks.isBusy() || mod.required) {
            return
        }
        if (mod.canDeleteDownloadedWorkshopMod()) {
            deleteDownloadedWorkshopMod(host, mod)
            return
        }
        if (!mod.installed) return
        val dependentModNames = findEnabledDependentModNames(
            targetMod = mod,
            optionalMods = resolveOptionalModsWithPendingSelection()
        )
        if (dependentModNames.isNotEmpty()) {
            emitDialog(
                title = host.getString(R.string.main_mod_delete_blocked_title),
                message = host.getString(
                    R.string.main_mod_delete_blocked_message,
                    dependentModNames.joinToString(", ")
                )
            )
            return
        }

        val displayName = resolveModDisplayName(mod)
        setBusy(true, UiText.StringResource(R.string.main_mod_delete_busy))
        executor.execute {
            try {
                val deleted = ModManager.deleteOptionalModByStoragePath(host, mod.storagePath)
                if (deleted) {
                    deleteWorkshopResidueForMod(host, mod)
                }
                host.runOnUiThread {
                    setBusy(false, null)
                    clearPendingSelectionForMod(host, mod)
                    removeStoredStateForDeletedMod(host, mod)
                    refresh(host, storageAccessible = true)
                    emitSnackbar(
                        if (deleted) {
                            host.getString(R.string.main_mod_deleted, displayName)
                        } else {
                            host.getString(R.string.main_mod_missing_deleted, displayName)
                        }
                    )
                    hostCallbacks.republish(host)
                }
            } catch (error: Throwable) {
                host.runOnUiThread {
                    setBusy(false, null)
                    emitSnackbar(
                        host.getString(
                            R.string.main_mod_delete_failed,
                            error.message ?: host.getString(R.string.feedback_unknown_error)
                        )
                    )
                    hostCallbacks.republish(host)
                }
            }
        }
    }

    fun onDeleteMods(host: Activity, mods: List<ModItemUi>) {
        if (hostCallbacks.isBusy()) {
            return
        }
        val candidates = mods
            .filter { mod -> !mod.required && (mod.installed || mod.canDeleteDownloadedWorkshopMod()) }
            .distinctBy { mod -> mod.storagePath }
        if (candidates.isEmpty()) {
            return
        }

        val targetIds = LinkedHashSet<String>()
        candidates.forEach { mod -> collectModIdentityIds(mod).forEach { targetIds.add(it) } }
        val blockedDependents = LinkedHashSet<String>()
        resolveOptionalModsWithPendingSelection().forEach { mod ->
            if (!mod.enabled) {
                return@forEach
            }
            val candidateIds = collectModIdentityIds(mod)
            if (candidateIds.any { targetIds.contains(it) }) {
                return@forEach
            }
            val dependsOnDeleted = mod.dependencies.any { dependency ->
                val normalizedDependency = normalizeModId(dependency)
                normalizedDependency.isNotEmpty() && targetIds.contains(normalizedDependency)
            }
            if (dependsOnDeleted) {
                blockedDependents.add(resolveModDisplayName(mod))
            }
        }
        if (blockedDependents.isNotEmpty()) {
            emitDialog(
                title = host.getString(R.string.main_mod_delete_blocked_title),
                message = host.getString(
                    R.string.main_mod_delete_blocked_message,
                    blockedDependents.joinToString(", ")
                )
            )
            return
        }

        setBusy(true, UiText.StringResource(R.string.main_mod_delete_busy))
        executor.execute {
            var deletedCount = 0
            var missingCount = 0
            var firstError: Throwable? = null
            candidates.forEach { mod ->
                if (firstError != null) {
                    return@forEach
                }
                try {
                    if (mod.canDeleteDownloadedWorkshopMod()) {
                        val workshop = mod.workshop
                        if (workshop == null) {
                            missingCount++
                            return@forEach
                        }
                        if (mod.isActiveWorkshopDownload()) {
                            WorkshopDownloadProcessService.cancel(host, workshop.appId, workshop.publishedFileId)
                        }
                        if (deleteWorkshopResidue(host, workshop)) {
                            deletedCount++
                        } else {
                            missingCount++
                        }
                    } else if (ModManager.deleteOptionalModByStoragePath(host, mod.storagePath)) {
                        deleteWorkshopResidueForMod(host, mod)
                        deletedCount++
                    } else {
                        missingCount++
                    }
                } catch (error: Throwable) {
                    firstError = error
                }
            }
            host.runOnUiThread {
                setBusy(false, null)
                candidates.forEach { mod ->
                    clearPendingSelectionForMod(host, mod)
                    removeStoredStateForDeletedMod(host, mod)
                }
                refresh(host, storageAccessible = true)
                val error = firstError
                if (error != null) {
                    emitSnackbar(
                        host.getString(
                            R.string.main_mod_delete_failed,
                            error.message ?: host.getString(R.string.feedback_unknown_error)
                        )
                    )
                } else {
                    emitSnackbar(host.getString(R.string.main_batch_delete_done, deletedCount, missingCount))
                }
                hostCallbacks.republish(host)
            }
        }
    }

    fun onExportMod(host: Activity, mod: ModItemUi) {
        if (hostCallbacks.isBusy() || !mod.installed) {
            return
        }
        val sourceFile = resolveExportableModFile(mod)
        if (sourceFile == null) {
            emitSnackbar(host.getString(R.string.main_mod_export_missing))
            return
        }
        hostCallbacks.emitEffect(
            MainScreenViewModel.Effect.OpenExportModPicker(
                sourcePath = sourceFile.absolutePath,
                suggestedName = resolveModExportFileName(mod, sourceFile.name)
            )
        )
    }

    fun onExportMods(host: Activity, mods: List<ModItemUi>) = prepareBatchArchive(host, mods, share = false)

    fun onShareMods(host: Activity, mods: List<ModItemUi>) = prepareBatchArchive(host, mods, share = true)

    private fun prepareBatchArchive(host: Activity, mods: List<ModItemUi>, share: Boolean) {
        if (hostCallbacks.isBusy() || mods.isEmpty()) return
        val selected = mods.distinctBy { it.storagePath }
        val sources = selected.mapNotNull { mod ->
            if (!mod.installed) null else resolveExportableModFile(mod)?.let { file ->
                file to resolveModExportFileName(mod, file.name)
            }
        }
        if (sources.isEmpty()) {
            emitSnackbar(host.getString(R.string.main_mod_export_missing))
            return
        }
        setBusy(true, UiText.StringResource(R.string.main_mod_export_busy))
        executor.execute {
            try {
                val directory = File(RuntimePaths.transientFilesRoot(host), "share/mods").apply {
                    check(isDirectory || mkdirs()) { "Unable to create archive directory" }
                }
                val archive = File.createTempFile("mods-", ".zip", directory)
                writeModBatchArchive(sources, archive)
                host.runOnUiThread {
                    setBusy(false, null)
                    emitSnackbar(host.getString(R.string.mod_batch_archive_summary, sources.size, selected.size - sources.size))
                    if (share) {
                        val intent = FileShareCompat.buildShareIntent(
                            host = host,
                            uri = FileShareCompat.resolveShareUri(host, archive),
                            fileName = archive.name,
                            mimeType = "application/zip",
                        )
                        hostCallbacks.emitEffect(MainScreenViewModel.Effect.LaunchIntent(
                            Intent.createChooser(intent, host.getString(R.string.main_mod_share_chooser_title))))
                    } else {
                        hostCallbacks.emitEffect(MainScreenViewModel.Effect.OpenExportModPicker(
                            sourcePath = archive.absolutePath, suggestedName = "mods.zip"))
                    }
                }
            } catch (error: Throwable) {
                host.runOnUiThread {
                    setBusy(false, null)
                    emitSnackbar(host.getString(R.string.main_mod_export_failed, error.message.orEmpty()))
                }
            }
        }
    }

    fun onExportAgentPatch(host: Activity, patch: AgentPatchModUi) {
        val source = File(patch.jarPath)
        if (!source.isFile) {
            emitSnackbar(host.getString(R.string.main_mod_export_missing))
            return
        }
        hostCallbacks.emitEffect(
            MainScreenViewModel.Effect.OpenExportModPicker(
                sourcePath = source.absolutePath,
                suggestedName = source.name,
            ),
        )
    }

    fun onExportModPicked(host: Activity, sourcePath: String?, uri: Uri?) {
        if (uri == null) {
            return
        }
        val normalizedSourcePath = sourcePath?.trim().orEmpty()
        if (normalizedSourcePath.isEmpty()) {
            emitSnackbar(host.getString(R.string.main_mod_export_missing))
            return
        }
        val sourceFile = File(normalizedSourcePath)
        if (!sourceFile.isFile) {
            emitSnackbar(host.getString(R.string.main_mod_export_missing))
            return
        }
        hostCallbacks.setBusy(
            busy = true,
            message = UiText.StringResource(R.string.main_mod_export_busy),
            operation = UiBusyOperation.MOD_IMPORT,
            progressPercent = 0
        )
        executor.execute {
            try {
                SafFileExporter.exportFile(host, sourceFile, uri) { percent ->
                    host.runOnUiThread {
                        hostCallbacks.setBusy(
                            busy = true,
                            message = UiText.StringResource(R.string.main_mod_export_busy),
                            operation = UiBusyOperation.MOD_IMPORT,
                            progressPercent = percent
                        )
                    }
                }
                host.runOnUiThread {
                    hostCallbacks.setBusy(false, null)
                    showToast(
                        host.getString(
                            R.string.main_mod_export_success,
                            resolveExportedModFileName(host, sourceFile)
                        ),
                        Toast.LENGTH_SHORT
                    )
                }
            } catch (error: Throwable) {
                host.runOnUiThread {
                    hostCallbacks.setBusy(false, null)
                    showToast(
                        host.getString(
                            R.string.main_mod_export_failed,
                            error.message ?: host.getString(R.string.feedback_unknown_error)
                        ),
                        Toast.LENGTH_LONG
                    )
                }
            }
        }
    }

    fun onShareMod(host: Activity, mod: ModItemUi) {
        if (hostCallbacks.isBusy() || !mod.installed) {
            return
        }
        val sourceFile = resolveExportableModFile(mod)
        if (sourceFile == null) {
            emitSnackbar(host.getString(R.string.main_mod_share_missing))
            return
        }
        setBusy(true, UiText.StringResource(R.string.main_mod_share_busy))
        executor.execute {
            try {
                val shareFile = prepareModShareFile(host, sourceFile)
                host.runOnUiThread {
                    setBusy(false, null)
                    val shareIntent = FileShareCompat.buildShareIntent(
                        host = host,
                        uri = FileShareCompat.resolveShareUri(host, shareFile),
                        fileName = sourceFile.name,
                        mimeType = "application/java-archive"
                    )
                    val chooserIntent = Intent.createChooser(
                        shareIntent,
                        host.getString(R.string.main_mod_share_chooser_title)
                    )
                    hostCallbacks.emitEffect(MainScreenViewModel.Effect.LaunchIntent(chooserIntent))
                }
            } catch (_: ActivityNotFoundException) {
                host.runOnUiThread {
                    setBusy(false, null)
                    emitSnackbar(host.getString(R.string.main_mod_share_no_app))
                }
            } catch (error: Throwable) {
                host.runOnUiThread {
                    setBusy(false, null)
                    emitSnackbar(
                        host.getString(
                            R.string.main_mod_share_failed,
                            error.message ?: host.getString(R.string.feedback_unknown_error)
                        )
                    )
                }
            }
        }
    }

    fun onShareAgentPatch(host: Activity, patch: AgentPatchModUi) {
        val sourceFile = File(patch.jarPath)
        if (!sourceFile.isFile || hostCallbacks.isBusy()) {
            emitSnackbar(host.getString(R.string.main_mod_share_missing))
            return
        }
        hostCallbacks.setBusy(true, UiText.DynamicString("Preparing AI patch share…"))
        executor.execute {
            try {
                val shareFile = prepareModShareFile(host, sourceFile)
                host.runOnUiThread {
                    hostCallbacks.setBusy(false, null)
                    val intent = FileShareCompat.buildShareIntent(
                        host = host,
                        uri = FileShareCompat.resolveShareUri(host, shareFile),
                        fileName = sourceFile.name,
                        mimeType = "application/java-archive",
                    )
                    hostCallbacks.emitEffect(
                        MainScreenViewModel.Effect.LaunchIntent(
                            Intent.createChooser(intent, host.getString(R.string.main_mod_share_chooser_title)),
                        ),
                    )
                }
            } catch (error: Throwable) {
                host.runOnUiThread {
                    hostCallbacks.setBusy(false, null)
                    emitSnackbar("Unable to share AI patch: ${error.message ?: error.javaClass.simpleName}")
                }
            }
        }
    }

    fun onRenameAgentPatch(host: Activity, mod: ModItemUi, patch: AgentPatchModUi, name: String, description: String) {
        if (hostCallbacks.isBusy()) return
        executor.execute {
            val result = runCatching {
                AgentPatchModManager.renamePackagedPatch(host, mod.modId, patch.patchId, name, description)
            }
            host.runOnUiThread {
                result.onSuccess { refresh(host, storageAccessible = true); hostCallbacks.republish(host) }
                    .onFailure { emitSnackbar(host.getString(R.string.main_mod_agent_patch_rename_failed, it.message.orEmpty())) }
            }
        }
    }

    fun onRenameModAlias(host: Activity, mod: ModItemUi, aliasInput: String) {
        if (hostCallbacks.isBusy() || mod.required || !mod.isSelectableMod) {
            return
        }
        val normalizedName = aliasInput.trim()
        if (normalizedName.isEmpty()) {
            emitSnackbar(UiText.StringResource(R.string.main_mod_alias_error_empty))
            return
        }
        if (normalizedName.contains('/') || normalizedName.contains('\\')) {
            emitSnackbar(UiText.StringResource(R.string.main_mod_alias_error_separator))
            return
        }
        if (mod.isToggleableContentPackage) {
            if (mod.storagePath.isBlank()) {
                emitSnackbar(host.getString(R.string.main_mod_rename_missing))
                return
            }
            ModAliasStore.setAlias(host, mod.storagePath, normalizedName)
            refresh(host, storageAccessible = true)
            emitSnackbar(host.getString(R.string.main_mod_renamed, normalizedName))
            hostCallbacks.republish(host)
            return
        }
        val storageFile = File(mod.storagePath)
        if (mod.storagePath.isBlank() || !storageFile.isFile) {
            emitSnackbar(host.getString(R.string.main_mod_rename_missing))
            return
        }
        setBusy(true, UiText.StringResource(R.string.main_mod_rename_busy))
        executor.execute {
            try {
                ModManifestNameRewriter.rewriteNameInPlace(storageFile, normalizedName)
                ModAliasStore.setAlias(host, storageFile.absolutePath, "")
                host.runOnUiThread {
                    setBusy(false, null)
                    refresh(host, storageAccessible = true)
                    emitSnackbar(host.getString(R.string.main_mod_renamed, normalizedName))
                    hostCallbacks.republish(host)
                }
            } catch (error: Throwable) {
                host.runOnUiThread {
                    setBusy(false, null)
                    emitSnackbar(
                        host.getString(
                            R.string.main_mod_rename_failed,
                            error.message ?: host.getString(R.string.feedback_unknown_error)
                        )
                    )
                }
            }
        }
    }

    fun onRestoreModOriginalName(host: Activity, mod: ModItemUi) {
        if (hostCallbacks.isBusy() || mod.required || !mod.isSelectableMod || mod.storagePath.isBlank()) {
            return
        }
        ModAliasStore.setAlias(host, mod.storagePath, "")
        refresh(host, storageAccessible = true)
        emitSnackbar(host.getString(R.string.main_mod_alias_restored, resolveOriginalModDisplayName(mod)))
        hostCallbacks.republish(host)
    }

    fun onToggleMod(host: Activity, mod: ModItemUi, enabled: Boolean) {
        if (!hostCallbacks.canEditMainScreenState() || mod.required || !mod.isSelectableMod) {
            return
        }
        val previousSelection = snapshotPendingSelection()
        val enableResult: DependencyEnableResult?
        try {
            if (enabled) {
                enableResult = enableModWithDependencies(
                    host = host,
                    rootMod = mod,
                    optionalMods = resolveOptionalModsWithPendingSelection()
                )
            } else {
                enableResult = null
                val result = disableModWithAssociations(
                    host = host,
                    rootMod = mod,
                    optionalMods = resolveOptionalModsWithPendingSelection()
                )
                if (result.blockedDependentModNames.isNotEmpty()) {
                    emitBlockedModDisableDialog(
                        host = host,
                        rootMod = mod,
                        title = UiText.StringResource(R.string.main_mod_toggle_off_blocked_title),
                        message = UiText.StringResource(
                            R.string.main_mod_delete_blocked_message,
                            result.blockedDependentModNames.joinToString(", ")
                        )
                    )
                } else {
                    emitAutoDisabledNotices(host, result)
                }
            }
        } catch (error: Throwable) {
            restorePendingSelection(previousSelection)
            emitSnackbar(
                host.getString(
                    R.string.main_mod_toggle_failed,
                    error.message ?: host.getString(R.string.feedback_unknown_error)
                )
            )
            hostCallbacks.republish(host)
            return
        }
        if (persistPendingSelection(host)) {
            enableResult?.let { emitAutoEnabledNotices(host, it, mod) }
        } else {
            restorePendingSelection(previousSelection)
        }
        hostCallbacks.republish(host)
    }

    fun onSetAgentPatchEnabled(host: Activity, mod: ModItemUi, patch: AgentPatchModUi, enabled: Boolean) {
        if (!hostCallbacks.canEditMainScreenState()) return
        runCatching {
            AgentPatchModManager.setEnabled(host, mod.modId, patch.patchId, enabled)
            updateAgentPatchEnabled(patch.patchModId, enabled)
        }.onFailure { error ->
            emitSnackbar(error.message ?: "无法切换 AI 补丁模组")
        }
        hostCallbacks.republish(host)
    }

    @Synchronized
    private fun updateAgentPatchEnabled(patchModId: String, enabled: Boolean) {
        fun update(mods: MutableList<ModItemUi>) {
            for (index in mods.indices) {
                mods[index] = mods[index].withAgentPatchEnabled(patchModId, enabled)
            }
        }
        update(requiredModsSnapshot)
        update(optionalModsSnapshot)
        markOptionalModsWithPendingSelectionDirty()
    }

    fun setModsSelected(host: Activity, mods: List<ModItemUi>, selected: Boolean) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        val targets = mods
            .filter { mod -> mod.canUseFolderSelection() && !mod.required }
            .distinctBy { mod -> mod.storagePath }
        if (targets.isEmpty()) {
            return
        }
        val previousSelection = snapshotPendingSelection()
        val enableResult = if (selected) {
            batchEnableMods(host, targets)
        } else {
            batchDisableMods(host, targets)
            null
        }
        if (persistPendingSelection(host)) {
            enableResult?.let { emitAutoEnabledNotices(host, it) }
        } else {
            restorePendingSelection(previousSelection)
        }
        hostCallbacks.republish(host)
    }

    fun onSetPriority(host: Activity, mod: ModItemUi, priority: Int?) {
        if (!hostCallbacks.canEditMainScreenState() || mod.required || !mod.installed) {
            return
        }

        val targetKey = resolveStoredOptionalModId(mod)
        if (targetKey.isNullOrBlank()) {
            emitSnackbar(host.getString(R.string.main_priority_unknown_mod))
            return
        }

        try {
            ModManager.setOptionalModPriority(host, targetKey, priority)
            refresh(host, storageAccessible = true)
            val updated = findOptionalModByAnyId(mod.storagePath) ?: findOptionalModByAnyId(targetKey)
            if (priority != null) {
                emitSnackbar(
                    host.getString(
                        R.string.main_priority_updated,
                        resolveModDisplayName(mod),
                        priority
                    )
                )
            } else {
                emitSnackbar(
                    if (updated?.effectivePriority != null) {
                        host.getString(
                            R.string.main_priority_cleared_but_required,
                            updated.effectivePriority
                        )
                    } else {
                        host.getString(
                            R.string.main_priority_cleared,
                            resolveModDisplayName(mod)
                        )
                    }
                )
            }
        } catch (error: Throwable) {
            emitSnackbar(
                host.getString(
                    R.string.main_priority_failed,
                    error.message ?: host.getString(R.string.feedback_unknown_error)
                )
            )
        }
        hostCallbacks.republish(host)
    }

    fun findEnabledDuplicateModIdGroups(optionalMods: List<ModItemUi>): Map<String, List<ModItemUi>> {
        val grouped = LinkedHashMap<String, MutableList<ModItemUi>>()
        optionalMods.forEach { mod ->
            if (!mod.enabled || !mod.installed || mod.required) {
                return@forEach
            }
            val normalized = normalizeModId(mod.modId).ifBlank {
                normalizeModId(mod.manifestModId)
            }
            if (normalized.isEmpty()) {
                return@forEach
            }
            grouped.getOrPut(normalized) { ArrayList() }.add(mod)
        }

        val duplicates = LinkedHashMap<String, List<ModItemUi>>()
        grouped.keys.sorted().forEach { modId ->
            val conflicts = grouped[modId] ?: return@forEach
            if (conflicts.size <= 1) {
                return@forEach
            }
            duplicates[modId] = conflicts.sortedBy { resolveModFileName(it.storagePath).lowercase(Locale.ROOT) }
        }
        return duplicates
    }

    fun findEnabledMtsLaunchValidationIssues(optionalMods: List<ModItemUi>): List<MainMtsLaunchValidationIssue> {
        val issues = ArrayList<MainMtsLaunchValidationIssue>()
        optionalMods.forEach { mod ->
            if (!mod.enabled || !mod.installed) {
                return@forEach
            }
            val failure = MtsLaunchManifestValidator.validateModJar(File(mod.storagePath))
                ?: return@forEach
            issues.add(
                MainMtsLaunchValidationIssue(
                    mod = mod,
                    reason = failure.reason
                )
            )
        }
        return issues
    }

    private fun resolveExportableModFile(mod: ModItemUi): File? {
        val resolvedPath = resolveExistingModStoragePath(mod.storagePath) ?: return null
        val file = File(resolvedPath)
        return file.takeIf { it.isFile }
    }

    private fun resolveExportedModFileName(host: Activity, sourceFile: File): String {
        val alias = ModAliasStore.resolveAlias(host, sourceFile.absolutePath)
        val manifestName = if (alias.isBlank()) {
            runCatching { ModJarSupport.readModManifest(sourceFile).name }.getOrDefault("")
        } else {
            ""
        }
        return normalizeModExportFileName(
            preferredName = alias.ifBlank { manifestName.ifBlank { sourceFile.name } },
            fallbackFileName = sourceFile.name
        )
    }

    @Throws(IOException::class)
    private fun prepareModShareFile(host: Activity, sourceFile: File): File {
        val shareDir = File(RuntimePaths.transientFilesRoot(host), "share/mods")
        if (!shareDir.exists() && !shareDir.mkdirs()) {
            throw IOException("Failed to create share directory: ${shareDir.absolutePath}")
        }
        val safeName = sourceFile.name.ifBlank { "mod-export.jar" }
        val targetFile = File(shareDir, safeName)
        if (sourceFile.absolutePath == targetFile.absolutePath) {
            return sourceFile
        }
        sourceFile.inputStream().use { input ->
            targetFile.outputStream().use { output ->
                input.copyTo(output)
                output.flush()
            }
        }
        return targetFile
    }

    private fun batchEnableMods(host: Activity, targetMods: List<ModItemUi>): DependencyEnableResult {
        val changes = DependencyEnableChanges()
        targetMods.forEach { mod ->
            if (mod.required || !mod.isSelectableMod || isPendingOptionalModEnabled(mod)) {
                return@forEach
            }
            enableModWithDependencies(
                host = host,
                rootMod = mod,
                optionalMods = resolveOptionalModsWithPendingSelection(),
                changes = changes,
            )
        }
        return changes.result(targetMods.mapNotNull(::resolveStoredOptionalModId).toSet())
    }

    private fun batchDisableMods(host: Activity, targetMods: List<ModItemUi>) {
        val autoDisabledAssociations = LinkedHashSet<String>()
        val blocked = LinkedHashMap<String, List<String>>()
        targetMods.forEach { mod ->
            if (!mod.isSelectableMod || !isPendingOptionalModEnabled(mod)) {
                return@forEach
            }
            val result = disableModWithAssociations(
                host = host,
                rootMod = mod,
                optionalMods = resolveOptionalModsWithPendingSelection()
            )
            if (result.blockedDependentModNames.isNotEmpty()) {
                blocked[resolveModDisplayName(mod)] = result.blockedDependentModNames
            } else {
                autoDisabledAssociations.addAll(result.autoDisabledAssociationModNames)
            }
        }

        if (autoDisabledAssociations.isNotEmpty()) {
            emitSnackbar(
                host.getString(
                    R.string.main_mod_auto_disabled_associations,
                    autoDisabledAssociations.joinToString(", ")
                )
            )
        }
        if (blocked.isNotEmpty()) {
            val detail = blocked.entries.joinToString("\n") { entry ->
                host.getString(
                    R.string.main_batch_disable_blocked_item,
                    entry.key,
                    entry.value.joinToString(", ")
                )
            }
            emitBatchBlockedModDisableDialog(
                host = host,
                targetMods = targetMods,
                title = host.getString(R.string.main_batch_disable_blocked_title),
                message = detail
            )
        }
    }

    private fun emitBatchBlockedModDisableDialog(
        host: Activity,
        targetMods: List<ModItemUi>,
        title: String,
        message: String,
    ) {
        hostCallbacks.emitEffect(
            MainScreenViewModel.Effect.ShowBatchBlockedModDisableDialog(
                title = UiText.DynamicString(title),
                message = UiText.DynamicString(message),
                onDisableDependents = { disableModsAndDependents(host, targetMods) },
            )
        )
    }

    private fun enableModWithDependencies(
        host: Activity,
        rootMod: ModItemUi,
        optionalMods: List<ModItemUi>,
    ): DependencyEnableResult {
        val changes = DependencyEnableChanges()
        enableModWithDependencies(host, rootMod, optionalMods, changes)
        return changes.result(setOfNotNull(resolveStoredOptionalModId(rootMod)))
    }

    private fun enableModWithDependencies(
        host: Activity,
        rootMod: ModItemUi,
        optionalMods: List<ModItemUi>,
        changes: DependencyEnableChanges,
    ) {
        val modById = LinkedHashMap<String, ModItemUi>()
        val modByAssociationKey = LinkedHashMap<String, ModItemUi>()
        optionalMods.forEach { mod ->
            val normalizedModId = normalizeModId(mod.modId)
            if (normalizedModId.isNotEmpty()) {
                modById[normalizedModId] = mod
            }
            val normalizedManifestId = normalizeModId(mod.manifestModId)
            if (normalizedManifestId.isNotEmpty() && !modById.containsKey(normalizedManifestId)) {
                modById[normalizedManifestId] = mod
            }
            resolveModAssociationKey(mod)?.let { key ->
                modByAssociationKey[key] = mod
            }
        }

        val associationState = associationStore.snapshot()
        val queue = ArrayDeque<ModItemUi>()
        val visited = LinkedHashSet<String>()
        queue.add(rootMod)

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val currentKey = resolveModEnableVisitKey(current)
            if (currentKey.isNotEmpty() && !visited.add(currentKey)) {
                continue
            }

            val wasEnabled = isPendingOptionalModEnabled(current)
            setPendingOptionalModEnabled(host, current, true)

            val normalizedCurrentModId = normalizeModId(current.modId)
            val normalizedCurrentManifestId = normalizeModId(current.manifestModId)

            if (!wasEnabled && isPendingOptionalModEnabled(current)) {
                resolveStoredOptionalModId(current)?.let { id ->
                    changes.newlyEnabled[id] = resolveModDisplayName(current)
                }
            }

            associationState.groupFor(current)?.modKeys.orEmpty().forEach { associatedKey ->
                val associatedMod = modByAssociationKey[associatedKey]
                if (associatedMod != null && associatedMod.isSelectableMod && !associatedMod.required) {
                    queue.add(associatedMod)
                }
            }

            val dependencies = current.dependencies
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .toList()
            for (dependency in dependencies) {
                val normalizedDependency = normalizeModId(dependency)
                if (normalizedDependency.isEmpty() ||
                    normalizedDependency == normalizedCurrentModId ||
                    normalizedDependency == normalizedCurrentManifestId
                ) {
                    continue
                }
                if (ModManager.isRequiredModId(normalizedDependency)) {
                    if (!isRequiredDependencyAvailable(host, normalizedDependency)) {
                        changes.missingDependencies.add(dependency)
                    }
                    continue
                }
                val dependencyMod = modById[normalizedDependency]
                if (dependencyMod == null || !dependencyMod.installed) {
                    changes.missingDependencies.add(dependency)
                    continue
                }
                if (dependencyMod.required) continue
                resolveStoredOptionalModId(dependencyMod)?.let { changes.dependencyIds.add(it) }
                queue.add(dependencyMod)
            }
        }
    }

    private fun emitAutoEnabledNotices(
        host: Activity,
        result: DependencyEnableResult,
        rootMod: ModItemUi? = null,
    ) {
        val rootName = rootMod?.let { resolveModDisplayName(it) }
        val missingDialog = buildMissingDependencyDialog(rootName, result.missingDependencies)
        if (result.autoEnabledDependencies.isNotEmpty()) {
            val ids = result.autoEnabledDependencies.keys.toSet()
            val profileId = profileState.activeProfileId
            hostCallbacks.emitEffect(MainScreenViewModel.Effect.ShowAutoEnabledDependenciesDialog(
                rootModName = rootName,
                dependencyNames = result.autoEnabledDependencies.values.toList(),
                missingDependenciesDialog = missingDialog,
                onUndo = { undoAutoEnabledDependencies(host, profileId, ids) },
            ))
        } else if (missingDialog != null) {
            hostCallbacks.emitEffect(missingDialog)
        }
        if (result.autoEnabledAssociationModNames.isNotEmpty()) {
            emitSnackbar(
                UiText.StringResource(
                    R.string.main_mod_auto_enabled_associations,
                    result.autoEnabledAssociationModNames.joinToString(", ")
                )
            )
        }
    }

    private fun undoAutoEnabledDependencies(host: Activity, profileId: String, ids: Set<String>) {
        if (!hostCallbacks.canEditMainScreenState() || profileState.activeProfileId != profileId) return
        val previousSelection = snapshotPendingSelection()
        val newSelection = previousSelection - ids
        if (newSelection == previousSelection) return

        // Deliberately do not expand to dependent or associated mods: the user only
        // confirmed the specific prerequisites displayed for this operation.
        restorePendingSelection(newSelection)
        if (persistPendingSelection(host)) {
            emitSnackbar(UiText.StringResource(R.string.main_mod_auto_enabled_dependencies_undone))
        } else {
            restorePendingSelection(previousSelection)
        }
        hostCallbacks.republish(host)
    }

    private fun emitAutoDisabledNotices(host: Activity, result: AssociationDisableResult) {
        if (result.autoDisabledAssociationModNames.isNotEmpty()) {
            emitSnackbar(
                host.getString(
                    R.string.main_mod_auto_disabled_associations,
                    result.autoDisabledAssociationModNames.joinToString(", ")
                )
            )
        }
    }

    private fun disableModWithAssociations(
        host: Activity,
        rootMod: ModItemUi,
        optionalMods: List<ModItemUi>
    ): AssociationDisableResult {
        val modsToDisable = expandModsWithAssociations(listOf(rootMod), optionalMods)
        val exclusionIds = LinkedHashSet<String>()
        modsToDisable.forEach { mod ->
            collectModIdentityIds(mod).forEach { exclusionIds.add(it) }
        }

        val blockedDependentModNames = LinkedHashSet<String>()
        modsToDisable.forEach { mod ->
            findEnabledDependentModNamesExcludingTargets(
                targetMod = mod,
                optionalMods = optionalMods,
                excludedIds = exclusionIds
            ).forEach { blockedDependentModNames.add(it) }
        }
        if (blockedDependentModNames.isNotEmpty()) {
            return AssociationDisableResult(
                autoDisabledAssociationModNames = emptyList(),
                blockedDependentModNames = ArrayList(blockedDependentModNames)
            )
        }

        val rootVisitKey = resolveModEnableVisitKey(rootMod)
        val autoDisabledAssociationModNames = LinkedHashSet<String>()
        modsToDisable.forEach { mod ->
            if (!isPendingOptionalModEnabled(mod)) {
                return@forEach
            }
            setPendingOptionalModEnabled(host, mod, false)
            val visitKey = resolveModEnableVisitKey(mod)
            if (visitKey.isNotEmpty() && visitKey != rootVisitKey) {
                autoDisabledAssociationModNames.add(resolveModDisplayName(mod))
            }
        }
        return AssociationDisableResult(
            autoDisabledAssociationModNames = ArrayList(autoDisabledAssociationModNames),
            blockedDependentModNames = emptyList()
        )
    }

    private fun emitBlockedModDisableDialog(
        host: Activity,
        rootMod: ModItemUi,
        title: UiText,
        message: UiText,
    ) {
        val profileId = profileState.activeProfileId
        hostCallbacks.emitEffect(
            MainScreenViewModel.Effect.ShowBlockedModDisableDialog(
                title = title,
                message = message,
                onForceDisable = {
                    if (canEditLaunchProfiles() && profileState.activeProfileId == profileId) {
                        forceDisableMod(host, rootMod)
                    }
                },
                onDisableDependents = {
                    if (canEditLaunchProfiles() && profileState.activeProfileId == profileId) {
                        disableModAndDependents(host, rootMod)
                    }
                },
            )
        )
    }

    private fun forceDisableMod(host: Activity, rootMod: ModItemUi) {
        val optionalMods = resolveOptionalModsWithPendingSelection()
        disableModsIgnoringDependents(host, expandModsWithAssociations(listOf(rootMod), optionalMods), optionalMods)
    }

    private fun disableModAndDependents(host: Activity, rootMod: ModItemUi) {
        disableModsAndDependents(host, listOf(rootMod))
    }

    private fun disableModsAndDependents(host: Activity, rootMods: List<ModItemUi>) {
        val optionalMods = resolveOptionalModsWithPendingSelection()
        val targets = LinkedHashMap<String, ModItemUi>()
        rootMods.forEach { rootMod ->
            collectModDisableClosure(rootMod, optionalMods).forEach { mod ->
                val key = resolveModEnableVisitKey(mod)
                if (key.isNotEmpty()) {
                    targets.putIfAbsent(key, mod)
                }
            }
        }
        disableModsIgnoringDependents(host, ArrayList(targets.values), optionalMods)
    }

    private fun disableModsIgnoringDependents(
        host: Activity,
        targets: List<ModItemUi>,
        optionalMods: List<ModItemUi>,
    ) {
        val previousSelection = snapshotPendingSelection()
        val expandedTargets = expandModsWithAssociations(targets, optionalMods)
        expandedTargets.forEach { mod ->
            if (isPendingOptionalModEnabled(mod)) {
                setPendingOptionalModEnabled(host, mod, false)
            }
        }
        if (!persistPendingSelection(host)) {
            restorePendingSelection(previousSelection)
            return
        }
        hostCallbacks.republish(host)
    }

    private fun collectModDisableClosure(rootMod: ModItemUi, optionalMods: List<ModItemUi>): List<ModItemUi> {
        val targets = LinkedHashMap<String, ModItemUi>()
        fun addExpanded(mods: List<ModItemUi>) {
            expandModsWithAssociations(mods, optionalMods).forEach { mod ->
                val key = resolveModEnableVisitKey(mod)
                if (key.isNotEmpty()) {
                    targets.putIfAbsent(key, mod)
                }
            }
        }
        addExpanded(listOf(rootMod))
        var changed = true
        while (changed) {
            changed = false
            val targetIds = LinkedHashSet<String>()
            targets.values.forEach { targetIds.addAll(collectModIdentityIds(it)) }
            val dependents = optionalMods.filter { mod ->
                isPendingOptionalModEnabled(mod) &&
                    collectModIdentityIds(mod).none { targetIds.contains(it) } &&
                    mod.dependencies.any { dependency ->
                        val normalizedDependency = normalizeModId(dependency)
                        normalizedDependency.isNotEmpty() && targetIds.contains(normalizedDependency)
                    }
            }
            val beforeSize = targets.size
            addExpanded(dependents)
            changed = targets.size != beforeSize
        }
        return ArrayList(targets.values)
    }

    private fun expandModsWithAssociations(
        targetMods: List<ModItemUi>,
        optionalMods: List<ModItemUi>
    ): List<ModItemUi> {
        val modByAssociationKey = LinkedHashMap<String, ModItemUi>()
        optionalMods.forEach { mod ->
            resolveModAssociationKey(mod)?.let { key ->
                modByAssociationKey[key] = mod
            }
        }
        val associationState = associationStore.snapshot()
        val expanded = LinkedHashMap<String, ModItemUi>()
        targetMods.forEach { mod ->
            if (!mod.isSelectableMod || mod.required) {
                return@forEach
            }
            val visitKey = resolveModEnableVisitKey(mod)
            if (visitKey.isNotEmpty()) {
                expanded[visitKey] = mod
            }
            associationState.groupFor(mod)?.modKeys.orEmpty().forEach { associatedKey ->
                val associatedMod = modByAssociationKey[associatedKey] ?: return@forEach
                if (!associatedMod.isSelectableMod || associatedMod.required) {
                    return@forEach
                }
                val associatedVisitKey = resolveModEnableVisitKey(associatedMod)
                if (associatedVisitKey.isNotEmpty()) {
                    expanded.putIfAbsent(associatedVisitKey, associatedMod)
                }
            }
        }
        return ArrayList(expanded.values)
    }

    private fun findEnabledDependentModNames(
        targetMod: ModItemUi,
        optionalMods: List<ModItemUi>
    ): List<String> {
        val targetIds = collectModIdentityIds(targetMod)
        if (targetIds.isEmpty()) {
            return emptyList()
        }

        val dependentNames = LinkedHashSet<String>()
        optionalMods.forEach { mod ->
            if (!mod.enabled) {
                return@forEach
            }
            val candidateModId = normalizeModId(mod.modId)
            if (candidateModId.isNotEmpty() && targetIds.contains(candidateModId)) {
                return@forEach
            }
            val candidateManifestId = normalizeModId(mod.manifestModId)
            if (candidateManifestId.isNotEmpty() && targetIds.contains(candidateManifestId)) {
                return@forEach
            }
            val dependsOnTarget = mod.dependencies.any { dependency ->
                val normalizedDependency = normalizeModId(dependency)
                normalizedDependency.isNotEmpty() && targetIds.contains(normalizedDependency)
            }
            if (dependsOnTarget) {
                dependentNames.add(resolveModDisplayName(mod))
            }
        }
        return ArrayList(dependentNames)
    }

    private fun findEnabledDependentModNamesExcludingTargets(
        targetMod: ModItemUi,
        optionalMods: List<ModItemUi>,
        excludedIds: Set<String>
    ): List<String> {
        val targetIds = collectModIdentityIds(targetMod)
        if (targetIds.isEmpty()) {
            return emptyList()
        }
        val dependentNames = LinkedHashSet<String>()
        optionalMods.forEach { mod ->
            if (!mod.enabled) {
                return@forEach
            }
            val modIds = collectModIdentityIds(mod)
            if (modIds.any { targetIds.contains(it) }) {
                return@forEach
            }
            if (modIds.any { excludedIds.contains(it) }) {
                return@forEach
            }
            val dependsOnTarget = mod.dependencies.any { dependency ->
                val normalizedDependency = normalizeModId(dependency)
                normalizedDependency.isNotEmpty() && targetIds.contains(normalizedDependency)
            }
            if (dependsOnTarget) {
                dependentNames.add(resolveModDisplayName(mod))
            }
        }
        return ArrayList(dependentNames)
    }

    private fun collectModIdentityIds(mod: ModItemUi): Set<String> {
        val ids = LinkedHashSet<String>()
        val normalizedModId = normalizeModId(mod.modId)
        if (normalizedModId.isNotEmpty()) {
            ids.add(normalizedModId)
        }
        val normalizedManifestId = normalizeModId(mod.manifestModId)
        if (normalizedManifestId.isNotEmpty()) {
            ids.add(normalizedManifestId)
        }
        return ids
    }

    private fun resolveModEnableVisitKey(mod: ModItemUi): String {
        return normalizeModId(mod.modId).ifBlank {
            normalizeModId(mod.manifestModId).ifBlank {
                resolveModAssociationKey(mod).orEmpty()
            }
        }
    }

    private fun buildMissingDependencyDialog(
        rootName: String?,
        missingDependencies: List<String>,
    ): MainScreenViewModel.Effect.ShowDialog? {
        if (missingDependencies.isEmpty()) return null
        val intro = if (rootName != null) {
            UiText.StringResource(R.string.main_missing_dependencies_single_intro, rootName)
        } else {
            UiText.StringResource(R.string.main_missing_dependencies_batch_intro)
        }
        return MainScreenViewModel.Effect.ShowDialog(
            title = UiText.StringResource(R.string.main_missing_dependencies_title),
            message = UiText.StringResource(
                R.string.main_missing_dependencies_message,
                intro,
                missingDependencies.joinToString("\n") { "- $it" },
                UiText.StringResource(R.string.main_missing_dependencies_footer),
            ),
        )
    }

    private fun isRequiredDependencyAvailable(host: Activity, normalizedDependency: String): Boolean {
        return when (normalizedDependency) {
            ModManager.MOD_ID_BASEMOD ->
                RuntimePaths.importedBaseModJar(host).exists() || hasBundledAsset(host, "components/mods/BaseMod.jar")

            ModManager.MOD_ID_STSLIB ->
                RuntimePaths.importedStsLibJar(host).exists() || hasBundledAsset(host, "components/mods/StSLib.jar")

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

    private fun loadModItems(
        host: Activity,
        cataloguePatchParents: Set<String>,
        workshopPaths: MutableMap<WorkshopInstalledModRecord, List<String>>,
        workshopRecords: List<WorkshopInstalledModRecord>,
        downloadTasksByPublishedFileId: Map<ULong, WorkshopDownloadTaskRecord>,
    ): List<ModItemUi> {
        val aliases = ModAliasStore.loadAliases(host)
        val importedPatchInfoByPath = ImportedModPatchRegistry.readAll(host)
        val normalizePath = RuntimePaths.legacyStsPathNormalizer(host)
        val workshopRecordsByInstalledPath = buildMap<String, WorkshopInstalledModRecord> {
            workshopRecords.forEach { record ->
                workshopPaths.getOrPut(record) { resolveWorkshopJarPaths(host, record) }
                    .forEach { absoluteJarPath ->
                        put(absoluteJarPath, record)
                        normalizeWorkshopMatchPath(absoluteJarPath, normalizePath)?.let { normalized ->
                            put(normalized, record)
                        }
                    }
            }
        }
        val installedMods = ModManager.listInstalledMods(host)
        val agentPatchesByParent = AgentPatchModManager.listPackagedForParents(host, installedMods.map { it.modId })
            .groupBy { it.parentModId }
            .mapValues { (_, patches) ->
                patches.map { patch ->
                    AgentPatchModUi(
                        patchId = patch.patchId,
                        patchModId = patch.patchModId,
                        name = patch.name,
                        version = patch.version,
                        description = patch.description,
                        enabled = patch.enabled,
                        jarPath = patch.jarFile.absolutePath,
                    )
                }
            }
        val importPatchStates = loadImportPatchStates(host).associateBy { it.id }
        return installedMods.asSequence()
            .map { mod ->
            val workshopRecord = workshopRecordsByInstalledPath[mod.jarFile.absolutePath]
                ?: normalizeWorkshopMatchPath(mod.jarFile.absolutePath, normalizePath)
                    ?.let(workshopRecordsByInstalledPath::get)
            val importPatchInfo = if (mod.required) {
                null
            } else {
                normalizePath(mod.jarFile.absolutePath)
                    ?.let(importedPatchInfoByPath::get)
            }
            val importPatchDetails = importPatchInfo?.let { patchInfo ->
                SettingsFileService.buildModImportPatchDetailMessage(host, patchInfo)
            }
            val importPatches = if (mod.required) emptyList() else {
                ImportPatchRegistry.statesForInstalledMod(
                    ModManager.normalizeModId(mod.manifestModId),
                    importPatchInfo,
                    importPatchStates,
                ).asSequence()
                    .map { state ->
                        ModImportPatchUi(
                            moduleId = state.id,
                            name = state.displayName,
                            summary = state.summary,
                            appliedVersion = state.appliedVersion,
                            currentVersion = state.version,
                            userConfigurable = state.userConfigurable,
                            enabled = state.enabled,
                            isOutdated = state.outdated
                        )
                    }
                    .toList()
            }
            ModItemUi(
                modId = mod.modId,
                manifestModId = mod.manifestModId,
                storagePath = mod.jarFile.absolutePath,
                name = mod.name,
                version = mod.version,
                fileSizeBytes = mod.jarFile.length().coerceAtLeast(0L),
                description = mod.description,
                dependencies = mod.dependencies,
                required = mod.required,
                installed = mod.installed,
                enabled = mod.enabled,
                explicitPriority = mod.explicitPriority,
                effectivePriority = mod.effectivePriority,
                importPatchDetails = importPatchDetails,
                importPatches = importPatches,
                hasOutdatedImportPatches = importPatchInfo?.let(
                    ImportPatchRegistry::hasOutdatedAppliedPatches
                ) == true,
                alias = ModAliasStore.resolveAlias(mod.jarFile.absolutePath, aliases),
                newlyImported = NewlyImportedModHighlightStore.contains(mod.jarFile.absolutePath) ||
                    workshopRecord?.let { record ->
                        NewlyImportedModHighlightStore.contains("workshop:${record.appId}:${record.publishedFileId}")
                    } == true,
                workshop = workshopRecord?.let { record ->
                    record.toWorkshopModUi(
                        host = host,
                        representedByInstalledMod = true,
                        task = downloadTasksByPublishedFileId[record.publishedFileId],
                        absoluteJarPaths = workshopPaths.getOrPut(record) { resolveWorkshopJarPaths(host, record) },
                    )
                },
                agentPatchMods = agentPatchesByParent[ModManager.normalizeModId(mod.modId)].orEmpty(),
                hasAgentPatchCatalogueEntries = ModManager.normalizeModId(
                    mod.manifestModId.ifBlank { mod.modId }
                ) in cataloguePatchParents,
            )
            }
            .toList()
    }

    private fun deleteDownloadedWorkshopMod(host: Activity, mod: ModItemUi) {
        val workshop = mod.workshop ?: return
        val displayName = resolveModDisplayName(mod)
        setBusy(true, UiText.StringResource(R.string.main_mod_delete_busy))
        executor.execute {
            try {
                if (mod.isActiveWorkshopDownload()) {
                    WorkshopDownloadTaskStore(host).removeAndMarkDeleted(workshop.publishedFileId)
                    WorkshopDownloadProcessService.cancel(host, workshop.appId, workshop.publishedFileId)
                }
                val deleted = deleteWorkshopResidue(host, workshop)
                host.runOnUiThread {
                    setBusy(false, null)
                    clearPendingSelectionForMod(host, mod)
                    removeStoredStateForDeletedMod(host, mod)
                    refresh(host, storageAccessible = true)
                    emitSnackbar(
                        if (deleted) {
                            host.getString(R.string.main_mod_deleted, displayName)
                        } else {
                            host.getString(R.string.main_mod_missing_deleted, displayName)
                        }
                    )
                    hostCallbacks.republish(host)
                }
            } catch (error: Throwable) {
                host.runOnUiThread {
                    setBusy(false, null)
                    emitSnackbar(
                        host.getString(
                            R.string.main_mod_delete_failed,
                            error.message ?: host.getString(R.string.feedback_unknown_error)
                        )
                    )
                    hostCallbacks.republish(host)
                }
            }
        }
    }

    private fun loadWorkshopCardItems(
        host: Activity,
        installedMods: List<ModItemUi>,
        workshopPaths: MutableMap<WorkshopInstalledModRecord, List<String>>,
        workshopRecords: List<WorkshopInstalledModRecord>,
        downloadTasksByPublishedFileId: Map<ULong, WorkshopDownloadTaskRecord>,
        enabledContentPackageKeys: Set<String> = emptySet(),
        aliases: Map<String, String> = emptyMap(),
    ): List<ModItemUi> {
        val normalizePath = RuntimePaths.legacyStsPathNormalizer(host)
        val installedPaths = buildSet {
            installedMods.forEach { mod ->
                add(mod.storagePath)
                normalizeWorkshopMatchPath(mod.storagePath, normalizePath)?.let(::add)
            }
        }
        val recordsByPublishedFileId = LinkedHashMap<ULong, WorkshopInstalledModRecord>()
        workshopRecords.forEach { record ->
            recordsByPublishedFileId[record.publishedFileId] = record
        }
        downloadTasksByPublishedFileId.values
            .filter { task -> task.status.shouldShowStandaloneWorkshopTask() }
            .forEach { task ->
                recordsByPublishedFileId.putIfAbsent(task.publishedFileId, task.toWorkshopTaskRecord(host))
            }
        return recordsByPublishedFileId.values
            .filter { record ->
                val absoluteJarPaths = workshopPaths.getOrPut(record) { resolveWorkshopJarPaths(host, record) }
                val matchesInstalled = absoluteJarPaths.any { path ->
                    path in installedPaths ||
                        normalizeWorkshopMatchPath(path, normalizePath)?.let(installedPaths::contains) == true
                }
                val activeTask = downloadTasksByPublishedFileId[record.publishedFileId]
                val pendingAlreadyRepresented = record.pendingInstall != null && matchesInstalled
                !pendingAlreadyRepresented && (activeTask != null ||
                    absoluteJarPaths.isEmpty() ||
                    !matchesInstalled)
            }
            .map { record ->
                record.toWorkshopModItem(
                    host = host,
                    task = downloadTasksByPublishedFileId[record.publishedFileId],
                    absoluteJarPaths = workshopPaths.getOrPut(record) { resolveWorkshopJarPaths(host, record) },
                    enabledContentPackageKeys = enabledContentPackageKeys,
                    aliases = aliases,
                )
            }
    }

    private fun WorkshopDownloadTaskRecord.toWorkshopTaskRecord(host: Activity): WorkshopInstalledModRecord {
        val summary = details.summary
        return WorkshopInstalledModRecord(
            appId = summary.appId,
            publishedFileId = publishedFileId,
            title = title.ifBlank { summary.title },
            description = description.ifBlank { summary.description },
            previewUrl = previewUrl.ifBlank { summary.previewUrl },
            versionText = summary.updatedAtMillis.toString(),
            updatedAtMillis = summary.updatedAtMillis,
            installedAtMillis = updatedAtMillis,
            localJarPath = "",
            cardState = status.toStandaloneWorkshopCardState(),
            statusText = message.ifBlank { host.getString(R.string.workshop_download_task_message_waiting) },
            dependencies = details.dependencies,
        )
    }

    private fun loadDownloadCenterTaskRecords(host: Activity): Map<ULong, WorkshopDownloadTaskRecord> {
        val visibleDownloadCenterTasks = WorkshopDownloadCenterStore.tasks
            .filter { task -> task.status.shouldShowOnLauncherCards() }
            .map { task -> task.toRecord().normalizeActiveDownloadTask(host) }
        return visibleDownloadCenterTasks
            .groupBy { it.publishedFileId }
            .mapValues { (_, tasks) -> mergeDownloadCenterTaskRecords(tasks) }
    }

    private fun mergeDownloadCenterTaskRecords(tasks: List<WorkshopDownloadTaskRecord>): WorkshopDownloadTaskRecord {
        val latest = tasks.maxBy { it.updatedAtMillis }
        val latestActive = tasks
            .filter { it.status.isActiveDownload() }
            .maxByOrNull { it.updatedAtMillis }
        return if (latestActive != null && latestActive.updatedAtMillis > latest.updatedAtMillis && !latest.status.isFinishedDownload()) {
            latest.copy(
                status = latestActive.status,
                message = latestActive.message.ifBlank { latest.message },
            )
        } else {
            latest
        }
    }

    private fun io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.isFinishedDownload(): Boolean = when (this) {
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Completed,
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Cancelled -> true
        else -> false
    }

    private fun io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.shouldShowStandaloneWorkshopTask(): Boolean = when (this) {
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Queued,
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Resolving,
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Downloading,
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Pausing,
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Cancelling,
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Paused,
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Failed -> true
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Completed,
        io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Cancelled -> false
    }

    private fun io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.toStandaloneWorkshopCardState(): WorkshopModCardState = when (
        WorkshopModStateResolver.resolveTaskKind(this)
    ) {
        WorkshopResolvedModStateKind.DownloadPaused -> WorkshopModCardState.DownloadPaused
        WorkshopResolvedModStateKind.DownloadFailed -> WorkshopModCardState.DownloadFailed
        // Queued/Cancelling have no persisted card state of their own; the live task status
        // carried alongside the record is what drives the rendered state.
        else -> WorkshopModCardState.Downloading
    }

    private fun WorkshopDownloadTaskRecord.normalizeActiveDownloadTask(host: Activity): WorkshopDownloadTaskRecord {
        if (status != io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Paused) return this
        if (!WorkshopDownloadProcessService.isActiveDownload(host, publishedFileId)) return this
        return copy(
            status = io.stamethyst.backend.workshop.WorkshopDownloadTaskStatus.Downloading,
            message = host.getString(R.string.workshop_download_task_message_downloading),
        )
    }

    private fun WorkshopInstalledModRecord.toWorkshopModItem(
        host: Activity,
        task: io.stamethyst.backend.workshop.WorkshopDownloadTaskRecord?,
        absoluteJarPaths: List<String>,
        enabledContentPackageKeys: Set<String> = emptySet(),
        aliases: Map<String, String> = emptyMap(),
    ): ModItemUi {
        val absoluteJarPath = absoluteJarPaths.firstOrNull().orEmpty()
        val workshop = toWorkshopModUi(host, representedByInstalledMod = false, task = task, absoluteJarPaths = absoluteJarPaths)
        val storagePath = WorkshopContentPackageSelectionStore.keyOf(appId, publishedFileId)
        val fileSizeBytes = task?.fileSizeBytes
            ?.takeIf { it > 0L }
            ?: File(absoluteJarPath).let { target ->
                when {
                    target.isFile -> target.length().coerceAtLeast(0L)
                    target.isDirectory -> measureDirectorySizeBytes(target)
                    else -> 0L
                }
            }
        val item = ModItemUi(
            modId = "workshop:${publishedFileId}",
            manifestModId = "workshop:${publishedFileId}",
            storagePath = storagePath,
            name = title,
            version = versionText,
            fileSizeBytes = fileSizeBytes,
            description = description,
            dependencies = emptyList(),
            required = false,
            installed = false,
            enabled = false,
            explicitPriority = null,
            effectivePriority = null,
            alias = ModAliasStore.resolveAlias(storagePath, aliases),
            newlyImported = isNewlyImportedWorkshopRecord(this, absoluteJarPath),
            workshop = workshop.copy(localJarPath = absoluteJarPath)
        )
        return if (item.isToggleableContentPackage) {
            item.copy(enabled = storagePath in enabledContentPackageKeys)
        } else {
            item
        }
    }

    private fun measureDirectorySizeBytes(root: File): Long {
        if (!root.isDirectory) return 0L
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (java.nio.file.Files.isSymbolicLink(child.toPath())) continue
                if (child.isDirectory) {
                    stack.addLast(child)
                } else if (child.isFile) {
                    total += child.length().coerceAtLeast(0L)
                }
            }
        }
        return total
    }

    private fun isNewlyImportedWorkshopRecord(record: WorkshopInstalledModRecord, absoluteJarPath: String): Boolean {
        val workshopToken = "workshop:${record.appId}:${record.publishedFileId}"
        return NewlyImportedModHighlightStore.contains(workshopToken) ||
            absoluteJarPath.isNotBlank() && NewlyImportedModHighlightStore.contains(absoluteJarPath)
    }

    private fun WorkshopInstalledModRecord.toWorkshopModUi(
        host: Activity,
        representedByInstalledMod: Boolean,
        task: io.stamethyst.backend.workshop.WorkshopDownloadTaskRecord?,
        absoluteJarPaths: List<String>,
    ): WorkshopModUi {
        val absoluteJarPath = absoluteJarPaths.firstOrNull().orEmpty()
        val taskIsActive = task?.status?.isActiveDownload() == true
        val resolved = if (pendingInstall == null && !representedByInstalledMod && !taskIsActive && shouldShowWorkshopFileMissing(this, absoluteJarPaths)) {
            WorkshopResolvedModState(
                kind = WorkshopResolvedModStateKind.FileMissing,
                statusText = "已下载文件缺失，请重新下载",
            )
        } else {
            WorkshopModStateResolver.resolve(
                record = this,
                taskStatus = task?.status,
                taskMessage = task?.message.orEmpty(),
            )
        }
        return WorkshopModUi(
            appId = appId,
            publishedFileId = publishedFileId,
            state = resolved.kind.toWorkshopModState(),
            statusText = resolved.statusText,
            localJarPath = absoluteJarPath,
            localPreviewImagePath = resolveWorkshopPreviewImagePath(host, this),
            downloadProgressPercent = task?.progressPercent,
            downloadBlocked = WorkshopDownloadBlocklist.isBlocked(publishedFileId),
            hasPendingInstall = pendingInstall != null,
            isContentPackage = contentKind == WorkshopInstalledContentKind.ContentPackage,
        )
    }

    private fun shouldShowWorkshopFileMissing(record: WorkshopInstalledModRecord, absoluteJarPaths: List<String>): Boolean {
        if (absoluteJarPaths.isEmpty()) return false
        return when (record.cardState) {
            WorkshopModCardState.ImportedPatched -> absoluteJarPaths.any { path -> !File(path).isFile }
            WorkshopModCardState.ImportedUnpatched -> absoluteJarPaths.any { path -> !File(path).isFile }
            WorkshopModCardState.ContentPackageInstalled -> absoluteJarPaths.any { path -> !File(path).isDirectory }
            WorkshopModCardState.UpdateAvailable -> if (record.contentKind == io.stamethyst.backend.workshop.WorkshopInstalledContentKind.ContentPackage) {
                absoluteJarPaths.any { path -> !File(path).isDirectory }
            } else {
                absoluteJarPaths.any { path -> !File(path).exists() }
            }
            WorkshopModCardState.FileMissing -> true
            else -> false
        }
    }

    private fun WorkshopResolvedModStateKind.toWorkshopModState(): WorkshopModState = when (this) {
        WorkshopResolvedModStateKind.NotDownloaded -> WorkshopModState.NotDownloaded
        WorkshopResolvedModStateKind.ImportedUnpatched -> WorkshopModState.ImportedUnpatched
        WorkshopResolvedModStateKind.UpdatePendingInstall -> WorkshopModState.UpdatePendingInstall
        WorkshopResolvedModStateKind.ImportedPatched -> WorkshopModState.ImportedPatched
        WorkshopResolvedModStateKind.Queued -> WorkshopModState.Queued
        WorkshopResolvedModStateKind.Downloading -> WorkshopModState.Downloading
        WorkshopResolvedModStateKind.Cancelling -> WorkshopModState.Cancelling
        WorkshopResolvedModStateKind.DownloadPaused -> WorkshopModState.DownloadPaused
        WorkshopResolvedModStateKind.DownloadFailed -> WorkshopModState.DownloadFailed
        WorkshopResolvedModStateKind.ContentPackageInstalled -> WorkshopModState.ContentPackageInstalled
        WorkshopResolvedModStateKind.UpdateAvailable -> WorkshopModState.UpdateAvailable
        WorkshopResolvedModStateKind.FileMissing -> WorkshopModState.FileMissing
    }

    private fun resolveWorkshopJarPaths(host: Activity, record: WorkshopInstalledModRecord): List<String> {
        val rawPaths = if (record.contentKind == io.stamethyst.backend.workshop.WorkshopInstalledContentKind.ContentPackage &&
            record.contentPath.isNotBlank()
        ) {
            listOf(record.contentPath)
        } else {
            record.allLocalJarPaths()
        }
        return rawPaths
            .map { path ->
                val file = File(path)
                if (file.isAbsolute) path else RuntimePaths.workshopItemDirs(host, record.appId, record.publishedFileId)
                    .map { directory -> File(directory, path) }
                    .firstOrNull(File::exists)
                    ?.absolutePath
                    ?: File(RuntimePaths.workshopItemDir(host, record.appId, record.publishedFileId), path).absolutePath
            }
            .distinct()
    }

    private fun resolveWorkshopPreviewImagePath(host: Activity, record: WorkshopInstalledModRecord): String {
        val path = record.localPreviewImagePath.trim()
        if (path.isEmpty()) return ""
        val file = File(path)
        if (file.isAbsolute) return path
        return RuntimePaths.workshopItemDirs(host, record.appId, record.publishedFileId)
            .map { directory -> File(directory, path) }
            .firstOrNull(File::exists)
            ?.absolutePath
            ?: File(RuntimePaths.workshopItemDir(host, record.appId, record.publishedFileId), path).absolutePath
    }

    private fun ModItemUi.canDeleteDownloadedWorkshopMod(): Boolean {
        if (installed) return false
        return when (workshop?.state) {
            WorkshopModState.Queued,
            WorkshopModState.Downloading,
            WorkshopModState.Cancelling,
            WorkshopModState.DownloadPaused,
            WorkshopModState.DownloadFailed,
            WorkshopModState.ImportedUnpatched,
            WorkshopModState.ContentPackageInstalled,
            WorkshopModState.UpdateAvailable,
            WorkshopModState.FileMissing -> true
            else -> false
        }
    }

    private fun ModItemUi.isActiveWorkshopDownload(): Boolean {
        if (installed) return false
        return when (workshop?.state) {
            WorkshopModState.Queued,
            WorkshopModState.Downloading,
            WorkshopModState.Cancelling -> true
            else -> false
        }
    }

    private fun deleteWorkshopResidueForMod(host: Activity, mod: ModItemUi) {
        val workshop = mod.workshop ?: return
        deleteWorkshopResidue(host, workshop)
    }

    private fun deleteWorkshopResidue(host: Activity, workshop: WorkshopModUi): Boolean {
        val directories = RuntimePaths.workshopItemDirs(host, workshop.appId, workshop.publishedFileId)
        var deletedDirectory = false
        directories.forEach { directory ->
            if (directory.exists()) deletedDirectory = directory.deleteRecursively() || deletedDirectory
        }
        val record = WorkshopMetadataStore(host).findByPublishedFileId(workshop.appId, workshop.publishedFileId)
        val localPaths = (record?.allLocalJarPaths().orEmpty() + listOfNotNull(record?.contentPath) + workshop.localJarPath)
            .filter { it.isNotBlank() }
            .distinct()
        localPaths.forEach { path ->
            if (deleteWorkshopTexturePackIfNeeded(path)) deletedDirectory = true
        }
        if (record?.contentKind == io.stamethyst.backend.workshop.WorkshopInstalledContentKind.ContentPackage) {
            val contentDir = record.contentPath.takeIf(String::isNotBlank)?.let(::File)
            val existedBefore = contentDir?.exists() == true
            io.stamethyst.backend.mods.InstalledModPackages.deleteWorkshop(host, workshop.appId, workshop.publishedFileId)
            if (existedBefore && contentDir?.exists() == false) {
                deletedDirectory = true
            }
        }
        WorkshopContentPackageSelectionStore.remove(host, workshop.appId, workshop.publishedFileId)
        WorkshopDownloadTaskStore(host).removeAndMarkDeleted(workshop.publishedFileId)
        WorkshopMetadataStore(host).remove(workshop.appId, workshop.publishedFileId)
        return deletedDirectory
    }

    private fun workshopDirectory(host: Activity, workshop: WorkshopModUi): File {
        return RuntimePaths.workshopItemDir(host, workshop.appId, workshop.publishedFileId)
    }

    private fun deleteWorkshopTexturePackIfNeeded(path: String): Boolean {
        val directory = File(path)
        return directory.isDirectory && directory.parentFile?.name == "texPacks" && directory.deleteRecursively()
    }

    private fun normalizeModId(modId: String?): String {
        return ModManager.normalizeModId(modId)
    }

    private fun initializePendingSelection(optionalMods: List<ModItemUi>) {
        pendingEnabledOptionalModIds.clear()
        optionalMods.forEach { mod ->
            if (!mod.enabled) {
                return@forEach
            }
            resolveStoredOptionalModId(mod)?.let { pendingEnabledOptionalModIds.add(it) }
        }
        markOptionalModsWithPendingSelectionDirty()
    }

    private fun resolveOptionalModsWithPendingSelection(): List<ModItemUi> {
        if (!optionalModsWithPendingSelectionDirty) {
            return optionalModsWithPendingSelectionCache
        }
        optionalModsWithPendingSelectionCache = optionalModsSnapshot.map { mod ->
            mod.copy(
                enabled = isPendingOptionalModEnabled(mod),
                newlyImported = NewlyImportedModHighlightStore.contains(mod.storagePath),
                favorite = isFavoriteMod(mod)
            )
        }
        optionalModsWithPendingSelectionDirty = false
        return optionalModsWithPendingSelectionCache
    }

    private fun isPendingOptionalModEnabled(mod: ModItemUi): Boolean {
        val storedId = resolveStoredOptionalModId(mod)
        return storedId != null && pendingEnabledOptionalModIds.contains(storedId)
    }

    private fun isFavoriteMod(mod: ModItemUi): Boolean {
        val storedId = resolveStoredOptionalModId(mod)
        return storedId != null && favoriteModKeys.contains(storedId)
    }

    private fun setPendingOptionalModEnabled(host: Activity, mod: ModItemUi, enabled: Boolean) {
        val storedId = resolveStoredOptionalModId(mod)
        var changed = false
        if (storedId != null) {
            if (enabled && clearNewlyImportedHighlightForMod(host, mod)) {
                changed = true
            }
            if (enabled) {
                if (pendingEnabledOptionalModIds.add(storedId)) {
                    changed = true
                }
            } else {
                if (pendingEnabledOptionalModIds.remove(storedId)) {
                    changed = true
                }
            }
        }
        if (changed) {
            markOptionalModsWithPendingSelectionDirty()
        }
    }

    private fun clearNewlyImportedHighlightForStoragePath(host: Activity, storagePath: String): Boolean {
        val normalized = storagePath.trim()
        if (normalized.isEmpty()) {
            return false
        }
        var changed = false
        resolveModStoragePathCandidates(normalized).forEach { candidate ->
            changed = NewlyImportedModHighlightStore.clear(host, candidate) || changed
        }
        return changed
    }

    private fun clearNewlyImportedHighlightForMod(host: Activity, mod: ModItemUi): Boolean {
        var changed = clearNewlyImportedHighlightForStoragePath(host, mod.storagePath)
        mod.workshop?.let { workshop ->
            changed = NewlyImportedModHighlightStore.clear(
                host,
                "workshop:${workshop.appId}:${workshop.publishedFileId}"
            ) || changed
        }
        return changed
    }

    private fun clearPendingSelectionForMod(host: Activity, mod: ModItemUi) {
        setPendingOptionalModEnabled(host, mod, false)
    }

    private fun replacePendingSelectionForRenamedMod(mod: ModItemUi, newStoragePath: String) {
        val oldStoredId = resolveStoredOptionalModId(mod) ?: return
        if (!pendingEnabledOptionalModIds.remove(oldStoredId)) {
            return
        }
        pendingEnabledOptionalModIds.add(newStoragePath)
        markOptionalModsWithPendingSelectionDirty()
    }

    private fun resolveStoredOptionalModId(mod: ModItemUi): String? {
        return io.stamethyst.ui.main.resolveStoredOptionalModId(mod)
    }

    private fun prunePendingSelectionToInstalled() {
        if (pendingEnabledOptionalModIds.isEmpty()) {
            return
        }
        val installedIds = collectInstalledOptionalModKeys()
        val oldSize = pendingEnabledOptionalModIds.size
        pendingEnabledOptionalModIds.retainAll(installedIds)
        if (pendingEnabledOptionalModIds.size != oldSize) {
            markOptionalModsWithPendingSelectionDirty()
        }
    }

    private fun collectInstalledOptionalModKeys(): Set<String> {
        val installedIds = LinkedHashSet<String>()
        optionalModsSnapshot.forEach { mod ->
            if (!mod.isSelectableMod) return@forEach
            val storedId = resolveStoredOptionalModId(mod)
            if (storedId != null) {
                installedIds.add(storedId)
            }
        }
        return installedIds
    }

    private fun canEditLaunchProfiles(): Boolean =
        pendingSelectionInitialized && profileState.activeProfile != null && hostCallbacks.canEditMainScreenState()

    private fun autoSavedProfileState(): ModLaunchProfileStore.State =
        if (profileState.autoSave) profileStore.updateActiveSelection(profileState, pendingEnabledOptionalModIds)
        else profileState

    private fun persistProfileState(host: Activity, state: ModLaunchProfileStore.State) {
        profileStore.persist(host, state)
        profileState = state
    }

    @Synchronized
    private fun persistPendingSelection(host: Activity): Boolean {
        // The live selection is also the launch input; manual mode never writes it into a profile.
        if (!persistWorkingSelection(host)) return false
        if (profileState.autoSave && profileState.activeProfile != null) {
            runCatching { persistProfileState(host, autoSavedProfileState()) }
        }
        return true
    }

    private fun replaceWorkingSelection(host: Activity, selection: Set<String>): Boolean {
        val previousSelection = snapshotPendingSelection()
        restorePendingSelection(selection)
        prunePendingSelectionToInstalled()
        if (persistWorkingSelection(host)) return true
        restorePendingSelection(previousSelection)
        return false
    }

    private fun persistWorkingSelection(host: Activity): Boolean {
        try {
            applyPendingSelection(host)
        } catch (error: Throwable) {
            emitSnackbar(
                UiText.StringResource(
                    R.string.main_mod_toggle_failed,
                    error.message ?: UiText.StringResource(R.string.feedback_unknown_error)
                )
            )
            return false
        }
        return true
    }

    private fun snapshotPendingSelection(): Set<String> {
        return LinkedHashSet(pendingEnabledOptionalModIds)
    }

    private fun restorePendingSelection(selection: Set<String>) {
        pendingEnabledOptionalModIds.clear()
        pendingEnabledOptionalModIds.addAll(selection)
        markOptionalModsWithPendingSelectionDirty()
    }

    private fun profileDisplayName(profile: ModLaunchProfile): UiText {
        return if (profile.id == DEFAULT_MOD_LAUNCH_PROFILE_ID) {
            UiText.StringResource(R.string.main_mod_launch_profile_default)
        } else {
            UiText.DynamicString(profile.name)
        }
    }

    private fun markOptionalModsWithPendingSelectionDirty() {
        optionalModsWithPendingSelectionDirty = true
    }

    private fun resolveModAssignmentKey(mod: ModItemUi): String? {
        val storage = mod.storagePath.trim()
        if (storage.isNotEmpty()) {
            return storage
        }
        return resolveStoredOptionalModId(mod)
    }

    private fun resolveAssignedFolderId(mod: ModItemUi): String? {
        val folderIds = modFolders.map { it.id }.toHashSet()
        return io.stamethyst.ui.main.resolveAssignedFolderId(
            mod = mod,
            folderAssignments = folderAssignments,
            validFolderIds = folderIds
        )
    }

    private fun clearAssignmentForMod(mod: ModItemUi) {
        io.stamethyst.ui.main.resolveAssignmentKeyCandidates(mod).forEach { candidate ->
            folderAssignments.remove(candidate)
        }
    }

    private fun removeStoredStateForDeletedMod(host: Activity, mod: ModItemUi) {
        clearAssignmentForMod(mod)
        associationStore.removeMod(host, mod)
        ModAliasStore.setAlias(host, mod.storagePath, "")
    }

    private fun buildFolderOrderTokens(): List<String> {
        return folderStateStore.buildFolderOrderTokens()
    }

    private fun applyFolderOrderTokens(tokens: List<String>) {
        folderStateStore.applyFolderOrderTokens(tokens)
    }

    private fun moveFolderToken(host: Activity, folderId: String, offset: Int) {
        val moved = folderStateStore.moveFolderToken(host, folderId, offset)
        if (moved) {
            hostCallbacks.republish(host)
        }
    }

    private fun findOptionalModByAnyId(id: String): ModItemUi? {
        val input = id.trim()
        if (input.isEmpty()) {
            return null
        }
        val normalized = normalizeModId(input)
        return resolveOptionalModsWithPendingSelection().firstOrNull { mod ->
            mod.storagePath == input ||
                normalizeModId(mod.modId) == normalized ||
                normalizeModId(mod.manifestModId) == normalized
        }
    }

    private fun buildNextFolderName(): String {
        val exists = modFolders.map { it.name }.toHashSet()
        var index = 1
        while (defaultFolderName(index) in exists) {
            index++
        }
        return defaultFolderName(index)
    }

    private fun moveModToFolderToken(
        host: Activity,
        mod: ModItemUi,
        targetFolderId: String?,
        emitUndoSnackbar: Boolean
    ) {
        if (!hostCallbacks.canEditMainScreenState() || !mod.canUseFolderOrganization()) {
            return
        }
        ensureFolderStateLoaded(host)
        val previousFolderId = resolveAssignedFolderId(mod)
        if (previousFolderId == targetFolderId) {
            if (targetFolderId == null) {
                setUnassignedCollapsed(host, false)
            } else {
                revealFolderToken(host, targetFolderId)
            }
            return
        }

        val targetFolderName = if (targetFolderId == null) {
            clearAssignmentForMod(mod)
            unassignedCollapsed = false
            unassignedFolderName
        } else {
            val targetFolder = modFolders.firstOrNull { it.id == targetFolderId } ?: return
            val key = resolveModAssignmentKey(mod) ?: return
            clearAssignmentForMod(mod)
            folderAssignments[key] = targetFolderId
            folderCollapsed[targetFolderId] = false
            targetFolder.name
        }

        persistFolderState(host)
        hostCallbacks.republish(host)
        if (emitUndoSnackbar) {
            emitModMovedSnackbar(
                host = host,
                mod = mod,
                folderName = targetFolderName,
                previousFolderId = previousFolderId
            )
        }
    }

    private fun emitModMovedSnackbar(
        host: Activity,
        mod: ModItemUi,
        folderName: String,
        previousFolderId: String?
    ) {
        val displayName = resolveModDisplayName(mod)
        emitSnackbar(
            message = UiText.DynamicString(
                host.getString(R.string.main_mod_moved_to_folder, displayName, folderName)
            ),
            duration = LauncherTransientNoticeDuration.SHORT,
            actionLabel = UiText.StringResource(R.string.common_action_undo),
            onAction = {
                moveModToFolderToken(
                    host = host,
                    mod = mod,
                    targetFolderId = previousFolderId,
                    emitUndoSnackbar = false
                )
            }
        )
    }

    private fun moveModsToFolderToken(
        host: Activity,
        mods: List<ModItemUi>,
        targetFolderId: String?
    ) {
        if (!hostCallbacks.canEditMainScreenState()) {
            return
        }
        val targets = mods
            .filter { mod -> mod.canUseFolderOrganization() && !mod.required }
            .distinctBy { mod -> mod.storagePath }
        if (targets.isEmpty()) {
            return
        }
        ensureFolderStateLoaded(host)
        val targetFolderName = if (targetFolderId == null) {
            unassignedCollapsed = false
            unassignedFolderName
        } else {
            val targetFolder = modFolders.firstOrNull { it.id == targetFolderId } ?: return
            folderCollapsed[targetFolderId] = false
            targetFolder.name
        }

        var movedCount = 0
        targets.forEach { mod ->
            val previousFolderId = resolveAssignedFolderId(mod)
            if (previousFolderId == targetFolderId) {
                return@forEach
            }
            clearAssignmentForMod(mod)
            if (targetFolderId != null) {
                val key = resolveModAssignmentKey(mod) ?: return@forEach
                folderAssignments[key] = targetFolderId
            }
            movedCount++
        }
        if (movedCount == 0) {
            if (targetFolderId == null) {
                setUnassignedCollapsed(host, false)
            } else {
                revealFolderToken(host, targetFolderId)
            }
            return
        }
        persistFolderState(host)
        emitSnackbar(host.getString(R.string.main_batch_moved_to_folder, movedCount, targetFolderName))
        hostCallbacks.republish(host)
    }

    private fun ensureUniqueFolderName(baseName: String, excludeFolderId: String? = null): String {
        val existingNames = modFolders
            .filterNot { it.id == excludeFolderId }
            .map { it.name }
            .toHashSet()
        if (!existingNames.contains(baseName)) {
            return baseName
        }
        var index = 2
        var candidate = "$baseName($index)"
        while (existingNames.contains(candidate)) {
            index++
            candidate = "$baseName($index)"
        }
        return candidate
    }

    private fun resolveModDisplayName(mod: ModItemUi): String {
        return io.stamethyst.ui.main.resolveModDisplayName(mod)
    }

    private fun resolveModFileName(storagePath: String): String {
        val normalized = storagePath.trim()
        if (normalized.isEmpty()) {
            return ""
        }
        return File(normalized).name.trim()
    }

    private fun defaultFolderName(index: Int): String {
        return if (Locale.getDefault().language.startsWith("zh")) {
            "文件夹$index"
        } else {
            "Folder $index"
        }
    }

    private fun ensureFolderStateLoaded(host: Activity) {
        folderStateStore.ensureLoaded(host)
    }

    private fun persistFolderState(host: Activity) {
        folderStateStore.persist(host)
    }

    private fun sanitizeFolderAssignments(optionalMods: List<ModItemUi>) {
        folderStateStore.sanitize(optionalMods)
    }

    private fun emitSnackbar(
        message: String,
        duration: LauncherTransientNoticeDuration = LauncherTransientNoticeDuration.SHORT
    ) {
        emitSnackbar(UiText.DynamicString(message), duration)
    }

    private fun emitSnackbar(
        message: UiText,
        duration: LauncherTransientNoticeDuration = LauncherTransientNoticeDuration.SHORT
    ) {
        emitSnackbar(message, duration, actionLabel = null, onAction = null)
    }

    private fun emitSnackbar(
        message: UiText,
        duration: LauncherTransientNoticeDuration = LauncherTransientNoticeDuration.SHORT,
        actionLabel: UiText? = null,
        onAction: (() -> Unit)? = null
    ) {
        hostCallbacks.emitEffect(
            MainScreenViewModel.Effect.ShowSnackbar(
                message = message,
                duration = duration,
                actionLabel = actionLabel,
                onAction = onAction
            )
        )
    }

    private fun emitDialog(title: String, message: String) {
        emitDialog(UiText.DynamicString(title), UiText.DynamicString(message))
    }

    private fun emitDialog(title: UiText, message: UiText) {
        hostCallbacks.emitEffect(MainScreenViewModel.Effect.ShowDialog(title, message))
    }

    private fun showToast(message: String, duration: Int) {
        emitSnackbar(
            message = message,
            duration = if (duration == Toast.LENGTH_SHORT) {
                LauncherTransientNoticeDuration.SHORT
            } else {
                LauncherTransientNoticeDuration.LONG
            }
        )
    }

    private fun setBusyText(
        busy: Boolean,
        message: String?,
        operation: UiBusyOperation = UiBusyOperation.OTHER_BUSY,
        progressPercent: Int? = null
    ) {
        setBusy(busy, message?.let(UiText::DynamicString), operation, progressPercent)
    }

    private fun setBusy(
        busy: Boolean,
        message: UiText?,
        operation: UiBusyOperation = UiBusyOperation.OTHER_BUSY,
        progressPercent: Int? = null
    ) {
        hostCallbacks.setBusy(busy, message, operation, progressPercent)
    }
}

internal fun normalizeWorkshopMatchPath(
    rawPath: String,
    normalizeLegacyPath: (String?) -> String?,
): String? {
    val cleaned = rawPath.trim().replace('\\', '/')
    if (cleaned.isEmpty()) return null
    return normalizeLegacyPath(cleaned)?.trim()?.replace('\\', '/') ?: cleaned
}

package io.stamethyst.ui.main

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.IntSize
import io.stamethyst.model.ModItemUi
import io.stamethyst.model.WorkshopModState

internal data class ModDragOverlayAnchor(
    val pointerWindow: Offset,
    val pointerOffsetInsideCard: Offset,
    val visualOffsetFromPointer: Offset,
    val cardSizePx: IntSize
) {
    fun overlayTopLeftInWindow(): Offset {
        return pointerWindow - pointerOffsetInsideCard + visualOffsetFromPointer
    }
}

internal data class ModDragSession(
    val mod: ModItemUi,
    val sourceFolderTokenId: String,
    val hoveredFolderTokenId: String? = null,
    val overlayAnchor: ModDragOverlayAnchor,
    val isExpanded: Boolean
) {
    fun updatePointer(pointerWindow: Offset): ModDragSession {
        return copy(overlayAnchor = overlayAnchor.copy(pointerWindow = pointerWindow))
    }
}

internal data class ModDragInteractionState(
    val session: ModDragSession? = null,
    val activePointerIdValue: Long? = null,
    val collapseFoldersDuringDrag: Boolean = false
) {
    val isActive: Boolean
        get() = session != null
}

internal data class DragScrollAnchor(
    val firstVisibleItemKey: String?,
    val firstVisibleItemIndex: Int,
    val firstVisibleItemScrollOffset: Int,
    val visibleRows: List<DragScrollRowAnchor> = emptyList()
)

internal data class DragScrollRowAnchor(val key: String, val scrollOffset: Int)

internal fun captureDragScrollAnchor(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    visibleItems: List<LazyListItemInfo>
): DragScrollAnchor = DragScrollAnchor(
    // Items inside content padding can precede the state's first visible item.
    // Never combine their key with another item's scroll offset.
    firstVisibleItemKey = visibleItems.firstOrNull { it.index == firstVisibleItemIndex }?.key as? String,
    firstVisibleItemIndex = firstVisibleItemIndex,
    firstVisibleItemScrollOffset = firstVisibleItemScrollOffset,
    visibleRows = visibleItems.filter { it.index >= firstVisibleItemIndex }.mapNotNull { item ->
        val key = item.key as? String ?: return@mapNotNull null
        if (key == MOD_DRAG_PLACEHOLDER_KEY) null else DragScrollRowAnchor(key, -item.offset)
    }
)

internal fun DragScrollAnchor.resolvePosition(itemKeys: List<String>): Pair<Int, Int> {
    // A placeholder (or a temporarily expanded folder) can disappear on release.
    // Use the next surviving row at its own pixel offset, not the old row index.
    for (row in visibleRows) {
        val index = itemKeys.indexOf(row.key)
        if (index >= 0) return index to row.scrollOffset
    }
    val index = firstVisibleItemKey?.let { itemKeys.indexOf(it).takeIf { index -> index >= 0 } }
        ?: firstVisibleItemIndex.coerceIn(0, (itemKeys.size - 1).coerceAtLeast(0))
    return index to firstVisibleItemScrollOffset
}

internal class ModFolderSectionInteractionState(
    val listState: LazyListState,
    initialFolderOrder: List<String>
) {
    var filterText by mutableStateOf("")
    var folderPreviewOrder by mutableStateOf(initialFolderOrder)

    var modDragState by mutableStateOf(ModDragInteractionState())
    var modDragPreview by mutableStateOf<Map<String, List<String>>?>(null)
    var movingModPaths by mutableStateOf<List<String>>(emptyList())
    var dragExpandedFolderTokens by mutableStateOf<Set<String>>(emptySet())
    var activeDragFolderId by mutableStateOf<String?>(null)
    var activeDragScrollAnchor by mutableStateOf<DragScrollAnchor?>(null)
    var pendingDragScrollRestore by mutableStateOf<DragScrollAnchor?>(null)
    val expandedCards = mutableStateMapOf<String, Boolean>()
    var listViewportInWindow by mutableStateOf<Rect?>(null)
    var sectionTopLeftInWindow by mutableStateOf(Offset.Zero)

    val isModDragActive: Boolean
        get() = modDragState.isActive

    fun rememberDragScrollAnchor() {
        activeDragScrollAnchor = captureDragScrollAnchor(
            firstVisibleItemIndex = listState.firstVisibleItemIndex,
            firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
            visibleItems = listState.layoutInfo.visibleItemsInfo
        )
        pendingDragScrollRestore = null
    }

    fun scheduleDragScrollRestore() {
        pendingDragScrollRestore = activeDragScrollAnchor
        activeDragScrollAnchor = null
    }
}

@Composable
internal fun rememberModFolderSectionInteractionState(
    folderTargetIds: List<String>
): ModFolderSectionInteractionState {
    val listState = rememberLazyListState()
    val state = remember(listState) {
        ModFolderSectionInteractionState(
            listState = listState,
            initialFolderOrder = folderTargetIds
        )
    }
    LaunchedEffect(folderTargetIds) {
        state.folderPreviewOrder = folderTargetIds
    }
    return state
}

internal fun buildFolderTargetIds(
    folders: List<MainScreenViewModel.ModFolder>,
    unassignedFolderOrder: Int
): List<String> {
    val insertUnassignedAt = unassignedFolderOrder.coerceIn(0, folders.size)
    return buildList {
        folders.forEachIndexed { index, folder ->
            if (index == insertUnassignedAt) {
                add(UNASSIGNED_FOLDER_ID)
            }
            add(folder.id)
        }
        if (insertUnassignedAt == folders.size) {
            add(UNASSIGNED_FOLDER_ID)
        }
    }
}

internal fun buildFolderUiModels(
    displayFolderTargetIds: List<String>,
    foldersById: Map<String, MainScreenViewModel.ModFolder>,
    modsByFolderId: Map<String?, List<ModItemUi>>,
    folderCollapsed: Map<String, Boolean>,
    unassignedCollapsed: Boolean,
    unassignedFolderName: String
): List<FolderUiModel> {
    return displayFolderTargetIds.mapNotNull { folderTokenId ->
        val isUnassigned = folderTokenId == UNASSIGNED_FOLDER_ID
        val folder = if (isUnassigned) null else foldersById[folderTokenId] ?: return@mapNotNull null
        val modsInFolder = if (isUnassigned) {
            modsByFolderId[null].orEmpty()
        } else {
            modsByFolderId[folderTokenId].orEmpty()
        }
        val isCollapsed = if (isUnassigned) {
            unassignedCollapsed
        } else {
            folderCollapsed[folderTokenId] == true
        }
        val selectableCount = modsInFolder.count { it.canUseFolderSelection() }
        val selectedCount = modsInFolder.count { it.canUseFolderSelection() && it.enabled }
        val toggleState = when {
            selectableCount == 0 -> ToggleableState.Off
            selectedCount == 0 -> ToggleableState.Off
            selectedCount == selectableCount -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
        FolderUiModel(
            key = "folder:$folderTokenId",
            folderTokenId = folderTokenId,
            folderName = if (isUnassigned) unassignedFolderName else folder?.name.orEmpty(),
            mods = modsInFolder,
            isCollapsed = isCollapsed,
            isUnassigned = isUnassigned,
            selectedCount = selectedCount,
            selectableCount = selectableCount,
            toggleState = toggleState
        )
    }
}

internal fun ModItemUi.canUseFolderSelection(): Boolean =
    installed

internal fun ModItemUi.canUseFolderOrganization(): Boolean =
    installed ||
        workshop?.state == WorkshopModState.ContentPackageInstalled ||
        workshop?.state == WorkshopModState.UpdateAvailable

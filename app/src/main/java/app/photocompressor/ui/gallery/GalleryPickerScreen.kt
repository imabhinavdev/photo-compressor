package app.photocompressor.ui.gallery

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateSet
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.photocompressor.R
import app.photocompressor.ui.components.UriThumbnail
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Full-screen in-app photo gallery with no selection limit. Tap a photo to select it, long-press and drag to select
 * a range, or select a whole album at once.
 *
 * @param sessionToken changes each time the gallery is opened; keeps the selection across rotation.
 * @param alreadyAdded gallery ids already in the batch; they start selected, and unselecting them removes them.
 * @param onDone receives photos to add and photos to remove from the batch.
 * @param onRequestAccess asks for (more) photo access, e.g. "Allow all" after partial access on Android 14+.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryPickerScreen(
    sessionToken: String,
    alreadyAdded: Set<Long>,
    accessVersion: Int,
    onDone: (added: List<Uri>, removed: List<Uri>) -> Unit,
    onCancel: () -> Unit,
    onRequestAccess: () -> Unit,
) {
    val vm: GalleryViewModel = viewModel()
    LaunchedEffect(sessionToken) { vm.startSession(sessionToken, alreadyAdded) }
    // Re-query after the user changes which photos the app may see.
    LaunchedEffect(accessVersion) { if (accessVersion > 0) vm.reload() }
    BackHandler(onBack = onCancel)

    val content = (vm.load as? GalleryViewModel.Load.Loaded)?.content
    val visible = remember(content, vm.album) { content?.let(vm::visiblePhotos).orEmpty() }
    val selectedCount = vm.selected.size
    val addedCount = content?.photos?.count { it.id in vm.selected && it.id !in vm.initiallySelected } ?: 0
    val removedCount = vm.initiallySelected.count { it !in vm.selected }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (selectedCount == 0) {
                            stringResource(R.string.gallery_title)
                        } else {
                            pluralStringResource(R.plurals.gallery_selected_count, selectedCount, selectedCount)
                        },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.flows_cancel))
                    }
                },
                actions = {
                    if (visible.isNotEmpty()) {
                        val allSelected = visible.all { it.id in vm.selected }
                        TextButton(onClick = { vm.toggleAll(visible) }) {
                            Text(stringResource(if (allSelected) R.string.gallery_deselect_all else R.string.gallery_select_all))
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = {
                        val photos = content?.photos.orEmpty()
                        val added = photos.filter { it.id in vm.selected && it.id !in vm.initiallySelected }.map { it.uri }
                        val removed = vm.initiallySelected.filter { it !in vm.selected }.map(::galleryUri)
                        onDone(added, removed)
                    },
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                ) {
                    Text(
                        if (addedCount > 0 && removedCount == 0) {
                            pluralStringResource(R.plurals.gallery_add_count, addedCount, addedCount)
                        } else {
                            stringResource(R.string.flows_done)
                        },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (vm.access == GalleryAccess.PARTIAL) PartialAccessNotice(onRequestAccess)
            when (val load = vm.load) {
                GalleryViewModel.Load.Loading -> CenteredBox { CircularProgressIndicator() }
                GalleryViewModel.Load.Failed -> CenteredBox { Message(stringResource(R.string.gallery_error)) }
                is GalleryViewModel.Load.Loaded -> if (load.content.photos.isEmpty()) {
                    CenteredBox { Message(stringResource(R.string.gallery_empty)) }
                } else {
                    AlbumChips(load.content.albums, vm.album, onSelect = { vm.album = it })
                    Text(
                        stringResource(R.string.gallery_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    PhotoGrid(visible, vm.selected, onToggle = vm::toggle)
                }
            }
        }
    }
}

@Composable
private fun PartialAccessNotice(onRequestAccess: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.gallery_partial_access),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRequestAccess) { Text(stringResource(R.string.gallery_manage_access)) }
        }
    }
}

@Composable
private fun AlbumChips(albums: List<GalleryAlbum>, current: Long?, onSelect: (Long?) -> Unit) {
    val allPhotos = stringResource(R.string.gallery_all_photos)
    val unnamed = stringResource(R.string.gallery_unnamed_album)
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(albums, key = { it.bucketId ?: Long.MIN_VALUE }) { album ->
            val name = if (album.bucketId == null) allPhotos else album.name ?: unnamed
            FilterChip(
                selected = album.bucketId == current,
                onClick = { onSelect(album.bucketId) },
                label = { Text("$name · ${album.count}", maxLines = 1) },
            )
        }
    }
}

@Composable
private fun PhotoGrid(photos: List<GalleryPhoto>, selected: SnapshotStateSet<Long>, onToggle: (Long) -> Unit) {
    val gridState = rememberLazyGridState()
    val dragSelect = remember(gridState) { DragSelectState(gridState) }
    val haptics = LocalHapticFeedback.current
    val edgePx = with(LocalDensity.current) { 64.dp.toPx() }
    val currentPhotos by rememberUpdatedState(photos)
    val currentToggle by rememberUpdatedState(onToggle)

    // Scroll while a drag-select is held near the top or bottom edge, extending the selection as items pass by.
    LaunchedEffect(dragSelect.autoScrollSpeed) {
        val speed = dragSelect.autoScrollSpeed
        if (speed == 0f) return@LaunchedEffect
        while (isActive) {
            gridState.scrollBy(speed)
            dragSelect.update(currentPhotos, selected)
            delay(10)
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(96.dp),
        state = gridState,
        userScrollEnabled = !dragSelect.active,
        contentPadding = PaddingValues(start = 2.dp, end = 2.dp, top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .fillMaxSize()
            // Taps are handled here rather than per item so a long-press-and-release never also toggles the item.
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    gridState.itemIndexAt(offset)?.let { index -> currentPhotos.getOrNull(index)?.let { currentToggle(it.id) } }
                }
            }
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset ->
                        if (dragSelect.start(offset, currentPhotos, selected)) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onDragEnd = dragSelect::end,
                    onDragCancel = dragSelect::end,
                    onDrag = { change, _ ->
                        dragSelect.pointer = change.position
                        val y = change.position.y
                        dragSelect.autoScrollSpeed = when {
                            y > size.height - edgePx -> (y - (size.height - edgePx)) / 3f
                            y < edgePx -> -(edgePx - y) / 3f
                            else -> 0f
                        }
                        dragSelect.update(currentPhotos, selected)
                    },
                )
            },
    ) {
        items(photos, key = { it.id }, contentType = { "photo" }) { photo ->
            PhotoCell(photo, isSelected = photo.id in selected, onToggle = { onToggle(photo.id) })
        }
    }
}

@Composable
private fun PhotoCell(photo: GalleryPhoto, isSelected: Boolean, onToggle: () -> Unit) {
    val inset by animateDpAsState(if (isSelected) 10.dp else 0.dp, label = "inset")
    val corner by animateDpAsState(if (isSelected) 12.dp else 0.dp, label = "corner")
    val description = stringResource(R.string.gallery_photo)
    Box(
        Modifier
            .aspectRatio(1f)
            .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .semantics {
                role = Role.Checkbox
                selected = isSelected
                onClick { onToggle(); true }
            },
    ) {
        UriThumbnail(
            uri = photo.uri,
            contentDescription = description,
            modifier = Modifier
                .fillMaxSize()
                .padding(inset)
                .clip(RoundedCornerShape(corner)),
        )
        if (isSelected) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(4.dp)
                    .size(24.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape),
            )
        } else {
            Box(
                Modifier
                    .padding(6.dp)
                    .size(20.dp)
                    .border(2.dp, Color.White.copy(alpha = 0.9f), CircleShape)
                    .background(Color.Black.copy(alpha = 0.15f), CircleShape),
            )
        }
    }
}

@Composable
private fun CenteredBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Message(text: String) {
    Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun LazyGridState.itemIndexAt(offset: Offset): Int? {
    val point = IntOffset(offset.x.toInt(), offset.y.toInt())
    return layoutInfo.visibleItemsInfo.firstOrNull { IntRect(it.offset, IntSize(it.size.width, it.size.height)).contains(point) }
        ?.index
}

/**
 * Long-press-and-drag range selection. Items between the anchor and the item under the finger take the anchor's new
 * state (select or unselect); items that leave the range go back to how they were when the drag started.
 */
private class DragSelectState(private val gridState: LazyGridState) {
    var active by mutableStateOf(false)
        private set
    var autoScrollSpeed by mutableFloatStateOf(0f)
    var pointer: Offset = Offset.Zero

    private var anchor = -1
    private var current = -1
    private var selecting = true
    private var before: Set<Long> = emptySet()

    fun start(offset: Offset, photos: List<GalleryPhoto>, selected: SnapshotStateSet<Long>): Boolean {
        val index = gridState.itemIndexAt(offset) ?: return false
        val photo = photos.getOrNull(index) ?: return false
        anchor = index
        current = index
        pointer = offset
        before = selected.toSet()
        selecting = photo.id !in selected
        if (selecting) selected.add(photo.id) else selected.remove(photo.id)
        active = true
        return true
    }

    fun update(photos: List<GalleryPhoto>, selected: SnapshotStateSet<Long>) {
        if (!active) return
        val index = gridState.itemIndexAt(pointer) ?: return
        if (index == current || index !in photos.indices) return
        val old = minOf(anchor, current)..maxOf(anchor, current)
        val new = minOf(anchor, index)..maxOf(anchor, index)
        for (i in old) {
            if (i !in new) {
                val id = photos[i].id
                if (id in before) selected.add(id) else selected.remove(id)
            }
        }
        for (i in new) {
            val id = photos[i].id
            if (selecting) selected.add(id) else selected.remove(id)
        }
        current = index
    }

    fun end() {
        active = false
        autoScrollSpeed = 0f
        anchor = -1
        current = -1
        before = emptySet()
    }
}

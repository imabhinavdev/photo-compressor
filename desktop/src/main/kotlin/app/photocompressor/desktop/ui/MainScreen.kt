package app.photocompressor.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.photocompressor.desktop.AppState
import app.photocompressor.desktop.Entry
import app.photocompressor.desktop.Phase
import app.photocompressor.desktop.Status
import app.photocompressor.desktop.engine.Tools
import app.photocompressor.ui.theme.AppTypography
import app.photocompressor.ui.theme.DarkColors
import app.photocompressor.ui.theme.LightColors
import java.awt.Frame
import java.awt.datatransfer.DataFlavor
import java.io.File

@Composable
fun AppTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = AppTypography, content = content)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MainScreen(state: AppState, window: Frame?) {
    var dragging by remember { mutableStateOf(false) }
    val drop = remember(state) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { dragging = true }
            override fun onExited(event: DragAndDropEvent) { dragging = false }
            override fun onEnded(event: DragAndDropEvent) { dragging = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dragging = false
                val files = runCatching { event.awtTransferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*> }.getOrNull()
                    ?.filterIsInstance<File>().orEmpty()
                if (files.isNotEmpty()) state.add(files)
                return files.isNotEmpty()
            }
        }
    }
    val chooseFiles = { window?.let { Dialogs.chooseFiles(it) }?.takeIf { it.isNotEmpty() }?.let(state::add); Unit }
    val chooseFolder = { window?.let { Dialogs.chooseFolder(it) }?.let { state.add(listOf(it)) }; Unit }

    Surface(
        Modifier.fillMaxSize().dragAndDropTarget(
            shouldStartDragAndDrop = { state.phase != Phase.RUNNING && it.awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) },
            target = drop,
        ),
        color = MaterialTheme.colorScheme.background,
    ) {
        if (state.entries.isEmpty()) {
            EmptyScreen(dragging, state.notice, chooseFiles, chooseFolder)
        } else {
            Column(Modifier.fillMaxSize()) {
                Header(state, chooseFiles, chooseFolder)
                state.notice?.let {
                    Text(it, Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val dropColor = if (dragging) MaterialTheme.colorScheme.primary else Color.Transparent
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp).border(2.dp, dropColor, RoundedCornerShape(16.dp))) {
                    FileList(state)
                }
                Footer(state, window)
            }
        }
    }
}

@Composable
private fun EmptyScreen(dragging: Boolean, notice: String?, chooseFiles: () -> Unit, chooseFolder: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().padding(24.dp)) {
        Column(
            Modifier.fillMaxSize()
                .clip(RoundedCornerShape(24.dp))
                .background(if (dragging) colors.primaryContainer else colors.surfaceContainerLow)
                .border(BorderStroke(if (dragging) 3.dp else 1.dp, if (dragging) colors.primary else colors.outlineVariant), RoundedCornerShape(24.dp))
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Outlined.FileDownload, null, Modifier.size(56.dp), tint = colors.primary)
            Spacer(Modifier.height(20.dp))
            Text(if (dragging) "Drop them here" else "Drop photos and videos here", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(
                "They get much smaller and still look the same. Everything happens on this computer.",
                style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(chooseFiles) { Text("Choose files") }
                OutlinedButton(chooseFolder) { Text("Choose a folder") }
            }
            if (notice != null) {
                Spacer(Modifier.height(20.dp))
                Text(notice, style = MaterialTheme.typography.bodyMedium, color = colors.error)
            }
        }
        Credit(Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp))
    }
}

@Composable
private fun Credit(modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val link = TextLinkStyles(SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline))
    Text(
        buildAnnotatedString {
            append("Designed and developed by ")
            withLink(LinkAnnotation.Url("https://imabhinav.dev/", link)) { append("Abhinav Singh") }
        },
        modifier, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
    )
}

@Composable
private fun Header(state: AppState, chooseFiles: () -> Unit, chooseFolder: () -> Unit) {
    val videos = state.entries.count { it.isVideo }
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(countText(state.entries.size - videos, videos), style = MaterialTheme.typography.headlineSmall)
            Text(
                "${bytesText(state.entries.sumOf { it.bytes })} in total",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.phase == Phase.CHOOSING) {
            IconButton(chooseFolder) { Icon(Icons.Outlined.CreateNewFolder, "Add a folder") }
            FilledTonalButton(chooseFiles) { Text("Add files") }
            TextButton(state::reset) { Text("Clear") }
        }
    }
}

@Composable
private fun FileList(state: AppState) {
    val list = rememberLazyListState()
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(end = 10.dp)) {
        items(state.entries, key = { it.id }) { entry -> FileRow(entry, state.phase == Phase.CHOOSING) { state.remove(entry.id) } }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
        VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.fillMaxHeight())
    }
}

@Composable
private fun FileRow(entry: Entry, canRemove: Boolean, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            val image = entry.thumbnail
            if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(if (entry.isVideo) Icons.Outlined.Movie else Icons.Outlined.Image, null, tint = colors.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Text(entry.file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            val length = if (entry.durationMs > 0) " · ${durationText(entry.durationMs)}" else ""
            when (entry.status) {
                Status.DONE -> Text("${bytesText(entry.bytes)} → ${bytesText(entry.savedBytes)}$length", style = MaterialTheme.typography.bodyMedium)
                else -> Text(bytesText(entry.bytes) + length, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            if (entry.status == Status.WORKING && entry.isVideo) {
                LinearProgressIndicator(progress = { entry.progress }, Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            if (!entry.message.isNullOrEmpty()) {
                Text(
                    entry.message, style = MaterialTheme.typography.bodySmall,
                    color = if (entry.status == Status.FAILED) colors.error else colors.onSurfaceVariant,
                )
            }
        }
        when (entry.status) {
            Status.READY -> if (canRemove) IconButton(onRemove) { Icon(Icons.Outlined.Close, "Remove ${entry.file.name}") } else Text("Waiting", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Status.WORKING -> Text(if (entry.isVideo) "${(entry.progress * 100).toInt()}%" else "Working…", style = MaterialTheme.typography.titleSmall, color = colors.primary)
            Status.DONE -> {
                Text("${savedPercent(entry.bytes, entry.savedBytes)}% smaller", style = MaterialTheme.typography.titleSmall, color = colors.primary)
                entry.saved?.let { file -> IconButton({ Dialogs.show(file) }) { Icon(Icons.Outlined.FolderOpen, "Show ${file.name} in its folder") } }
            }
            Status.SKIPPED -> Text("Unchanged", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Status.FAILED -> Text("Failed", style = MaterialTheme.typography.titleSmall, color = colors.error)
        }
    }
}

@Composable
private fun Footer(state: AppState, window: Frame?) {
    Card(
        Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (state.phase) {
                Phase.CHOOSING -> Choosing(state, window)
                Phase.RUNNING -> Running(state)
                Phase.FINISHED -> Finished(state)
            }
        }
    }
}

@Composable
private fun Choosing(state: AppState, window: Frame?) {
    var open by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val videos = state.entries.count { it.isVideo }
    val count = countText(state.entries.size - videos, videos)
    AnimatedVisibility(open) { AdvancedSettings(state, window) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(settingsTitle(state), style = MaterialTheme.typography.titleMedium)
            Text(savePlace(state), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        TextButton({ open = !open }) { Text(if (open) "Hide settings" else "Advanced settings") }
        Button({ if (state.replaceOriginals) confirming = true else state.start() }) { Text("Compress $count") }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Replace the originals?") },
            text = { Text("Each smaller file takes the place of its original, and the original goes to the ${Tools.trash}. You can get it back from there until you empty it.", Modifier.widthIn(max = 420.dp)) },
            confirmButton = { TextButton({ confirming = false; state.start() }) { Text("Replace $count") } },
            dismissButton = { TextButton({ confirming = false }) { Text("Keep originals") } },
        )
    }
}

@Composable
private fun Running(state: AppState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${state.finishedCount} of ${state.entries.size} done", style = MaterialTheme.typography.titleMedium)
            val working = state.entries.any { it.isVideo && it.status == Status.WORKING }
            val left = state.videoTimeLeftMs
            Text(
                when {
                    !state.hasVideos -> "Compressing your photos…"
                    !working && left == null -> "Photos first, then the videos."
                    left == null -> "Working out the total time left…"
                    else -> "Total time left: ${timeText(left)}"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        OutlinedButton(state::cancel) { Text("Stop") }
    }
    LinearProgressIndicator(progress = { state.overall }, Modifier.fillMaxWidth())
}

@Composable
private fun Finished(state: AppState) {
    val done = state.entries.filter { it.status == Status.DONE }
    val before = done.sumOf { it.bytes }
    val after = done.sumOf { it.savedBytes }
    val failed = state.entries.count { it.status == Status.FAILED }
    val unchanged = state.entries.count { it.status == Status.SKIPPED }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    done.isNotEmpty() -> "${bytesText(before)} → ${bytesText(after)}, ${savedPercent(before, after)}% smaller"
                    state.stopped -> "Stopped"
                    else -> "Nothing to make smaller"
                },
                style = MaterialTheme.typography.titleLarge,
            )
            val parts = buildList {
                if (state.stopped && done.isNotEmpty()) add("Stopped early")
                add("${done.size} compressed")
                if (unchanged > 0) add("$unchanged unchanged")
                if (failed > 0) add("$failed failed")
            }
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        done.firstOrNull()?.saved?.let { first -> OutlinedButton({ Dialogs.show(first) }) { Text("Show files") } }
        Button(state::reset) { Text("Compress more") }
    }
}

package app.photocompressor.ui.batch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.ui.components.Fmt
import app.photocompressor.ui.components.UriThumbnail

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchAddActions(onAddPhotos: () -> Unit, onBrowseFiles: () -> Unit, onAddFolder: () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledTonalButton(onClick = onAddPhotos) {
            Icon(Icons.Outlined.AddPhotoAlternate, null, Modifier.size(ButtonDefaults.IconSize))
            Text(stringResource(R.string.flows_batch_add_photos), Modifier.padding(start = 8.dp))
        }
        OutlinedButton(onClick = onBrowseFiles) {
            Icon(Icons.Outlined.FolderOpen, null, Modifier.size(ButtonDefaults.IconSize))
            Text(stringResource(R.string.flows_browse_files), Modifier.padding(start = 8.dp))
        }
        OutlinedButton(onClick = onAddFolder) {
            Icon(Icons.Outlined.CreateNewFolder, null, Modifier.size(ButtonDefaults.IconSize))
            Text(stringResource(R.string.flows_batch_add_folder), Modifier.padding(start = 8.dp))
        }
    }
}

/** Count + known total size, resolve progress and "Clear all". Reads only aggregates, never the list. */
@Composable
internal fun BatchSelectionHeader(
    totals: BatchTotals,
    resolvingDone: Int,
    resolvingTotal: Int,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    pluralStringResource(R.plurals.flows_batch_photo_count, totals.photoCount, totals.photoCount),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                val size = Fmt.bytes(totals.knownBytes)
                val sizeText = when {
                    totals.folderCount > 0 -> pluralStringResource(
                        R.plurals.flows_batch_size_plus_folders, totals.folderCount, size, totals.folderCount,
                    )
                    totals.unknownSizeCount > 0 && totals.knownBytes > 0 ->
                        stringResource(R.string.flows_batch_size_at_least, size)
                    totals.unknownSizeCount > 0 -> stringResource(R.string.flows_batch_size_unknown)
                    else -> stringResource(R.string.flows_batch_size_total, size)
                }
                Text(sizeText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!totals.isEmpty) {
                TextButton(onClick = onClearAll) { Text(stringResource(R.string.flows_batch_clear_all)) }
            }
        }
        if (resolvingTotal > 0 && resolvingDone < resolvingTotal) {
            Text(
                stringResource(R.string.flows_batch_resolving, resolvingDone, resolvingTotal),
                style = MaterialTheme.typography.bodySmall,
            )
            LinearProgressIndicator(
                progress = { resolvingDone.toFloat() / resolvingTotal.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun BatchPhotoRow(entry: BatchEntry.Photo, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        UriThumbnail(
            uri = entry.uri,
            contentDescription = null,
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
            targetSizePx = 160,
        )
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = when {
                !entry.resolved -> stringResource(R.string.flows_loading)
                entry.sizeBytes != null -> Fmt.bytes(entry.sizeBytes)
                else -> stringResource(R.string.flows_size_unknown)
            }
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.flows_batch_remove_item, entry.name))
        }
    }
}

@Composable
internal fun BatchFolderRow(
    entry: BatchEntry.Folder,
    onIncludeSubfoldersChange: (Boolean) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Column(Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.flows_batch_folder_row_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.flows_batch_remove_item, entry.name))
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = entry.includeSubfolders, role = Role.Switch, onValueChange = onIncludeSubfoldersChange)
                .padding(start = 68.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.flows_batch_include_subfolders), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = entry.includeSubfolders, onCheckedChange = null)
        }
    }
}

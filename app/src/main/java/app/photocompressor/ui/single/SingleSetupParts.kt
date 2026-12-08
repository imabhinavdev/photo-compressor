package app.photocompressor.ui.single

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.SelectedSource
import app.photocompressor.ui.components.Fmt
import app.photocompressor.ui.components.UriThumbnail

@Composable
internal fun EmptySelection(onChoosePhoto: () -> Unit, onBrowseFiles: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Outlined.Image,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.flows_single_empty_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.flows_single_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onChoosePhoto, modifier = Modifier.widthIn(min = 220.dp)) {
            Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.flows_choose_photo))
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onBrowseFiles, modifier = Modifier.widthIn(min = 220.dp)) {
            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.flows_browse_files))
        }
    }
}

/** Thumbnail + name, size, dimensions and format of the chosen photo, with buttons to pick another one. */
@Composable
internal fun SelectedPhotoCard(
    source: SelectedSource.Image?,
    details: PhotoDetails?,
    onChoosePhoto: () -> Unit,
    onBrowseFiles: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                UriThumbnail(
                    uri = source?.let { Uri.parse(it.uri) },
                    contentDescription = source?.displayName,
                    modifier = Modifier.size(96.dp).clip(RoundedCornerShape(12.dp)),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        source?.displayName ?: stringResource(R.string.flows_loading),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    PhotoFacts(source, details)
                }
            }
            when (details) {
                is PhotoDetails.Unsupported -> Text(
                    details.message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                PhotoDetails.Unreadable -> Text(
                    stringResource(R.string.flows_single_unreadable),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> Unit
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onChoosePhoto) { Text(stringResource(R.string.flows_single_change_photo)) }
                OutlinedButton(onClick = onBrowseFiles) { Text(stringResource(R.string.flows_browse_files)) }
            }
        }
    }
}

@Composable
private fun PhotoFacts(source: SelectedSource.Image?, details: PhotoDetails?) {
    val style = MaterialTheme.typography.bodyMedium
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when (details) {
        is PhotoDetails.Ready -> {
            val info = details.info
            Text(stringResource(R.string.flows_fact_size, Fmt.bytes(info.sizeBytes)), style = style, color = muted)
            Text(stringResource(R.string.flows_fact_dimensions, Fmt.dimensions(info.width, info.height)), style = style, color = muted)
            Text(stringResource(R.string.flows_fact_format, info.format.displayName), style = style, color = muted)
        }
        PhotoDetails.Loading, null -> {
            source?.sizeBytes?.let {
                Text(stringResource(R.string.flows_fact_size, Fmt.bytes(it)), style = style, color = muted)
            }
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
        }
        else -> source?.sizeBytes?.let {
            Text(stringResource(R.string.flows_fact_size, Fmt.bytes(it)), style = style, color = muted)
        }
    }
}

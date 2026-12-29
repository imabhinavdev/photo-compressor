package app.photocompressor.ui.components

import app.photocompressor.LocalIsVideo
import app.photocompressor.mediaString
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.SaveDestination
import app.photocompressor.model.SaveMode
import app.photocompressor.model.SaveSettings

/** The save choices as one advanced option. */
@Composable
internal fun saveOption(save: SaveSettings, isBatch: Boolean, onChange: (SaveSettings) -> Unit): SetupOption = SetupOption(
    key = "save",
    title = mediaString(R.string.shell_save_title),
    value = mediaString(if (save.mode == SaveMode.COPY) R.string.shell_save_copy else R.string.shell_save_replace),
) { SaveSection(save, onChange, isBatch) }

/** Where the results go and what happens to the originals, in one line. */
@Composable
internal fun saveSummary(save: SaveSettings): SummaryLine = when (save.mode) {
    SaveMode.REPLACE -> SummaryLine(mediaString(R.string.shell_summary_save_replace), warning = true)
    SaveMode.COPY -> {
        val folder = save.destination as? SaveDestination.Folder
        val album = if (LocalIsVideo.current) SaveDestination.VIDEO_ALBUM_NAME else SaveDestination.ALBUM_NAME
        SummaryLine(mediaString(R.string.shell_summary_save_copy, folder?.displayName ?: album))
    }
}

/** Save mode (copies by default, replacement as an explained opt-in) and destination. */
@Composable
internal fun SaveSection(save: SaveSettings, onChange: (SaveSettings) -> Unit, isBatch: Boolean) {
    RadioGroup {
        RadioOptionRow(
            title = mediaString(R.string.shell_save_copy),
            description = mediaString(R.string.shell_save_copy_desc),
            selected = save.mode == SaveMode.COPY,
            onClick = { onChange(save.copy(mode = SaveMode.COPY)) },
        )
        RadioOptionRow(
            title = mediaString(R.string.shell_save_replace),
            description = mediaString(
                if (isBatch) R.string.shell_save_replace_desc_batch else R.string.shell_save_replace_desc_single,
            ),
            selected = save.mode == SaveMode.REPLACE,
            onClick = { onChange(save.copy(mode = SaveMode.REPLACE)) },
        )
    }
    if (save.mode == SaveMode.REPLACE) {
        InfoNote(mediaString(R.string.shell_save_replace_warning), tone = NoteTone.WARNING)
    }

    Text(
        mediaString(
            if (save.mode == SaveMode.COPY) R.string.shell_destination_title
            else R.string.shell_destination_title_replace,
        ),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 4.dp),
    )
    DestinationOptions(
        destination = save.destination,
        onDestinationChange = { onChange(save.copy(destination = it)) },
    )
}

/**
 * Album ("Pictures/Compressed Photos") or a custom folder chosen with the system folder picker.
 * Choosing "Custom folder" without a folder opens the picker; cancelling keeps the current destination.
 * Shared with the settings screen.
 */
@Composable
internal fun DestinationOptions(destination: SaveDestination, onDestinationChange: (SaveDestination) -> Unit) {
    var pickError by rememberSaveable { mutableStateOf(false) }
    val pickFolder = rememberFolderPicker(
        onPicked = {
            pickError = false
            onDestinationChange(it)
        },
        onError = { pickError = true },
    )
    val folder = destination as? SaveDestination.Folder
    RadioGroup {
        RadioOptionRow(
            title = mediaString(R.string.shell_destination_album),
            description = mediaString(R.string.shell_destination_album_desc, if (LocalIsVideo.current) SaveDestination.VIDEO_ALBUM_NAME else SaveDestination.ALBUM_NAME),
            selected = destination == SaveDestination.Album,
            onClick = { onDestinationChange(SaveDestination.Album) },
        )
        RadioOptionRow(
            title = mediaString(R.string.shell_destination_folder),
            description = folder?.displayName ?: mediaString(R.string.shell_destination_folder_none),
            selected = folder != null,
            onClick = { if (folder == null) pickFolder() },
            trailing = {
                TextButton(onClick = pickFolder) {
                    Text(
                        mediaString(
                            if (folder == null) R.string.shell_destination_choose else R.string.shell_destination_change,
                        ),
                    )
                }
            },
        )
    }
    if (pickError) {
        InfoNote(mediaString(R.string.shell_destination_error), tone = NoteTone.WARNING)
    }
}

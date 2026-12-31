package app.photocompressor.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.photocompressor.desktop.AppSettings
import app.photocompressor.desktop.AppState
import app.photocompressor.desktop.engine.PhotoOptions
import app.photocompressor.desktop.engine.PhotoSize
import app.photocompressor.desktop.engine.Tools
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.Preset
import app.photocompressor.model.VideoResolution
import app.photocompressor.model.VideoSettings
import java.awt.Frame
import java.io.File

internal fun settingsTitle(state: AppState): String {
    val s = state.settings
    val standard = (!state.hasPhotos || s.photo == PhotoOptions()) && (!state.hasVideos || s.video == VideoSettings())
    return if (standard) "Recommended settings" else "Your own settings"
}

internal fun savePlace(state: AppState): String = when {
    state.replaceOriginals -> "The originals will be replaced and moved to the ${Tools.trash}."
    state.settings.folder != null -> "Copies go to ${File(state.settings.folder!!).name}. Your originals stay untouched."
    else -> "Copies are saved next to the originals, which stay untouched."
}

@Composable
internal fun AdvancedSettings(state: AppState, window: Frame?) {
    val s = state.settings
    fun photo(change: PhotoOptions) = state.change(s.copy(photo = change))
    fun video(change: VideoSettings) = state.change(s.copy(video = change))
    val scroll = rememberScrollState()
    Box(Modifier.heightIn(max = 340.dp)) {
    Column(Modifier.fillMaxWidth().padding(end = 14.dp).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.hasPhotos) {
            Text("Photos", style = MaterialTheme.typography.titleMedium)
            Choice(
                "Quality", s.photo.preset,
                listOf(null to "Recommended", Preset.HIGH_QUALITY to "High quality", Preset.BALANCED to "Balanced", Preset.MAXIMUM to "Smallest"),
            ) { photo(s.photo.copy(preset = it)) }
            Choice(
                "Size", s.photo.size,
                PhotoSize.entries.map { it to when (it) { PhotoSize.AUTOMATIC -> "Automatic"; PhotoSize.ORIGINAL -> "Keep original size"; else -> "${it.longSide} px" } },
            ) { photo(s.photo.copy(size = it)) }
            Choice(
                "Format", s.photo.format,
                listOf(null to "Same as original", ImageFormat.JPEG to "JPEG", ImageFormat.WEBP to "WebP", ImageFormat.PNG to "PNG"),
            ) { photo(s.photo.copy(format = it)) }
            Toggle("Keep camera details and location", "Works for JPEG photos.", s.photo.keepDetails) { photo(s.photo.copy(keepDetails = it)) }
        }
        if (state.hasPhotos && state.hasVideos) HorizontalDivider(Modifier.padding(vertical = 6.dp))
        if (state.hasVideos) {
            Text("Videos", style = MaterialTheme.typography.titleMedium)
            Choice(
                "Quality", s.video.preset,
                listOf(Preset.HIGH_QUALITY to "High quality", Preset.BALANCED to "Balanced", Preset.MAXIMUM to "Smallest"),
            ) { video(s.video.copy(preset = it)) }
            Choice(
                "Largest size", s.video.maxResolution,
                VideoResolution.entries.map { it to (it.shortSide?.let { p -> "${p}p" } ?: "Keep original size") },
            ) { video(s.video.copy(maxResolution = it)) }
            Toggle("Remove audio", null, s.video.removeAudio) { video(s.video.copy(removeAudio = it)) }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Text("Saving", style = MaterialTheme.typography.titleMedium)
        if (!state.replaceOriginals) {
            Choice(
                "Copies go", s.folder != null,
                listOf(false to "Next to the originals", true to (s.folder?.let { "To ${File(it).name}" } ?: "To a folder…")),
            ) { toFolder ->
                val folder = if (toFolder) window?.let { Dialogs.chooseFolder(it)?.path } ?: s.folder else null
                state.change(s.copy(folder = folder))
            }
        }
        Toggle("Replace the originals", "The originals go to the ${Tools.trash}.", state.replaceOriginals) { state.replaceOriginals = it }
    }
    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).matchParentSize().wrapContentWidth(Alignment.End))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(label: String, selected: T, options: List<Pair<T, String>>, onSelect: (T) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(110.dp), style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, text) -> FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(text) }) }
        }
    }
}

@Composable
private fun Toggle(title: String, note: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Box(Modifier.padding(end = 8.dp)) { Switch(on, onCheckedChange = null) }
    }
}

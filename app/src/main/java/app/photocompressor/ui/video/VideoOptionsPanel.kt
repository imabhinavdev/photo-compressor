package app.photocompressor.ui.video

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.Preset
import app.photocompressor.model.VideoResolution
import app.photocompressor.model.VideoSettings
import app.photocompressor.ui.components.RadioGroup
import app.photocompressor.ui.components.RadioOptionRow
import app.photocompressor.ui.components.SectionCard
import app.photocompressor.ui.components.SwitchRow

/** Quality, maximum resolution and audio choices of a video job. */
@Composable
fun VideoOptionsPanel(settings: VideoSettings, onChange: (VideoSettings) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard(title = stringResource(R.string.video_quality_title)) {
            RadioGroup {
                for ((preset, title, description) in QUALITIES) {
                    RadioOptionRow(
                        title = stringResource(title),
                        description = stringResource(description),
                        selected = settings.preset == preset,
                        onClick = { onChange(settings.copy(preset = preset)) },
                    )
                }
            }
        }
        SectionCard(
            title = stringResource(R.string.video_resolution_title),
            subtitle = stringResource(R.string.video_resolution_note),
        ) {
            RadioGroup {
                for (resolution in VideoResolution.entries) {
                    RadioOptionRow(
                        title = resolution.shortSide?.let { "${it}p" } ?: stringResource(R.string.video_resolution_original),
                        selected = settings.maxResolution == resolution,
                        onClick = { onChange(settings.copy(maxResolution = resolution)) },
                    )
                }
            }
            SwitchRow(
                title = stringResource(R.string.video_audio_remove),
                description = stringResource(R.string.video_audio_remove_desc),
                checked = settings.removeAudio,
                onCheckedChange = { onChange(settings.copy(removeAudio = it)) },
            )
        }
    }
}

private val QUALITIES = listOf(
    Triple(Preset.HIGH_QUALITY, R.string.video_quality_high, R.string.video_quality_high_desc),
    Triple(Preset.BALANCED, R.string.video_quality_balanced, R.string.video_quality_balanced_desc),
    Triple(Preset.MAXIMUM, R.string.video_quality_small, R.string.video_quality_small_desc),
)

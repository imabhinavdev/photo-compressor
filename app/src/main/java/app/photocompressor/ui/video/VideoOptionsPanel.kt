package app.photocompressor.ui.video

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.photocompressor.R
import app.photocompressor.model.JobSettings
import app.photocompressor.model.Preset
import app.photocompressor.model.SaveMode
import app.photocompressor.model.VideoResolution
import app.photocompressor.model.VideoSettings
import app.photocompressor.ui.components.RadioGroup
import app.photocompressor.ui.components.RadioOptionRow
import app.photocompressor.ui.components.SetupCard
import app.photocompressor.ui.components.SetupOption
import app.photocompressor.ui.components.SetupOptionsCard
import app.photocompressor.ui.components.SummaryLine
import app.photocompressor.ui.components.SwitchRow
import app.photocompressor.ui.components.saveOption
import app.photocompressor.ui.components.saveSummary

/** Summary of what a video job will do, with quality, resolution, sound and saving under "Advanced settings". */
@Composable
internal fun VideoSetupCard(settings: JobSettings, onChange: (JobSettings) -> Unit, isBatch: Boolean, modifier: Modifier = Modifier) {
    val video = settings.video ?: VideoSettings()
    SetupCard(
        recommended = video == VideoSettings() && settings.save.mode == SaveMode.COPY,
        summary = buildList {
            add(SummaryLine(stringResource(QUALITIES.first { it.preset == video.preset }.summary)))
            val limit = video.maxResolution.shortSide
            add(
                SummaryLine(
                    if (limit == null) stringResource(R.string.video_summary_original)
                    else stringResource(R.string.video_summary_limit, resolutionLabel(video.maxResolution)),
                ),
            )
            if (video.removeAudio) add(SummaryLine(stringResource(R.string.video_summary_muted)))
            add(SummaryLine(stringResource(R.string.video_summary_output)))
            add(saveSummary(settings.save))
        },
        onReset = { onChange(settings.copy(video = VideoSettings(), save = settings.save.copy(mode = SaveMode.COPY))) },
        options = videoOptions(video) { onChange(settings.copy(video = it)) } +
            saveOption(settings.save, isBatch) { onChange(settings.copy(save = it)) },
        modifier = modifier,
    )
}

/** Just the video choices, for retrying with different settings. */
@Composable
fun VideoOptionsPanel(settings: VideoSettings, onChange: (VideoSettings) -> Unit, modifier: Modifier = Modifier) {
    SetupOptionsCard(videoOptions(settings, onChange), modifier)
}

@Composable
private fun videoOptions(settings: VideoSettings, onChange: (VideoSettings) -> Unit): List<SetupOption> = listOf(
    SetupOption(
        key = "quality",
        title = stringResource(R.string.video_quality_title),
        value = stringResource(QUALITIES.first { it.preset == settings.preset }.title),
    ) {
        RadioGroup {
            for (quality in QUALITIES) {
                RadioOptionRow(
                    title = stringResource(quality.title),
                    description = stringResource(quality.description),
                    selected = settings.preset == quality.preset,
                    onClick = { onChange(settings.copy(preset = quality.preset)) },
                )
            }
        }
    },
    SetupOption(
        key = "resolution",
        title = stringResource(R.string.video_resolution_title),
        value = resolutionLabel(settings.maxResolution),
    ) {
        Text(
            stringResource(R.string.video_resolution_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        RadioGroup {
            for (resolution in VideoResolution.entries) {
                RadioOptionRow(
                    title = resolutionLabel(resolution),
                    selected = settings.maxResolution == resolution,
                    onClick = { onChange(settings.copy(maxResolution = resolution)) },
                )
            }
        }
    },
    SetupOption(
        key = "audio",
        title = stringResource(R.string.video_audio_title),
        value = stringResource(if (settings.removeAudio) R.string.video_audio_remove else R.string.video_audio_keep),
    ) {
        SwitchRow(
            title = stringResource(R.string.video_audio_remove),
            description = stringResource(R.string.video_audio_remove_desc),
            checked = settings.removeAudio,
            onCheckedChange = { onChange(settings.copy(removeAudio = it)) },
        )
    },
)

@Composable
private fun resolutionLabel(resolution: VideoResolution): String =
    resolution.shortSide?.let { "${it}p" } ?: stringResource(R.string.video_resolution_original)

private class Quality(val preset: Preset, val title: Int, val description: Int, val summary: Int)

private val QUALITIES = listOf(
    Quality(Preset.HIGH_QUALITY, R.string.video_quality_high, R.string.video_quality_high_desc, R.string.shell_summary_high),
    Quality(Preset.BALANCED, R.string.video_quality_balanced, R.string.video_quality_balanced_desc, R.string.shell_summary_balanced),
    Quality(Preset.MAXIMUM, R.string.video_quality_small, R.string.video_quality_small_desc, R.string.shell_summary_small),
)

package app.photocompressor.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.model.CompressionMode
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.JobSettings
import app.photocompressor.model.ManualObjective
import app.photocompressor.model.MetadataPolicy
import app.photocompressor.model.OutputFormatChoice
import app.photocompressor.model.Preset
import app.photocompressor.model.ResizeSpec
import app.photocompressor.model.SaveMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Implementation of [CompressionOptionsPanel]: a summary of what will happen with the choices under "Advanced
 * settings" or, without save options (the retry sheet), just the choices.
 */
@Composable
internal fun CompressionOptionsPanelImpl(
    settings: JobSettings,
    onSettingsChange: (JobSettings) -> Unit,
    capabilities: CodecCapabilities,
    sourceFormats: Set<ImageFormat>,
    isBatch: Boolean,
    modifier: Modifier = Modifier,
    showSaveOptions: Boolean = true,
) {
    // The HEIC encoder probe may be slow the first time, so never run it on the main thread.
    val canEncodeHeic by produceState<Boolean?>(initialValue = null, capabilities) {
        value = withContext(Dispatchers.Default) {
            try {
                capabilities.canEncodeHeic
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                false
            }
        }
    }
    val compression = settings.compression
    val update: (CompressionSettings) -> Unit = { onSettingsChange(settings.copy(compression = it)) }

    val options = buildList {
        add(
            SetupOption("quality", stringResource(R.string.shell_mode_title), qualityValue(compression.mode)) {
                ModeSection(compression, update, sourceFormats, isBatch)
            },
        )
        add(
            SetupOption("resize", stringResource(R.string.shell_resize_title), resizeText(compression)) {
                ResizeSection(compression, update)
            },
        )
        add(
            SetupOption("format", stringResource(R.string.shell_format_title), outputFormatLabel(compression.outputFormat)) {
                FormatSection(compression, update, sourceFormats, canEncodeHeic)
            },
        )
        add(
            SetupOption("metadata", stringResource(R.string.shell_metadata_title), metadataValue(compression.metadata)) {
                MetadataSection(compression, update)
            },
        )
        if (showSaveOptions) add(saveOption(settings.save, isBatch) { onSettingsChange(settings.copy(save = it)) })
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Never hidden behind a closed section: these photos would be skipped.
        if (OptionsLogic.heicSourcesBlocked(compression.outputFormat, sourceFormats, canEncodeHeic)) {
            InfoNote(stringResource(R.string.shell_format_heic_sources_blocked), tone = NoteTone.WARNING)
        }
        if (showSaveOptions) {
            SetupCard(
                recommended = compression == CompressionSettings() && settings.save.mode == SaveMode.COPY,
                summary = photoSummary(settings),
                onReset = {
                    onSettingsChange(
                        settings.copy(compression = CompressionSettings(), save = settings.save.copy(mode = SaveMode.COPY)),
                    )
                },
                options = options,
            )
        } else {
            SetupOptionsCard(options)
        }
    }
}

@Composable
private fun photoSummary(settings: JobSettings): List<SummaryLine> {
    val compression = settings.compression
    return buildList {
        val quality = when (val mode = compression.mode) {
            CompressionMode.SmartAuto -> stringResource(R.string.shell_summary_smart)
            is CompressionMode.PresetMode -> stringResource(
                when (mode.preset) {
                    Preset.HIGH_QUALITY -> R.string.shell_summary_high
                    Preset.BALANCED -> R.string.shell_summary_balanced
                    Preset.MAXIMUM -> R.string.shell_summary_small
                },
            )
            is CompressionMode.Manual -> qualityValue(mode)
        }
        add(SummaryLine(quality))
        add(SummaryLine(resizeText(compression)))
        if (compression.outputFormat != OutputFormatChoice.ORIGINAL) {
            add(SummaryLine(stringResource(R.string.shell_summary_format, outputFormatLabel(compression.outputFormat))))
        }
        add(
            SummaryLine(
                stringResource(
                    if (compression.metadata == MetadataPolicy.PRESERVE) R.string.shell_summary_metadata_keep
                    else R.string.shell_summary_metadata_remove,
                ),
            ),
        )
        add(saveSummary(settings.save))
    }
}

@Composable
private fun qualityValue(mode: CompressionMode): String = when (mode) {
    CompressionMode.SmartAuto -> stringResource(R.string.shell_mode_smart)
    is CompressionMode.PresetMode -> stringResource(
        when (mode.preset) {
            Preset.HIGH_QUALITY -> R.string.shell_preset_high
            Preset.BALANCED -> R.string.shell_preset_balanced
            Preset.MAXIMUM -> R.string.shell_preset_max
        },
    )
    is CompressionMode.Manual -> when (val objective = mode.objective) {
        is ManualObjective.Quality -> stringResource(R.string.shell_quality_value, objective.percent)
        is ManualObjective.TargetSize -> stringResource(R.string.shell_summary_target, Fmt.bytes(objective.maxBytes))
        is ManualObjective.Reduction -> stringResource(R.string.shell_summary_reduction, objective.percent)
    }
}

@Composable
private fun resizeText(compression: CompressionSettings): String = when (val r = compression.resize) {
    ResizeSpec.None -> {
        val side = OptionsLogic.autoLongSide(compression.mode)
        if (side != null && OptionsLogic.isAutoResize(compression)) stringResource(R.string.shell_summary_resize_auto, side)
        else stringResource(R.string.shell_summary_resize_none)
    }
    is ResizeSpec.Percent -> stringResource(R.string.shell_summary_resize_percent, r.percent)
    is ResizeSpec.MaxDimensions -> {
        val width = r.maxWidth
        val height = r.maxHeight
        when {
            width != null && height != null -> stringResource(R.string.shell_summary_resize_max, width, height)
            width != null -> stringResource(R.string.shell_summary_resize_max_width, width)
            height != null -> stringResource(R.string.shell_summary_resize_max_height, height)
            else -> stringResource(R.string.shell_summary_resize_none)
        }
    }
    is ResizeSpec.Exact -> stringResource(R.string.shell_summary_resize_exact, Fmt.dimensions(r.width, r.height))
}

@Composable
private fun metadataValue(policy: MetadataPolicy): String = stringResource(
    if (policy == MetadataPolicy.PRESERVE) R.string.shell_metadata_keep else R.string.shell_metadata_remove,
)

/** Short display label of an output format choice. */
@Composable
internal fun outputFormatLabel(choice: OutputFormatChoice): String = when (choice) {
    OutputFormatChoice.ORIGINAL -> stringResource(R.string.shell_format_original)
    OutputFormatChoice.JPEG -> ImageFormat.JPEG.displayName
    OutputFormatChoice.PNG -> ImageFormat.PNG.displayName
    OutputFormatChoice.WEBP -> ImageFormat.WEBP.displayName
    OutputFormatChoice.HEIC -> ImageFormat.HEIC.displayName
}

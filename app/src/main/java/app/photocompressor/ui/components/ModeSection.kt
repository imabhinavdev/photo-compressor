package app.photocompressor.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import app.photocompressor.R
import app.photocompressor.model.CompressionMode
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ManualObjective
import app.photocompressor.model.Preset

/** Mode (Smart Auto | Preset | Manual) with its explanation, plus the preset or manual controls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModeSection(
    compression: CompressionSettings,
    onChange: (CompressionSettings) -> Unit,
    sourceFormats: Set<ImageFormat>,
    isBatch: Boolean,
) {
    val mode = compression.mode
    val kind = OptionsLogic.modeKind(mode)

    // Remember the last preset / manual objective so switching modes back and forth restores them.
    var lastPreset by rememberSaveable { mutableStateOf(OptionsLogic.DEFAULT_PRESET) }
    var lastManual by rememberSaveable(stateSaver = ManualObjectiveSaver) {
        mutableStateOf<ManualObjective>(ManualObjective.Quality(OptionsLogic.DEFAULT_QUALITY))
    }
    SideEffect {
        when (mode) {
            is CompressionMode.PresetMode -> lastPreset = mode.preset
            is CompressionMode.Manual -> lastManual = mode.objective
            CompressionMode.SmartAuto -> Unit
        }
    }

    SectionCard(title = stringResource(R.string.shell_mode_title)) {
        val labels = listOf(
            stringResource(R.string.shell_mode_smart),
            stringResource(R.string.shell_mode_preset),
            stringResource(R.string.shell_mode_manual),
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ModeKind.entries.forEachIndexed { index, entry ->
                SegmentedButton(
                    selected = entry == kind,
                    onClick = {
                        if (entry != kind) {
                            val newMode = when (entry) {
                                ModeKind.SMART -> CompressionMode.SmartAuto
                                ModeKind.PRESET -> CompressionMode.PresetMode(lastPreset)
                                ModeKind.MANUAL -> CompressionMode.Manual(lastManual)
                            }
                            onChange(compression.copy(mode = newMode))
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = ModeKind.entries.size),
                    // No checkmark: it squeezes the label ("Smart Auto") out of its segment on narrow screens.
                    // The selected segment is still shown by its fill colour.
                    icon = {},
                    label = { Text(labels[index], maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
        Text(
            text = stringResource(
                when (kind) {
                    ModeKind.SMART -> R.string.shell_mode_smart_explain
                    ModeKind.PRESET -> R.string.shell_mode_preset_explain
                    ModeKind.MANUAL -> R.string.shell_mode_manual_explain
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (kind != ModeKind.MANUAL) {
            SwitchRow(
                title = stringResource(R.string.shell_smart_resize_title),
                description = stringResource(R.string.shell_smart_resize_desc),
                checked = compression.smartResize,
                onCheckedChange = { onChange(compression.copy(smartResize = it)) },
            )
        }
        if (kind == ModeKind.SMART && ImageFormat.PNG in sourceFormats) {
            InfoNote(stringResource(R.string.shell_smart_png_note))
        }
    }

    when (mode) {
        is CompressionMode.PresetMode -> PresetSection(
            preset = mode.preset,
            onPresetChange = { onChange(compression.copy(mode = CompressionMode.PresetMode(it))) },
        )
        is CompressionMode.Manual -> ManualSection(
            compression = compression,
            objective = mode.objective,
            onChange = onChange,
            sourceFormats = sourceFormats,
            isBatch = isBatch,
        )
        CompressionMode.SmartAuto -> Unit
    }
}

@Composable
private fun PresetSection(preset: Preset, onPresetChange: (Preset) -> Unit) {
    SectionCard(title = stringResource(R.string.shell_preset_title)) {
        RadioGroup {
            RadioOptionRow(
                title = stringResource(R.string.shell_preset_high),
                description = stringResource(R.string.shell_preset_high_desc),
                selected = preset == Preset.HIGH_QUALITY,
                onClick = { onPresetChange(Preset.HIGH_QUALITY) },
            )
            RadioOptionRow(
                title = stringResource(R.string.shell_preset_balanced),
                description = stringResource(R.string.shell_preset_balanced_desc),
                selected = preset == Preset.BALANCED,
                onClick = { onPresetChange(Preset.BALANCED) },
            )
            RadioOptionRow(
                title = stringResource(R.string.shell_preset_max),
                description = stringResource(R.string.shell_preset_max_desc),
                selected = preset == Preset.MAXIMUM,
                onClick = { onPresetChange(Preset.MAXIMUM) },
            )
        }
        if (preset == Preset.MAXIMUM) {
            InfoNote(stringResource(R.string.shell_preset_max_warning), tone = NoteTone.WARNING)
        }
    }
}

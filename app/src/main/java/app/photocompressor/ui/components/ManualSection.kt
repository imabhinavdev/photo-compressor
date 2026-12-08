package app.photocompressor.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.CompressionMode
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ManualObjective
import app.photocompressor.model.TargetUnmetPolicy
import kotlin.math.roundToInt

/** Saves a [ManualObjective] as a (kind, value) pair. */
internal val ManualObjectiveSaver: Saver<ManualObjective, Any> = Saver(
    save = { objective ->
        when (objective) {
            is ManualObjective.Quality -> arrayListOf("q", objective.percent.toLong())
            is ManualObjective.TargetSize -> arrayListOf("t", objective.maxBytes)
            is ManualObjective.Reduction -> arrayListOf("r", objective.percent.toLong())
        }
    },
    restore = { saved ->
        val list = saved as List<*>
        val value = list[1] as Long
        when (list[0]) {
            "t" -> ManualObjective.TargetSize(value)
            "r" -> ManualObjective.Reduction(value.toInt())
            else -> ManualObjective.Quality(value.toInt())
        }
    },
)

/**
 * Manual objective: exactly one of quality / target size / reduction (the sealed objective guarantees no
 * conflicting targets). Disabled with an explanation when the output is lossless PNG.
 */
@Composable
internal fun ManualSection(
    compression: CompressionSettings,
    objective: ManualObjective,
    onChange: (CompressionSettings) -> Unit,
    sourceFormats: Set<ImageFormat>,
    isBatch: Boolean,
) {
    val availability = OptionsLogic.lossyControls(compression.outputFormat, sourceFormats)
    val enabled = availability == LossyControls.AVAILABLE || availability == LossyControls.PARTIAL_SOME_PNG
    val setObjective: (ManualObjective) -> Unit = {
        onChange(compression.copy(mode = CompressionMode.Manual(it)))
    }

    // Last values per objective so switching the radio back restores what the user had.
    var lastQuality by rememberSaveable { mutableStateOf(OptionsLogic.DEFAULT_QUALITY) }
    var lastTarget by rememberSaveable { mutableStateOf(OptionsLogic.DEFAULT_TARGET_BYTES) }
    var lastReduction by rememberSaveable { mutableStateOf(OptionsLogic.DEFAULT_REDUCTION) }
    SideEffect {
        when (objective) {
            is ManualObjective.Quality -> lastQuality = objective.percent
            is ManualObjective.TargetSize -> lastTarget = objective.maxBytes
            is ManualObjective.Reduction -> lastReduction = objective.percent
        }
    }

    SectionCard(title = stringResource(R.string.shell_manual_title)) {
        when (availability) {
            LossyControls.UNAVAILABLE_PNG_OUTPUT ->
                InfoNote(stringResource(R.string.shell_manual_unavailable_png_output))
            LossyControls.UNAVAILABLE_PNG_SOURCES ->
                InfoNote(stringResource(R.string.shell_manual_unavailable_png_sources))
            LossyControls.PARTIAL_SOME_PNG ->
                InfoNote(stringResource(R.string.shell_manual_partial_png))
            LossyControls.AVAILABLE -> Unit
        }

        val kind = OptionsLogic.objectiveKind(objective)
        RadioGroup {
            RadioOptionRow(
                title = stringResource(R.string.shell_objective_quality),
                description = stringResource(R.string.shell_objective_quality_desc),
                selected = kind == ObjectiveKind.QUALITY,
                enabled = enabled,
                onClick = { setObjective(ManualObjective.Quality(lastQuality)) },
            )
            RadioOptionRow(
                title = stringResource(R.string.shell_objective_target),
                description = stringResource(R.string.shell_objective_target_desc),
                selected = kind == ObjectiveKind.TARGET_SIZE,
                enabled = enabled,
                onClick = { setObjective(ManualObjective.TargetSize(lastTarget)) },
            )
            RadioOptionRow(
                title = stringResource(R.string.shell_objective_reduction),
                description = stringResource(R.string.shell_objective_reduction_desc),
                selected = kind == ObjectiveKind.REDUCTION,
                enabled = enabled,
                onClick = { setObjective(ManualObjective.Reduction(lastReduction)) },
            )
        }

        Column(
            modifier = Modifier.alpha(if (enabled) 1f else DISABLED_ALPHA),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (objective) {
                is ManualObjective.Quality -> QualityControl(
                    percent = objective.percent,
                    enabled = enabled,
                    onPercentChange = { setObjective(ManualObjective.Quality(it)) },
                )
                is ManualObjective.TargetSize -> TargetSizeControl(
                    maxBytes = objective.maxBytes,
                    enabled = enabled,
                    isBatch = isBatch,
                    onBytesChange = { setObjective(ManualObjective.TargetSize(it)) },
                )
                is ManualObjective.Reduction -> ReductionControl(
                    percent = objective.percent,
                    enabled = enabled,
                    isBatch = isBatch,
                    onPercentChange = { setObjective(ManualObjective.Reduction(it)) },
                )
            }
        }

        if (enabled && kind != ObjectiveKind.QUALITY) {
            TargetUnmetChoice(
                policy = compression.targetUnmet,
                onPolicyChange = { onChange(compression.copy(targetUnmet = it)) },
            )
        }
    }
}

@Composable
private fun QualityControl(percent: Int, enabled: Boolean, onPercentChange: (Int) -> Unit) {
    val value = percent.coerceIn(1, 100)
    val level = OptionsLogic.qualityLevel(value)
    val caption = stringResource(
        when (level) {
            QualityLevel.HIGH -> R.string.shell_quality_caption_high
            QualityLevel.MEDIUM -> R.string.shell_quality_caption_medium
            QualityLevel.LOW -> R.string.shell_quality_caption_low
        },
    )
    val label = stringResource(R.string.shell_quality_value, value)
    Text(label, style = MaterialTheme.typography.titleSmall)
    Slider(
        value = value.toFloat(),
        onValueChange = { onPercentChange(it.roundToInt().coerceIn(1, 100)) },
        valueRange = 1f..100f,
        steps = 98,
        enabled = enabled,
        modifier = Modifier.semantics {
            contentDescription = label
            stateDescription = caption
        },
    )
    if (level == QualityLevel.LOW) {
        InfoNote(caption, tone = NoteTone.WARNING)
    } else {
        Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TargetSizeControl(maxBytes: Long, enabled: Boolean, isBatch: Boolean, onBytesChange: (Long) -> Unit) {
    val initial = OptionsLogic.formatTargetSize(maxBytes)
    var text by rememberSaveable { mutableStateOf(initial.first) }
    var unit by rememberSaveable { mutableStateOf(initial.second) }
    val parsed = OptionsLogic.parseTargetSize(text, unit)

    // Re-sync the field when the value changes from outside (e.g. settings reset), not while typing.
    LaunchedEffect(maxBytes) {
        if (OptionsLogic.parseTargetSize(text, unit) != TargetSizeInput.Valid(maxBytes)) {
            val (newText, newUnit) = OptionsLogic.formatTargetSize(maxBytes)
            text = newText
            unit = newUnit
        }
    }

    val error = when (parsed) {
        is TargetSizeInput.Valid -> null
        TargetSizeInput.Empty -> stringResource(R.string.shell_target_error_empty)
        TargetSizeInput.NotANumber -> stringResource(R.string.shell_target_error_number)
        TargetSizeInput.OutOfRange -> stringResource(R.string.shell_target_error_range)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { new ->
                text = new
                (OptionsLogic.parseTargetSize(new, unit) as? TargetSizeInput.Valid)?.let { onBytesChange(it.bytes) }
            },
            enabled = enabled,
            singleLine = true,
            label = { Text(stringResource(R.string.shell_target_label)) },
            isError = error != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        SingleChoiceSegmentedButtonRow(Modifier.width(132.dp)) {
            SizeUnit.entries.forEachIndexed { index, entry ->
                SegmentedButton(
                    selected = unit == entry,
                    onClick = {
                        unit = entry
                        (OptionsLogic.parseTargetSize(text, entry) as? TargetSizeInput.Valid)
                            ?.let { onBytesChange(it.bytes) }
                    },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(index, SizeUnit.entries.size),
                    icon = {},
                    label = { Text(entry.name, maxLines = 1) },
                )
            }
        }
    }
    if (error != null) {
        Text(
            text = stringResource(R.string.shell_target_error_keeping, error, Fmt.bytes(maxBytes)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
    Text(
        stringResource(if (isBatch) R.string.shell_target_explain_batch else R.string.shell_target_explain_single),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ReductionControl(percent: Int, enabled: Boolean, isBatch: Boolean, onPercentChange: (Int) -> Unit) {
    val value = percent.coerceIn(OptionsLogic.MIN_REDUCTION, OptionsLogic.MAX_REDUCTION)
    val label = stringResource(R.string.shell_reduction_value, value)
    Text(label, style = MaterialTheme.typography.titleSmall)
    Slider(
        value = value.toFloat(),
        onValueChange = {
            onPercentChange(it.roundToInt().coerceIn(OptionsLogic.MIN_REDUCTION, OptionsLogic.MAX_REDUCTION))
        },
        valueRange = OptionsLogic.MIN_REDUCTION.toFloat()..OptionsLogic.MAX_REDUCTION.toFloat(),
        // 5% increments between 5 and 95.
        steps = (OptionsLogic.MAX_REDUCTION - OptionsLogic.MIN_REDUCTION) / 5 - 1,
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = label },
    )
    Text(
        stringResource(
            if (isBatch) R.string.shell_reduction_explain_batch else R.string.shell_reduction_explain_single,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TargetUnmetChoice(policy: TargetUnmetPolicy, onPolicyChange: (TargetUnmetPolicy) -> Unit) {
    Text(
        stringResource(R.string.shell_unmet_title),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 4.dp),
    )
    RadioGroup {
        RadioOptionRow(
            title = stringResource(R.string.shell_unmet_skip),
            description = stringResource(R.string.shell_unmet_skip_desc),
            selected = policy == TargetUnmetPolicy.SKIP,
            onClick = { onPolicyChange(TargetUnmetPolicy.SKIP) },
        )
        RadioOptionRow(
            title = stringResource(R.string.shell_unmet_closest),
            description = stringResource(R.string.shell_unmet_closest_desc),
            selected = policy == TargetUnmetPolicy.SAVE_CLOSEST,
            onClick = { onPolicyChange(TargetUnmetPolicy.SAVE_CLOSEST) },
        )
    }
}

package app.photocompressor.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.CompressionMode
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.MetadataPolicy
import app.photocompressor.model.OutputFormatChoice
import app.photocompressor.model.ResizeSpec
import kotlin.math.roundToInt

/** Resize: keep original (default) / percent / max box / exact size, plus "Never enlarge". */
@Composable
internal fun ResizeSection(compression: CompressionSettings, onChange: (CompressionSettings) -> Unit) {
    val resize = compression.resize
    val kind = OptionsLogic.resizeKind(resize)
    val setResize: (ResizeSpec) -> Unit = { onChange(compression.copy(resize = it)) }

    SectionCard(title = stringResource(R.string.shell_resize_title)) {
        RadioGroup {
            RadioOptionRow(
                title = stringResource(R.string.shell_resize_none),
                description = stringResource(R.string.shell_resize_none_desc),
                selected = kind == ResizeKind.NONE,
                onClick = { setResize(ResizeSpec.None) },
            )
            RadioOptionRow(
                title = stringResource(R.string.shell_resize_percent),
                selected = kind == ResizeKind.PERCENT,
                onClick = {
                    if (kind != ResizeKind.PERCENT) setResize(ResizeSpec.Percent(OptionsLogic.DEFAULT_RESIZE_PERCENT))
                },
            )
            RadioOptionRow(
                title = stringResource(R.string.shell_resize_max),
                selected = kind == ResizeKind.MAX,
                onClick = {
                    if (kind != ResizeKind.MAX) {
                        setResize(ResizeSpec.MaxDimensions(OptionsLogic.DEFAULT_MAX_SIDE, OptionsLogic.DEFAULT_MAX_SIDE))
                    }
                },
            )
            RadioOptionRow(
                title = stringResource(R.string.shell_resize_exact),
                selected = kind == ResizeKind.EXACT,
                onClick = {
                    if (kind != ResizeKind.EXACT) {
                        setResize(ResizeSpec.Exact(OptionsLogic.DEFAULT_EXACT_WIDTH, OptionsLogic.DEFAULT_EXACT_HEIGHT))
                    }
                },
            )
        }

        when (resize) {
            ResizeSpec.None -> Unit
            is ResizeSpec.Percent -> PercentResize(resize, setResize)
            is ResizeSpec.MaxDimensions -> MaxResize(resize, setResize)
            is ResizeSpec.Exact -> ExactResize(resize, setResize)
        }

        if (resize != ResizeSpec.None) {
            SwitchRow(
                title = stringResource(R.string.shell_never_enlarge),
                description = stringResource(R.string.shell_never_enlarge_desc),
                checked = !compression.allowUpscale,
                onCheckedChange = { neverEnlarge -> onChange(compression.copy(allowUpscale = !neverEnlarge)) },
            )
            Text(
                stringResource(R.string.shell_resize_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PercentResize(spec: ResizeSpec.Percent, setResize: (ResizeSpec) -> Unit) {
    val value = spec.percent.coerceIn(OptionsLogic.MIN_RESIZE_PERCENT, 100)
    val label = stringResource(R.string.shell_resize_percent_value, value)
    Text(label, style = MaterialTheme.typography.titleSmall)
    Slider(
        value = value.toFloat(),
        onValueChange = { setResize(ResizeSpec.Percent(it.roundToInt().coerceIn(OptionsLogic.MIN_RESIZE_PERCENT, 100))) },
        valueRange = OptionsLogic.MIN_RESIZE_PERCENT.toFloat()..100f,
        // 5% increments.
        steps = (100 - OptionsLogic.MIN_RESIZE_PERCENT) / 5 - 1,
        modifier = Modifier.semantics { contentDescription = label },
    )
}

@Composable
private fun MaxResize(spec: ResizeSpec.MaxDimensions, setResize: (ResizeSpec) -> Unit) {
    var bothBlank by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DimensionField(
            value = spec.maxWidth,
            label = stringResource(R.string.shell_max_width),
            allowBlank = true,
            modifier = Modifier.weight(1f),
            onValueChange = { w ->
                bothBlank = w == null && spec.maxHeight == null
                if (!bothBlank) setResize(spec.copy(maxWidth = w))
            },
        )
        DimensionField(
            value = spec.maxHeight,
            label = stringResource(R.string.shell_max_height),
            allowBlank = true,
            modifier = Modifier.weight(1f),
            onValueChange = { h ->
                bothBlank = h == null && spec.maxWidth == null
                if (!bothBlank) setResize(spec.copy(maxHeight = h))
            },
        )
    }
    if (bothBlank) {
        Text(
            stringResource(R.string.shell_max_both_blank),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Text(
        stringResource(R.string.shell_resize_max_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ExactResize(spec: ResizeSpec.Exact, setResize: (ResizeSpec) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DimensionField(
            value = spec.width,
            label = stringResource(R.string.shell_exact_width),
            allowBlank = false,
            modifier = Modifier.weight(1f),
            onValueChange = { w -> if (w != null) setResize(spec.copy(width = w)) },
        )
        DimensionField(
            value = spec.height,
            label = stringResource(R.string.shell_exact_height),
            allowBlank = false,
            modifier = Modifier.weight(1f),
            onValueChange = { h -> if (h != null) setResize(spec.copy(height = h)) },
        )
    }
    SwitchRow(
        title = stringResource(R.string.shell_keep_aspect),
        description = stringResource(
            if (spec.keepAspectRatio) R.string.shell_keep_aspect_on else R.string.shell_keep_aspect_off,
        ),
        checked = spec.keepAspectRatio,
        onCheckedChange = { setResize(spec.copy(keepAspectRatio = it)) },
    )
}

/**
 * Pixel-dimension text field holding its own text. Valid input is reported immediately; invalid input shows an
 * error and is not reported, so the settings keep the last valid value. Blank reports null when [allowBlank].
 */
@Composable
private fun DimensionField(
    value: Int?,
    label: String,
    allowBlank: Boolean,
    onValueChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by rememberSaveable { mutableStateOf(value?.toString().orEmpty()) }
    LaunchedEffect(value) {
        val current = if (text.isBlank()) null else OptionsLogic.parseDimension(text)
        if (current != value) text = value?.toString().orEmpty()
    }
    val blank = text.isBlank()
    val invalid = if (blank) !allowBlank else OptionsLogic.parseDimension(text) == null
    OutlinedTextField(
        value = text,
        onValueChange = { new ->
            val digits = new.filter { it.isDigit() }.take(6)
            text = digits
            when {
                digits.isBlank() -> if (allowBlank) onValueChange(null)
                else -> OptionsLogic.parseDimension(digits)?.let(onValueChange)
            }
        },
        label = { Text(label) },
        suffix = { Text(stringResource(R.string.shell_px)) },
        singleLine = true,
        isError = invalid,
        supportingText = if (invalid) {
            { Text(stringResource(R.string.shell_dimension_error, OptionsLogic.MAX_DIMENSION)) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        modifier = modifier,
    )
}

/** Output format with device-capability and transparency explanations. */
@Composable
internal fun FormatSection(
    compression: CompressionSettings,
    onChange: (CompressionSettings) -> Unit,
    sourceFormats: Set<ImageFormat>,
    canEncodeHeic: Boolean?,
) {
    val choice = compression.outputFormat
    val setFormat: (OutputFormatChoice) -> Unit = { onChange(compression.copy(outputFormat = it)) }
    SectionCard(title = stringResource(R.string.shell_format_title)) {
        OutputFormatOptions(choice = choice, onChoiceChange = setFormat, canEncodeHeic = canEncodeHeic)
        if (choice == OutputFormatChoice.HEIC && canEncodeHeic == false) {
            InfoNote(stringResource(R.string.shell_format_heic_selected_unsupported), tone = NoteTone.WARNING)
        }
        if (OptionsLogic.mayLoseTransparency(choice, sourceFormats)) {
            val manual = compression.mode is CompressionMode.Manual
            InfoNote(
                stringResource(
                    if (manual) R.string.shell_format_transparency_manual else R.string.shell_format_transparency_auto,
                    outputFormatLabel(choice),
                ),
                tone = NoteTone.WARNING,
            )
        }
        if (OptionsLogic.heicSourcesBlocked(choice, sourceFormats, canEncodeHeic)) {
            InfoNote(stringResource(R.string.shell_format_heic_sources_blocked), tone = NoteTone.WARNING)
        }
        if (choice == OutputFormatChoice.PNG) {
            InfoNote(stringResource(R.string.shell_format_png_note))
        }
    }
}

/**
 * Output format radio rows; HEIC is disabled while the encoder probe runs ([canEncodeHeic] null) and, with an
 * explanation, when the device has no HEIC encoder. Shared with the settings screen.
 */
@Composable
internal fun OutputFormatOptions(
    choice: OutputFormatChoice,
    onChoiceChange: (OutputFormatChoice) -> Unit,
    canEncodeHeic: Boolean?,
) {
    RadioGroup {
        OutputFormatChoice.entries.forEach { entry ->
            val isHeic = entry == OutputFormatChoice.HEIC
            RadioOptionRow(
                title = outputFormatLabel(entry),
                description = if (isHeic && canEncodeHeic == false) {
                    stringResource(R.string.shell_format_heic_unsupported)
                } else {
                    formatDescription(entry)
                },
                selected = choice == entry,
                enabled = !isHeic || canEncodeHeic == true,
                onClick = { onChoiceChange(entry) },
            )
        }
    }
}

@Composable
private fun formatDescription(choice: OutputFormatChoice): String = stringResource(
    when (choice) {
        OutputFormatChoice.ORIGINAL -> R.string.shell_format_original_desc
        OutputFormatChoice.JPEG -> R.string.shell_format_jpeg_desc
        OutputFormatChoice.PNG -> R.string.shell_format_png_desc
        OutputFormatChoice.WEBP -> R.string.shell_format_webp_desc
        OutputFormatChoice.HEIC -> R.string.shell_format_heic_desc
    },
)

/** Metadata: keep (default) or remove personal metadata. */
@Composable
internal fun MetadataSection(compression: CompressionSettings, onChange: (CompressionSettings) -> Unit) {
    SectionCard(title = stringResource(R.string.shell_metadata_title)) {
        MetadataOptions(
            policy = compression.metadata,
            onPolicyChange = { onChange(compression.copy(metadata = it)) },
        )
    }
}

/** The two metadata radio rows; shared with the settings screen. */
@Composable
internal fun MetadataOptions(policy: MetadataPolicy, onPolicyChange: (MetadataPolicy) -> Unit) {
    RadioGroup {
        RadioOptionRow(
            title = stringResource(R.string.shell_metadata_keep),
            description = stringResource(R.string.shell_metadata_keep_desc),
            selected = policy == MetadataPolicy.PRESERVE,
            onClick = { onPolicyChange(MetadataPolicy.PRESERVE) },
        )
        RadioOptionRow(
            title = stringResource(R.string.shell_metadata_remove),
            description = stringResource(R.string.shell_metadata_remove_desc),
            selected = policy == MetadataPolicy.REMOVE,
            onClick = { onPolicyChange(MetadataPolicy.REMOVE) },
        )
    }
}

package app.photocompressor.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import app.photocompressor.R
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.JobSettings
import app.photocompressor.model.MetadataPolicy
import app.photocompressor.model.OutputFormatChoice
import app.photocompressor.model.ResizeSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Implementation of [CompressionOptionsPanel]. Stateless with respect to [settings]; only transient UI state
 * (expanded sections, text being typed, last-used values for switching back) is kept locally.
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
    val updateCompression: (CompressionSettings) -> Unit = { onSettingsChange(settings.copy(compression = it)) }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ModeSection(
            compression = compression,
            onChange = updateCompression,
            sourceFormats = sourceFormats,
            isBatch = isBatch,
        )

        val hasAdvancedChanges = compression.resize != ResizeSpec.None ||
            compression.outputFormat != OutputFormatChoice.ORIGINAL ||
            compression.metadata != MetadataPolicy.PRESERVE
        var advancedExpanded by rememberSaveable { mutableStateOf(hasAdvancedChanges) }
        AdvancedHeader(
            expanded = advancedExpanded,
            summary = advancedSummary(compression),
            onToggle = { advancedExpanded = !advancedExpanded },
        )
        AnimatedVisibility(
            visible = advancedExpanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ResizeSection(compression = compression, onChange = updateCompression)
                FormatSection(
                    compression = compression,
                    onChange = updateCompression,
                    sourceFormats = sourceFormats,
                    canEncodeHeic = canEncodeHeic,
                )
                MetadataSection(compression = compression, onChange = updateCompression)
            }
        }

        if (showSaveOptions) {
            SaveSection(
                save = settings.save,
                onChange = { onSettingsChange(settings.copy(save = it)) },
                isBatch = isBatch,
            )
        }
    }
}

@Composable
private fun AdvancedHeader(expanded: Boolean, summary: String, onToggle: () -> Unit) {
    val state = stringResource(if (expanded) R.string.shell_state_expanded else R.string.shell_state_collapsed)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = state }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Tune, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.shell_advanced_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
            )
        }
    }
}

@Composable
private fun advancedSummary(compression: CompressionSettings): String {
    val resize = when (val r = compression.resize) {
        ResizeSpec.None -> stringResource(R.string.shell_summary_resize_none)
        is ResizeSpec.Percent -> stringResource(R.string.shell_summary_resize_percent, r.percent)
        is ResizeSpec.MaxDimensions -> stringResource(
            R.string.shell_summary_resize_max,
            r.maxWidth?.toString() ?: "–",
            r.maxHeight?.toString() ?: "–",
        )
        is ResizeSpec.Exact -> stringResource(R.string.shell_summary_resize_exact, Fmt.dimensions(r.width, r.height))
    }
    val format = when (compression.outputFormat) {
        OutputFormatChoice.ORIGINAL -> stringResource(R.string.shell_summary_format_original)
        else -> outputFormatLabel(compression.outputFormat)
    }
    val metadata = stringResource(
        if (compression.metadata == MetadataPolicy.PRESERVE) R.string.shell_summary_metadata_keep
        else R.string.shell_summary_metadata_remove,
    )
    return listOf(resize, format, metadata).joinToString(" · ")
}

/** Short display label of an output format choice. */
@Composable
internal fun outputFormatLabel(choice: OutputFormatChoice): String = when (choice) {
    OutputFormatChoice.ORIGINAL -> stringResource(R.string.shell_format_original)
    OutputFormatChoice.JPEG -> ImageFormat.JPEG.displayName
    OutputFormatChoice.PNG -> ImageFormat.PNG.displayName
    OutputFormatChoice.WEBP -> ImageFormat.WEBP.displayName
    OutputFormatChoice.HEIC -> ImageFormat.HEIC.displayName
}

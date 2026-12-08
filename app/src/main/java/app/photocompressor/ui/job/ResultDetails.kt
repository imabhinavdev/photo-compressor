package app.photocompressor.ui.job

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem
import app.photocompressor.model.SaveMode
import app.photocompressor.model.Savings
import app.photocompressor.ui.components.Fmt

/** Headline for an item that has a saved output; wording never conflates copies with freed space. */
@Composable
fun JobItem.outputHeadline(saveMode: SaveMode): String = when {
    status == ItemStatus.REPLACED -> stringResource(R.string.flows_result_replaced)
    status == ItemStatus.TARGET_NOT_MET -> stringResource(R.string.flows_result_closest_saved)
    originalDeletionPending -> stringResource(R.string.flows_result_new_format_saved)
    saveMode == SaveMode.COPY -> stringResource(R.string.flows_result_copy_saved)
    else -> stringResource(R.string.flows_result_saved_new_file)
}

/**
 * Original vs output sizes, savings and dimensions/formats for one item with an output.
 * "Space freed" appears only for REPLACED items (actual bytes freed); copies show potential savings.
 */
@Composable
fun ItemSizeDetails(item: JobItem, modifier: Modifier = Modifier) {
    val original = item.originalBytes
    val output = item.outputBytes
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (original != null && output != null) {
            Row(Modifier.fillMaxWidth()) {
                SizeCell(stringResource(R.string.flows_label_original), Fmt.bytes(original), Modifier.weight(1f))
                Text("→", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(0.3f), textAlign = TextAlign.Center)
                SizeCell(stringResource(R.string.flows_label_compressed), Fmt.bytes(output), Modifier.weight(1f))
            }
            val saved = Savings.bytesSaved(original, output)
            val pct = Fmt.percent(Savings.reductionPercent(original, output))
            when {
                saved < 0 -> Text(
                    stringResource(R.string.flows_result_larger, Fmt.bytes(-saved)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                item.status == ItemStatus.REPLACED -> Text(
                    stringResource(R.string.flows_result_space_freed, Fmt.bytes(item.freedBytes.takeIf { it > 0 } ?: saved), pct),
                    style = MaterialTheme.typography.titleSmall,
                )
                else -> {
                    Text(
                        stringResource(R.string.flows_result_smaller_by, Fmt.bytes(saved), pct),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        stringResource(
                            if (item.originalDeletionPending) R.string.flows_result_potential_note_pending
                            else R.string.flows_result_potential_note,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        FactLine(
            stringResource(R.string.flows_label_original),
            dimsAndFormat(item.originalWidth, item.originalHeight, item.originalFormat),
        )
        if (item.outputUri != null) {
            FactLine(
                stringResource(R.string.flows_label_compressed),
                dimsAndFormat(item.outputWidth, item.outputHeight, item.outputFormat),
            )
            val location = listOfNotNull(item.outputLocation, item.outputDisplayName).joinToString(" / ")
            if (location.isNotBlank()) FactLine(stringResource(R.string.flows_label_saved_to), location)
        }
        if (item.freedBytes > 0 && item.status != ItemStatus.REPLACED) {
            FactLine(stringResource(R.string.flows_label_space_freed), Fmt.bytes(item.freedBytes))
        }
    }
}

@Composable
private fun SizeCell(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun FactLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
    }
}

@Composable
private fun dimsAndFormat(width: Int?, height: Int?, format: ImageFormat?): String {
    val parts = buildList {
        if (width != null && height != null) add(Fmt.dimensions(width, height))
        format?.let { add(it.displayName) }
    }
    return if (parts.isEmpty()) stringResource(R.string.flows_unknown) else parts.joinToString(" · ")
}

/** One-line "2.1 MB → 900 KB · 57.1% smaller" summary for list rows, or null when there is no output. */
@Composable
fun JobItem.sizeSummary(): String? {
    val original = originalBytes ?: return null
    val output = outputBytes ?: return null
    if (outputUri == null) return null
    val saved = Savings.bytesSaved(original, output)
    val change = if (saved >= 0) {
        stringResource(R.string.flows_row_smaller, Fmt.percent(Savings.reductionPercent(original, output)))
    } else {
        stringResource(R.string.flows_row_larger, Fmt.percent(-Savings.reductionPercent(original, output)))
    }
    return "${Fmt.bytes(original)} → ${Fmt.bytes(output)} · $change"
}

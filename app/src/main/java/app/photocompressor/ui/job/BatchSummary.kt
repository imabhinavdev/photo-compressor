package app.photocompressor.ui.job

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.JobStatus
import app.photocompressor.model.SaveMode
import app.photocompressor.ui.components.Fmt
import app.photocompressor.ui.components.UriThumbnail

/** Totals for a finished (or canceled) batch. Only non-zero counts are listed. */
@Composable
fun BatchSummaryCard(snapshot: JobSnapshot, modifier: Modifier = Modifier) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (snapshot.status == JobStatus.CANCELED) R.string.flows_summary_canceled else R.string.flows_summary_done),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            if (snapshot.status == JobStatus.CANCELED) {
                Text(stringResource(R.string.flows_summary_canceled_body), style = MaterialTheme.typography.bodyMedium)
            }
            val counts = listOf(
                R.string.flows_count_selected to snapshot.total,
                R.string.flows_count_compressed to snapshot.compressed,
                R.string.flows_count_replaced to snapshot.replaced,
                R.string.flows_count_skipped to snapshot.skipped,
                R.string.flows_count_target_not_met to snapshot.targetNotMet,
                R.string.flows_count_not_replaced to snapshot.notReplaced,
                R.string.flows_count_failed to snapshot.failed,
                R.string.flows_count_canceled to snapshot.canceled,
            ).filter { it.second > 0 }
            counts.forEach { (label, value) -> FactLine(stringResource(label), value.toString()) }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SavingsSection(snapshot)
        }
    }
}

@Composable
private fun SavingsSection(snapshot: JobSnapshot) {
    if (snapshot.comparableOriginalBytes <= 0) {
        Text(stringResource(R.string.flows_summary_no_outputs), style = MaterialTheme.typography.bodyMedium)
    } else {
        FactLine(stringResource(R.string.flows_summary_original_total), Fmt.bytes(snapshot.comparableOriginalBytes))
        FactLine(stringResource(R.string.flows_summary_output_total), Fmt.bytes(snapshot.comparableOutputBytes))
        val saved = snapshot.potentialSavedBytes
        val pct = Fmt.percent(snapshot.reductionPercent)
        if (saved < 0) {
            Text(
                stringResource(R.string.flows_summary_larger, Fmt.bytes(-saved)),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else if (snapshot.settings.save.mode == SaveMode.COPY) {
            Text(stringResource(R.string.flows_summary_potential, Fmt.bytes(saved), pct), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.flows_summary_potential_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(stringResource(R.string.flows_summary_reduction, Fmt.bytes(saved), pct), style = MaterialTheme.typography.titleSmall)
        }
    }
    if (snapshot.freedBytes > 0) {
        Text(
            stringResource(R.string.flows_summary_freed, Fmt.bytes(snapshot.freedBytes)),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** Follow-up actions for a finished batch; each appears only when it applies. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchActions(
    retryFailedCount: Int,
    notReplacedCount: Int,
    keepClosestCount: Int,
    canOpenSaved: Boolean,
    openSavedLabel: String,
    busy: Boolean,
    onRetryFailed: () -> Unit,
    onSaveCopies: () -> Unit,
    onKeepClosest: () -> Unit,
    onOpenSaved: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (retryFailedCount > 0) {
            FilledTonalButton(onClick = onRetryFailed, enabled = !busy) {
                Text(pluralStringResource(R.plurals.flows_retry_failed, retryFailedCount, retryFailedCount))
            }
        }
        if (notReplacedCount > 0) {
            FilledTonalButton(onClick = onSaveCopies, enabled = !busy) {
                Text(pluralStringResource(R.plurals.flows_save_copies_instead, notReplacedCount, notReplacedCount))
            }
        }
        if (keepClosestCount > 0) {
            FilledTonalButton(onClick = onKeepClosest, enabled = !busy) {
                Text(pluralStringResource(R.plurals.flows_keep_closest, keepClosestCount, keepClosestCount))
            }
        }
        if (canOpenSaved) {
            OutlinedButton(onClick = onOpenSaved) { Text(openSavedLabel) }
        }
        Button(onClick = onDone) { Text(stringResource(R.string.flows_done)) }
    }
}

@Composable
fun FilterChipsRow(view: ItemsView, onSelect: (ItemFilter) -> Unit, modifier: Modifier = Modifier) {
    val visibleFilters = ItemFilter.entries.filter { it == ItemFilter.ALL || (view.counts[it] ?: 0) > 0 }
    LazyRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(visibleFilters, key = { it.name }) { filter ->
            FilterChip(
                selected = view.filter == filter,
                onClick = { onSelect(filter) },
                label = { Text("${stringResource(filter.labelRes())} (${view.counts[filter] ?: 0})") },
            )
        }
    }
}

/** One item row: thumbnail (output if present, else source), name, before → after, status chip with text. */
@Composable
fun BatchItemRow(item: JobItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        UriThumbnail(
            uri = Uri.parse(item.outputUri ?: item.sourceUri),
            contentDescription = null,
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
            targetSizePx = 160,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val secondary = item.sizeSummary() ?: item.secondaryText()
            secondary?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        StatusChip(item.status)
    }
}

/** Row subtitle for items without an output: their reason, or the original size while waiting. */
@Composable
private fun JobItem.secondaryText(): String? = when (status) {
    ItemStatus.PENDING, ItemStatus.PROCESSING, ItemStatus.CANCELED -> originalBytes?.let { Fmt.bytes(it) }
    ItemStatus.SKIPPED -> if (reason == ItemReason.ALREADY_OPTIMIZED) {
        stringResource(R.string.flows_row_already_optimized)
    } else {
        reasonText()
    }
    else -> reasonText()
}

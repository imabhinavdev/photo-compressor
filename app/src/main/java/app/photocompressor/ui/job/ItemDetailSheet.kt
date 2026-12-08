package app.photocompressor.ui.job

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.TargetUnmetPolicy

/** Per-item details for batch results: sizes, reason/suggestion, comparison, open/share and item retry. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ItemDetailSheet(
    item: JobItem,
    snapshot: JobSnapshot,
    busy: Boolean,
    actions: ItemActions,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(item.displayName, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            StatusChip(item.status)
            if (item.outputUri != null) {
                Text(item.outputHeadline(snapshot.settings.save.mode), style = MaterialTheme.typography.titleSmall)
            }
            when {
                item.status == ItemStatus.SKIPPED && item.reason == ItemReason.ALREADY_OPTIMIZED ->
                    Text(stringResource(R.string.flows_skipped_optimized_body), style = MaterialTheme.typography.bodyMedium)
                item.status in PROBLEM_STATUSES || item.status == ItemStatus.SKIPPED -> {
                    Text(item.reasonText(), style = MaterialTheme.typography.bodyMedium)
                    item.reason.suggestionRes()?.let {
                        Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                else -> item.message?.takeIf { it.isNotBlank() }?.let {
                    Text(stringResource(R.string.flows_label_notes, it), style = MaterialTheme.typography.bodySmall)
                }
            }
            ItemSizeDetails(item)
            if (item.outputUri != null) {
                ComparisonCard(item)
                OutputActions(item, actions)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (item.status) {
                    ItemStatus.FAILED, ItemStatus.CANCELED -> FilledTonalButton(onClick = { actions.onRetry(item) }, enabled = !busy) {
                        Text(stringResource(R.string.flows_try_again))
                    }
                    ItemStatus.NOT_REPLACED -> FilledTonalButton(onClick = { actions.onSaveCopy(item) }, enabled = !busy) {
                        Text(stringResource(R.string.flows_save_copy_instead))
                    }
                    ItemStatus.TARGET_NOT_MET ->
                        if (item.outputUri == null && snapshot.settings.compression.targetUnmet == TargetUnmetPolicy.SKIP) {
                            FilledTonalButton(onClick = { actions.onKeepClosest(item) }, enabled = !busy) {
                                Text(stringResource(R.string.flows_keep_closest_one))
                            }
                        }
                    else -> Unit
                }
            }
        }
    }
}

private val PROBLEM_STATUSES = setOf(ItemStatus.FAILED, ItemStatus.TARGET_NOT_MET, ItemStatus.NOT_REPLACED)

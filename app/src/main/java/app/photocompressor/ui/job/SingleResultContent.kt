package app.photocompressor.ui.job

import app.photocompressor.ui.video.VideoResultPreview
import app.photocompressor.LocalIsVideo
import app.photocompressor.mediaString
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.TargetUnmetPolicy

/** Callbacks shared by the single result screen and the batch item sheet. */
class ItemActions(
    val onOpen: (JobItem) -> Unit,
    val onShare: (JobItem) -> Unit,
    val onRetry: (JobItem) -> Unit,
    val onKeepClosest: (JobItem) -> Unit,
    val onSaveCopy: (JobItem) -> Unit,
)

/** The finished state of a SINGLE job (content of a scrolling column). */
@Composable
fun SingleResultContent(
    snapshot: JobSnapshot,
    item: JobItem,
    busy: Boolean,
    actions: ItemActions,
    onAdjustSettings: () -> Unit,
    onCompressAnother: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        when {
            item.outputUri != null && (item.status == ItemStatus.COMPRESSED || item.status == ItemStatus.REPLACED ||
                item.status == ItemStatus.TARGET_NOT_MET) -> {
                OutputResultCard(snapshot, item)
                ComparisonCard(item)
                OutputActions(item, actions)
                OutlinedButton(onClick = onCompressAnother, modifier = Modifier.fillMaxWidth()) {
                    Text(mediaString(R.string.flows_compress_another))
                }
            }
            item.status == ItemStatus.SKIPPED -> {
                MessageCard(
                    icon = Icons.Outlined.CheckCircle,
                    title = mediaString(
                        if (item.reason == ItemReason.ALREADY_OPTIMIZED) R.string.flows_skipped_optimized_title
                        else R.string.flows_skipped_title,
                    ),
                    body = if (item.reason == ItemReason.ALREADY_OPTIMIZED) {
                        mediaString(R.string.flows_skipped_optimized_body)
                    } else {
                        item.reasonText()
                    },
                    suggestion = item.reason.suggestionRes()?.let { mediaString(it) },
                    footer = mediaString(R.string.flows_original_unchanged),
                )
                Button(onClick = onCompressAnother, modifier = Modifier.fillMaxWidth()) {
                    Text(mediaString(R.string.flows_compress_another))
                }
            }
            item.status == ItemStatus.CANCELED -> {
                MessageCard(
                    icon = Icons.Outlined.Info,
                    title = mediaString(R.string.flows_single_canceled_title),
                    body = mediaString(R.string.flows_single_canceled_body),
                )
                ProblemActions(snapshot, item, busy, actions, onAdjustSettings, onCompressAnother)
            }
            else -> {
                val title = when (item.status) {
                    ItemStatus.TARGET_NOT_MET -> R.string.flows_problem_target_title
                    ItemStatus.NOT_REPLACED -> R.string.flows_problem_not_replaced_title
                    else -> R.string.flows_problem_failed_title
                }
                MessageCard(
                    icon = if (item.status == ItemStatus.FAILED) Icons.Outlined.ErrorOutline else Icons.Outlined.WarningAmber,
                    title = mediaString(title),
                    body = item.reasonText(),
                    suggestion = item.reason.suggestionRes()?.let { mediaString(it) },
                    footer = mediaString(R.string.flows_original_unchanged),
                )
                ProblemActions(snapshot, item, busy, actions, onAdjustSettings, onCompressAnother)
            }
        }
    }
}

@Composable
private fun OutputResultCard(snapshot: JobSnapshot, item: JobItem) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    if (item.status == ItemStatus.TARGET_NOT_MET) Icons.Outlined.WarningAmber else Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    item.outputHeadline(snapshot.settings.save.mode),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
            }
            StatusChip(item.status)
            ItemSizeDetails(item)
            item.message?.takeIf { it.isNotBlank() }?.let {
                Text(
                    mediaString(R.string.flows_label_notes, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun ComparisonCard(item: JobItem) {
    val outputUri = item.outputUri?.let(Uri::parse) ?: return
    val replacedInPlace = item.status == ItemStatus.REPLACED || item.sourceUri == item.outputUri
    if (LocalIsVideo.current) {
        VideoResultPreview(original = if (replacedInPlace) null else Uri.parse(item.sourceUri), compressed = outputUri)
        return
    }
    BeforeAfterComparison(
        beforeUri = if (replacedInPlace) null else Uri.parse(item.sourceUri),
        afterUri = outputUri,
        beforeBytes = item.originalBytes,
        afterBytes = item.outputBytes,
        beforeUnavailableNote = if (replacedInPlace) mediaString(R.string.flows_compare_replaced_note) else null,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OutputActions(item: JobItem, actions: ItemActions) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { actions.onOpen(item) }) {
            Icon(Icons.Outlined.OpenInNew, null, Modifier.size(ButtonDefaults.IconSize))
            Text(mediaString(R.string.flows_open), Modifier.padding(start = 8.dp))
        }
        FilledTonalButton(onClick = { actions.onShare(item) }) {
            Icon(Icons.Outlined.Share, null, Modifier.size(ButtonDefaults.IconSize))
            Text(mediaString(R.string.flows_share), Modifier.padding(start = 8.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProblemActions(
    snapshot: JobSnapshot,
    item: JobItem,
    busy: Boolean,
    actions: ItemActions,
    onAdjustSettings: () -> Unit,
    onCompressAnother: () -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (item.status) {
            ItemStatus.TARGET_NOT_MET -> if (snapshot.settings.compression.targetUnmet == TargetUnmetPolicy.SKIP) {
                Button(onClick = { actions.onKeepClosest(item) }, enabled = !busy) {
                    Text(mediaString(R.string.flows_keep_closest_one))
                }
            }
            ItemStatus.NOT_REPLACED -> Button(onClick = { actions.onSaveCopy(item) }, enabled = !busy) {
                Text(mediaString(R.string.flows_save_copy_instead))
            }
            ItemStatus.FAILED, ItemStatus.CANCELED -> Button(onClick = { actions.onRetry(item) }, enabled = !busy) {
                Text(mediaString(R.string.flows_try_again))
            }
            else -> Unit
        }
        if (item.status.isRetryable) {
            OutlinedButton(onClick = onAdjustSettings, enabled = !busy) { Text(mediaString(R.string.flows_adjust_settings)) }
        }
        TextButton(onClick = onCompressAnother) { Text(mediaString(R.string.flows_compress_another)) }
    }
}

@Composable
fun MessageCard(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    suggestion: String? = null,
    footer: String? = null,
) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            }
            Text(body, style = MaterialTheme.typography.bodyMedium)
            suggestion?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            footer?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

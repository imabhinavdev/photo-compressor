package app.photocompressor.ui.job

import kotlin.math.roundToInt
import app.photocompressor.LocalIsVideo
import app.photocompressor.jobs.ItemProgress
import app.photocompressor.mediaString
import app.photocompressor.mediaPlural
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.JobStatus
import app.photocompressor.model.SaveMode
import app.photocompressor.ui.components.Fmt

/**
 * Live progress for an active job. Reads only the aggregate [snapshot] so ticks never touch the item list.
 */
@Composable
fun ProgressHeader(snapshot: JobSnapshot, itemProgress: ItemProgress?, onCancel: () -> Unit, cancelEnabled: Boolean, modifier: Modifier = Modifier) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val scanning = snapshot.status == JobStatus.SCANNING
            val title = when {
                scanning -> mediaPlural(R.plurals.flows_progress_scanning, snapshot.total, snapshot.total)
                snapshot.status == JobStatus.QUEUED -> mediaString(R.string.flows_progress_queued)
                snapshot.kind == JobKind.SINGLE -> mediaString(R.string.flows_progress_single)
                else -> mediaString(R.string.flows_progress_count, snapshot.processed, snapshot.total)
            }
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
            val single = snapshot.kind == JobKind.SINGLE
            if (scanning || snapshot.total == 0 || (single && itemProgress == null)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                val progress = (snapshot.processed + (itemProgress?.fraction ?: 0f)) / snapshot.total
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
            if (LocalIsVideo.current && !single && snapshot.status == JobStatus.RUNNING) {
                // Between two videos there is no live progress: keep showing the last estimate.
                var lastLeft by remember(snapshot.jobId) { mutableStateOf<Long?>(null) }
                val left = itemProgress?.jobRemainingMs ?: lastLeft
                SideEffect { lastLeft = left }
                Text(
                    if (left == null) mediaString(R.string.video_total_left_unknown)
                    else mediaString(R.string.video_total_left, timeText(left)),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            snapshot.currentItemName?.let {
                Text(
                    mediaString(if (scanning) R.string.flows_progress_scanning_folder else R.string.flows_progress_current, it),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            itemProgress?.let {
                Text(itemProgressText(it, single), style = MaterialTheme.typography.bodyMedium)
            }
            if (snapshot.kind == JobKind.BATCH) {
                ProgressCounts(snapshot)
                if (snapshot.comparableOriginalBytes > 0) {
                    Text(
                        savingsSoFarText(snapshot),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Text(
                mediaString(R.string.flows_progress_background_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onCancel, enabled = cancelEnabled, modifier = Modifier.align(Alignment.End)) {
                Text(mediaString(R.string.flows_cancel_job))
            }
        }
    }
}

/** "42% · about 3 minutes left" for a single video. In a batch only "This video: 42%", as the time shown is the total. */
@Composable
private fun itemProgressText(progress: ItemProgress, single: Boolean): String {
    if (progress.fraction >= 1f) return mediaString(R.string.video_saving)
    val percent = (progress.fraction * 100).toInt()
    if (!single) return mediaString(R.string.video_this_percent, percent)
    val left = progress.remainingMs ?: return mediaString(R.string.video_percent, percent)
    return mediaString(R.string.video_percent_left, percent, timeText(left))
}

/** "about 3 minutes" or "less than a minute". */
@Composable
private fun timeText(ms: Long): String {
    val minutes = (ms / 60_000.0).roundToInt()
    return if (minutes < 1) mediaString(R.string.video_less_than_minute) else mediaPlural(R.plurals.video_minutes, minutes, minutes)
}

@Composable
private fun savingsSoFarText(snapshot: JobSnapshot): String {
    val saved = snapshot.potentialSavedBytes
    val res = if (snapshot.settings.save.mode == SaveMode.REPLACE) R.string.flows_progress_reduced_so_far
    else R.string.flows_progress_saved_so_far
    return mediaString(res, Fmt.bytes(saved))
}

@Composable
private fun ProgressCounts(snapshot: JobSnapshot) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CountLabel(mediaString(R.string.flows_count_compressed), snapshot.compressed + snapshot.replaced)
        CountLabel(mediaString(R.string.flows_count_skipped), snapshot.skipped)
        CountLabel(mediaString(R.string.flows_count_failed), snapshot.failed)
        val attention = snapshot.targetNotMet + snapshot.notReplaced
        if (attention > 0) CountLabel(mediaString(R.string.flows_count_attention), attention)
    }
}

@Composable
private fun CountLabel(label: String, value: Int) {
    Column {
        Text(value.toString(), style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun CancelJobDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(mediaString(R.string.flows_cancel_title)) },
        text = { Text(mediaString(R.string.flows_cancel_body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(mediaString(R.string.flows_cancel_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(mediaString(R.string.flows_cancel_keep_going)) } },
    )
}

/** PAUSED_LOW_STORAGE / INTERRUPTED: explains why, how many remain, and offers Resume. Never shown as done. */
@Composable
fun ResumableCard(
    snapshot: JobSnapshot,
    busy: Boolean,
    onResume: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val paused = snapshot.status == JobStatus.PAUSED_LOW_STORAGE
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                mediaString(if (paused) R.string.flows_paused_title else R.string.flows_interrupted_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                snapshot.statusMessage?.takeIf { it.isNotBlank() }
                    ?: mediaString(if (paused) R.string.flows_paused_body else R.string.flows_interrupted_body),
                style = MaterialTheme.typography.bodyMedium,
            )
            val remaining = snapshot.pending + snapshot.processing
            Text(
                mediaPlural(R.plurals.flows_remaining, remaining, remaining, snapshot.processed),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (paused) {
                Text(mediaString(R.string.flows_paused_hint), style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
                TextButton(onClick = onStop, enabled = !busy) { Text(mediaString(R.string.flows_stop_job)) }
                Button(onClick = onResume, enabled = !busy) { Text(mediaString(R.string.flows_resume)) }
            }
        }
    }
}

/** Converted originals awaiting explicit deletion (REPLACE mode with a format change). */
@Composable
fun PendingDeletionCard(count: Int, busy: Boolean, onDelete: () -> Unit, onKeep: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                mediaPlural(R.plurals.flows_pending_title, count, count),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(mediaPlural(R.plurals.flows_pending_body, count, count), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
                TextButton(onClick = onKeep, enabled = !busy) { Text(mediaString(R.string.flows_pending_keep)) }
                Button(onClick = onDelete, enabled = !busy) {
                    Text(mediaPlural(R.plurals.flows_pending_delete, count, count))
                }
            }
        }
    }
}

@Composable
fun ConfirmDeleteOriginalsDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(mediaPlural(R.plurals.flows_delete_title, count, count)) },
        text = { Text(mediaPlural(R.plurals.flows_delete_body, count, count)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(mediaString(R.string.flows_delete_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(mediaString(R.string.flows_cancel)) } },
    )
}

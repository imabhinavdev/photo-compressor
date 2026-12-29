package app.photocompressor.ui.home

import androidx.compose.runtime.CompositionLocalProvider
import app.photocompressor.LocalIsVideo
import app.photocompressor.mediaString
import app.photocompressor.mediaPlural
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.JobStatus
import app.photocompressor.ui.components.Fmt

/** Compact card listing active / resumable jobs, or the last finished job's summary. Rows open the job. */
@Composable
internal fun RecentJobsCard(
    recent: HomeRecent,
    resuming: Set<Long>,
    onOpenJob: (Long) -> Unit,
    onResume: (Long) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                mediaString(R.string.shell_recent_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .semantics { heading() },
            )
            val rows = recent.active.map { it to RowKind.ACTIVE } +
                recent.resumable.map { it to RowKind.RESUMABLE } +
                listOfNotNull(recent.lastFinished).map { it to RowKind.FINISHED }
            rows.forEachIndexed { index, (job, kind) ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                CompositionLocalProvider(LocalIsVideo provides job.settings.isVideo) { when (kind) {
                    RowKind.ACTIVE -> ActiveJobRow(job, onOpen = { onOpenJob(job.jobId) })
                    RowKind.RESUMABLE -> ResumableJobRow(
                        job = job,
                        resuming = job.jobId in resuming,
                        onOpen = { onOpenJob(job.jobId) },
                        onResume = { onResume(job.jobId) },
                    )
                    RowKind.FINISHED -> FinishedJobRow(job, onOpen = { onOpenJob(job.jobId) })
                } }
            }
        }
    }
}

private enum class RowKind { ACTIVE, RESUMABLE, FINISHED }

@Composable
private fun JobRow(onOpen: () -> Unit, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClickLabel = mediaString(R.string.shell_recent_open), onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { content() }
}

@Composable
private fun ActiveJobRow(job: JobSnapshot, onOpen: () -> Unit) = JobRow(onOpen) {
    val title = when {
        job.status == JobStatus.SCANNING -> mediaString(R.string.shell_recent_scanning)
        job.kind == JobKind.SINGLE -> mediaString(R.string.shell_recent_active_single)
        else -> mediaString(R.string.shell_recent_active_batch)
    }
    Text(title, style = MaterialTheme.typography.titleMedium)
    when {
        job.status == JobStatus.SCANNING -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                mediaPlural(R.plurals.shell_recent_found, job.total, job.total),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        job.total <= 0 || job.status == JobStatus.QUEUED && job.processed == 0 -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(mediaString(R.string.shell_recent_starting), style = MaterialTheme.typography.bodyMedium)
        }
        else -> {
            LinearProgressIndicator(
                progress = { (job.processed.toFloat() / job.total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                mediaString(
                    R.string.shell_recent_progress,
                    job.processed,
                    job.total,
                    job.skipped,
                    job.failed,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    job.currentItemName?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ResumableJobRow(job: JobSnapshot, resuming: Boolean, onOpen: () -> Unit, onResume: () -> Unit) =
    JobRow(onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    mediaString(
                        if (job.status == JobStatus.PAUSED_LOW_STORAGE) R.string.shell_recent_paused_storage
                        else R.string.shell_recent_interrupted,
                    ),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    mediaString(R.string.shell_recent_done_of, job.processed, job.total),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(Modifier.width(12.dp))
            FilledTonalButton(onClick = onResume, enabled = !resuming) {
                Text(mediaString(R.string.shell_recent_resume))
            }
        }
        job.statusMessage?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

@Composable
private fun FinishedJobRow(job: JobSnapshot, onOpen: () -> Unit) = JobRow(onOpen) {
    Text(
        mediaString(
            if (job.status == JobStatus.CANCELED) R.string.shell_recent_last_canceled
            else R.string.shell_recent_last_done,
        ),
        style = MaterialTheme.typography.titleMedium,
    )
    Text(
        mediaString(
            R.string.shell_recent_counts,
            job.compressed + job.replaced,
            job.skipped,
            job.failed,
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
    val attention = job.targetNotMet + job.notReplaced
    if (attention > 0) {
        Text(
            mediaPlural(R.plurals.shell_recent_attention, attention, attention),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    val saved = job.potentialSavedBytes
    if (job.comparableOriginalBytes > 0 && saved > 0) {
        // Copies don't free space by themselves: label this as the reduction of the compressed versions.
        Text(
            mediaString(R.string.shell_recent_smaller, Fmt.bytes(saved), Fmt.percent(job.reductionPercent)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    if (job.freedBytes > 0) {
        Text(
            mediaString(R.string.shell_recent_freed, Fmt.bytes(job.freedBytes)),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

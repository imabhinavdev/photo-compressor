package app.photocompressor.jobs

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * How far the file currently being compressed is. [remainingMs] is for this file, [jobRemainingMs] for it and
 * everything still waiting in the job. Both are null until they can be estimated.
 */
data class ItemProgress(val itemId: Long, val fraction: Float, val remainingMs: Long?, val jobRemainingMs: Long?)

/** Live per-file progress of running video jobs, by job id. Kept in memory only: it changes several times a second. */
class ItemProgressTracker {
    private val _active = MutableStateFlow<Map<Long, ItemProgress>>(emptyMap())
    val active: StateFlow<Map<Long, ItemProgress>> = _active.asStateFlow()

    internal fun reporter(jobId: Long, itemId: Long, itemBytes: Long?, queued: QueuedWork, pace: JobPace): (Float) -> Unit {
        val start = SystemClock.elapsedRealtime()
        var finished = false
        return { fraction ->
            val elapsed = SystemClock.elapsedRealtime() - start
            val progress = ItemProgress(
                itemId = itemId,
                fraction = fraction.coerceIn(0f, 1f),
                remainingMs = estimateRemainingMs(elapsed, fraction),
                jobRemainingMs = pace.remainingMs(elapsed, fraction, itemBytes, queued),
            )
            _active.update { it + (jobId to progress) }
            if (fraction >= 1f && !finished) {
                finished = true
                pace.finished(elapsed, itemBytes, queued)
            }
        }
    }

    fun clear(jobId: Long) = _active.update { it - jobId }
}

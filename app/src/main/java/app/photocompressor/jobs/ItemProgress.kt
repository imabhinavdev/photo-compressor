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

/** Remaining time at the speed seen so far, or null while there is too little to go on. */
internal fun estimateRemainingMs(elapsedMs: Long, fraction: Float): Long? =
    if (elapsedMs < 2_000 || fraction < 0.03f) null else (elapsedMs * (1.0 - fraction.coerceAtMost(1f)) / fraction).toLong()

/** Files still waiting behind the current one. [knownBytes] adds up the [count] - [unknownSizes] files with a known size. */
internal data class QueuedWork(val count: Int, val knownBytes: Long, val unknownSizes: Int) {
    companion object {
        val NONE = QueuedWork(0, 0, 0)
    }
}

/**
 * Speed of one run of a job, used to estimate the time left for all of its files. File size stands in for the
 * amount of work; a file of unknown size counts as an average one.
 */
internal class JobPace {
    private var doneMs = 0L
    private var doneBytes = 0L
    private var doneCount = 0

    fun finished(elapsedMs: Long, itemBytes: Long?, queued: QueuedWork) {
        doneBytes += sizeOf(itemBytes, queued)
        doneMs += elapsedMs
        doneCount++
    }

    /** Time left for the current file and the [queued] ones, or null while there is too little to go on. */
    fun remainingMs(elapsedMs: Long, fraction: Float, itemBytes: Long?, queued: QueuedWork): Long? {
        val done = fraction.coerceIn(0f, 1f).toDouble()
        val current = estimateRemainingMs(elapsedMs, fraction)
        if (current == null && doneCount == 0) return null
        val size = sizeOf(itemBytes, queued)
        // Early readings of a new file are unreliable, so until then only finished files set the speed.
        val msPerByte = if (current == null) doneMs.toDouble() / doneBytes else (doneMs + elapsedMs) / (doneBytes + size * done)
        val waiting = queued.knownBytes + queued.unknownSizes.toDouble() * typicalSize(itemBytes, queued)
        return ((current ?: (size * (1 - done) * msPerByte).toLong()) + waiting * msPerByte).toLong()
    }

    private fun sizeOf(itemBytes: Long?, queued: QueuedWork): Long =
        itemBytes?.takeIf { it > 0 } ?: typicalSize(null, queued)

    private fun typicalSize(itemBytes: Long?, queued: QueuedWork): Long {
        val known = queued.count - queued.unknownSizes
        return when {
            known > 0 -> queued.knownBytes / known
            itemBytes != null && itemBytes > 0 -> itemBytes
            doneCount > 0 -> doneBytes / doneCount
            else -> 1L
        }.coerceAtLeast(1L)
    }
}

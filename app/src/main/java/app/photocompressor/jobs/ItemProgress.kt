package app.photocompressor.jobs

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** How far the file currently being compressed is. [remainingMs] is null until it can be estimated. */
data class ItemProgress(val itemId: Long, val fraction: Float, val remainingMs: Long?)

/** Live per-file progress of running video jobs, by job id. Kept in memory only: it changes several times a second. */
class ItemProgressTracker {
    private val _active = MutableStateFlow<Map<Long, ItemProgress>>(emptyMap())
    val active: StateFlow<Map<Long, ItemProgress>> = _active.asStateFlow()

    fun reporter(jobId: Long, itemId: Long): (Float) -> Unit {
        val start = SystemClock.elapsedRealtime()
        return { fraction ->
            val remaining = estimateRemainingMs(SystemClock.elapsedRealtime() - start, fraction)
            _active.update { it + (jobId to ItemProgress(itemId, fraction.coerceIn(0f, 1f), remaining)) }
        }
    }

    fun clear(jobId: Long) = _active.update { it - jobId }
}

/** Remaining time at the speed seen so far, or null while there is too little to go on. */
internal fun estimateRemainingMs(elapsedMs: Long, fraction: Float): Long? =
    if (elapsedMs < 2_000 || fraction < 0.03f) null else (elapsedMs * (1.0 - fraction.coerceAtMost(1f)) / fraction).toLong()

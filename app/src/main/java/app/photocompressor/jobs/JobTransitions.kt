package app.photocompressor.jobs

import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobStatus

/* Pure job/item status transition rules shared by the worker and the repository. */

/** How a worker that was stopped mid-run must leave the job. */
internal enum class StopOutcome {
    /** The user canceled: remaining items become CANCELED, the job CANCELED. */
    CANCELED_BY_USER,

    /** Android stopped the work: remaining items go back to PENDING, the job becomes INTERRUPTED. */
    INTERRUPTED,

    /** The job no longer exists; nothing to write. */
    GONE,
}

/**
 * Decides the stop outcome from the status recorded in the database (the repository writes CANCELED before
 * cancelling the work) and whether WorkManager reported an app-initiated cancel (e.g. the notification's
 * Cancel action, which does not go through the repository).
 */
internal fun stopOutcome(dbStatus: JobStatus?, canceledByApp: Boolean): StopOutcome = when {
    dbStatus == null -> StopOutcome.GONE
    dbStatus == JobStatus.CANCELED || canceledByApp -> StopOutcome.CANCELED_BY_USER
    else -> StopOutcome.INTERRUPTED
}

/** A job is COMPLETED only when every item is terminal; otherwise it is reported as interrupted. */
internal fun completionStatus(remainingNonTerminal: Int): JobStatus =
    if (remainingNonTerminal == 0) JobStatus.COMPLETED else JobStatus.INTERRUPTED

/** At app start: an active job with no live work is INTERRUPTED; null means "leave unchanged". */
internal fun reconciledStatus(status: JobStatus, hasLiveWork: Boolean): JobStatus? =
    if (status.isActive && !hasLiveWork) JobStatus.INTERRUPTED else null

/** Whether the worker may (re)start processing a job in [status]. */
internal fun workerMayRun(status: JobStatus?): Boolean = status != null && status != JobStatus.CANCELED

/** Status a job takes when the user re-queues work, given its current status. Running jobs keep running. */
internal fun statusOnRequeue(current: JobStatus): JobStatus =
    if (current == JobStatus.SCANNING || current == JobStatus.RUNNING) current else JobStatus.QUEUED

/** Item statuses moved to CANCELED when a job is canceled. */
internal val CANCELABLE_ITEM_STATUSES: Set<ItemStatus> = setOf(ItemStatus.PENDING, ItemStatus.PROCESSING)

/** Selects the items a retry re-queues: only retryable ones, restricted to [requested] when given. */
internal fun <T> selectRetryTargets(
    items: List<T>,
    requested: Collection<Long>?,
    id: (T) -> Long,
    status: (T) -> ItemStatus,
): List<T> {
    val wanted = requested?.toHashSet()
    return items.filter { status(it).isRetryable && (wanted == null || id(it) in wanted) }
}

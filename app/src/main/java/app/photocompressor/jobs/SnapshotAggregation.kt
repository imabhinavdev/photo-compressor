package app.photocompressor.jobs

import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSettings
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.JobStatus

/**
 * One aggregated group of a job's items, as produced by the snapshot query
 * (`GROUP BY status, hasComparableOutput`). Byte sums treat missing values as 0.
 */
internal data class ItemGroup(
    val status: ItemStatus,
    /** True if every item of the group has an output URI, original bytes and output bytes recorded. */
    val hasComparableOutput: Boolean,
    val count: Int,
    val originalBytes: Long,
    val outputBytes: Long,
    val freedBytes: Long,
    val pendingDeletions: Int,
)

/** Per-job counters and byte totals, exactly as described by the [JobSnapshot] KDoc. */
internal data class ItemTotals(
    val total: Int = 0,
    val pending: Int = 0,
    val processing: Int = 0,
    val compressed: Int = 0,
    val replaced: Int = 0,
    val skipped: Int = 0,
    val targetNotMet: Int = 0,
    val notReplaced: Int = 0,
    val failed: Int = 0,
    val canceled: Int = 0,
    val comparableOriginalBytes: Long = 0,
    val comparableOutputBytes: Long = 0,
    val freedBytes: Long = 0,
    val pendingOriginalDeletions: Int = 0,
) {
    /** Items not yet in a terminal state. */
    val remaining: Int get() = pending + processing

    companion object {
        val EMPTY = ItemTotals()
    }
}

/** Statuses whose saved outputs count towards the comparable (before/after) byte totals. */
internal val COMPARABLE_STATUSES: Set<ItemStatus> =
    setOf(ItemStatus.COMPRESSED, ItemStatus.REPLACED, ItemStatus.TARGET_NOT_MET)

/** Pure aggregation of grouped item rows into [ItemTotals]. */
internal fun aggregateGroups(groups: Iterable<ItemGroup>): ItemTotals {
    var t = ItemTotals.EMPTY
    for (g in groups) {
        t = t.copy(
            total = t.total + g.count,
            pending = t.pending + if (g.status == ItemStatus.PENDING) g.count else 0,
            processing = t.processing + if (g.status == ItemStatus.PROCESSING) g.count else 0,
            compressed = t.compressed + if (g.status == ItemStatus.COMPRESSED) g.count else 0,
            replaced = t.replaced + if (g.status == ItemStatus.REPLACED) g.count else 0,
            skipped = t.skipped + if (g.status == ItemStatus.SKIPPED) g.count else 0,
            targetNotMet = t.targetNotMet + if (g.status == ItemStatus.TARGET_NOT_MET) g.count else 0,
            notReplaced = t.notReplaced + if (g.status == ItemStatus.NOT_REPLACED) g.count else 0,
            failed = t.failed + if (g.status == ItemStatus.FAILED) g.count else 0,
            canceled = t.canceled + if (g.status == ItemStatus.CANCELED) g.count else 0,
            comparableOriginalBytes = t.comparableOriginalBytes + g.comparableOriginal(),
            comparableOutputBytes = t.comparableOutputBytes + g.comparableOutput(),
            freedBytes = t.freedBytes + g.freedBytes,
            pendingOriginalDeletions = t.pendingOriginalDeletions + g.pendingDeletions,
        )
    }
    return t
}

private fun ItemGroup.isComparable(): Boolean = hasComparableOutput && status in COMPARABLE_STATUSES
private fun ItemGroup.comparableOriginal(): Long = if (isComparable()) originalBytes else 0L
private fun ItemGroup.comparableOutput(): Long = if (isComparable()) outputBytes else 0L

/** True if an item with these values carries everything needed to compare its before/after sizes. */
internal fun hasComparableOutput(outputUri: String?, originalBytes: Long?, outputBytes: Long?): Boolean =
    outputUri != null && originalBytes != null && outputBytes != null

/** Converts in-memory items into one group per item (same semantics as the SQL aggregate). */
internal fun groupsOf(items: Iterable<JobItem>): List<ItemGroup> = items.map { item ->
    ItemGroup(
        status = item.status,
        hasComparableOutput = hasComparableOutput(item.outputUri, item.originalBytes, item.outputBytes),
        count = 1,
        originalBytes = item.originalBytes ?: 0L,
        outputBytes = item.outputBytes ?: 0L,
        freedBytes = item.freedBytes,
        pendingDeletions = if (item.originalDeletionPending) 1 else 0,
    )
}

/** Job-level columns needed to build a snapshot. */
internal data class JobHeader(
    val id: Long,
    val kind: JobKind,
    val status: JobStatus,
    val settings: JobSettings,
    val createdAtMillis: Long,
    val statusMessage: String?,
    val currentItemName: String?,
)

internal fun buildSnapshot(header: JobHeader, totals: ItemTotals): JobSnapshot = JobSnapshot(
    jobId = header.id,
    kind = header.kind,
    status = header.status,
    settings = header.settings,
    createdAtMillis = header.createdAtMillis,
    total = totals.total,
    pending = totals.pending,
    processing = totals.processing,
    compressed = totals.compressed,
    replaced = totals.replaced,
    skipped = totals.skipped,
    targetNotMet = totals.targetNotMet,
    notReplaced = totals.notReplaced,
    failed = totals.failed,
    canceled = totals.canceled,
    currentItemName = header.currentItemName,
    comparableOriginalBytes = totals.comparableOriginalBytes,
    comparableOutputBytes = totals.comparableOutputBytes,
    freedBytes = totals.freedBytes,
    pendingOriginalDeletions = totals.pendingOriginalDeletions,
    statusMessage = header.statusMessage,
)

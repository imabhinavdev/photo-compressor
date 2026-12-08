package app.photocompressor.jobs

import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSettings
import app.photocompressor.model.JobStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class SnapshotAggregationTest {

    private val items = listOf(
        item(1, ItemStatus.PENDING),
        item(2, ItemStatus.PROCESSING),
        item(3, ItemStatus.COMPRESSED, originalBytes = 1_000, outputUri = "content://o/3", outputBytes = 400),
        item(4, ItemStatus.COMPRESSED, originalBytes = 2_000, outputUri = "content://o/4", outputBytes = 1_500, deletionPending = true),
        item(5, ItemStatus.REPLACED, originalBytes = 3_000, outputUri = "content://src/5", outputBytes = 1_000, freedBytes = 2_000),
        item(6, ItemStatus.SKIPPED, originalBytes = 500),
        // TARGET_NOT_MET with a saved closest result counts as comparable...
        item(7, ItemStatus.TARGET_NOT_MET, originalBytes = 800, outputUri = "content://o/7", outputBytes = 600),
        // ...without one it does not.
        item(8, ItemStatus.TARGET_NOT_MET, originalBytes = 900),
        item(9, ItemStatus.NOT_REPLACED, originalBytes = 700),
        item(10, ItemStatus.FAILED, originalBytes = null),
        item(11, ItemStatus.CANCELED),
        // A compressed item missing its original size can't be compared.
        item(12, ItemStatus.COMPRESSED, originalBytes = null, outputUri = "content://o/12", outputBytes = 100),
        // A converted original deleted after confirmation: freed bytes count, flag cleared.
        item(13, ItemStatus.COMPRESSED, originalBytes = 4_000, outputUri = "content://o/13", outputBytes = 1_000, freedBytes = 4_000),
    )

    @Test
    fun countsEveryStatus() {
        val t = aggregateGroups(groupsOf(items))
        assertEquals(13, t.total)
        assertEquals(1, t.pending)
        assertEquals(1, t.processing)
        assertEquals(4, t.compressed)
        assertEquals(1, t.replaced)
        assertEquals(1, t.skipped)
        assertEquals(2, t.targetNotMet)
        assertEquals(1, t.notReplaced)
        assertEquals(1, t.failed)
        assertEquals(1, t.canceled)
        assertEquals(2, t.remaining)
    }

    @Test
    fun comparableBytesOnlyIncludeSavedOutputsOfCompressedReplacedOrTargetNotMet() {
        val t = aggregateGroups(groupsOf(items))
        assertEquals(1_000L + 2_000 + 3_000 + 800 + 4_000, t.comparableOriginalBytes)
        assertEquals(400L + 1_500 + 1_000 + 600 + 1_000, t.comparableOutputBytes)
    }

    @Test
    fun freedBytesAndPendingDeletions() {
        val t = aggregateGroups(groupsOf(items))
        assertEquals(6_000L, t.freedBytes)
        assertEquals(1, t.pendingOriginalDeletions)
    }

    @Test
    fun groupedRowsAggregateLikeIndividualItems() {
        // Simulates the SQL GROUP BY (status, comparable) rows.
        val grouped = groupsOf(items)
            .groupBy { it.status to it.hasComparableOutput }
            .map { (key, gs) ->
                ItemGroup(
                    status = key.first,
                    hasComparableOutput = key.second,
                    count = gs.sumOf { it.count },
                    originalBytes = gs.sumOf { it.originalBytes },
                    outputBytes = gs.sumOf { it.outputBytes },
                    freedBytes = gs.sumOf { it.freedBytes },
                    pendingDeletions = gs.sumOf { it.pendingDeletions },
                )
            }
        assertEquals(aggregateGroups(groupsOf(items)), aggregateGroups(grouped))
    }

    @Test
    fun outputOnNonComparableStatusIsIgnored() {
        // Defensive: a FAILED row that somehow kept output columns must not count.
        val t = aggregateGroups(groupsOf(listOf(item(1, ItemStatus.FAILED, 1_000, "content://o/1", 10))))
        assertEquals(0L, t.comparableOriginalBytes)
        assertEquals(0L, t.comparableOutputBytes)
    }

    @Test
    fun emptyJob() {
        assertEquals(ItemTotals.EMPTY, aggregateGroups(emptyList()))
    }

    @Test
    fun buildSnapshotCopiesHeaderAndTotals() {
        val header = JobHeader(
            id = 7, kind = JobKind.BATCH, status = JobStatus.RUNNING, settings = JobSettings(),
            createdAtMillis = 42, statusMessage = "msg", currentItemName = "IMG_1.jpg",
        )
        val s = buildSnapshot(header, aggregateGroups(groupsOf(items)))
        assertEquals(7L, s.jobId)
        assertEquals(JobStatus.RUNNING, s.status)
        assertEquals("IMG_1.jpg", s.currentItemName)
        assertEquals("msg", s.statusMessage)
        assertEquals(13, s.total)
        assertEquals(11, s.processed)
        assertEquals(10_800L - 4_500L, s.potentialSavedBytes)
        assertEquals(6_000L, s.freedBytes)
        assertEquals(1, s.pendingOriginalDeletions)
    }
}

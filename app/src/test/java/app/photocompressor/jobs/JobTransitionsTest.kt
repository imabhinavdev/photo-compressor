package app.photocompressor.jobs

import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JobTransitionsTest {

    @Test
    fun stopOutcomeUsesDatabaseCancelFlag() {
        assertEquals(StopOutcome.CANCELED_BY_USER, stopOutcome(JobStatus.CANCELED, canceledByApp = false))
        assertEquals(StopOutcome.INTERRUPTED, stopOutcome(JobStatus.RUNNING, canceledByApp = false))
        assertEquals(StopOutcome.INTERRUPTED, stopOutcome(JobStatus.SCANNING, canceledByApp = false))
    }

    @Test
    fun notificationCancelIsAUserCancel() {
        assertEquals(StopOutcome.CANCELED_BY_USER, stopOutcome(JobStatus.RUNNING, canceledByApp = true))
    }

    @Test
    fun deletedJobIsGone() {
        assertEquals(StopOutcome.GONE, stopOutcome(null, canceledByApp = true))
    }

    @Test
    fun completedOnlyWhenNothingRemains() {
        assertEquals(JobStatus.COMPLETED, completionStatus(0))
        assertEquals(JobStatus.INTERRUPTED, completionStatus(1))
    }

    @Test
    fun reconcileInterruptsOnlyActiveJobsWithoutWork() {
        assertEquals(JobStatus.INTERRUPTED, reconciledStatus(JobStatus.RUNNING, hasLiveWork = false))
        assertEquals(JobStatus.INTERRUPTED, reconciledStatus(JobStatus.QUEUED, hasLiveWork = false))
        assertEquals(JobStatus.INTERRUPTED, reconciledStatus(JobStatus.SCANNING, hasLiveWork = false))
        assertNull(reconciledStatus(JobStatus.RUNNING, hasLiveWork = true))
        assertNull(reconciledStatus(JobStatus.COMPLETED, hasLiveWork = false))
        assertNull(reconciledStatus(JobStatus.PAUSED_LOW_STORAGE, hasLiveWork = false))
        assertNull(reconciledStatus(JobStatus.CANCELED, hasLiveWork = false))
    }

    @Test
    fun workerRunsUnlessCanceledOrDeleted() {
        assertFalse(workerMayRun(null))
        assertFalse(workerMayRun(JobStatus.CANCELED))
        assertTrue(workerMayRun(JobStatus.QUEUED))
        assertTrue(workerMayRun(JobStatus.INTERRUPTED))
    }

    @Test
    fun requeueKeepsRunningJobsRunning() {
        assertEquals(JobStatus.RUNNING, statusOnRequeue(JobStatus.RUNNING))
        assertEquals(JobStatus.SCANNING, statusOnRequeue(JobStatus.SCANNING))
        assertEquals(JobStatus.QUEUED, statusOnRequeue(JobStatus.COMPLETED))
        assertEquals(JobStatus.QUEUED, statusOnRequeue(JobStatus.CANCELED))
        assertEquals(JobStatus.QUEUED, statusOnRequeue(JobStatus.INTERRUPTED))
    }

    @Test
    fun retrySelectsOnlyRetryableItems() {
        val items = ItemStatus.entries.mapIndexed { i, s -> i.toLong() to s }
        val all = selectRetryTargets(items, null, { it.first }, { it.second }).map { it.second }.toSet()
        assertEquals(
            setOf(ItemStatus.FAILED, ItemStatus.TARGET_NOT_MET, ItemStatus.NOT_REPLACED, ItemStatus.CANCELED),
            all,
        )
        val failedId = items.first { it.second == ItemStatus.FAILED }.first
        val compressedId = items.first { it.second == ItemStatus.COMPRESSED }.first
        val some = selectRetryTargets(items, listOf(failedId, compressedId), { it.first }, { it.second })
        assertEquals(listOf(failedId), some.map { it.first })
    }
}

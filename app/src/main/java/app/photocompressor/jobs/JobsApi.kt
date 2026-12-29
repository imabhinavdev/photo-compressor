package app.photocompressor.jobs

import app.photocompressor.model.VideoSettings
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSettings
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.SaveSettings
import app.photocompressor.model.SelectedSource
import kotlinx.coroutines.flow.Flow

/*
 * CONTRACT FILE: the UI-facing job API. Do not change names or signatures.
 * Single-photo compression is a job of kind SINGLE with one item; it uses the same pipeline.
 */

/** Intent extra carrying the job id when a notification opens MainActivity. */
const val EXTRA_JOB_ID: String = "app.photocompressor.extra.JOB_ID"

interface JobRepository {
    /**
     * Persists a new job (settings + sources; image sources become items immediately, folders are enumerated by
     * the worker in SCANNING state), persists URI grants where possible, and enqueues the background worker.
     * Returns the job id. Never persists SaveMode.REPLACE as any kind of default.
     */
    suspend fun createAndStart(kind: JobKind, sources: List<SelectedSource>, settings: JobSettings): Long

    /** Emits the latest aggregate snapshot whenever the job or its items change (throttled ~4/s). Null if deleted. */
    fun observeJob(jobId: Long): Flow<JobSnapshot?>

    /** Emits all items ordered by position whenever they change (throttled). */
    fun observeItems(jobId: Long): Flow<List<JobItem>>

    suspend fun getItem(itemId: Long): JobItem?

    /** Recent jobs (newest first) for the home screen's "recent/unfinished" card. */
    fun observeRecentJobs(limit: Int = 5): Flow<List<JobSnapshot>>

    /** Stops pending work promptly; completed outputs are kept, in-progress temp files removed. */
    suspend fun cancel(jobId: Long)

    /** Resumes an INTERRUPTED / PAUSED_LOW_STORAGE job: PROCESSING items go back to PENDING, worker re-enqueued. */
    suspend fun resume(jobId: Long)

    /**
     * Re-queues retryable items ([itemIds] null = all retryable items of the job) without touching completed
     * ones, optionally overriding save/compression settings for the retry (e.g. "save copies instead" for
     * NOT_REPLACED items, or TargetUnmetPolicy.SAVE_CLOSEST). Restarts the worker.
     */
    suspend fun retry(
        jobId: Long,
        itemIds: List<Long>? = null,
        saveOverride: SaveSettings? = null,
        compressionOverride: CompressionSettings? = null,
        videoOverride: VideoSettings? = null,
    )

    /** Progress of the file being compressed right now, for video jobs; null when nothing is running. */
    fun observeItemProgress(jobId: Long): Flow<ItemProgress?>

    /**
     * Called only after the user explicitly confirmed it in the UI: deletes the originals of items whose format
     * changed in REPLACE mode (originalDeletionPending). Updates freedBytes. Returns how many were deleted.
     */
    suspend fun confirmOriginalDeletions(jobId: Long): Int

    /** Clears the pending-deletion flags without deleting anything. */
    suspend fun keepOriginals(jobId: Long)

    /** Removes the job record (never deletes saved outputs) and releases persisted URI grants it held. */
    suspend fun deleteJob(jobId: Long)

    /**
     * Reconciles persisted state with WorkManager at app start: a job recorded as active with no running worker
     * becomes INTERRUPTED (with an explanatory statusMessage) instead of being shown as running or complete.
     */
    suspend fun reconcile()
}

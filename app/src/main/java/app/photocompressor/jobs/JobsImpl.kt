package app.photocompressor.jobs

import android.content.Context
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSettings
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.SaveSettings
import app.photocompressor.model.SelectedSource
import kotlinx.coroutines.flow.Flow

/* CONTRACT: keep class names and constructors; fill in bodies. Internals of the jobs package are free-form. */

/** Local SQLite persistence (android.database.sqlite, no Room) for jobs, sources and items. */
class JobStore(private val context: Context)

class WorkManagerJobRepository(
    private val context: Context,
    private val store: JobStore,
) : JobRepository {
    override suspend fun createAndStart(kind: JobKind, sources: List<SelectedSource>, settings: JobSettings): Long = TODO()
    override fun observeJob(jobId: Long): Flow<JobSnapshot?> = TODO()
    override fun observeItems(jobId: Long): Flow<List<JobItem>> = TODO()
    override suspend fun getItem(itemId: Long): JobItem? = TODO()
    override fun observeRecentJobs(limit: Int): Flow<List<JobSnapshot>> = TODO()
    override suspend fun cancel(jobId: Long): Unit = TODO()
    override suspend fun resume(jobId: Long): Unit = TODO()
    override suspend fun retry(jobId: Long, itemIds: List<Long>?, saveOverride: SaveSettings?, compressionOverride: CompressionSettings?): Unit = TODO()
    override suspend fun confirmOriginalDeletions(jobId: Long): Int = TODO()
    override suspend fun keepOriginals(jobId: Long): Unit = TODO()
    override suspend fun deleteJob(jobId: Long): Unit = TODO()
    override suspend fun reconcile(): Unit = TODO()
}

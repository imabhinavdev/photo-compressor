package app.photocompressor.jobs

import app.photocompressor.model.VideoSettings
import android.content.Context
import android.net.Uri
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.photocompressor.PhotoCompressorApp
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSettings
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.SaveDestination
import app.photocompressor.model.SaveMode
import app.photocompressor.model.SaveSettings
import app.photocompressor.model.SelectedSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [JobRepository] backed by [JobStore] and one unique WorkManager work per job (`job-<id>`).
 *
 * Observers re-query the store on its invalidation signal, throttled to ~4 queries per second, and only emit
 * when the result actually changed.
 */
class WorkManagerJobRepository(
    private val context: Context,
    private val store: JobStore,
) : JobRepository {

    private val workManager: WorkManager by lazy { WorkManager.getInstance(context) }
    private val graph by lazy { PhotoCompressorApp.graph(context) }
    private val notifications by lazy { JobNotifications(context) }

    override suspend fun createAndStart(kind: JobKind, sources: List<SelectedSource>, settings: JobSettings): Long {
        // Grants first, so the worker can read the sources even if the picker's temporary grant expires.
        val write = settings.save.mode == SaveMode.REPLACE
        persistGrants(sources.map { it.grantUri }.distinct(), write)
        val jobId = store.createJob(kind, settings, sources)
        enqueue(jobId, ExistingWorkPolicy.KEEP)
        return jobId
    }

    override fun observeJob(jobId: Long): Flow<JobSnapshot?> =
        store.invalidations
            .onSubscription { emit(jobId) }
            .filter { it == jobId || it == JobStore.ALL_JOBS }
            .throttleLatest(THROTTLE_MS)
            .map { store.snapshot(jobId) }
            .distinctUntilChanged()

    override fun observeItems(jobId: Long): Flow<List<JobItem>> =
        store.invalidations
            .onSubscription { emit(jobId) }
            .filter { it == jobId || it == JobStore.ALL_JOBS }
            .throttleLatest(ITEMS_THROTTLE_MS)
            .map { store.items(jobId) }
            .distinctUntilChanged()

    override fun observeItemProgress(jobId: Long): Flow<ItemProgress?> =
        graph.itemProgress.active.map { it[jobId] }.distinctUntilChanged()

    override suspend fun getItem(itemId: Long): JobItem? = store.item(itemId)

    override fun observeRecentJobs(limit: Int): Flow<List<JobSnapshot>> =
        store.invalidations
            .onSubscription { emit(JobStore.ALL_JOBS) }
            .throttleLatest(THROTTLE_MS)
            .map { store.recentSnapshots(limit) }
            .distinctUntilChanged()

    override suspend fun cancel(jobId: Long) {
        // DB first: the worker reads CANCELED and finishes as a user cancel rather than an OS interruption.
        store.cancelJob(jobId)
        workManager.cancelUniqueWork(uniqueWorkName(jobId))
        notifications.cancelProgress(jobId)
    }

    override suspend fun resume(jobId: Long) {
        if (store.prepareResume(jobId)) enqueue(jobId, ExistingWorkPolicy.APPEND_OR_REPLACE)
    }

    override suspend fun retry(
        jobId: Long,
        itemIds: List<Long>?,
        saveOverride: SaveSettings?,
        compressionOverride: CompressionSettings?,
        videoOverride: VideoSettings?,
    ) {
        val header = store.header(jobId) ?: return
        val newSettings = if (saveOverride != null || compressionOverride != null || videoOverride != null) {
            header.settings.copy(
                compression = compressionOverride ?: header.settings.compression,
                save = saveOverride ?: header.settings.save,
                video = videoOverride ?: header.settings.video,
            )
        } else {
            null
        }
        if (newSettings?.save?.mode == SaveMode.REPLACE && header.settings.save.mode != SaveMode.REPLACE) {
            persistGrants(store.sourceGrantUris(jobId), write = true)
        }
        val destination = newSettings?.save?.destination
        if (destination is SaveDestination.Folder) persistGrants(listOf(destination.treeUri), write = true)
        val result = store.requeueForRetry(jobId, itemIds, newSettings) ?: return
        // APPEND_OR_REPLACE: if a worker is still running it finishes first (it usually picks the items up
        // itself); otherwise the finished/canceled chain is replaced by a fresh worker.
        if (result.requeued > 0) enqueue(jobId, ExistingWorkPolicy.APPEND_OR_REPLACE)
    }

    override suspend fun confirmOriginalDeletions(jobId: Long): Int {
        // The new file may have been deleted meanwhile, which would make the original the only version left.
        val pending = store.pendingDeletions(jobId).filter { p ->
            p.outputUri != null && graph.sourceResolver.canRead(Uri.parse(p.outputUri))
        }
        if (pending.isEmpty()) return 0
        val deleted = graph.replacer.deleteOriginals(pending.map { Uri.parse(it.sourceUri) })
            .mapTo(HashSet()) { it.toString() }
        val deletedIds = pending.filter { it.sourceUri in deleted }.map { it.itemId }
        store.markOriginalsDeleted(jobId, deletedIds)
        return deletedIds.size
    }

    override suspend fun keepOriginals(jobId: Long) = store.clearDeletionFlags(jobId)

    override suspend fun deleteJob(jobId: Long) {
        workManager.cancelUniqueWork(uniqueWorkName(jobId))
        val releasable = store.deleteJob(jobId)
        notifications.cancelAll(jobId)
        withContext(Dispatchers.IO) { ItemProcessor.jobWorkDir(context, jobId).deleteRecursively() }
        if (releasable.isEmpty()) return
        val defaultTree = defaultDestinationTree()
        val resolver = graph.sourceResolver
        withContext(Dispatchers.IO) {
            releasable.filter { it != defaultTree }.forEach { uri ->
                try {
                    resolver.releaseAccess(Uri.parse(uri))
                } catch (_: Exception) {
                    // Grant already gone or never persisted.
                }
            }
        }
    }

    override suspend fun reconcile() {
        graph.replacer.recoverInterrupted()
        deleteStrayWorkFiles()
        for ((jobId, status) in store.activeJobs()) {
            val infos = try {
                workManager.getWorkInfosForUniqueWorkFlow(uniqueWorkName(jobId)).first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                continue
            }
            val live = infos.any { it.state in LIVE_STATES }
            if (reconciledStatus(status, live) != null) {
                val video = store.header(jobId)?.settings?.isVideo == true
                store.interrupt(jobId) { n, scanning -> JobMessages.interrupted(context, n, scanning, video) }
            }
        }
    }

    /** Removes scratch files of jobs that ended with the process. Running jobs clean up after themselves. */
    private suspend fun deleteStrayWorkFiles() = withContext(Dispatchers.IO) {
        ItemProcessor.legacyWorkRoot(context).deleteRecursively()
        // Listed before asking which jobs are active: a job is active before its folder exists.
        val dirs = ItemProcessor.workRoot(context).listFiles().orEmpty()
        if (dirs.isEmpty()) return@withContext
        val active = store.activeJobs().mapTo(HashSet()) { it.first.toString() }
        dirs.filter { it.name !in active }.forEach { it.deleteRecursively() }
    }

    private fun enqueue(jobId: Long, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<BatchCompressionWorker>()
            .setInputData(workDataOf(BatchCompressionWorker.KEY_JOB_ID to jobId))
            .addTag(WORK_TAG)
            .addTag(uniqueWorkName(jobId))
            .build()
        workManager.enqueueUniqueWork(uniqueWorkName(jobId), policy, request)
    }

    private suspend fun persistGrants(uris: List<String>, write: Boolean) {
        if (uris.isEmpty()) return
        val resolver = graph.sourceResolver
        withContext(Dispatchers.IO) {
            for (uri in uris) {
                try {
                    resolver.persistAccess(Uri.parse(uri), write)
                } catch (_: Exception) {
                    // Not persistable (e.g. limit reached): the temporary grant may still cover this run.
                }
            }
        }
    }

    /** The default save folder from settings, whose grant must never be released by deleting a job. */
    private suspend fun defaultDestinationTree(): String? = try {
        withTimeoutOrNull(SETTINGS_TIMEOUT_MS) {
            (graph.settings.preferences.first().defaultSettings.save.destination as? SaveDestination.Folder)?.treeUri
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        /** Tag shared by all compression work requests. */
        const val WORK_TAG = "compression"
        private const val THROTTLE_MS = 250L
        /** The full item list is heavier (thousands of rows), so it refreshes less often than the snapshot. */
        private const val ITEMS_THROTTLE_MS = 1_000L
        private const val SETTINGS_TIMEOUT_MS = 2_000L
        private val LIVE_STATES = setOf(WorkInfo.State.RUNNING, WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED)

        fun uniqueWorkName(jobId: Long): String = "job-$jobId"
    }
}

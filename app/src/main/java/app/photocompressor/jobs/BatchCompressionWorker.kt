package app.photocompressor.jobs

import kotlinx.coroutines.launch
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.photocompressor.PhotoCompressorApp
import app.photocompressor.R
import app.photocompressor.model.CompressionMode
import app.photocompressor.model.ItemReason
import app.photocompressor.model.JobSettings
import app.photocompressor.model.ResizeSpec
import app.photocompressor.model.JobStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Long-running foreground worker that processes one job's items sequentially. CONTRACT: keep name/constructor.
 *
 * Phases: folder SCANNING (resumable, de-duplicated by URI) → orphan cleanup → RUNNING over PENDING items in
 * position order until none remain (items re-queued by a retry while running are picked up too) → COMPLETED.
 * A user cancel leaves the job CANCELED; an OS stop leaves it INTERRUPTED; low storage pauses it.
 */
class BatchCompressionWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private val graph by lazy { PhotoCompressorApp.graph(applicationContext) }
    private val store: JobStore get() = graph.jobStore
    private val notifications by lazy { JobNotifications(applicationContext) }
    private val processor by lazy {
        ItemProcessor(applicationContext, graph.engine, graph.outputSaver, graph.replacer, graph.videoEngine, graph.itemProgress)
    }
    private val jobId: Long get() = inputData.getLong(KEY_JOB_ID, -1L)

    /** Folder currently being enumerated (shown in the notification), null outside SCANNING. */
    @Volatile private var scanningFolder: String? = null
    private var lastNotificationAt = 0L

    override suspend fun getForegroundInfo(): ForegroundInfo {
        notifications.ensureChannels()
        return notifications.foregroundInfo(jobId, buildProgressNotification())
    }

    override suspend fun doWork(): Result {
        val jobId = jobId
        if (jobId < 0) return Result.failure()
        val header = store.header(jobId) ?: return Result.success()
        if (!workerMayRun(header.status) || header.status == JobStatus.COMPLETED) return Result.success()

        notifications.ensureChannels()
        val inForeground = startForeground()
        try {
            runJob(jobId, inForeground)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { onStopped(jobId) }
            throw e
        } catch (e: Exception) {
            // Unexpected (e.g. database) failure: never report completion; let the user resume.
            withContext(NonCancellable) {
                notifications.cancelProgress(jobId)
                try {
                    val workLeft = store.interrupt(jobId) { n, scanning ->
                        JobMessages.unexpectedStop(applicationContext, n, scanning, header.settings.isVideo)
                    }
                    reportFinalState(jobId, workLeft)
                } catch (_: Exception) {
                    // The database can't be written (full storage): reconcile() marks the job as stopped at next start.
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                ItemProcessor.jobWorkDir(applicationContext, jobId).deleteRecursively()
            }
        }
        return Result.success()
    }

    private suspend fun startForeground(): Boolean = try {
        setForeground(getForegroundInfo())
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException (API 31+) extends IllegalStateException: run as normal work.
        false
    } catch (_: SecurityException) {
        false
    }

    private suspend fun runJob(jobId: Long, inForeground: Boolean) {
        store.resetProcessing(jobId)
        // Before any source is read: a half-replaced original must be whole again first.
        graph.replacer.recoverInterrupted()
        try {
            graph.outputSaver.cleanupOrphans()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best effort: leftovers are IS_PENDING entries invisible to the user.
        }
        val runningMessage = if (inForeground) null else applicationContext.getString(R.string.jobs_msg_foreground_unavailable)
        // Loop until nothing is left: a retry may re-queue items (or folders) while this run is finishing.
        while (true) {
            if (!scanFolders(jobId)) return finishCanceledOrGone(jobId)
            if (!store.setStatus(jobId, JobStatus.RUNNING, runningMessage)) return finishCanceledOrGone(jobId)
            if (!processPendingItems(jobId)) return
            if (store.completeIfDone(jobId) == 0) break
        }
        notifications.cancelProgress(jobId)
        val snapshot = store.snapshot(jobId) ?: return
        when (snapshot.status) {
            JobStatus.COMPLETED -> notifications.showCompleted(snapshot)
            JobStatus.CANCELED -> finishCanceledOrGone(jobId)
            else -> Unit
        }
    }

    /** Posts the result notification after a stop: interrupted if work is left, completed otherwise. */
    private suspend fun reportFinalState(jobId: Long, workLeft: Boolean) {
        val snapshot = store.snapshot(jobId) ?: return
        when {
            snapshot.status == JobStatus.COMPLETED -> notifications.showCompleted(snapshot)
            workLeft && snapshot.status == JobStatus.INTERRUPTED ->
                snapshot.statusMessage?.let { notifications.showInterrupted(jobId, it) }
        }
    }

    /** Enumerates folders not yet scanned. Returns false if the job was canceled or deleted meanwhile. */
    private suspend fun scanFolders(jobId: Long): Boolean {
        val folders = store.unscannedFolders(jobId)
        if (folders.isEmpty()) return true
        if (!store.setStatus(jobId, JobStatus.SCANNING, null)) return false
        try {
            for (source in folders) {
                currentCoroutineContext().ensureActive()
                if (store.jobStatus(jobId) != JobStatus.SCANNING) return false
                scanningFolder = source.folder.displayName
                store.setCurrentItemName(jobId, source.folder.displayName)
                notifyProgress(force = true)
                try {
                    graph.folderEnumerator.enumerate(source.folder) { page ->
                        store.insertFolderEntries(jobId, source.sourceId, source.folder.treeUri, page)
                        notifyProgress()
                    }
                    store.markSourceScanned(jobId, source.sourceId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // SecurityException (grant lost) or provider failure: report the folder, keep the rest.
                    store.insertFolderFailure(
                        jobId, source, ItemReason.ACCESS_DENIED,
                        applicationContext.getString(R.string.jobs_msg_folder_inaccessible),
                    )
                }
            }
        } finally {
            scanningFolder = null
        }
        store.setCurrentItemName(jobId, null)
        return true
    }

    /**
     * Processes PENDING items in position order on [laneCount] parallel lanes. Each lane claims items atomically
     * (markProcessing only succeeds for a PENDING row), so no item is processed twice. Returns true when none are
     * left, false when the run must end (job canceled, deleted, or paused for low storage).
     */
    private suspend fun processPendingItems(jobId: Long): Boolean {
        val settings = store.header(jobId)?.settings ?: return false
        val lanes = laneCount(settings)
        return coroutineScope {
            (0 until lanes).map { async { processLane(jobId) } }.awaitAll().all { it }
        }
    }

    private suspend fun processLane(jobId: Long): Boolean {
        while (true) {
            currentCoroutineContext().ensureActive()
            val header = store.header(jobId) ?: return false
            when (header.status) {
                JobStatus.CANCELED -> {
                    finishCanceledOrGone(jobId)
                    return false
                }
                JobStatus.RUNNING -> Unit
                else -> return false // paused by another lane, or otherwise stopped
            }
            val work = store.nextPendingItem(jobId) ?: return true
            // Videos differ too much in size for this rule: the video engine checks each one against its expected output.
            if (!header.settings.isVideo && !graph.storageSpace.hasRoomFor(work.item.originalBytes ?: 0L)) {
                pauseForLowStorage(jobId)
                return false
            }
            if (!store.markProcessing(jobId, work.item.id)) continue
            store.setCurrentItemName(jobId, work.item.displayName)
            notifyProgress()
            val queued = if (header.settings.isVideo) store.queuedWork(jobId) else QueuedWork.NONE
            coroutineScope {
                // One video can take minutes, so its own progress keeps the notification moving.
                val ticker = if (header.settings.isVideo) launch { graph.itemProgress.active.collect { notifyProgress() } } else null
                processor.process(jobId, work, header.settings, queued) { update ->
                    store.applyItemUpdate(jobId, work.item.id, update)
                }
                ticker?.cancel()
            }
            notifyProgress()
        }
    }

    /**
     * Two lanes only when photos are scaled down (small working set) on a capable, cool device; full-resolution
     * work stays sequential so very large photos never compete for memory.
     */
    private fun laneCount(settings: JobSettings): Int {
        if (settings.isVideo) return 1
        val c = settings.compression
        val scaledDown = c.resize != ResizeSpec.None || (c.smartResize && c.mode !is CompressionMode.Manual)
        if (!scaledDown) return 1
        val am = applicationContext.getSystemService(ActivityManager::class.java)
        if (am?.isLowRamDevice == true) return 1
        if (Runtime.getRuntime().availableProcessors() < 4) return 1
        if (Runtime.getRuntime().maxMemory() < 256L * 1024 * 1024) return 1
        val pm = applicationContext.getSystemService(PowerManager::class.java)
        if (pm != null && pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE) return 1
        if (pm?.isPowerSaveMode == true) return 1
        return 2
    }

    private suspend fun pauseForLowStorage(jobId: Long) {
        val message = applicationContext.getString(R.string.jobs_msg_low_storage)
        // Items another lane is still finishing are left alone; they record their own result.
        store.setCurrentItemName(jobId, null)
        if (store.setStatus(jobId, JobStatus.PAUSED_LOW_STORAGE, message)) {
            notifications.cancelProgress(jobId)
            notifications.showPaused(jobId, message)
        } else {
            finishCanceledOrGone(jobId)
        }
    }

    /** The job was canceled (or deleted): remaining items become CANCELED and the progress notification goes. */
    private suspend fun finishCanceledOrGone(jobId: Long) {
        store.cancelJob(jobId)
        notifications.cancelProgress(jobId)
    }

    /** Final bookkeeping after the coroutine was cancelled (user cancel or OS stop). */
    @SuppressLint("NewApi") // WorkManager's stopReason is a plain field that works on every supported version.
    private suspend fun onStopped(jobId: Long) {
        val canceledByApp = stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP
        val video = store.header(jobId)?.settings?.isVideo == true
        when (stopOutcome(store.jobStatus(jobId), canceledByApp)) {
            StopOutcome.GONE -> notifications.cancelAll(jobId)
            StopOutcome.CANCELED_BY_USER -> finishCanceledOrGone(jobId)
            StopOutcome.INTERRUPTED -> {
                val workLeft = store.interrupt(jobId) { n, scanning ->
                    JobMessages.interrupted(applicationContext, n, scanning, video)
                }
                notifications.cancelProgress(jobId)
                reportFinalState(jobId, workLeft)
            }
        }
    }

    /** Updates the ongoing notification at most twice per second unless [force]d. */
    private suspend fun notifyProgress(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotificationAt < NOTIFICATION_INTERVAL_MS) return
        lastNotificationAt = now
        notifications.updateProgress(jobId, buildProgressNotification())
    }

    private suspend fun buildProgressNotification() = notifications.progress(
        jobId = jobId,
        snapshot = store.snapshot(jobId),
        scanningFolder = scanningFolder,
        itemFraction = graph.itemProgress.active.value[jobId]?.fraction ?: 0f,
        cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id),
    )

    companion object {
        const val KEY_JOB_ID = "job_id"
        private const val NOTIFICATION_INTERVAL_MS = 500L
    }
}

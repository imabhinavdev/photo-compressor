package app.photocompressor.jobs

import app.photocompressor.mediaRes
import app.photocompressor.engine.VideoEngine
import android.content.Context
import android.net.Uri
import app.photocompressor.R
import app.photocompressor.engine.CompressionEngine
import app.photocompressor.engine.SourceImage
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobSettings
import app.photocompressor.model.SaveMode
import app.photocompressor.storage.OriginalReplacer
import app.photocompressor.storage.OutputSaver
import app.photocompressor.storage.ReplaceResult
import app.photocompressor.storage.ReplaceSupport
import app.photocompressor.storage.SaveResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Runs one item through compress → publish and records its terminal state. Never throws for per-item problems
 * (they become FAILED with a readable reason); only coroutine cancellation propagates, in which case nothing
 * is recorded and the caller decides the item's fate (CANCELED or back to PENDING).
 *
 * Publishing (save / replace) runs non-cancellably: once an output is being written it is either recorded or
 * rolled back by the storage layer, so a cancel can never leave an untracked duplicate behind.
 */
internal class ItemProcessor(
    private val context: Context,
    private val engine: CompressionEngine,
    private val saver: OutputSaver,
    private val replacer: OriginalReplacer,
    private val videoEngine: VideoEngine,
    private val progress: ItemProgressTracker,
) {
    /** A processor lives as long as one run of a job, and so does the speed measured in it. */
    private val pace = JobPace()

    private fun text(res: Int, video: Boolean): String = context.getString(mediaRes(res, video))

    private fun texts(video: Boolean) = OutcomeTexts(
        replacePickerReadOnly = text(R.string.jobs_msg_replace_picker, video),
        replaceUnsupported = text(R.string.jobs_msg_replace_unsupported, video),
    )

    /**
     * Processes [work] and hands its terminal state to [record]. [record] always runs non-cancellably, and for
     * published outputs it runs in the same non-cancellable block as the save, so an output that reached the
     * destination is always recorded (resume/retry never duplicates it).
     */
    suspend fun process(jobId: Long, work: WorkItem, settings: JobSettings, queued: QueuedWork, record: suspend (ItemUpdate) -> Unit) {
        val item = work.item
        val workDir = itemWorkDir(context, jobId, item.id)
        val update: ItemUpdate = try {
            withContext(Dispatchers.IO) {
                workDir.deleteRecursively()
                workDir.mkdirs()
            }
            val replacing = settings.save.mode == SaveMode.REPLACE
            // Encoding a video takes minutes: find out first whether its original can be replaced at all.
            val support = if (settings.isVideo && replacing) replacer.replaceSupport(Uri.parse(item.sourceUri)) else ReplaceSupport.DOCUMENT_WRITABLE
            if (!replacing && !saver.isDestinationAvailable(settings.save.destination)) {
                failed(ItemReason.DESTINATION_UNAVAILABLE, context.getString(R.string.jobs_msg_destination_unavailable))
            } else if (support == ReplaceSupport.PICKER_READ_ONLY) {
                ItemUpdate(ItemStatus.NOT_REPLACED, ItemReason.REPLACE_NOT_SUPPORTED, texts(video = true).replacePickerReadOnly)
            } else {
                val source = SourceImage(
                    uri = Uri.parse(item.sourceUri),
                    displayName = item.displayName,
                    sizeBytes = item.originalBytes,
                    mimeType = item.mimeType,
                )
                val video = settings.video
                val result = if (video == null) {
                    engine.compress(source, settings.compression, workDir)
                } else {
                    videoEngine.compress(source, video, workDir, replacing, progress.reporter(jobId, item.id, item.originalBytes, queued, pace))
                }
                when (val plan = planEngineResult(result, settings)) {
                    is EnginePlan.Finish -> plan.update
                    is EnginePlan.Save -> {
                        withContext(NonCancellable) {
                            val published = try {
                                publish(plan, source, work, settings)
                            } catch (e: Exception) {
                                errorUpdate(e, settings.isVideo)
                            }
                            // Give the space back first: recording the result needs some on a full device.
                            withContext(Dispatchers.IO) { workDir.deleteRecursively() }
                            record(published)
                        }
                        return
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            failed(ItemReason.OUT_OF_MEMORY, text(R.string.jobs_msg_out_of_memory, settings.isVideo))
        } catch (e: Exception) {
            errorUpdate(e, settings.isVideo)
        } finally {
            progress.clear(jobId)
            withContext(NonCancellable + Dispatchers.IO) { workDir.deleteRecursively() }
        }
        withContext(NonCancellable) { record(update) }
    }

    private fun errorUpdate(e: Exception, video: Boolean): ItemUpdate = when (e) {
        is SecurityException, is java.io.FileNotFoundException ->
            failed(ItemReason.ACCESS_DENIED, text(R.string.jobs_msg_access_denied, video))
        else -> failed(ItemReason.UNKNOWN, text(R.string.jobs_msg_unexpected_item_error, video))
    }

    private suspend fun publish(plan: EnginePlan.Save, source: SourceImage, work: WorkItem, settings: JobSettings): ItemUpdate {
        val outcome: SaveOutcome = when (plan.kind) {
            SaveKind.COPY, SaveKind.CLOSEST_COPY -> saver.saveCopy(plan.output, source, settings.save.destination).toOutcome()
            SaveKind.REPLACE -> {
                plan.output.keepOriginalReason?.let { why ->
                    return finishAfterSave(plan, SaveOutcome.NotReplaced(ItemReason.REPLACE_NOT_SUPPORTED, why), work.item.displayName)
                }
                val support = replacer.replaceSupport(source.uri)
                if (support != ReplaceSupport.DOCUMENT_WRITABLE) {
                    return replaceUnsupportedUpdate(plan, support, texts(settings.isVideo))
                }
                replacer.replace(
                    source = source,
                    originalFormatMime = plan.info.format.mimeType,
                    output = plan.output,
                    parentTreeUri = work.sourceTreeUri?.let(Uri::parse),
                    fallbackDestination = settings.save.destination,
                    allowLarger = isExplicitAlteration(plan.info, plan.output),
                ).toOutcome()
            }
        }
        return finishAfterSave(plan, outcome, work.item.displayName)
    }

    private fun failed(reason: ItemReason, message: String) = ItemUpdate(ItemStatus.FAILED, reason, message)

    companion object {
        /** Root of all per-job scratch directories. */
        fun workRoot(context: Context): File = File(context.noBackupFilesDir, "work")

        /** Where scratch files used to live. Android empties the cache when storage runs low, even mid-job. */
        fun legacyWorkRoot(context: Context): File = File(context.cacheDir, "work")

        fun jobWorkDir(context: Context, jobId: Long): File = File(workRoot(context), jobId.toString())

        fun itemWorkDir(context: Context, jobId: Long, itemId: Long): File = File(jobWorkDir(context, jobId), itemId.toString())
    }
}

private fun SaveResult.toOutcome(): SaveOutcome = when (this) {
    is SaveResult.Saved -> SaveOutcome.Saved(output.uri.toString(), output.displayName, output.location, output.sizeBytes)
    is SaveResult.Failed -> SaveOutcome.SaveFailed(reason, message)
}

private fun ReplaceResult.toOutcome(): SaveOutcome = when (this) {
    is ReplaceResult.Replaced -> SaveOutcome.Replaced(uri.toString(), newSizeBytes, freedBytes)
    is ReplaceResult.SavedNewFormat -> SaveOutcome.SavedNewFormat(
        SaveOutcome.Saved(saved.uri.toString(), saved.displayName, saved.location, saved.sizeBytes),
    )
    is ReplaceResult.NotReplaced -> SaveOutcome.NotReplaced(reason, message)
}

package app.photocompressor.jobs

import app.photocompressor.engine.EncodedOutput
import app.photocompressor.engine.EngineResult
import app.photocompressor.engine.MediaInfo
import app.photocompressor.engine.VideoInfo
import app.photocompressor.model.MediaContainer
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobSettings
import app.photocompressor.model.SaveMode
import app.photocompressor.model.TargetUnmetPolicy
import app.photocompressor.storage.ReplaceSupport

/*
 * Pure mapping from engine results and save outcomes to the persisted item state. No Android types are used so
 * the rules can be unit tested on the JVM.
 */

/** Terminal state written to an item row once it has been processed. */
internal data class ItemUpdate(
    val status: ItemStatus,
    val reason: ItemReason,
    val message: String?,
    /** Source facts discovered by the engine; null keeps what is already stored. */
    val originalBytes: Long? = null,
    val originalWidth: Int? = null,
    val originalHeight: Int? = null,
    val originalFormat: MediaContainer? = null,
    val outputUri: String? = null,
    val outputDisplayName: String? = null,
    val outputLocation: String? = null,
    val outputBytes: Long? = null,
    val outputWidth: Int? = null,
    val outputHeight: Int? = null,
    val outputFormat: MediaContainer? = null,
    val freedBytes: Long = 0,
    val originalDeletionPending: Boolean = false,
)

/** How a produced output must be published. */
internal enum class SaveKind {
    /** Save as a new copy in the job's destination; item becomes COMPRESSED. */
    COPY,

    /** Replace the original (REPLACE mode); outcome decides REPLACED / COMPRESSED / NOT_REPLACED. */
    REPLACE,

    /** Save the closest attempt of an unmet size target as a copy; item stays TARGET_NOT_MET. */
    CLOSEST_COPY,
}

/** What to do after the engine returned. */
internal sealed interface EnginePlan {
    /** Nothing to save: persist [update]. */
    data class Finish(val update: ItemUpdate) : EnginePlan

    /** Publish [output] according to [kind]; [message] is carried into the final item message. */
    data class Save(
        val info: MediaInfo,
        val output: EncodedOutput,
        val kind: SaveKind,
        val message: String?,
    ) : EnginePlan
}

/** Result of publishing an output, expressed with plain data (URIs as strings). */
internal sealed interface SaveOutcome {
    data class Saved(val uri: String, val displayName: String, val location: String, val sizeBytes: Long) : SaveOutcome

    data class Replaced(val uri: String, val newSizeBytes: Long, val freedBytes: Long) : SaveOutcome

    data class SavedNewFormat(val saved: Saved) : SaveOutcome

    data class NotReplaced(val reason: ItemReason, val message: String) : SaveOutcome

    data class SaveFailed(val reason: ItemReason, val message: String) : SaveOutcome
}

/** Localized texts the pure mapping needs. */
internal data class OutcomeTexts(
    val replacePickerReadOnly: String,
    val replaceUnsupported: String,
)

/** Maps an [EngineResult] to the next step under the job's [settings]. */
internal fun planEngineResult(result: EngineResult, settings: JobSettings): EnginePlan = when (result) {
    is EngineResult.Compressed -> EnginePlan.Save(
        info = result.info,
        output = result.output,
        kind = if (settings.save.mode == SaveMode.REPLACE) SaveKind.REPLACE else SaveKind.COPY,
        message = null,
    )

    is EngineResult.Skipped -> EnginePlan.Finish(
        withInfo(ItemUpdate(ItemStatus.SKIPPED, result.reason, result.message), result.info),
    )

    is EngineResult.TargetNotMet -> {
        val closest = result.closest
        if (settings.compression.targetUnmet == TargetUnmetPolicy.SAVE_CLOSEST &&
            closest != null && closest.sizeBytes < result.info.sizeBytes
        ) {
            EnginePlan.Save(result.info, closest, SaveKind.CLOSEST_COPY, result.message)
        } else {
            EnginePlan.Finish(
                withInfo(
                    ItemUpdate(ItemStatus.TARGET_NOT_MET, ItemReason.TARGET_UNREACHABLE, result.message),
                    result.info,
                ),
            )
        }
    }

    is EngineResult.Failed -> EnginePlan.Finish(
        withInfo(ItemUpdate(ItemStatus.FAILED, result.reason, result.message), result.info),
    )
}

/**
 * True when the user explicitly asked for a different format or resolution, which allows a replacement
 * that is not smaller than the original.
 */
internal fun isExplicitAlteration(info: MediaInfo, output: EncodedOutput): Boolean =
    // A video is only ever converted to save space, so a larger result must never replace its original.
    info !is VideoInfo && (output.format != info.format || output.width != info.width || output.height != info.height)

/** Item state when a REPLACE plan cannot be carried out because the source is not writable. */
internal fun replaceUnsupportedUpdate(
    plan: EnginePlan.Save,
    support: ReplaceSupport,
    texts: OutcomeTexts,
): ItemUpdate {
    val message = if (support == ReplaceSupport.PICKER_READ_ONLY) texts.replacePickerReadOnly else texts.replaceUnsupported
    return withInfo(
        ItemUpdate(ItemStatus.NOT_REPLACED, ItemReason.REPLACE_NOT_SUPPORTED, message),
        plan.info,
    )
}

/** Final item state once [plan]'s output was published (or failed to be) with [outcome]. */
internal fun finishAfterSave(plan: EnginePlan.Save, outcome: SaveOutcome, sourceDisplayName: String): ItemUpdate {
    val output = plan.output
    val successMessage = joinMessages(listOfNotNull(plan.message) + output.notes)
    val base = when (outcome) {
        is SaveOutcome.Saved -> savedUpdate(
            status = if (plan.kind == SaveKind.CLOSEST_COPY) ItemStatus.TARGET_NOT_MET else ItemStatus.COMPRESSED,
            reason = if (plan.kind == SaveKind.CLOSEST_COPY) ItemReason.TARGET_UNREACHABLE else ItemReason.NONE,
            message = successMessage,
            saved = outcome,
            output = output,
        )

        is SaveOutcome.SavedNewFormat -> savedUpdate(
            status = ItemStatus.COMPRESSED,
            reason = ItemReason.NONE,
            message = successMessage,
            saved = outcome.saved,
            output = output,
        ).copy(originalDeletionPending = true)

        is SaveOutcome.Replaced -> ItemUpdate(
            status = ItemStatus.REPLACED,
            reason = ItemReason.NONE,
            message = successMessage,
            outputUri = outcome.uri,
            outputDisplayName = sourceDisplayName,
            outputLocation = null,
            outputBytes = outcome.newSizeBytes,
            outputWidth = output.width,
            outputHeight = output.height,
            outputFormat = output.format,
            // A requested conversion may end up larger: that frees nothing.
            freedBytes = outcome.freedBytes.coerceAtLeast(0L),
        )

        is SaveOutcome.NotReplaced -> ItemUpdate(
            status = ItemStatus.NOT_REPLACED,
            reason = outcome.reason,
            message = outcome.message,
        )

        is SaveOutcome.SaveFailed -> ItemUpdate(
            status = ItemStatus.FAILED,
            reason = outcome.reason,
            message = outcome.message,
        )
    }
    return withInfo(base, plan.info)
}

private fun savedUpdate(
    status: ItemStatus,
    reason: ItemReason,
    message: String?,
    saved: SaveOutcome.Saved,
    output: EncodedOutput,
) = ItemUpdate(
    status = status,
    reason = reason,
    message = message,
    outputUri = saved.uri,
    outputDisplayName = saved.displayName,
    outputLocation = saved.location,
    outputBytes = saved.sizeBytes,
    outputWidth = output.width,
    outputHeight = output.height,
    outputFormat = output.format,
)

internal fun joinMessages(parts: List<String>): String? =
    parts.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n").ifEmpty { null }

private fun withInfo(update: ItemUpdate, info: MediaInfo?): ItemUpdate = if (info == null) {
    update
} else {
    update.copy(
        originalBytes = info.sizeBytes,
        originalWidth = info.width,
        originalHeight = info.height,
        originalFormat = info.format,
    )
}

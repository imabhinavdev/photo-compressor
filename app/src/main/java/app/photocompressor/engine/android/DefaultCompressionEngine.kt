package app.photocompressor.engine.android

import android.content.Context
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.engine.CompressionEngine
import app.photocompressor.engine.EngineResult
import app.photocompressor.engine.ImageInfo
import app.photocompressor.engine.InspectResult
import app.photocompressor.engine.SourceImage
import app.photocompressor.model.CompressionMode
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ResizeSpec
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ManualObjective
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Production engine: inspects, decodes, searches encodings and returns a verified output file. */
class DefaultCompressionEngine(
    private val context: Context,
    private val capabilities: CodecCapabilities,
) : CompressionEngine {

    private val access = SourceAccess(context)

    override suspend fun inspect(source: SourceImage): InspectResult = withContext(Dispatchers.IO) {
        access.inspect(source)
    }

    override suspend fun compress(
        source: SourceImage,
        settings: CompressionSettings,
        workDir: File,
        onProgress: (Float) -> Unit,
    ): EngineResult = withContext(Dispatchers.IO) {
        workDir.mkdirs()
        val info = when (val r = access.inspect(source)) {
            is InspectResult.Ok -> r.info
            is InspectResult.Unsupported -> return@withContext EngineResult.Failed(null, r.reason, r.message)
        }
        onProgress(0.05f)
        val keep = HashSet<File>()
        try {
            val result = if (usesBudget(info, settings)) {
                smartBudget(source, info, settings, workDir, onProgress)
            } else {
                CompressionRun(capabilities, access, source, info, settings, workDir, onProgress).run()
            }
            when (result) {
                is EngineResult.Compressed -> keep += result.output.file
                is EngineResult.TargetNotMet -> result.closest?.let { keep += it.file }
                else -> Unit
            }
            onProgress(1f)
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            EngineResult.Failed(info, ItemReason.OUT_OF_MEMORY, "Not enough memory to process this photo on this device. Try enabling resizing.")
        } catch (e: SourceReadException) {
            EngineResult.Failed(info, e.reason, e.message ?: "Can't read this photo.")
        } catch (e: Exception) {
            EngineResult.Failed(info, ItemReason.CORRUPT, "This image couldn't be processed. It may be damaged or use an unsupported variant.")
        } finally {
            workDir.listFiles()?.forEach { if (it !in keep) it.deleteRecursively() }
        }
    }

    /** Smart Auto with "Reduce resolution" on and no explicit resize: size-budget mode. */
    private fun usesBudget(info: ImageInfo, settings: CompressionSettings): Boolean {
        if (settings.mode !is CompressionMode.SmartAuto || !settings.smartResize || settings.resize != ResizeSpec.None) return false
        val target = capabilities.resolveOutputFormat(settings.outputFormat, info.format) ?: return false
        return !(info.hasAlpha && !target.supportsAlpha) // let the regular path explain transparency limits
    }

    /**
     * Picks the largest resolution at which the photo fits [SmartBudget.targetBytes] with good quality
     * (>= [SmartBudget.GOOD_QUALITY]); if none does, the smallest resolution that fits at >= [SmartBudget.MIN_QUALITY].
     * Each attempt is a size-targeted encode measured with metadata included.
     */
    private suspend fun smartBudget(
        source: SourceImage,
        info: ImageInfo,
        settings: CompressionSettings,
        workDir: File,
        onProgress: (Float) -> Unit,
    ): EngineResult {
        val target = SmartBudget.targetBytes(info.sizeBytes)
        if (info.sizeBytes <= target * 115 / 100) {
            return EngineResult.Skipped(info, ItemReason.ALREADY_OPTIMIZED, "This photo is already small, so it was left as it is.")
        }
        val format = capabilities.resolveOutputFormat(settings.outputFormat, info.format) ?: info.format
        val sides = SmartBudget.candidateSides(info.width, info.height, target, format)
        var fallback: EngineResult.Compressed? = null
        var fallbackFile: File? = null
        var chosen: EngineResult.Compressed? = null
        for ((index, side) in sides.withIndex()) {
            val resize = if (side >= maxOf(info.width, info.height)) ResizeSpec.None
            else if (info.width >= info.height) ResizeSpec.MaxDimensions(side, null) else ResizeSpec.MaxDimensions(null, side)
            val attempt = settings.copy(
                mode = CompressionMode.Manual(ManualObjective.TargetSize(target)),
                resize = resize,
                smartResize = false,
            )
            val r = CompressionRun(
                capabilities, access, source, info, attempt, workDir,
                onProgress = { p: Float -> onProgress(minOf(0.95f, (index + p) / sides.size.coerceAtMost(4))) },
            ).run()
            if (r is EngineResult.Compressed) {
                val q = r.output.quality ?: 100
                if (q >= SmartBudget.GOOD_QUALITY) { chosen = r; break }
                if (q >= SmartBudget.MIN_QUALITY) {
                    // Keep it aside in case no smaller resolution reaches good quality.
                    fallbackFile?.delete()
                    val parked = File(workDir, "fallback.${r.output.format.extension}")
                    if (r.output.file.renameTo(parked)) {
                        fallback = r; fallbackFile = parked
                    }
                } else {
                    r.output.file.delete()
                }
            } else if (r is EngineResult.Failed) {
                fallbackFile?.delete()
                return r
            } else if (r is EngineResult.TargetNotMet) {
                r.closest?.file?.delete()
            }
        }
        val pick = chosen ?: fallback?.let { fb ->
            val out = File(workDir, "output.${fb.output.format.extension}")
            fallbackFile?.renameTo(out)
            fb.copy(output = fb.output.copy(file = out))
        }
        if (pick == null) {
            fallbackFile?.delete()
            return EngineResult.Skipped(
                info, ItemReason.ALREADY_OPTIMIZED,
                "Couldn't make this photo small enough without visible quality loss, so it was left as it is.",
            )
        }
        if (chosen != null) fallbackFile?.delete()
        val out = pick.output
        val notes = out.notes.filterNot { it.startsWith("Meets the target") || it.startsWith("Quality was lowered") || it.startsWith("Low quality") }
            .toMutableList()
        notes += "Smart Auto aimed for about ${kb(target)} (scaled to the original's size) and chose the largest resolution " +
            "that fits with good quality${out.quality?.let { " (quality $it)" } ?: ""}."
        return pick.copy(output = out.copy(notes = notes))
    }

    private fun kb(bytes: Long) = if (bytes >= 1024 * 1024) String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / 1048576.0) else "${bytes / 1024} KB"
}

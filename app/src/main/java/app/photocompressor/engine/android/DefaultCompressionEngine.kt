package app.photocompressor.engine.android

import android.content.Context
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.engine.CompressionEngine
import app.photocompressor.engine.EngineResult
import app.photocompressor.engine.InspectResult
import app.photocompressor.engine.SourceImage
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ItemReason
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
            // Smart Auto is quality-first: a perceptual (SSIM) search picks the lowest encoder quality that stays
            // visually identical to the original, instead of squeezing to a fixed byte budget.
            val result = CompressionRun(capabilities, access, source, info, settings, workDir, onProgress).run()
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
}

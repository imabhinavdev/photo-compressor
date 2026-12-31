package app.photocompressor.desktop.engine

import app.photocompressor.engine.codec.FormatSniffer
import app.photocompressor.engine.codec.JpegQualityEstimator
import app.photocompressor.engine.codec.PngOptimizer
import app.photocompressor.engine.codec.QualitySearch
import app.photocompressor.engine.codec.ResizeMath
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ItemReason
import app.photocompressor.model.Preset
import app.photocompressor.model.ResizeSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/** Longest side of the result. */
@Serializable
enum class PhotoSize(val longSide: Int?) { AUTOMATIC(null), ORIGINAL(null), PX_3840(3840), PX_1920(1920), PX_1280(1280) }

@Serializable
data class PhotoOptions(
    /** Null: recommended. */
    val preset: Preset? = null,
    /** Null: same as the original. */
    val format: ImageFormat? = null,
    val size: PhotoSize = PhotoSize.AUTOMATIC,
    val keepDetails: Boolean = false,
)

/** Finds the smallest version of a photo that still looks the same. */
class PhotoEngine {
    private class Candidate(val bytes: ByteArray, val quality: Int?)

    suspend fun compress(source: File, options: PhotoOptions, workDir: File): Result = withContext(Dispatchers.Default) {
        try {
            run(source, options, workDir)
        } catch (e: CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            Result.Failed(ItemReason.OUT_OF_MEMORY, "This photo needs more memory than is available.")
        } catch (_: IOException) {
            Result.Failed(ItemReason.ACCESS_DENIED, "This photo can't be opened. It may have been moved or deleted.")
        } catch (_: Exception) {
            Result.Failed(ItemReason.CORRUPT, "This photo is damaged or can't be read.")
        }
    }

    private suspend fun run(source: File, options: PhotoOptions, workDir: File): Result {
        val bytes = source.readBytes()
        val sniffed = FormatSniffer.sniff(bytes.copyOf(min(bytes.size, FormatSniffer.HEADER_BYTES)))
        val format = sniffed.format
            ?: return Result.Failed(ItemReason.UNSUPPORTED_FORMAT, if (sniffed.detectedLabel == "Unknown") "This file isn't a photo, or it is damaged." else "${sniffed.detectedLabel} pictures aren't supported.")
        if (sniffed.isAnimated) return Result.Skipped("Animated pictures aren't supported, so this one was left as it is.")

        val readable = if (format == ImageFormat.HEIC) Heic.toPng(source, workDir).readBytes() else bytes
        if (pixelCount(readable) > MAX_PIXELS) return Result.Failed(ItemReason.TOO_LARGE, "This photo is too large to process.")
        val original = Pixels.decode(readable)
        currentCoroutineContext().ensureActive()

        val target = options.format ?: if (format == ImageFormat.HEIC && !Tools.isMac) ImageFormat.JPEG else format
        if (original.hasAlpha && !target.supportsAlpha) {
            return Result.Skipped("This photo has transparency, which ${target.displayName} can't store. Choose PNG or WebP instead.")
        }

        val info = SourceInfo(format, bytes.size.toLong(), original.width, original.height)
        return attempt(info, original, bytes, sniffed.isLosslessWebp == true, target, options, workDir)
            ?: Result.Skipped("Already optimized. It can't get smaller without visible quality loss.")
    }

    private suspend fun attempt(
        info: SourceInfo, original: Pixels, sourceBytes: ByteArray, losslessWebp: Boolean,
        target: ImageFormat, options: PhotoOptions, workDir: File,
    ): Result? {
        val thresholds = Thresholds.of(options.preset)
        val limit = when (options.size) {
            PhotoSize.AUTOMATIC -> thresholds.longSide
            else -> options.size.longSide
        }
        val (w, h) = ResizeMath.targetSize(
            info.width, info.height, if (limit == null) ResizeSpec.None else ResizeSpec.MaxDimensions(limit, limit), false,
        )
        val resized = w != info.width || h != info.height
        val work = if (resized) original.resized(w, h) else original

        val exif = if (options.keepDetails && info.format == ImageFormat.JPEG && target == ImageFormat.JPEG) Exif.read(sourceBytes) else null
        val best = when {
            target == ImageFormat.PNG -> Candidate(PngOptimizer.encode(work.argb, w, h), null)
            target == ImageFormat.WEBP && info.format == ImageFormat.WEBP && losslessWebp ->
                Candidate(work.encode(EncodedImageFormat.WEBP, 100), null)
            else -> lossy(work, target, thresholds, ceiling(info, target, resized, sourceBytes, thresholds), workDir)
        } ?: return null
        val result = if (exif != null) Exif.write(best.bytes, exif) else best.bytes

        val changedFormat = target != info.format
        if (!isMeaningfullySmaller(result.size.toLong(), info.sizeBytes)) return null

        val file = File(workDir, "output.${target.extension}")
        file.writeBytes(result)
        val check = decode(result, target, workDir)
        if (check.width != w || check.height != h) {
            return Result.Failed(ItemReason.CORRUPT, "The compressed photo didn't pass its check, so nothing was saved.")
        }
        val notes = buildList {
            if (resized) add("Resized from ${info.width} × ${info.height} to $w × $h.")
            if (changedFormat) add("Converted from ${info.format.displayName} to ${target.displayName}.")
            if (best.quality == null) add("Made smaller with no loss of quality.")
            when {
                !options.keepDetails -> add("Camera details and location were removed.")
                exif == null && !(info.format == ImageFormat.JPEG && target == ImageFormat.JPEG) ->
                    add("Camera details can only be kept from JPEG to JPEG, so they were removed.")
            }
        }
        return Result.Compressed(info, file, target, w, h, notes)
    }

    /** The lowest quality that still looks the same, or null if none does. */
    private suspend fun lossy(work: Pixels, target: ImageFormat, t: Thresholds, ceiling: Int, workDir: File): Candidate? {
        val checker = QualityChecker(work)
        val heicSource = if (target == ImageFormat.HEIC) {
            File(workDir, "work.png").apply { writeBytes(work.encode(EncodedImageFormat.PNG, 100)) }
        } else null
        return QualitySearch.lowestPassing(
            t.floorQuality, ceiling,
            evaluate = { q ->
                currentCoroutineContext().ensureActive()
                val encoded = when (target) {
                    ImageFormat.JPEG -> work.encode(EncodedImageFormat.JPEG, q)
                    ImageFormat.WEBP -> work.encode(EncodedImageFormat.WEBP, q)
                    else -> Heic.encode(checkNotNull(heicSource), q, workDir)
                }
                Candidate(encoded, q) to checker.passes(decode(encoded, target, workDir), t)
            },
            passes = { it.second },
        )?.value?.first
    }

    private fun ceiling(info: SourceInfo, target: ImageFormat, resized: Boolean, bytes: ByteArray, t: Thresholds): Int {
        // Saving a JPEG at a higher quality than it already has only makes it larger.
        val own = if (!resized && target == ImageFormat.JPEG && info.format == ImageFormat.JPEG) JpegQualityEstimator.estimate(bytes) else null
        return max(t.floorQuality, min(90, own ?: 90))
    }

    private suspend fun decode(bytes: ByteArray, format: ImageFormat, workDir: File): Pixels {
        if (format != ImageFormat.HEIC) return Pixels.decode(bytes)
        val file = File(workDir, "check.heic").apply { writeBytes(bytes) }
        return Pixels.decode(Heic.toPng(file, workDir).readBytes())
    }

    private fun pixelCount(bytes: ByteArray): Long = Data.makeFromBytes(bytes).use { data ->
        Codec.makeFromData(data).use { it.width.toLong() * it.height }
    }

    private companion object {
        const val MAX_PIXELS = 120_000_000L
    }
}

/** HEIC through sips, which is part of macOS. Elsewhere FFmpeg reads it, and nothing writes it. */
object Heic {
    suspend fun toPng(heic: File, workDir: File): File {
        val png = File(workDir, "${heic.nameWithoutExtension}.decoded.png")
        return if (Tools.isMac) sips(heic, png, "png") else ffmpeg(heic, png)
    }

    suspend fun ffmpeg(heic: File, png: File): File {
        val result = runProgram(
            listOf(Tools.ffmpeg, "-v", "error", "-nostdin", "-y", "-i", "file:" + heic.absolutePath, "-frames:v", "1", "-update", "1", "file:" + png.absolutePath),
        )
        check(result.exitCode == 0 && png.length() > 0) { "HEIC decoding failed" }
        return png
    }

    suspend fun encode(png: File, quality: Int, workDir: File): ByteArray =
        sips(png, File(workDir, "try.heic"), "heic", quality).readBytes()

    private suspend fun sips(from: File, to: File, format: String, quality: Int? = null): File {
        val options = if (quality == null) emptyList() else listOf("-s", "formatOptions", "$quality")
        val result = runProgram(listOf("/usr/bin/sips", "-s", "format", format) + options + listOf(from.path, "--out", to.path))
        check(result.exitCode == 0 && to.length() > 0) { "sips failed" }
        return to
    }
}

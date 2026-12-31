package app.photocompressor.engine.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.engine.EncodedOutput
import app.photocompressor.engine.EngineResult
import app.photocompressor.engine.ImageInfo
import app.photocompressor.engine.SourceImage
import app.photocompressor.engine.codec.AreaResize
import app.photocompressor.engine.codec.QualitySearch
import app.photocompressor.engine.codec.ResizeMath
import app.photocompressor.model.CompressionMode
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ManualObjective
import app.photocompressor.model.MetadataPolicy
import app.photocompressor.model.OutputFormatChoice
import app.photocompressor.model.Preset
import app.photocompressor.model.ResizeSpec
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** One compression of one image. Not reusable. */
internal class CompressionRun(
    private val caps: CodecCapabilities,
    private val access: SourceAccess,
    private val source: SourceImage,
    private val info: ImageInfo,
    private val settings: CompressionSettings,
    private val workDir: File,
    private val onProgress: (Float) -> Unit,
    /** Smart Auto only: long side to use instead of the default (used by the size-balancing second pass). */
    private val longSideOverride: Int? = null,
) {
    private class Candidate(val file: File, val size: Long, val quality: Int?, val lossless: Boolean)

    private val original = info.sizeBytes
    private val notes = ArrayList<String>()
    private var counter = 0
    private var metadataWriteFailed = false

    suspend fun run(): EngineResult {
        val mode = settings.mode
        val isManual = mode is CompressionMode.Manual
        val target = caps.resolveOutputFormat(settings.outputFormat, info.format) ?: return formatUnavailable(isManual)

        if (info.hasAlpha && !target.supportsAlpha && !isManual) {
            return EngineResult.Skipped(
                info, ItemReason.FORMAT_UNAVAILABLE,
                "This photo has transparency, which ${target.displayName} can't store. Choose PNG or WebP, or use Manual mode to convert it anyway.",
            )
        }

        val smartLongSide = when {
            !settings.smartResize || settings.resize != ResizeSpec.None -> null
            mode is CompressionMode.SmartAuto -> longSideOverride ?: SmartThresholds.SMART_LONG_SIDE
            mode is CompressionMode.PresetMode -> SmartThresholds.longSideFor(mode.preset)
            else -> null
        }
        val effectiveResize = smartLongSide
            ?.takeIf { max(info.width, info.height) > it }
            ?.let { if (info.width >= info.height) ResizeSpec.MaxDimensions(it, null) else ResizeSpec.MaxDimensions(null, it) }
            ?: settings.resize
        val (tw, th) = ResizeMath.targetSize(info.width, info.height, effectiveResize, settings.allowUpscale)
        val resizing = tw != info.width || th != info.height
        val smartResized = resizing && effectiveResize !== settings.resize
        val preserve = settings.metadata == MetadataPolicy.PRESERVE
        val bake = resizing || !preserve || !target.supportsExifWrite
        // tw x th is in visual (display) orientation. For 90°/270° EXIF orientations the pixels are stored
        // transposed, so the scale step (which runs before rotation in [transform]) must target th x tw.
        // Getting this wrong stretches rotated phone photos to the wrong aspect ratio.
        val swap = info.exifOrientation in 5..8
        val decodeW = if (swap) th else tw // dims in stored orientation
        val decodeH = if (swap) tw else th

        // Memory guard: the full-resolution bitmap plus a decoded candidate and working copies.
        var sample = 1
        if (resizing) {
            while (info.storedWidth / (sample * 2) >= decodeW && info.storedHeight / (sample * 2) >= decodeH) sample *= 2
        }
        val decodedPixels = (info.storedWidth.toLong() / sample) * (info.storedHeight.toLong() / sample)
        val outPixels = tw.toLong() * th
        // Decoded bitmap, plus the resized and rotated copies when orientation/scale must be applied.
        val needed = (decodedPixels + if (bake) outPixels * 2 else 0L) * 4 + 16L * 1024 * 1024
        if (needed > Runtime.getRuntime().maxMemory() * 0.85) {
            return EngineResult.Failed(
                info, ItemReason.TOO_LARGE,
                "This photo (${info.width} × ${info.height}) is too large to process on this device at full resolution. Enable resizing to compress it.",
            )
        }

        val decoded = access.open(source) { input ->
            BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } ?: return EngineResult.Failed(info, ItemReason.CORRUPT, "This image is damaged or can't be decoded on this device.")
        onProgress(0.15f)

        var work = if (bake) transform(decoded, info.exifOrientation, decodeW, decodeH) else decoded
        if (work !== decoded) decoded.recycle()
        if (info.hasAlpha && !target.supportsAlpha) {
            work = flatten(work)
            notes += "Transparency was removed because ${target.displayName} can't store it."
        }
        try {
            val snapshot = if (preserve) readExif() else null
            val outOrientation = if (bake) ExifInterface.ORIENTATION_NORMAL else info.exifOrientation
            val visualW = if (bake) work.width else info.width
            val visualH = if (bake) work.height else info.height

            if (smartResized) {
                notes += "Resized from ${info.width} × ${info.height} to $visualW × $visualH for a much smaller file. To keep the full size, choose \"Keep original size\" in Advanced settings."
            } else if (resizing) {
                notes += "Resized to $visualW × $visualH."
            }
            if (target != info.format) notes += "Converted from ${info.format.displayName} to ${target.displayName}."
            when {
                !preserve -> notes += "Photo metadata (camera details, location) was removed."
                info.hasExif && !target.supportsExifWrite -> notes += "Photo metadata couldn't be kept in ${target.displayName} output."
            }
            if (info.isWideGamutOrHdr) notes += "This photo uses a wide color range or HDR; some color or HDR detail may be reduced."

            val encode: (Int, Boolean) -> Candidate = { q, lossless ->
                val f = File(workDir, "c${counter++}.${target.extension}")
                if (target == ImageFormat.PNG) Encoders.encodePngLossless(work, f) else Encoders.encode(work, target, q, lossless, f)
                if (snapshot != null && target.supportsExifWrite) {
                    if (!MetadataWriter.write(f, snapshot, outOrientation, work.width, work.height)) metadataWriteFailed = true
                }
                Candidate(f, f.length(), if (lossless || target == ImageFormat.PNG) null else q, lossless || target == ImageFormat.PNG)
            }

            val result = when (mode) {
                is CompressionMode.SmartAuto -> smart(target, work, encode, SmartThresholds.SMART, null, smartResized)
                is CompressionMode.PresetMode -> smart(target, work, encode, SmartThresholds.forPreset(mode.preset), mode.preset, smartResized)
                is CompressionMode.Manual -> manual(target, mode.objective, resizing, encode)
            }
            return finalize(result, target, work.width, work.height, visualW, visualH)
        } finally {
            work.recycle()
        }
    }

    // ---------------------------------------------------------------- strategies

    private sealed interface Outcome {
        class Accept(val c: Candidate) : Outcome
        class Done(val result: EngineResult) : Outcome
        class Unmet(val target: Long, val closest: Candidate?) : Outcome
    }

    private suspend fun smart(
        target: ImageFormat,
        work: Bitmap,
        encode: (Int, Boolean) -> Candidate,
        t: SmartThresholds,
        preset: Preset?,
        resized: Boolean,
    ): Outcome {
        if (target == ImageFormat.PNG) {
            var best = encode(100, true)
            if (preset == Preset.MAXIMUM) {
                val f = File(workDir, "c${counter++}.png")
                val ssim = Encoders.encodePngQuantized(work, f)
                if (ssim >= SmartThresholds.PNG_QUANTIZED_MIN_SSIM && f.length() < best.size) {
                    best = Candidate(f, f.length(), null, false)
                    notes += "Colors were reduced to make the file smaller. Maximum compression may reduce quality noticeably."
                }
            }
            onProgress(0.9f)
            return acceptIfMeaningful(best)
        }
        // Smart Auto never uses estimated source quality as a ceiling after resizing (pixels changed).
        val losslessWebp = target == ImageFormat.WEBP && info.format == ImageFormat.WEBP && info.isLosslessWebp == true
        if (losslessWebp) return acceptIfMeaningful(encode(100, true).also { onProgress(0.9f) })

        val checker = QualityChecker(work)
        val estimated = if (!resized && target == ImageFormat.JPEG && info.format == ImageFormat.JPEG) info.estimatedJpegQuality else null
        val ceiling = max(t.floorQuality, min(90, estimated ?: 90))
        var steps = 0
        val step = QualitySearch.lowestPassing(
            t.floorQuality, ceiling,
            evaluate = { q ->
                currentCoroutineContext().ensureActive()
                val c = encode(q, false)
                val score = checker.score(c.file)
                steps++
                onProgress(min(0.9f, 0.2f + steps * 0.1f))
                c to score
            },
            passes = { it.second?.passes(t) == true },
        ) ?: return Outcome.Done(alreadyOptimized())
        if (preset == Preset.MAXIMUM) notes += "Maximum compression may reduce quality noticeably."
        notes += if (preset == null) {
            "Smart Auto chose quality ${step.quality} after checking visual similarity. Lossy compression keeps quality high but isn't identical to the original."
        } else {
            "Compressed at quality ${step.quality} (lossy)."
        }
        return acceptIfMeaningful(step.value.first)
    }

    private suspend fun manual(
        target: ImageFormat,
        objective: ManualObjective,
        resizing: Boolean,
        encode: (Int, Boolean) -> Candidate,
    ): Outcome {
        val changed = resizing || (settings.outputFormat != OutputFormatChoice.ORIGINAL && target != info.format)
        val lossless = target == ImageFormat.PNG
        return when (objective) {
            is ManualObjective.Quality -> {
                val q = objective.percent.coerceIn(1, 100)
                if (lossless) notes += "The quality setting doesn't apply to PNG, which is lossless." else if (q < 60) notes += "Low quality settings may cause visible quality loss."
                val c = encode(q, false)
                onProgress(0.9f)
                when {
                    c.size < original -> Outcome.Accept(c)
                    changed -> { notes += "The result is larger than the original."; Outcome.Accept(c) }
                    else -> Outcome.Done(EngineResult.Skipped(info, ItemReason.NOT_SMALLER, "At this setting the result wouldn't be smaller than the original, so it was skipped."))
                }
            }
            is ManualObjective.TargetSize -> sizeTarget(objective.maxBytes, lossless, changed, encode)
            is ManualObjective.Reduction -> sizeTarget(original * (100 - objective.percent.coerceIn(1, 99)) / 100, lossless, changed, encode)
        }
    }

    private suspend fun sizeTarget(maxBytes: Long, lossless: Boolean, changed: Boolean, encode: (Int, Boolean) -> Candidate): Outcome {
        val chosen: Candidate
        if (lossless) {
            val c = encode(100, true)
            onProgress(0.9f)
            if (c.size > maxBytes) return Outcome.Unmet(maxBytes, c.takeIf { it.size < original })
            chosen = c
        } else {
            var smallest: Candidate? = null
            var steps = 0
            val step = QualitySearch.highestUnderSize(
                5, 95, maxBytes,
                evaluate = { q ->
                    currentCoroutineContext().ensureActive()
                    steps++
                    onProgress(min(0.9f, 0.2f + steps * 0.1f))
                    encode(q, false)
                },
                sizeOf = { it.size },
                smallestSeen = { smallest = it.value },
            ) ?: return Outcome.Unmet(maxBytes, smallest?.takeIf { it.size < original })
            chosen = step.value
            if (step.quality < 60) notes += "Quality was lowered to ${step.quality} to reach the target size, so some loss may be visible."
        }
        if (chosen.size >= original && !changed) {
            return Outcome.Done(EngineResult.Skipped(info, ItemReason.ALREADY_OPTIMIZED, "This photo is already within the target size."))
        }
        notes += "Meets the target of ${formatBytes(maxBytes)}."
        return Outcome.Accept(chosen)
    }

    private fun acceptIfMeaningful(c: Candidate): Outcome =
        if (c.size <= original * 97 / 100 && original - c.size >= 2048) Outcome.Accept(c) else Outcome.Done(alreadyOptimized())

    private fun alreadyOptimized() = EngineResult.Skipped(
        info, ItemReason.ALREADY_OPTIMIZED,
        "Already optimized. It can't get smaller without visible quality loss.",
    )

    // ---------------------------------------------------------------- output

    private fun finalize(outcome: Outcome, target: ImageFormat, storedW: Int, storedH: Int, visualW: Int, visualH: Int): EngineResult {
        fun toOutput(c: Candidate): EncodedOutput? {
            if (!Encoders.verify(c.file, storedW, storedH)) return null
            val final = File(workDir, "output.${target.extension}")
            if (c.file != final && !c.file.renameTo(final)) {
                c.file.copyTo(final, overwrite = true); c.file.delete()
            }
            if (c.lossless && target != ImageFormat.JPEG) notes += "Made smaller with no quality loss at all."
            if (metadataWriteFailed) notes += "Some photo metadata couldn't be copied."
            return EncodedOutput(final, target, visualW, visualH, final.length(), c.quality, c.lossless, notes.distinct())
        }
        return when (outcome) {
            is Outcome.Done -> outcome.result
            is Outcome.Accept -> toOutput(outcome.c)?.let { EngineResult.Compressed(info, it) }
                ?: EngineResult.Failed(info, ItemReason.CORRUPT, "The compressed result couldn't be verified, so nothing was saved.")
            is Outcome.Unmet -> {
                val closest = outcome.closest?.let { toOutput(it) }
                val smallestText = closest?.let { " The smallest result possible was ${formatBytes(it.sizeBytes)}." } ?: ""
                EngineResult.TargetNotMet(
                    info, outcome.target, closest,
                    "Couldn't reach ${formatBytes(outcome.target)} at this resolution and format.$smallestText " +
                        "Try allowing a smaller resolution, choosing WebP, lowering quality, or removing metadata.",
                )
            }
        }
    }

    private fun formatUnavailable(isManual: Boolean): EngineResult {
        val wanted = if (settings.outputFormat == OutputFormatChoice.ORIGINAL) info.format.displayName else settings.outputFormat.name
        val msg = "$wanted can't be encoded on this device. Choose JPEG or WebP as the output format to compress this photo."
        return if (isManual || settings.outputFormat != OutputFormatChoice.ORIGINAL) {
            EngineResult.Failed(info, ItemReason.FORMAT_UNAVAILABLE, msg)
        } else {
            EngineResult.Skipped(info, ItemReason.FORMAT_UNAVAILABLE, msg)
        }
    }

    private fun readExif(): ExifSnapshot? = try {
        access.open(source) { ExifSnapshot.read(ExifInterface(it)) }
    } catch (_: Exception) {
        null
    }

    // ---------------------------------------------------------------- pixels

    /** Applies EXIF orientation and scales to [w] x [h] (given in stored orientation) in one filtered pass. */
    private fun transform(decoded: Bitmap, orientation: Int, w: Int, h: Int): Bitmap {
        // Downscale with area averaging first (sharp, no aliasing), so the matrix below only rotates/flips.
        // Bilinear matrix scaling is kept only for the rare upscale.
        val downscale = (w < decoded.width || h < decoded.height) && w <= decoded.width && h <= decoded.height
        val src = if (downscale) areaResize(decoded, w, h) else decoded
        val m = Matrix()
        if (!downscale) m.setScale(w.toFloat() / src.width, h.toFloat() / src.height)
        val o = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> o.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> o.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> { o.setRotate(180f); o.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSPOSE -> { o.setRotate(90f); o.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> o.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { o.setRotate(-90f); o.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> o.setRotate(-90f)
        }
        m.postConcat(o)
        if (m.isIdentity) return src
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (src !== decoded && out !== src) src.recycle()
        return out
    }

    private fun areaResize(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(src.hasAlpha())
        AreaResize.resize(
            src.width, src.height, w, h,
            readRow = { y, row -> src.getPixels(row, 0, src.width, 0, y, src.width, 1) },
            writeRow = { y, row -> out.setPixels(row, 0, w, 0, y, w, 1) },
        )
        return out
    }

    private fun flatten(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        src.recycle()
        return out
    }

    private fun formatBytes(b: Long): String = when {
        b >= 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f MB", b / 1048576.0)
        b >= 1024 -> String.format(Locale.getDefault(), "%.0f KB", b / 1024.0)
        else -> "$b B"
    }
}

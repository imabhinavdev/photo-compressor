package app.photocompressor.engine.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.os.Build
import androidx.heifwriter.HeifWriter
import app.photocompressor.engine.codec.ColorQuantizer
import app.photocompressor.engine.codec.PngOptimizer
import app.photocompressor.engine.codec.Ssim
import app.photocompressor.model.ImageFormat
import java.io.File
import java.io.FileOutputStream

/** Encodes bitmaps into files. All methods are blocking; call off the main thread. */
internal object Encoders {

    /** Lossy (or lossless WebP when [lossless]) encode of JPEG / WebP / HEIC. */
    fun encode(bitmap: Bitmap, format: ImageFormat, quality: Int, lossless: Boolean, out: File) {
        val q = quality.coerceIn(1, 100)
        when (format) {
            ImageFormat.JPEG -> compress(bitmap, Bitmap.CompressFormat.JPEG, q, out)
            ImageFormat.WEBP -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    compress(bitmap, if (lossless) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY, if (lossless) 100 else q, out)
                } else {
                    // API 29: WEBP at quality 100 is lossless, anything lower is lossy.
                    @Suppress("DEPRECATION")
                    compress(bitmap, Bitmap.CompressFormat.WEBP, if (lossless) 100 else q.coerceAtMost(99), out)
                }
            }
            ImageFormat.HEIC -> encodeHeic(bitmap, q, out)
            ImageFormat.PNG -> encodePngLossless(bitmap, out)
        }
    }

    private fun compress(bitmap: Bitmap, fmt: Bitmap.CompressFormat, q: Int, out: File) {
        FileOutputStream(out).use { os ->
            if (!bitmap.compress(fmt, q, os)) throw IllegalStateException("Encoder failed")
            os.fd.sync()
        }
    }

    private fun encodeHeic(bitmap: Bitmap, q: Int, out: File) {
        HeifWriter.Builder(out.absolutePath, bitmap.width, bitmap.height, HeifWriter.INPUT_MODE_BITMAP)
            .setQuality(q)
            .setMaxImages(1)
            .build().use { w ->
                w.start()
                w.addBitmap(bitmap)
                w.stop(60_000)
            }
        if (out.length() <= 0) throw IllegalStateException("HEIC encoder produced no data")
    }

    /**
     * Lossless PNG: our optimizer vs. the platform encoder, keeping the smaller. Wide-gamut bitmaps use only the
     * platform encoder so the embedded color profile is preserved.
     */
    fun encodePngLossless(bitmap: Bitmap, out: File) {
        val platform = File(out.parentFile, out.name + ".platform")
        compress(bitmap, Bitmap.CompressFormat.PNG, 100, platform)
        val srgb = bitmap.colorSpace == null || bitmap.colorSpace == ColorSpace.get(ColorSpace.Named.SRGB)
        if (srgb) {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val optimized = PngOptimizer.encode(pixels, bitmap.width, bitmap.height)
            if (optimized.size < platform.length()) {
                platform.delete()
                out.writeBytes(optimized)
                return
            }
        }
        if (!platform.renameTo(out)) {
            platform.copyTo(out, overwrite = true)
            platform.delete()
        }
    }

    /** Palette-reduced PNG for "Maximum compression". Returns SSIM of the quantized result vs. the source. */
    fun encodePngQuantized(bitmap: Bitmap, out: File): Double {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val q = ColorQuantizer.quantize(pixels, w, h, 256, dither = true)
        out.writeBytes(PngOptimizer.encodeIndexed(q))
        return Ssim.ssim(pixels, ColorQuantizer.toArgb(q), w, h)
    }

    /** Verifies an output decodes with the expected stored dimensions. */
    fun verify(file: File, expectedWidth: Int, expectedHeight: Int): Boolean {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth != expectedWidth || opts.outHeight != expectedHeight) return false
        var sample = 1
        while ((expectedWidth / sample).toLong() * (expectedHeight / sample) > 1_000_000L) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
        bmp.recycle()
        return true
    }
}

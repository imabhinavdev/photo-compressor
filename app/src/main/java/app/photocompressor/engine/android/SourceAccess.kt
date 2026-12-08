package app.photocompressor.engine.android

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import androidx.exifinterface.media.ExifInterface
import app.photocompressor.engine.ImageInfo
import app.photocompressor.engine.InspectResult
import app.photocompressor.engine.SourceImage
import app.photocompressor.engine.codec.FormatSniffer
import app.photocompressor.engine.codec.JpegQualityEstimator
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ItemReason
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/** Thrown internally when a source can't be read; mapped to a user-facing failure. */
internal class SourceReadException(val reason: ItemReason, message: String) : Exception(message)

/** Reads sources through the ContentResolver and maps provider errors to readable reasons. */
internal class SourceAccess(private val context: Context) {

    fun <T> open(source: SourceImage, block: (InputStream) -> T): T {
        val stream = try {
            context.contentResolver.openInputStream(source.uri)
        } catch (e: FileNotFoundException) {
            throw SourceReadException(ItemReason.ACCESS_DENIED, "This photo can't be opened. It may have been moved or deleted, or access expired — select it again.")
        } catch (e: SecurityException) {
            throw SourceReadException(ItemReason.ACCESS_DENIED, "Access to this photo was lost. Select it again to compress it.")
        } catch (e: IOException) {
            throw SourceReadException(ItemReason.NOT_AVAILABLE_OFFLINE, "This photo isn't stored on the device and can't be downloaded offline.")
        } ?: throw SourceReadException(ItemReason.ACCESS_DENIED, "This photo can't be opened.")
        return try {
            stream.use(block)
        } catch (e: SourceReadException) {
            throw e
        } catch (e: IOException) {
            throw SourceReadException(ItemReason.NOT_AVAILABLE_OFFLINE, "This photo couldn't be read completely. If it's stored in the cloud, make it available offline first.")
        }
    }

    private fun readHeader(source: SourceImage): ByteArray = open(source) { input ->
        val buf = ByteArray(FormatSniffer.HEADER_BYTES)
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        buf.copyOf(n)
    }

    private fun measureSize(source: SourceImage): Long {
        source.sizeBytes?.takeIf { it > 0 }?.let { return it }
        try {
            context.contentResolver.openAssetFileDescriptor(source.uri, "r")?.use { afd ->
                if (afd.length > 0) return afd.length
            }
        } catch (_: Exception) { }
        return open(source) { input ->
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val r = input.read(buf)
                if (r < 0) break
                total += r
            }
            total
        }
    }

    fun inspect(source: SourceImage): InspectResult {
        val header = try {
            readHeader(source)
        } catch (e: SourceReadException) {
            return InspectResult.Unsupported(e.reason, e.message ?: "Can't read this photo.")
        }
        if (header.isEmpty()) return InspectResult.Unsupported(ItemReason.CORRUPT, "This file is empty.")
        val sniff = FormatSniffer.sniff(header)
        val format = sniff.format ?: return InspectResult.Unsupported(
            ItemReason.UNSUPPORTED_FORMAT,
            if (sniff.detectedLabel == "Unknown") "This file isn't a supported image (JPEG, PNG, WebP or HEIC)."
            else "${sniff.detectedLabel} images aren't supported. Supported formats: JPEG, PNG, WebP and HEIC.",
        )
        if (sniff.isAnimated) {
            return InspectResult.Unsupported(ItemReason.ANIMATED_NOT_SUPPORTED, "Animated or multi-frame images aren't supported, so this one was left unchanged.")
        }
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(source) { BitmapFactory.decodeStream(it, null, opts) }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) {
                return InspectResult.Unsupported(ItemReason.CORRUPT, "This image is damaged or can't be decoded on this device.")
            }
            var orientation = ExifInterface.ORIENTATION_NORMAL
            var hasExif = false
            try {
                open(source) { input ->
                    val exif = ExifInterface(input)
                    orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                        .takeIf { it in 1..8 } ?: ExifInterface.ORIENTATION_NORMAL
                    hasExif = ExifTags.ALL.any { exif.getAttribute(it) != null }
                }
            } catch (_: Exception) { }
            val swap = orientation in 5..8
            val cs = opts.outColorSpace
            val wide = (cs != null && cs != ColorSpace.get(ColorSpace.Named.SRGB)) ||
                opts.outConfig == android.graphics.Bitmap.Config.RGBA_F16
            val alpha = when (format) {
                ImageFormat.PNG -> pngHasAlpha(header)
                ImageFormat.WEBP -> sniff.webpHasAlpha ?: false
                else -> false
            }
            InspectResult.Ok(
                ImageInfo(
                    format = format,
                    sizeBytes = measureSize(source),
                    storedWidth = opts.outWidth,
                    storedHeight = opts.outHeight,
                    width = if (swap) opts.outHeight else opts.outWidth,
                    height = if (swap) opts.outWidth else opts.outHeight,
                    exifOrientation = orientation,
                    hasAlpha = alpha,
                    isAnimated = false,
                    isLosslessWebp = sniff.isLosslessWebp,
                    estimatedJpegQuality = if (format == ImageFormat.JPEG) JpegQualityEstimator.estimate(header) else null,
                    isWideGamutOrHdr = wide,
                    colorSpaceName = cs?.name,
                    hasExif = hasExif,
                ),
            )
        } catch (e: SourceReadException) {
            InspectResult.Unsupported(e.reason, e.message ?: "Can't read this photo.")
        }
    }

    /** PNG alpha: color type 4/6 in IHDR, or a tRNS chunk before IDAT. */
    private fun pngHasAlpha(h: ByteArray): Boolean {
        if (h.size < 26) return false
        val colorType = h[25].toInt() and 0xFF
        if (colorType == 4 || colorType == 6) return true
        var p = 8
        while (p + 8 <= h.size) {
            val len = ((h[p].toInt() and 0xFF) shl 24) or ((h[p + 1].toInt() and 0xFF) shl 16) or
                ((h[p + 2].toInt() and 0xFF) shl 8) or (h[p + 3].toInt() and 0xFF)
            val type = String(h, p + 4, 4, Charsets.ISO_8859_1)
            if (type == "tRNS") return true
            if (type == "IDAT" || len < 0) return false
            p += 12 + len
        }
        return false
    }
}

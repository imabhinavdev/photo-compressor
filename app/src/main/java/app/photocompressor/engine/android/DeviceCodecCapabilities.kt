package app.photocompressor.engine.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import androidx.heifwriter.HeifWriter
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.OutputFormatChoice
import java.io.File

/** Detects device codec support once (lazily, cached for the process). */
class DeviceCodecCapabilities(private val context: Context) : CodecCapabilities {

    override val canDecodeHeic: Boolean get() = true // HEIF decoding is part of the platform since API 28.

    override val canEncodeHeic: Boolean get() = heicProbe

    override val hasExplicitWebpModes: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    override fun canEncode(format: ImageFormat): Boolean = when (format) {
        ImageFormat.HEIC -> canEncodeHeic
        else -> true
    }

    override fun resolveOutputFormat(choice: OutputFormatChoice, source: ImageFormat): ImageFormat? {
        val wanted = when (choice) {
            OutputFormatChoice.ORIGINAL -> source
            OutputFormatChoice.JPEG -> ImageFormat.JPEG
            OutputFormatChoice.PNG -> ImageFormat.PNG
            OutputFormatChoice.WEBP -> ImageFormat.WEBP
            OutputFormatChoice.HEIC -> ImageFormat.HEIC
        }
        return wanted.takeIf { canEncode(it) }
    }

    /** True only if an HEVC encoder exists AND a tiny HEIC can actually be written. */
    private val heicProbe: Boolean by lazy {
        val hasHevc = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) }
            }
        } catch (_: Throwable) {
            false
        }
        if (!hasHevc) return@lazy false
        val file = File(context.cacheDir, "heic-probe-${System.nanoTime()}.heic")
        var bmp: Bitmap? = null
        try {
            bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
            HeifWriter.Builder(file.absolutePath, 64, 64, HeifWriter.INPUT_MODE_BITMAP)
                .setQuality(80).build().use { w ->
                    w.start()
                    w.addBitmap(bmp)
                    w.stop(10_000)
                }
            file.length() > 0
        } catch (_: Throwable) {
            false
        } finally {
            bmp?.recycle()
            file.delete()
        }
    }
}

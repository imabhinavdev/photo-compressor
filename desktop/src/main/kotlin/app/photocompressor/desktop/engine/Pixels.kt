package app.photocompressor.desktop.engine

import app.photocompressor.engine.codec.AreaResize
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** An upright sRGB picture, one ARGB int per pixel. */
class Pixels(val argb: IntArray, val width: Int, val height: Int) {
    val hasAlpha: Boolean by lazy { argb.any { it ushr 24 != 0xFF } }

    fun resized(w: Int, h: Int): Pixels {
        val out = IntArray(w * h)
        AreaResize.resize(
            width, height, w, h,
            readRow = { y, row -> argb.copyInto(row, 0, y * width, (y + 1) * width) },
            writeRow = { y, row -> row.copyInto(out, y * w, 0, w) },
        )
        return Pixels(out, w, h)
    }

    /** Placed on white, for formats without transparency. */
    fun flattened(): Pixels = Pixels(
        IntArray(argb.size) { i ->
            val c = argb[i]
            val a = c ushr 24
            fun mix(shift: Int) = ((((c ushr shift) and 0xFF) * a + 255 * (255 - a) + 127) / 255) shl shift
            (0xFF shl 24) or mix(16) or mix(8) or mix(0)
        },
        width, height,
    )

    fun encode(format: EncodedImageFormat, quality: Int): ByteArray {
        val bytes = ByteBuffer.allocate(argb.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { asIntBuffer().put(argb) }.array()
        val alpha = if (hasAlpha) ColorAlphaType.UNPREMUL else ColorAlphaType.OPAQUE
        return Image.makeRaster(ImageInfo(width, height, ColorType.BGRA_8888, alpha, ColorSpace.sRGB), bytes, width * 4).use { image ->
            checkNotNull(image.encodeToData(format, quality)) { "Encoding failed" }.use { it.bytes }
        }
    }

    companion object {
        /** Decodes [bytes], turned upright and converted to sRGB. Throws if they aren't a readable picture. */
        fun decode(bytes: ByteArray): Pixels = Image.makeFromEncoded(bytes).use { image ->
            Bitmap().use { bitmap ->
                val info = ImageInfo(image.width, image.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB)
                check(bitmap.allocPixels(info) && image.readPixels(bitmap)) { "Decoding failed" }
                val raw = checkNotNull(bitmap.readPixels())
                val argb = IntArray(image.width * image.height)
                ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(argb)
                Pixels(argb, image.width, image.height)
            }
        }
    }
}

package app.photocompressor.engine.codec

/** Palette image: [palette] holds ARGB colors (size <= 256), [indices] one byte per pixel (unsigned). */
class QuantizedImage(
    val width: Int,
    val height: Int,
    val palette: IntArray,
    val indices: ByteArray,
)

/**
 * Lossy palette reduction (like pngquant) used only by the "Maximum compression" preset for PNG output
 * and never by Smart Auto. Pure Kotlin/JVM. CONTRACT: keep signatures.
 */
object ColorQuantizer {
    /**
     * Reduces to at most [maxColors] (2..256) ARGB colors, alpha-aware (median cut or k-means over RGBA),
     * with optional Floyd–Steinberg error diffusion when [dither] is true. Fully transparent pixels map to
     * a single transparent palette entry. If the image already has <= maxColors unique colors the
     * palette must be exact (lossless).
     */
    fun quantize(argb: IntArray, width: Int, height: Int, maxColors: Int = 256, dither: Boolean = true): QuantizedImage = TODO()

    /** Expands a quantized image back to ARGB pixels (used for quality measurement). */
    fun toArgb(image: QuantizedImage): IntArray = TODO()
}

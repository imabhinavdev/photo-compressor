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
 *
 * Algorithm: a bounded RGBA histogram (5 bits per color channel, 8 alpha levels with "fully opaque" kept
 * separate) feeds a variance-driven median cut, refined by weighted k-means over the histogram buckets.
 * Pixels are then mapped to the nearest palette entry (with optional serpentine Floyd–Steinberg diffusion).
 * Everything is O(pixels) plus work bounded by the histogram size.
 */
object ColorQuantizer {
    /**
     * Reduces to at most [maxColors] (2..256) ARGB colors, alpha-aware (median cut or k-means over RGBA),
     * with optional Floyd–Steinberg error diffusion when [dither] is true. Fully transparent pixels map to
     * a single transparent palette entry. If the image already has <= maxColors unique colors the
     * palette must be exact (lossless).
     */
    fun quantize(argb: IntArray, width: Int, height: Int, maxColors: Int = 256, dither: Boolean = true): QuantizedImage {
        require(maxColors in 2..256) { "maxColors must be in 2..256" }
        require(width > 0 && height > 0) { "Invalid dimensions ${width}x$height" }
        val nLong = width.toLong() * height
        require(nLong <= Int.MAX_VALUE && argb.size >= nLong) { "Pixel buffer too small" }
        val n = nLong.toInt()

        PngPalette.exact(argb, n, maxColors)?.let { return QuantizedImage(width, height, it.palette, it.indices) }

        val histogram = RgbaHistogram.build(argb, n)
        val colorBudget = maxColors - if (histogram.hasTransparent) 1 else 0
        val colors = MedianCut.palette(histogram, colorBudget)
        val palette = if (histogram.hasTransparent) colors + 0x00000000 else colors
        val transparentIndex = if (histogram.hasTransparent) palette.size - 1 else -1
        val mapper = NearestColorMapper(palette, searchable = colors.size)
        val indices = if (dither) {
            mapper.mapDithered(argb, width, height, transparentIndex)
        } else {
            mapper.mapDirect(argb, n, transparentIndex)
        }
        return QuantizedImage(width, height, palette, indices)
    }

    /** Expands a quantized image back to ARGB pixels (used for quality measurement). */
    fun toArgb(image: QuantizedImage): IntArray {
        val n = image.width * image.height
        require(image.indices.size >= n) { "Index buffer too small" }
        val palette = image.palette
        val indices = image.indices
        return IntArray(n) { palette[indices[it].toInt() and 0xFF] }
    }
}

/**
 * Bucketed RGBA histogram. Bucket key: R5 G5 B5 + 3-bit alpha level, where level 7 means exactly 255 and
 * levels 0..6 cover alpha 1..254. Fully transparent pixels are only flagged, not counted.
 */
internal class RgbaHistogram(
    /** Number of non-empty buckets. */
    val size: Int,
    val weight: IntArray,
    val meanR: FloatArray,
    val meanG: FloatArray,
    val meanB: FloatArray,
    val meanA: FloatArray,
    val hasTransparent: Boolean,
) {
    companion object {
        const val KEY_BITS = 18

        fun alphaLevel(a: Int): Int = if (a == 255) 7 else minOf(a ushr 5, 6)

        fun key(c: Int): Int =
            (((c shr 19) and 0x1F) shl 13) or (((c shr 11) and 0x1F) shl 8) or (((c shr 3) and 0x1F) shl 3) or
                alphaLevel(c ushr 24)

        fun build(argb: IntArray, n: Int): RgbaHistogram {
            val buckets = 1 shl KEY_BITS
            val count = IntArray(buckets)
            val sumR = LongArray(buckets)
            val sumG = LongArray(buckets)
            val sumB = LongArray(buckets)
            val sumA = LongArray(buckets)
            var hasTransparent = false
            for (i in 0 until n) {
                val c = argb[i]
                val a = c ushr 24
                if (a == 0) {
                    hasTransparent = true
                    continue
                }
                val k = key(c)
                count[k]++
                sumR[k] += ((c shr 16) and 0xFF).toLong()
                sumG[k] += ((c shr 8) and 0xFF).toLong()
                sumB[k] += (c and 0xFF).toLong()
                sumA[k] += a.toLong()
            }
            var m = 0
            for (k in 0 until buckets) if (count[k] > 0) m++
            val w = IntArray(m)
            val r = FloatArray(m)
            val g = FloatArray(m)
            val b = FloatArray(m)
            val a = FloatArray(m)
            var j = 0
            for (k in 0 until buckets) {
                val cnt = count[k]
                if (cnt == 0) continue
                val d = cnt.toDouble()
                w[j] = cnt
                r[j] = (sumR[k] / d).toFloat()
                g[j] = (sumG[k] / d).toFloat()
                b[j] = (sumB[k] / d).toFloat()
                a[j] = (sumA[k] / d).toFloat()
                j++
            }
            return RgbaHistogram(m, w, r, g, b, a, hasTransparent)
        }
    }
}

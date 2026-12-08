package app.photocompressor.engine.android

import app.photocompressor.model.ImageFormat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Smart Auto size budget: the compressed size grows with the original.
 * 1 MB → ~35 KB, 2 MB → ~50 KB, 5 MB → ~95 KB, 10 MB → ~170 KB, 15 MB → ~245 KB, 30 MB → ~470 KB (cap 800 KB).
 */
internal object SmartBudget {
    private const val BASE_KB = 20.0
    private const val KB_PER_MB = 15.0
    private const val MAX_BYTES = 800L * 1024
    private const val MIN_BYTES = 8L * 1024

    /** Lowest quality Smart Auto prefers; below this it lowers the resolution instead. */
    const val GOOD_QUALITY = 70

    /** Absolute floor when even the smallest resolution needs lower quality. */
    const val MIN_QUALITY = 40

    /** Long sides tried, largest first. */
    val LONG_SIDES = intArrayOf(3072, 2560, 2048, 1600, 1280, 1024, 800, 640, 480)

    fun targetBytes(originalBytes: Long): Long {
        val mb = originalBytes / 1_048_576.0
        val budget = ((BASE_KB + KB_PER_MB * mb) * 1024).toLong()
        return min(min(budget, MAX_BYTES), originalBytes / 2).coerceAtLeast(MIN_BYTES)
    }

    /**
     * Candidate long sides for an image, largest first, starting near the size the budget can carry at good quality
     * (estimated from typical bits per pixel) so few attempts are needed. Never larger than the image itself.
     */
    fun candidateSides(width: Int, height: Int, targetBytes: Long, format: ImageFormat): List<Int> {
        val longSide = max(width, height)
        val aspect = longSide.toDouble() / max(1, min(width, height))
        val bitsPerPixel = when (format) {
            ImageFormat.PNG -> 8.0
            ImageFormat.WEBP, ImageFormat.HEIC -> 1.0
            ImageFormat.JPEG -> 1.4
        }
        val pixels = targetBytes * 8 / bitsPerPixel
        val estimatedLong = sqrt(pixels * aspect)
        val sides = ArrayList<Int>()
        if (longSide <= LONG_SIDES.first()) sides += longSide // full resolution is a candidate for smaller photos
        LONG_SIDES.filter { it < longSide }.forEach { sides += it }
        // Start one step above the estimate.
        val startIndex = sides.indexOfFirst { it <= estimatedLong * 1.25 }.let { if (it <= 0) 0 else it - 1 }
        return sides.drop(startIndex)
    }
}

package app.photocompressor.engine.codec

import kotlin.math.log10

/**
 * Structural similarity on ARGB pixel buffers. Pure Kotlin/JVM. CONTRACT: keep signatures.
 *
 * Formulation (Wang et al. 2004), per window with uniform weights:
 * `SSIM = ((2·μx·μy + C1)(2·σxy + C2)) / ((μx² + μy² + C1)(σx² + σy² + C2))`, `C1 = (K1·L)²`, `C2 = (K2·L)²`,
 * using population (1/N) variances. The image score is the mean over all 8x8 windows placed every 4 pixels
 * (windows that would cross the right/bottom edge are not used).
 */
object Ssim {
    private const val WINDOW = 8
    private const val STRIDE = 4
    private const val L = 255.0
    private const val C1 = (0.01 * L) * (0.01 * L)
    private const val C2 = (0.03 * L) * (0.03 * L)

    /**
     * SSIM of two equally sized non-premultiplied ARGB buffers, in [-1, 1] (1 = identical).
     * Computes luma SSIM (BT.601 Y from RGB composited over mid-gray using alpha) with 8x8 windows,
     * stride 4, constants K1=0.01, K2=0.03, L=255. If either image has any alpha < 255, also computes SSIM of the
     * alpha channel and returns the minimum of the two. Identical inputs must return exactly 1.0.
     * Images smaller than 8 in either dimension: fall back to a single global window.
     */
    fun ssim(a: IntArray, b: IntArray, width: Int, height: Int): Double {
        val n = validate(a, b, width, height)
        if (sameContent(a, b, n)) return 1.0
        val lumaScore = windowedSsim(luma(a, n), luma(b, n), width, height)
        if (!hasTranslucency(a, n) && !hasTranslucency(b, n)) return lumaScore
        val alphaScore = windowedSsim(alpha(a, n), alpha(b, n), width, height)
        return minOf(lumaScore, alphaScore)
    }

    /** Peak signal-to-noise ratio (dB) on RGB channels; Double.POSITIVE_INFINITY when identical. */
    fun psnr(a: IntArray, b: IntArray, width: Int, height: Int): Double {
        val n = validate(a, b, width, height)
        var sse = 0L
        for (i in 0 until n) {
            val x = a[i]
            val y = b[i]
            val dr = ((x shr 16) and 0xFF) - ((y shr 16) and 0xFF)
            val dg = ((x shr 8) and 0xFF) - ((y shr 8) and 0xFF)
            val db = (x and 0xFF) - (y and 0xFF)
            sse += (dr * dr + dg * dg + db * db).toLong()
        }
        if (sse == 0L) return Double.POSITIVE_INFINITY
        val mse = sse.toDouble() / (3.0 * n)
        return 10.0 * log10(L * L / mse)
    }

    private fun validate(a: IntArray, b: IntArray, width: Int, height: Int): Int {
        require(width > 0 && height > 0) { "Invalid dimensions ${width}x$height" }
        val n = width.toLong() * height
        require(n <= Int.MAX_VALUE && a.size >= n && b.size >= n) { "Pixel buffers smaller than ${width}x$height" }
        return n.toInt()
    }

    private fun sameContent(a: IntArray, b: IntArray, n: Int): Boolean {
        if (a === b) return true
        for (i in 0 until n) if (a[i] != b[i]) return false
        return true
    }

    private fun hasTranslucency(p: IntArray, n: Int): Boolean {
        for (i in 0 until n) if ((p[i] ushr 24) != 255) return true
        return false
    }

    /** BT.601 luma of each pixel after compositing over mid-gray (128) with its alpha. */
    private fun luma(p: IntArray, n: Int): FloatArray {
        val out = FloatArray(n)
        for (i in 0 until n) {
            val c = p[i]
            val a = c ushr 24
            var r = ((c shr 16) and 0xFF).toFloat()
            var g = ((c shr 8) and 0xFF).toFloat()
            var b = (c and 0xFF).toFloat()
            if (a != 255) {
                val k = a / 255f
                val bg = 128f * (1f - k)
                r = r * k + bg
                g = g * k + bg
                b = b * k + bg
            }
            out[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }
        return out
    }

    private fun alpha(p: IntArray, n: Int): FloatArray = FloatArray(n) { (p[it] ushr 24).toFloat() }

    private fun windowedSsim(x: FloatArray, y: FloatArray, width: Int, height: Int): Double {
        if (width < WINDOW || height < WINDOW) return windowSsim(x, y, width, 0, 0, width, height)
        var sum = 0.0
        var count = 0
        var wy = 0
        while (wy + WINDOW <= height) {
            var wx = 0
            while (wx + WINDOW <= width) {
                sum += windowSsim(x, y, width, wx, wy, WINDOW, WINDOW)
                count++
                wx += STRIDE
            }
            wy += STRIDE
        }
        return sum / count
    }

    private fun windowSsim(x: FloatArray, y: FloatArray, stride: Int, x0: Int, y0: Int, w: Int, h: Int): Double {
        var sx = 0.0
        var sy = 0.0
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (row in y0 until y0 + h) {
            var i = row * stride + x0
            val end = i + w
            while (i < end) {
                val vx = x[i].toDouble()
                val vy = y[i].toDouble()
                sx += vx
                sy += vy
                sxx += vx * vx
                syy += vy * vy
                sxy += vx * vy
                i++
            }
        }
        val n = (w * h).toDouble()
        val mx = sx / n
        val my = sy / n
        val vx = (sxx / n - mx * mx).coerceAtLeast(0.0)
        val vy = (syy / n - my * my).coerceAtLeast(0.0)
        val cov = sxy / n - mx * my
        return ((2 * mx * my + C1) * (2 * cov + C2)) / ((mx * mx + my * my + C1) * (vx + vy + C2))
    }
}

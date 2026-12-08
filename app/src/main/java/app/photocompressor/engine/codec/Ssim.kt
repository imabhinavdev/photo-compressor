package app.photocompressor.engine.codec

/**
 * Structural similarity on ARGB pixel buffers. Pure Kotlin/JVM. CONTRACT: keep signatures.
 */
object Ssim {
    /**
     * SSIM of two equally sized non-premultiplied ARGB buffers, in [-1, 1] (1 = identical).
     * Computes luma SSIM (BT.601 Y from RGB composited over mid-gray using alpha) with 8x8 windows,
     * stride 4, constants K1=0.01, K2=0.03, L=255. If either image has any alpha < 255, also computes SSIM of the
     * alpha channel and returns the minimum of the two. Identical inputs must return exactly 1.0.
     * Images smaller than 8 in either dimension: fall back to a single global window.
     */
    fun ssim(a: IntArray, b: IntArray, width: Int, height: Int): Double = TODO()

    /** Peak signal-to-noise ratio (dB) on RGB channels; Double.POSITIVE_INFINITY when identical. */
    fun psnr(a: IntArray, b: IntArray, width: Int, height: Int): Double = TODO()
}

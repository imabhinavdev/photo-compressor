package app.photocompressor.engine.codec

import kotlin.math.min

/**
 * High-quality downscaling by exact area averaging (a box filter with fractional pixel coverage). Pure Kotlin/JVM.
 *
 * Each output pixel is the coverage-weighted mean of every source pixel under it, so nothing is skipped. Bilinear
 * scaling by roughly 2x or more skips source pixels, which aliases fine detail (grain, foliage, brick) into noise
 * that looks worse and costs the encoder bytes. Colour is averaged premultiplied by alpha so transparent edges
 * don't get dark fringes. Rows are streamed: memory is a few rows plus the output row.
 */
object AreaResize {

    /** One axis: for every output index, the source indices it covers and their weights (summing to 1). */
    internal class Axis(val start: IntArray, val weights: Array<FloatArray>)

    internal fun axis(src: Int, dst: Int): Axis {
        val scale = src.toDouble() / dst
        val start = IntArray(dst)
        val weights = Array(dst) { o ->
            val lo = o * scale
            val hi = min(src.toDouble(), (o + 1) * scale)
            val first = lo.toInt()
            val last = min(src - 1, kotlin.math.ceil(hi).toInt() - 1)
            start[o] = first
            FloatArray(last - first + 1) { k ->
                val i = first + k
                val cover = min(hi, i + 1.0) - maxOf(lo, i.toDouble())
                (cover / (hi - lo)).toFloat()
            }
        }
        return Axis(start, weights)
    }

    /**
     * Resizes [srcW] x [srcH] ARGB (non-premultiplied, as Bitmap.getPixels returns) to [dstW] x [dstH], which must not
     * be larger than the source on either axis. [readRow] fills a srcW-long buffer with source row y; [writeRow]
     * receives each finished dstW-long output row in order.
     */
    fun resize(
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        readRow: (y: Int, out: IntArray) -> Unit,
        writeRow: (y: Int, row: IntArray) -> Unit,
    ) {
        require(dstW in 1..srcW && dstH in 1..srcH) { "AreaResize only downscales: ${srcW}x$srcH -> ${dstW}x$dstH" }
        val ax = axis(srcW, dstW)
        val ay = axis(srcH, dstH)
        val srcRow = IntArray(srcW)
        // Horizontally reduced source row, premultiplied: a, r*a, g*a, b*a per output column.
        val h = FloatArray(dstW * 4)
        val acc = FloatArray(dstW * 4)
        val out = IntArray(dstW)
        // Cache the last horizontally reduced source row: neighbouring output rows share boundary source rows.
        var cachedY = -1
        val cached = FloatArray(dstW * 4)

        for (oy in 0 until dstH) {
            acc.fill(0f)
            val wy = ay.weights[oy]
            for (k in wy.indices) {
                val sy = ay.start[oy] + k
                val row = if (sy == cachedY) cached else {
                    readRow(sy, srcRow)
                    reduceRow(srcRow, ax, h)
                    h.copyInto(cached)
                    cachedY = sy
                    cached
                }
                val w = wy[k]
                for (i in acc.indices) acc[i] += row[i] * w
            }
            for (x in 0 until dstW) {
                val a = acc[x * 4]
                out[x] = if (a <= 0f) 0 else {
                    val inv = 1f / a
                    (clamp(a) shl 24) or (clamp(acc[x * 4 + 1] * inv) shl 16) or
                        (clamp(acc[x * 4 + 2] * inv) shl 8) or clamp(acc[x * 4 + 3] * inv)
                }
            }
            writeRow(oy, out)
        }
    }

    private fun reduceRow(src: IntArray, ax: Axis, out: FloatArray) {
        for (ox in ax.start.indices) {
            val ws = ax.weights[ox]
            var a = 0f; var r = 0f; var g = 0f; var b = 0f
            var i = ax.start[ox]
            for (w in ws) {
                val c = src[i++]
                val ca = ((c ushr 24) and 0xFF) * w
                a += ca
                r += ((c shr 16) and 0xFF) * ca
                g += ((c shr 8) and 0xFF) * ca
                b += (c and 0xFF) * ca
            }
            out[ox * 4] = a; out[ox * 4 + 1] = r; out[ox * 4 + 2] = g; out[ox * 4 + 3] = b
        }
    }

    private fun clamp(v: Float): Int = (v + 0.5f).toInt().coerceIn(0, 255)
}

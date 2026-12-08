package app.photocompressor.engine.codec

import kotlin.math.roundToInt

/**
 * Variance-driven median cut over histogram buckets followed by weighted k-means refinement.
 * Returns at most `maxColors` non-transparent ARGB colors.
 */
internal object MedianCut {
    private const val KMEANS_ITERATIONS = 3

    fun palette(h: RgbaHistogram, maxColors: Int): IntArray {
        val m = h.size
        if (m == 0 || maxColors <= 0) return IntArray(0)
        val channels = arrayOf(h.meanR, h.meanG, h.meanB, h.meanA)
        val ids = IntArray(m) { it }
        val scratch = IntArray(m)

        val boxStart = IntArray(maxColors)
        val boxEnd = IntArray(maxColors)
        val boxSse = DoubleArray(maxColors)
        val boxAxis = IntArray(maxColors)
        var boxes = 1
        boxStart[0] = 0
        boxEnd[0] = m
        measure(h, channels, ids, 0, m) { sse, axis -> boxSse[0] = sse; boxAxis[0] = axis }

        while (boxes < maxColors) {
            var pick = -1
            var bestSse = 0.0
            for (i in 0 until boxes) {
                if (boxEnd[i] - boxStart[i] >= 2 && boxSse[i] > bestSse) {
                    bestSse = boxSse[i]
                    pick = i
                }
            }
            if (pick < 0) break
            val start = boxStart[pick]
            val end = boxEnd[pick]
            val split = split(h, channels[boxAxis[pick]], ids, scratch, start, end)
            boxEnd[pick] = split
            boxStart[boxes] = split
            boxEnd[boxes] = end
            measure(h, channels, ids, start, split) { sse, axis -> boxSse[pick] = sse; boxAxis[pick] = axis }
            val nb = boxes
            measure(h, channels, ids, split, end) { sse, axis -> boxSse[nb] = sse; boxAxis[nb] = axis }
            boxes++
        }

        // Initial centroids: weighted box means.
        val cr = FloatArray(boxes)
        val cg = FloatArray(boxes)
        val cb = FloatArray(boxes)
        val ca = FloatArray(boxes)
        for (bx in 0 until boxes) {
            var w = 0.0
            var r = 0.0
            var g = 0.0
            var b = 0.0
            var a = 0.0
            for (p in boxStart[bx] until boxEnd[bx]) {
                val id = ids[p]
                val wt = h.weight[id].toDouble()
                w += wt
                r += wt * h.meanR[id]
                g += wt * h.meanG[id]
                b += wt * h.meanB[id]
                a += wt * h.meanA[id]
            }
            cr[bx] = (r / w).toFloat()
            cg[bx] = (g / w).toFloat()
            cb[bx] = (b / w).toFloat()
            ca[bx] = (a / w).toFloat()
        }
        refine(h, cr, cg, cb, ca)
        return IntArray(boxes) { i ->
            val a = ca[i].roundToInt().coerceIn(1, 255)
            val r = cr[i].roundToInt().coerceIn(0, 255)
            val g = cg[i].roundToInt().coerceIn(0, 255)
            val b = cb[i].roundToInt().coerceIn(0, 255)
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    /** Computes the weighted sum of squared errors of a box and its highest-variance axis. */
    private inline fun measure(
        h: RgbaHistogram,
        channels: Array<FloatArray>,
        ids: IntArray,
        start: Int,
        end: Int,
        out: (sse: Double, axis: Int) -> Unit,
    ) {
        var w = 0.0
        val s = DoubleArray(4)
        val q = DoubleArray(4)
        for (p in start until end) {
            val id = ids[p]
            val wt = h.weight[id].toDouble()
            w += wt
            for (c in 0 until 4) {
                val v = channels[c][id].toDouble()
                s[c] += wt * v
                q[c] += wt * v * v
            }
        }
        var sse = 0.0
        var axis = 0
        var maxVar = -1.0
        for (c in 0 until 4) {
            val v = (q[c] - s[c] * s[c] / w).coerceAtLeast(0.0)
            sse += v
            if (v > maxVar) {
                maxVar = v
                axis = c
            }
        }
        out(if (end - start < 2) 0.0 else sse, axis)
    }

    /**
     * Sorts `ids[start, end)` by [channel] (counting sort on the rounded value) and returns the split point
     * at the weighted median, guaranteeing both halves are non-empty.
     */
    private fun split(h: RgbaHistogram, channel: FloatArray, ids: IntArray, scratch: IntArray, start: Int, end: Int): Int {
        val counts = IntArray(257)
        for (p in start until end) counts[channel[ids[p]].roundToInt().coerceIn(0, 255) + 1]++
        for (i in 1..256) counts[i] += counts[i - 1]
        for (p in start until end) {
            val id = ids[p]
            val v = channel[id].roundToInt().coerceIn(0, 255)
            scratch[start + counts[v]++] = id
        }
        System.arraycopy(scratch, start, ids, start, end - start)
        var total = 0L
        for (p in start until end) total += h.weight[ids[p]]
        var acc = 0L
        var split = start + 1
        for (p in start until end - 1) {
            acc += h.weight[ids[p]]
            split = p + 1
            if (acc * 2 >= total) break
        }
        return split.coerceIn(start + 1, end - 1)
    }

    /** Weighted Lloyd iterations over the histogram buckets; empty clusters keep their centroid. */
    private fun refine(h: RgbaHistogram, cr: FloatArray, cg: FloatArray, cb: FloatArray, ca: FloatArray) {
        val k = cr.size
        if (k < 2) return
        val w = DoubleArray(k)
        val sr = DoubleArray(k)
        val sg = DoubleArray(k)
        val sb = DoubleArray(k)
        val sa = DoubleArray(k)
        repeat(KMEANS_ITERATIONS) {
            w.fill(0.0); sr.fill(0.0); sg.fill(0.0); sb.fill(0.0); sa.fill(0.0)
            for (id in 0 until h.size) {
                val r = h.meanR[id]
                val g = h.meanG[id]
                val b = h.meanB[id]
                val a = h.meanA[id]
                var best = 0
                var bestD = Float.MAX_VALUE
                for (j in 0 until k) {
                    val dr = r - cr[j]
                    val dg = g - cg[j]
                    val db = b - cb[j]
                    val da = a - ca[j]
                    val d = dr * dr + dg * dg + db * db + da * da
                    if (d < bestD) {
                        bestD = d
                        best = j
                    }
                }
                val wt = h.weight[id].toDouble()
                w[best] += wt
                sr[best] += wt * r
                sg[best] += wt * g
                sb[best] += wt * b
                sa[best] += wt * a
            }
            for (j in 0 until k) {
                if (w[j] > 0) {
                    cr[j] = (sr[j] / w[j]).toFloat()
                    cg[j] = (sg[j] / w[j]).toFloat()
                    cb[j] = (sb[j] / w[j]).toFloat()
                    ca[j] = (sa[j] / w[j]).toFloat()
                }
            }
        }
    }
}

/**
 * Maps pixels to the nearest palette entry (squared RGBA distance). Results are cached per 6-bit-per-channel
 * color cell so the search cost is bounded by the number of distinct cells, not pixels. Opaque pixels only
 * match opaque entries (when any exist) so quantization never introduces translucency.
 *
 * @param searchable entries `[0, searchable)` are candidates; later entries (the transparent slot) are not.
 */
internal class NearestColorMapper(palette: IntArray, private val searchable: Int) {
    private val pr = IntArray(palette.size) { (palette[it] shr 16) and 0xFF }
    private val pg = IntArray(palette.size) { (palette[it] shr 8) and 0xFF }
    private val pb = IntArray(palette.size) { palette[it] and 0xFF }
    private val pa = IntArray(palette.size) { palette[it] ushr 24 }
    private val opaqueEntries: IntArray = (0 until searchable).filter { pa[it] == 255 }.toIntArray()
    private val allEntries: IntArray = IntArray(searchable) { it }
    private val cache = IntArray(1 shl 21).also { it.fill(-1) }

    fun nearest(r: Int, g: Int, b: Int, a: Int): Int {
        val key = ((r ushr 2) shl 15) or ((g ushr 2) shl 9) or ((b ushr 2) shl 3) or RgbaHistogram.alphaLevel(a)
        val cached = cache[key]
        if (cached >= 0) return cached
        val candidates = if (a == 255 && opaqueEntries.isNotEmpty()) opaqueEntries else allEntries
        var best = candidates[0]
        var bestD = Int.MAX_VALUE
        for (j in candidates) {
            val dr = r - pr[j]
            val dg = g - pg[j]
            val db = b - pb[j]
            val da = a - pa[j]
            val d = dr * dr + dg * dg + db * db + da * da
            if (d < bestD) {
                bestD = d
                best = j
            }
        }
        cache[key] = best
        return best
    }

    fun mapDirect(argb: IntArray, n: Int, transparentIndex: Int): ByteArray {
        val out = ByteArray(n)
        for (i in 0 until n) {
            val c = argb[i]
            val a = c ushr 24
            out[i] = if (a == 0) {
                transparentIndex.toByte()
            } else {
                nearest((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF, a).toByte()
            }
        }
        return out
    }

    /**
     * Serpentine Floyd–Steinberg error diffusion. Errors are kept in 1/16 units; fully transparent pixels
     * neither receive nor spread error, and opaque pixels never receive alpha error.
     */
    fun mapDithered(argb: IntArray, width: Int, height: Int, transparentIndex: Int): ByteArray {
        val out = ByteArray(width * height)
        var errCur = IntArray((width + 2) * 4)
        var errNext = IntArray((width + 2) * 4)
        for (y in 0 until height) {
            val ltr = (y and 1) == 0
            val dir = if (ltr) 1 else -1
            var x = if (ltr) 0 else width - 1
            repeat(width) {
                val i = y * width + x
                val c = argb[i]
                val a0 = c ushr 24
                if (a0 == 0) {
                    out[i] = transparentIndex.toByte()
                } else {
                    val e = (x + 1) * 4
                    val r = (((c shr 16) and 0xFF) + ((errCur[e] + 8) shr 4)).coerceIn(0, 255)
                    val g = (((c shr 8) and 0xFF) + ((errCur[e + 1] + 8) shr 4)).coerceIn(0, 255)
                    val b = ((c and 0xFF) + ((errCur[e + 2] + 8) shr 4)).coerceIn(0, 255)
                    val a = if (a0 == 255) 255 else (a0 + ((errCur[e + 3] + 8) shr 4)).coerceIn(1, 255)
                    val idx = nearest(r, g, b, a)
                    out[i] = idx.toByte()
                    val er = r - pr[idx]
                    val eg = g - pg[idx]
                    val eb = b - pb[idx]
                    val ea = if (a0 == 255) 0 else a - pa[idx]
                    val ahead = e + dir * 4
                    val behind = e - dir * 4
                    diffuse(errCur, ahead, er, eg, eb, ea, 7)
                    diffuse(errNext, behind, er, eg, eb, ea, 3)
                    diffuse(errNext, e, er, eg, eb, ea, 5)
                    diffuse(errNext, ahead, er, eg, eb, ea, 1)
                }
                x += dir
            }
            val t = errCur
            errCur = errNext
            errNext = t
            errNext.fill(0)
        }
        return out
    }

    private fun diffuse(buf: IntArray, at: Int, er: Int, eg: Int, eb: Int, ea: Int, weight: Int) {
        buf[at] += er * weight
        buf[at + 1] += eg * weight
        buf[at + 2] += eb * weight
        buf[at + 3] += ea * weight
    }
}

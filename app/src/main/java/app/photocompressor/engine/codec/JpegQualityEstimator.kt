package app.photocompressor.engine.codec

/**
 * Estimates the IJG-equivalent quality (1..100) a JPEG was saved with, from its DQT tables.
 * Pure Kotlin/JVM. CONTRACT: keep signatures.
 */
object JpegQualityEstimator {
    /** Standard IJG luminance table (ITU T.81 Annex K.1), natural (row-major) order. */
    private val STD_LUMINANCE = intArrayOf(
        16, 11, 10, 16, 24, 40, 51, 61,
        12, 12, 14, 19, 26, 58, 60, 55,
        14, 13, 16, 24, 40, 57, 69, 56,
        14, 17, 22, 29, 51, 87, 80, 62,
        18, 22, 37, 56, 68, 109, 103, 77,
        24, 35, 55, 64, 81, 104, 113, 92,
        49, 64, 78, 87, 103, 121, 120, 101,
        72, 92, 95, 98, 112, 100, 103, 99,
    )

    /** ZIGZAG[k] = natural-order index of the k-th coefficient in zig-zag (DQT storage) order. */
    private val ZIGZAG = intArrayOf(
        0, 1, 8, 16, 9, 2, 3, 10,
        17, 24, 32, 25, 18, 11, 4, 5,
        12, 19, 26, 33, 40, 48, 41, 34,
        27, 20, 13, 6, 7, 14, 21, 28,
        35, 42, 49, 56, 57, 50, 43, 36,
        29, 22, 15, 23, 30, 37, 44, 51,
        58, 59, 52, 45, 38, 31, 39, 46,
        53, 60, 61, 54, 47, 55, 62, 63,
    )

    /**
     * Parses markers from [header] (leading bytes of a JPEG, up to SOS) and compares the luminance
     * quantization table (table 0) against the standard IJG luminance table scaled by the IJG formula to find
     * the closest quality. Handles 8-bit and 16-bit precision tables and zig-zag order.
     * Returns null if not a JPEG or no DQT was found.
     *
     * If no table 0 is present, the first table found is used. Never throws on malformed input.
     */
    fun estimate(header: ByteArray): Int? {
        val table = try {
            findLuminanceTable(header)
        } catch (_: RuntimeException) {
            null
        } ?: return null
        return closestQuality(table)
    }

    /** Returns table 0 (or the first table) in natural order, or null. */
    private fun findLuminanceTable(d: ByteArray): IntArray? {
        if (d.size < 4 || d[0] != 0xFF.toByte() || d[1] != 0xD8.toByte()) return null
        var first: IntArray? = null
        var pos = 2
        while (pos + 1 < d.size) {
            if (d[pos] != 0xFF.toByte()) return first // lost sync: stop scanning
            var marker = d[pos + 1].toInt() and 0xFF
            pos += 2
            while (marker == 0xFF && pos < d.size) { // fill bytes
                marker = d[pos].toInt() and 0xFF
                pos++
            }
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) continue // no length
            if (marker == 0xD9 || marker == 0xDA) return first // EOI / SOS: tables come before
            if (pos + 1 >= d.size) return first
            val len = ((d[pos].toInt() and 0xFF) shl 8) or (d[pos + 1].toInt() and 0xFF)
            if (len < 2) return first
            val segEnd = minOf(pos + len, d.size)
            if (marker == 0xDB) {
                var p = pos + 2
                while (p < segEnd) {
                    val pq = (d[p].toInt() and 0xFF) ushr 4
                    val tq = d[p].toInt() and 0x0F
                    p++
                    val bytes = if (pq == 0) 64 else 128
                    if (p + bytes > segEnd) break
                    val table = IntArray(64)
                    for (k in 0 until 64) {
                        val v = if (pq == 0) {
                            d[p + k].toInt() and 0xFF
                        } else {
                            ((d[p + 2 * k].toInt() and 0xFF) shl 8) or (d[p + 2 * k + 1].toInt() and 0xFF)
                        }
                        table[ZIGZAG[k]] = v
                    }
                    p += bytes
                    if (tq == 0) return table
                    if (first == null) first = table
                }
            }
            pos += len
        }
        return first
    }

    /** IJG `jpeg_quality_scaling` + `jpeg_add_quant_table` (force_baseline clamps to 255 for 8-bit tables). */
    private fun ijgTable(quality: Int, maxValue: Int): IntArray {
        val scale = if (quality < 50) 5000 / quality else 200 - quality * 2
        return IntArray(64) { ((STD_LUMINANCE[it] * scale + 50) / 100).coerceIn(1, maxValue) }
    }

    private fun closestQuality(table: IntArray): Int {
        val maxValue = if (table.any { it > 255 }) 32767 else 255
        var bestQ = 50
        var bestErr = Long.MAX_VALUE
        for (q in 1..100) {
            val ref = ijgTable(q, maxValue)
            var err = 0L
            for (i in 0 until 64) {
                val diff = (ref[i] - table[i]).toLong()
                err += diff * diff
            }
            // "<=" prefers the higher quality on ties (conservative for quality ceilings).
            if (err <= bestErr) {
                bestErr = err
                bestQ = q
            }
        }
        return bestQ
    }
}

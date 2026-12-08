package app.photocompressor.engine.codec

/** A palette image ready for PNG encoding: compact, deduplicated palette with non-opaque entries first. */
internal class PreparedPalette(val palette: IntArray, val indices: ByteArray) {
    /** Smallest PNG bit depth able to address every palette entry. */
    val bitDepth: Int
        get() = paletteBitDepth(palette.size)

    /** PLTE chunk payload (RGB triplets). */
    fun plte(): ByteArray {
        val out = ByteArray(palette.size * 3)
        for (i in palette.indices) {
            val c = palette[i]
            out[i * 3] = (c shr 16).toByte()
            out[i * 3 + 1] = (c shr 8).toByte()
            out[i * 3 + 2] = c.toByte()
        }
        return out
    }

    /** tRNS payload truncated after the last non-opaque entry, or null when every entry is opaque. */
    fun trns(): ByteArray? {
        var last = -1
        for (i in palette.indices) if (palette[i] ushr 24 != 255) last = i
        if (last < 0) return null
        return ByteArray(last + 1) { (palette[it] ushr 24).toByte() }
    }
}

internal fun paletteBitDepth(colors: Int): Int = when {
    colors <= 2 -> 1
    colors <= 4 -> 2
    colors <= 16 -> 4
    else -> 8
}

internal object PngPalette {
    /**
     * Builds an exact palette for [argb] when it has at most [limit] unique colors, else null.
     * Indices are not yet optimised; pass the result through [optimize].
     */
    fun exact(argb: IntArray, n: Int, limit: Int): PreparedPalette? {
        val map = IntIntMap(limit.coerceAtMost(1024))
        val indices = ByteArray(n)
        var lastColor = 0
        var lastIndex = -1
        for (i in 0 until n) {
            val c = argb[i]
            if (c != lastColor || lastIndex < 0) {
                var idx = map[c]
                if (idx < 0) {
                    if (map.size >= limit) return null
                    idx = map.size
                    map.put(c, idx)
                }
                lastColor = c
                lastIndex = idx
            }
            indices[i] = lastIndex.toByte()
        }
        val palette = IntArray(map.size)
        map.forEach { color, idx -> palette[idx] = color }
        return PreparedPalette(palette, indices)
    }

    /**
     * Returns an equivalent palette image with unused entries dropped, duplicate colors merged, and entries
     * ordered: non-opaque first (keeps tRNS short), then by descending frequency. Decoded pixels are unchanged.
     * @throws IllegalArgumentException when an index points outside [palette].
     */
    fun optimize(palette: IntArray, indices: ByteArray, n: Int): PreparedPalette {
        require(palette.isNotEmpty() && palette.size <= 256) { "Palette must have 1..256 entries" }
        val counts = IntArray(256)
        for (i in 0 until n) counts[indices[i].toInt() and 0xFF]++
        for (i in palette.size until 256) require(counts[i] == 0) { "Palette index $i out of range" }
        // Merge duplicate colors: old index -> canonical old index.
        val canonical = IntArray(palette.size) { it }
        val firstByColor = IntIntMap(palette.size)
        for (i in palette.indices) {
            if (counts[i] == 0) continue
            val first = firstByColor[palette[i]]
            if (first < 0) {
                firstByColor.put(palette[i], i)
            } else {
                canonical[i] = first
                counts[first] += counts[i]
                counts[i] = 0
            }
        }
        val used = (palette.indices).filter { counts[it] > 0 && canonical[it] == it }
        val order = used.sortedWith(
            compareBy<Int> { if (palette[it] ushr 24 == 255) 1 else 0 }
                .thenByDescending { counts[it] }
                .thenBy { palette[it] },
        )
        val remap = IntArray(palette.size)
        val newPalette = IntArray(order.size)
        for ((newIdx, oldIdx) in order.withIndex()) {
            newPalette[newIdx] = palette[oldIdx]
            remap[oldIdx] = newIdx
        }
        for (i in palette.indices) if (canonical[i] != i) remap[i] = remap[canonical[i]]
        val newIndices = ByteArray(n)
        for (i in 0 until n) newIndices[i] = remap[indices[i].toInt() and 0xFF].toByte()
        return PreparedPalette(newPalette, newIndices)
    }
}

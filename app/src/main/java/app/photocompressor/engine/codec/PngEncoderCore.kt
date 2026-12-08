package app.photocompressor.engine.codec

import java.util.zip.CRC32
import java.util.zip.Deflater

internal const val PNG_COLOR_GRAY = 0
internal const val PNG_COLOR_RGB = 2
internal const val PNG_COLOR_INDEXED = 3
internal const val PNG_COLOR_GRAY_ALPHA = 4
internal const val PNG_COLOR_RGBA = 6

/** Produces the unfiltered bytes of one PNG scanline (without the leading filter-type byte). */
internal abstract class RowPacker(val width: Int, val height: Int) {
    /** Number of bytes in one unfiltered scanline. */
    abstract val bytesPerRow: Int

    /** PNG filter stride ("bpp"): bytes per complete pixel, rounded up to at least 1. */
    abstract val filterBpp: Int

    /** Writes row [y] into [out][0, bytesPerRow). */
    abstract fun pack(y: Int, out: ByteArray)
}

/** 8-bit RGB or RGBA from ARGB ints. */
internal class TrueColorPacker(
    private val argb: IntArray,
    width: Int,
    height: Int,
    private val alpha: Boolean,
) : RowPacker(width, height) {
    override val filterBpp: Int = if (alpha) 4 else 3
    override val bytesPerRow: Int = width * filterBpp

    override fun pack(y: Int, out: ByteArray) {
        var p = y * width
        val end = p + width
        var o = 0
        if (alpha) {
            while (p < end) {
                val c = argb[p++]
                out[o] = (c shr 16).toByte()
                out[o + 1] = (c shr 8).toByte()
                out[o + 2] = c.toByte()
                out[o + 3] = (c ushr 24).toByte()
                o += 4
            }
        } else {
            while (p < end) {
                val c = argb[p++]
                out[o] = (c shr 16).toByte()
                out[o + 1] = (c shr 8).toByte()
                out[o + 2] = c.toByte()
                o += 3
            }
        }
    }
}

/**
 * Grayscale (bit depth 1/2/4/8) or 8-bit gray+alpha from ARGB ints whose R == G == B.
 * For sub-8-bit depths every gray value must be an exact multiple of 255 / (2^depth - 1).
 */
internal class GrayPacker(
    private val argb: IntArray,
    width: Int,
    height: Int,
    private val bitDepth: Int,
    private val alpha: Boolean,
) : RowPacker(width, height) {
    init {
        require(!alpha || bitDepth == 8)
    }

    private val divisor = 255 / ((1 shl bitDepth) - 1)
    override val filterBpp: Int = if (alpha) 2 else 1
    override val bytesPerRow: Int = if (alpha) width * 2 else (width * bitDepth + 7) / 8

    override fun pack(y: Int, out: ByteArray) {
        var p = y * width
        val end = p + width
        var o = 0
        when {
            alpha -> while (p < end) {
                val c = argb[p++]
                out[o] = c.toByte()
                out[o + 1] = (c ushr 24).toByte()
                o += 2
            }
            bitDepth == 8 -> while (p < end) out[o++] = argb[p++].toByte()
            else -> {
                var acc = 0
                var bits = 0
                while (p < end) {
                    acc = (acc shl bitDepth) or ((argb[p++] and 0xFF) / divisor)
                    bits += bitDepth
                    if (bits == 8) {
                        out[o++] = acc.toByte()
                        acc = 0
                        bits = 0
                    }
                }
                if (bits > 0) out[o] = (acc shl (8 - bits)).toByte()
            }
        }
    }
}

/** Palette indices (one unsigned byte per pixel) packed to 1/2/4/8 bits. */
internal class IndexPacker(
    private val indices: ByteArray,
    width: Int,
    height: Int,
    private val bitDepth: Int,
) : RowPacker(width, height) {
    override val filterBpp: Int = 1
    override val bytesPerRow: Int = (width * bitDepth + 7) / 8

    override fun pack(y: Int, out: ByteArray) {
        var p = y * width
        val end = p + width
        if (bitDepth == 8) {
            System.arraycopy(indices, p, out, 0, width)
            return
        }
        var o = 0
        var acc = 0
        var bits = 0
        while (p < end) {
            acc = (acc shl bitDepth) or (indices[p++].toInt() and 0xFF)
            bits += bitDepth
            if (bits == 8) {
                out[o++] = acc.toByte()
                acc = 0
                bits = 0
            }
        }
        if (bits > 0) out[o] = (acc shl (8 - bits)).toByte()
    }
}

internal enum class FilterMode { NONE, ADAPTIVE }

/** One (filter heuristic, zlib strategy) combination to try. */
internal class DeflateVariant(val filter: FilterMode, val strategy: Int)

internal object PngEncoderCore {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private const val IDAT_CHUNK_MAX = 64 * 1024

    /**
     * Filters all rows of [packer] and compresses them with every variant simultaneously (rows are packed and
     * filtered once, then fed to each Deflater), returning the smallest zlib stream.
     */
    fun compress(packer: RowPacker, variants: List<DeflateVariant>, level: Int): ByteArray {
        require(variants.isNotEmpty())
        val n = packer.bytesPerRow
        val bpp = packer.filterBpp
        val needAdaptive = variants.any { it.filter == FilterMode.ADAPTIVE }
        val needNone = variants.any { it.filter == FilterMode.NONE }
        var prev = ByteArray(n)
        var cur = ByteArray(n)
        val noneRow = ByteArray(n + 1)
        val filtered = if (needAdaptive) Array(5) { t -> ByteArray(n + 1).also { it[0] = t.toByte() } } else null
        val count = variants.size
        val deflaters = arrayOfNulls<Deflater>(count)
        val estimate = (packer.height.toLong() * (n + 1) / 8).coerceIn(1024, 1L shl 20).toInt()
        val sinks = Array(count) { ByteSink(estimate) }
        val buffer = ByteArray(64 * 1024)
        try {
            for (i in 0 until count) {
                deflaters[i] = Deflater(level.coerceIn(0, 9)).apply { setStrategy(variants[i].strategy) }
            }
            for (y in 0 until packer.height) {
                packer.pack(y, cur)
                if (needNone) System.arraycopy(cur, 0, noneRow, 1, n)
                val adaptiveRow = if (filtered != null) filtered[chooseFilter(cur, prev, n, bpp, filtered)] else null
                for (i in 0 until count) {
                    val row = if (variants[i].filter == FilterMode.ADAPTIVE) adaptiveRow!! else noneRow
                    val d = deflaters[i]!!
                    d.setInput(row, 0, n + 1)
                    while (!d.needsInput()) {
                        val len = d.deflate(buffer)
                        if (len > 0) sinks[i].write(buffer, 0, len)
                    }
                }
                val t = prev
                prev = cur
                cur = t
            }
            for (i in 0 until count) {
                val d = deflaters[i]!!
                d.finish()
                while (!d.finished()) {
                    val len = d.deflate(buffer)
                    if (len > 0) sinks[i].write(buffer, 0, len)
                }
            }
        } finally {
            deflaters.forEach { it?.end() }
        }
        var best = sinks[0]
        for (s in sinks) if (s.size < best.size) best = s
        return best.toByteArray()
    }

    /**
     * Computes all five PNG filters of [cur] into [out] (index = filter type, byte 0 already set) and returns
     * the type with the minimum sum of absolute signed byte values (libpng's MSAD heuristic).
     */
    private fun chooseFilter(cur: ByteArray, prev: ByteArray, n: Int, bpp: Int, out: Array<ByteArray>): Int {
        val f0 = out[0]
        val f1 = out[1]
        val f2 = out[2]
        val f3 = out[3]
        val f4 = out[4]
        var s0 = 0L
        var s1 = 0L
        var s2 = 0L
        var s3 = 0L
        var s4 = 0L
        for (i in 0 until n) {
            val x = cur[i].toInt() and 0xFF
            val b = prev[i].toInt() and 0xFF
            val a: Int
            val c: Int
            if (i >= bpp) {
                a = cur[i - bpp].toInt() and 0xFF
                c = prev[i - bpp].toInt() and 0xFF
            } else {
                a = 0
                c = 0
            }
            val v0 = x
            val v1 = (x - a) and 0xFF
            val v2 = (x - b) and 0xFF
            val v3 = (x - ((a + b) ushr 1)) and 0xFF
            val p = a + b - c
            val pa = if (p > a) p - a else a - p
            val pb = if (p > b) p - b else b - p
            val pc = if (p > c) p - c else c - p
            val pred = if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
            val v4 = (x - pred) and 0xFF
            f0[i + 1] = v0.toByte()
            f1[i + 1] = v1.toByte()
            f2[i + 1] = v2.toByte()
            f3[i + 1] = v3.toByte()
            f4[i + 1] = v4.toByte()
            s0 += if (v0 < 128) v0 else 256 - v0
            s1 += if (v1 < 128) v1 else 256 - v1
            s2 += if (v2 < 128) v2 else 256 - v2
            s3 += if (v3 < 128) v3 else 256 - v3
            s4 += if (v4 < 128) v4 else 256 - v4
        }
        var best = 0
        var bestSum = s0
        if (s1 < bestSum) { best = 1; bestSum = s1 }
        if (s2 < bestSum) { best = 2; bestSum = s2 }
        if (s3 < bestSum) { best = 3; bestSum = s3 }
        if (s4 < bestSum) { best = 4 }
        return best
    }

    /** Assembles a complete PNG file: signature, IHDR, optional PLTE/tRNS, IDAT chunks, IEND. */
    fun assemble(
        width: Int,
        height: Int,
        bitDepth: Int,
        colorType: Int,
        plte: ByteArray?,
        trns: ByteArray?,
        zlib: ByteArray,
    ): ByteArray {
        val sink = ByteSink(zlib.size + 128 + (plte?.size ?: 0) + (trns?.size ?: 0) + zlib.size / IDAT_CHUNK_MAX * 12)
        sink.write(SIGNATURE)
        val ihdr = ByteSink(13)
        ihdr.writeInt(width)
        ihdr.writeInt(height)
        ihdr.write(bitDepth)
        ihdr.write(colorType)
        ihdr.write(0) // compression: deflate
        ihdr.write(0) // filter method 0
        ihdr.write(0) // no interlace
        writeChunk(sink, "IHDR", ihdr.backingArray(), 0, ihdr.size)
        if (plte != null) writeChunk(sink, "PLTE", plte, 0, plte.size)
        if (trns != null && trns.isNotEmpty()) writeChunk(sink, "tRNS", trns, 0, trns.size)
        var off = 0
        do {
            val len = minOf(IDAT_CHUNK_MAX, zlib.size - off)
            writeChunk(sink, "IDAT", zlib, off, len)
            off += len
        } while (off < zlib.size)
        writeChunk(sink, "IEND", ByteArray(0), 0, 0)
        return sink.toByteArray()
    }

    private fun writeChunk(sink: ByteSink, type: String, data: ByteArray, off: Int, len: Int) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        sink.writeInt(len)
        sink.write(typeBytes)
        sink.write(data, off, len)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data, off, len)
        sink.writeInt(crc.value.toInt())
    }
}

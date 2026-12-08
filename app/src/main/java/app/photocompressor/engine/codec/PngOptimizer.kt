package app.photocompressor.engine.codec

import java.util.zip.Deflater

/**
 * Lossless PNG encoder that chooses the smallest representation for the given pixels.
 * Pure Kotlin/JVM (java.util.zip only). CONTRACT: keep signatures.
 *
 * Pixels are non-premultiplied ARGB ints (0xAARRGGBB), row-major, as from Bitmap.getPixels().
 */
object PngOptimizer {
    /** Images up to this many pixels always get the extra unfiltered candidate (cheap). */
    private const val SMALL_IMAGE_PIXELS = 1_000_000

    /**
     * Encodes losslessly. Must pick the best color type that represents the pixels EXACTLY:
     * grayscale (no alpha) / grayscale+alpha / truecolor / truecolor+alpha / indexed (<=256 unique ARGB
     * colors, with tRNS chunk if any alpha) with bit depth 1/2/4/8 for indexed & gray where exact.
     * Uses per-row adaptive filtering (try all 5 filters, pick minimum sum of absolute signed deltas;
     * for indexed/low bit-depth images use filter 0) and Deflater at [deflateLevel] (default 9).
     * May additionally try a second strategy (e.g. Deflater.FILTERED vs DEFAULT_STRATEGY) and keep the smaller.
     * Writes IHDR, optional PLTE/tRNS, IDAT (split into chunks <= 64 KiB is fine), IEND; correct CRCs.
     * Fully transparent pixels must keep their exact ARGB value (lossless) — do not normalise them.
     *
     * Besides gray/gray+alpha/RGB/RGBA and indexed, a single-color tRNS key (gray or RGB without an alpha
     * channel) is used when every non-opaque pixel is fully transparent with one identical ARGB value that no
     * opaque pixel shares. All candidates are exact; the smallest encoded file wins.
     */
    fun encode(argb: IntArray, width: Int, height: Int, deflateLevel: Int = 9): ByteArray {
        val n = checkedPixelCount(argb.size, width, height)
        val level = deflateLevel.coerceIn(0, 9)
        val stats = PixelStats.analyze(argb, n)

        var best: ByteArray? = null
        fun consider(png: ByteArray) {
            if (best == null || png.size < best!!.size) best = png
        }

        val base = baseRepresentation(argb, n, stats)
        val tryUnfiltered = stats.uniqueColors > 0 /* <= PixelStats.LIMIT: synthetic content */ || n <= SMALL_IMAGE_PIXELS
        consider(encodeBase(argb, width, height, base, tryUnfiltered, level))

        if (stats.uniqueColors in 1..256) {
            val paletteDepth = paletteBitDepth(stats.uniqueColors)
            val baseIsCompactGray = base.colorType == PNG_COLOR_GRAY && base.bitDepth <= paletteDepth
            if (!baseIsCompactGray) {
                val exact = PngPalette.exact(argb, n, 256)
                if (exact != null) {
                    val prepared = PngPalette.optimize(exact.palette, exact.indices, n)
                    consider(encodePrepared(prepared, width, height, level))
                }
            }
        }
        return best!!
    }

    /** Encodes an already-quantized palette image as indexed PNG (PLTE + tRNS when any palette alpha < 255). */
    fun encodeIndexed(image: QuantizedImage, deflateLevel: Int = 9): ByteArray {
        val n = checkedPixelCount(image.indices.size, image.width, image.height)
        val prepared = PngPalette.optimize(image.palette, image.indices, n)
        return encodePrepared(prepared, image.width, image.height, deflateLevel.coerceIn(0, 9))
    }

    private fun checkedPixelCount(available: Int, width: Int, height: Int): Int {
        require(width > 0 && height > 0) { "Invalid dimensions ${width}x$height" }
        val n = width.toLong() * height
        require(n <= Int.MAX_VALUE) { "Image too large" }
        require(available >= n) { "Pixel buffer too small: $available < $n" }
        return n.toInt()
    }

    /** Non-indexed representation chosen from the statistics. */
    private class BaseRep(val colorType: Int, val bitDepth: Int, val trns: ByteArray?)

    private fun baseRepresentation(argb: IntArray, n: Int, s: PixelStats): BaseRep {
        if (s.opaque) {
            return if (s.gray) BaseRep(PNG_COLOR_GRAY, s.grayBitDepth, null) else BaseRep(PNG_COLOR_RGB, 8, null)
        }
        if (s.binaryAlpha && s.uniformTransparent && keyIsUnambiguous(argb, n, s.transparentColor)) {
            val key = s.transparentColor
            return if (s.gray) {
                val sample = (key and 0xFF) / (255 / ((1 shl s.grayBitDepth) - 1))
                BaseRep(PNG_COLOR_GRAY, s.grayBitDepth, byteArrayOf((sample ushr 8).toByte(), sample.toByte()))
            } else {
                val r = (key shr 16) and 0xFF
                val g = (key shr 8) and 0xFF
                val b = key and 0xFF
                BaseRep(PNG_COLOR_RGB, 8, byteArrayOf(0, r.toByte(), 0, g.toByte(), 0, b.toByte()))
            }
        }
        return if (s.gray) BaseRep(PNG_COLOR_GRAY_ALPHA, 8, null) else BaseRep(PNG_COLOR_RGBA, 8, null)
    }

    /** True when no opaque pixel has the same RGB as the transparent key color. */
    private fun keyIsUnambiguous(argb: IntArray, n: Int, key: Int): Boolean {
        val rgb = key and 0xFFFFFF
        for (i in 0 until n) {
            val c = argb[i]
            if ((c ushr 24) == 255 && (c and 0xFFFFFF) == rgb) return false
        }
        return true
    }

    private fun encodeBase(argb: IntArray, width: Int, height: Int, rep: BaseRep, tryUnfiltered: Boolean, level: Int): ByteArray {
        val packer = when (rep.colorType) {
            PNG_COLOR_GRAY -> GrayPacker(argb, width, height, rep.bitDepth, alpha = false)
            PNG_COLOR_GRAY_ALPHA -> GrayPacker(argb, width, height, 8, alpha = true)
            PNG_COLOR_RGB -> TrueColorPacker(argb, width, height, alpha = false)
            else -> TrueColorPacker(argb, width, height, alpha = true)
        }
        val variants = if (rep.bitDepth < 8) {
            UNFILTERED_VARIANTS
        } else {
            buildList {
                add(DeflateVariant(FilterMode.ADAPTIVE, Deflater.DEFAULT_STRATEGY))
                add(DeflateVariant(FilterMode.ADAPTIVE, Deflater.FILTERED))
                if (tryUnfiltered) add(DeflateVariant(FilterMode.NONE, Deflater.DEFAULT_STRATEGY))
            }
        }
        val zlib = PngEncoderCore.compress(packer, variants, level)
        return PngEncoderCore.assemble(width, height, rep.bitDepth, rep.colorType, null, rep.trns, zlib)
    }

    private fun encodePrepared(p: PreparedPalette, width: Int, height: Int, level: Int): ByteArray {
        val depth = p.bitDepth
        val zlib = PngEncoderCore.compress(IndexPacker(p.indices, width, height, depth), UNFILTERED_VARIANTS, level)
        return PngEncoderCore.assemble(width, height, depth, PNG_COLOR_INDEXED, p.plte(), p.trns(), zlib)
    }

    private val UNFILTERED_VARIANTS = listOf(
        DeflateVariant(FilterMode.NONE, Deflater.DEFAULT_STRATEGY),
        DeflateVariant(FilterMode.NONE, Deflater.FILTERED),
    )
}

/** Single-pass pixel statistics that drive the color-type decision. */
internal class PixelStats private constructor(
    /** Every alpha is 255. */
    val opaque: Boolean,
    /** Every alpha is 0 or 255. */
    val binaryAlpha: Boolean,
    /** Every pixel (including transparent ones) has R == G == B. */
    val gray: Boolean,
    /** Smallest exact gray bit depth (meaningful only when [gray]). */
    val grayBitDepth: Int,
    /** All fully transparent pixels share one ARGB value (vacuously true if there are none). */
    val uniformTransparent: Boolean,
    /** ARGB of the first fully transparent pixel, if any. */
    val transparentColor: Int,
    /** Unique ARGB colors, or -1 when more than [LIMIT]. */
    val uniqueColors: Int,
) {
    companion object {
        const val LIMIT = 4096

        fun analyze(argb: IntArray, n: Int): PixelStats {
            var opaque = true
            var binaryAlpha = true
            var gray = true
            var ok1 = true
            var ok2 = true
            var ok4 = true
            var hasTransparent = false
            var uniformTransparent = true
            var transparentColor = 0
            val colors = IntIntMap(512)
            var overflow = false
            var last = 0
            var first = true
            for (i in 0 until n) {
                val c = argb[i]
                if (!first && c == last) continue
                first = false
                last = c
                val a = c ushr 24
                if (a != 255) {
                    opaque = false
                    if (a != 0) {
                        binaryAlpha = false
                    } else if (!hasTransparent) {
                        hasTransparent = true
                        transparentColor = c
                    } else if (c != transparentColor) {
                        uniformTransparent = false
                    }
                }
                if (gray) {
                    val b = c and 0xFF
                    if (((c shr 16) and 0xFF) != b || ((c shr 8) and 0xFF) != b) {
                        gray = false
                    } else if (ok4) {
                        if (b % 17 != 0) {
                            ok4 = false; ok2 = false; ok1 = false
                        } else if (ok2) {
                            if (b % 85 != 0) {
                                ok2 = false; ok1 = false
                            } else if (ok1 && b != 0 && b != 255) {
                                ok1 = false
                            }
                        }
                    }
                }
                if (!overflow && colors[c] < 0) {
                    if (colors.size >= LIMIT) overflow = true else colors.put(c, colors.size)
                }
            }
            val depth = when {
                ok1 -> 1
                ok2 -> 2
                ok4 -> 4
                else -> 8
            }
            return PixelStats(
                opaque, binaryAlpha, gray, depth, uniformTransparent, transparentColor,
                if (overflow) -1 else colors.size,
            )
        }
    }
}

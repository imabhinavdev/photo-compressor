package app.photocompressor.engine.codec

/**
 * Lossless PNG encoder that chooses the smallest representation for the given pixels.
 * Pure Kotlin/JVM (java.util.zip only). CONTRACT: keep signatures.
 *
 * Pixels are non-premultiplied ARGB ints (0xAARRGGBB), row-major, as from Bitmap.getPixels().
 */
object PngOptimizer {
    /**
     * Encodes losslessly. Must pick the best color type that represents the pixels EXACTLY:
     * grayscale (no alpha) / grayscale+alpha / truecolor / truecolor+alpha / indexed (<=256 unique ARGB
     * colors, with tRNS chunk if any alpha) with bit depth 1/2/4/8 for indexed & gray where exact.
     * Uses per-row adaptive filtering (try all 5 filters, pick minimum sum of absolute signed deltas;
     * for indexed/low bit-depth images use filter 0) and Deflater at [deflateLevel] (default 9).
     * May additionally try a second strategy (e.g. Deflater.FILTERED vs DEFAULT_STRATEGY) and keep the smaller.
     * Writes IHDR, optional PLTE/tRNS, IDAT (split into chunks <= 64 KiB is fine), IEND; correct CRCs.
     * Fully transparent pixels must keep their exact ARGB value (lossless) — do not normalise them.
     */
    fun encode(argb: IntArray, width: Int, height: Int, deflateLevel: Int = 9): ByteArray = TODO()

    /** Encodes an already-quantized palette image as indexed PNG (PLTE + tRNS when any palette alpha < 255). */
    fun encodeIndexed(image: QuantizedImage, deflateLevel: Int = 9): ByteArray = TODO()
}

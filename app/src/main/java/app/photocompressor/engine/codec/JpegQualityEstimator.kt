package app.photocompressor.engine.codec

/**
 * Estimates the IJG-equivalent quality (1..100) a JPEG was saved with, from its DQT tables.
 * Pure Kotlin/JVM. CONTRACT: keep signatures.
 */
object JpegQualityEstimator {
    /**
     * Parses markers from [header] (leading bytes of a JPEG, up to SOS) and compares the luminance
     * quantization table (table 0) against the standard IJG luminance table scaled by the IJG formula to find
     * the closest quality. Handles 8-bit and 16-bit precision tables and zig-zag order.
     * Returns null if not a JPEG or no DQT was found.
     */
    fun estimate(header: ByteArray): Int? = TODO()
}

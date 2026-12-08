package app.photocompressor.engine.codec

import app.photocompressor.model.ImageFormat

/**
 * Identifies an image container from its leading bytes (content-based, never by file extension).
 * Pure Kotlin/JVM: no android.* imports. CONTRACT: keep signatures.
 */
data class SniffResult(
    /** Recognised supported format, or null if unsupported/unknown. */
    val format: ImageFormat?,
    /** A short label for unsupported-but-recognised content: "GIF", "BMP", "TIFF", "AVIF", "PDF", "Unknown"... */
    val detectedLabel: String,
    /** True if the header proves the image is animated / multi-frame (APNG acTL, WebP ANIM flag, HEIF image sequence). */
    val isAnimated: Boolean,
    /** For WebP: true when the first image bitstream is VP8L (lossless); null otherwise. */
    val isLosslessWebp: Boolean?,
    /** For WebP: true when the VP8X header has the alpha flag or the stream is VP8L with alpha; null if unknown. */
    val webpHasAlpha: Boolean?,
)

object FormatSniffer {
    /** Recommended number of leading bytes to pass to [sniff]. */
    const val HEADER_BYTES: Int = 64 * 1024

    /**
     * Sniffs [header] (the first up-to [HEADER_BYTES] bytes of the file; may be shorter for small files).
     * Recognises JPEG (FF D8 FF), PNG (signature + scans chunks before IDAT for acTL), WebP (RIFF/WEBP with
     * VP8 / VP8L / VP8X; VP8X animation + alpha flags), HEIF/HEIC (ISO-BMFF 'ftyp' with brands heic, heix, heim,
     * heis, hevc, hevx, mif1, msf1, avif->unsupported "AVIF"; 'msf1'/'hevc'/'hevx' major brands = image sequence
     * -> isAnimated=true), GIF (unsupported, isAnimated=false unless multiple frames detectable — label "GIF").
     * Never throws: malformed input -> format=null, detectedLabel="Unknown".
     */
    fun sniff(header: ByteArray): SniffResult = TODO()
}

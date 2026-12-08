package app.photocompressor.engine.codec

import app.photocompressor.model.ImageFormat

/** Result of content-based container identification. */
data class SniffResult(
    val format: ImageFormat?,
    val detectedLabel: String,
    val isAnimated: Boolean,
    val isLosslessWebp: Boolean?,
    val webpHasAlpha: Boolean?,
)

/** Identifies an image container from its leading bytes. Pure Kotlin/JVM; never throws. */
object FormatSniffer {
    const val HEADER_BYTES: Int = 64 * 1024

    private val UNKNOWN = SniffResult(null, "Unknown", false, null, null)

    fun sniff(header: ByteArray): SniffResult = try {
        sniffInternal(header)
    } catch (_: Exception) {
        UNKNOWN
    }

    private fun sniffInternal(b: ByteArray): SniffResult {
        if (b.size < 4) return UNKNOWN
        fun u8(i: Int) = b[i].toInt() and 0xFF
        fun ascii(i: Int, n: Int) = if (i + n <= b.size) String(b, i, n, Charsets.ISO_8859_1) else ""
        fun be32(i: Int): Long = ((u8(i).toLong() shl 24) or (u8(i + 1).toLong() shl 16) or (u8(i + 2).toLong() shl 8) or u8(i + 3).toLong())

        if (u8(0) == 0xFF && u8(1) == 0xD8 && u8(2) == 0xFF) return SniffResult(ImageFormat.JPEG, "JPEG", false, null, null)

        if (b.size >= 8 && u8(0) == 0x89 && ascii(1, 3) == "PNG" && u8(4) == 0x0D && u8(5) == 0x0A) {
            var p = 8
            var animated = false
            while (p + 8 <= b.size) {
                val len = be32(p)
                val type = ascii(p + 4, 4)
                if (type == "acTL") { animated = true; break }
                if (type == "IDAT" || type == "IEND") break
                if (len < 0 || len > Int.MAX_VALUE - 12) break
                p += 12 + len.toInt()
            }
            return SniffResult(ImageFormat.PNG, "PNG", animated, null, null)
        }

        if (b.size >= 16 && ascii(0, 4) == "RIFF" && ascii(8, 4) == "WEBP") {
            return when (ascii(12, 4)) {
                "VP8 " -> SniffResult(ImageFormat.WEBP, "WebP", false, false, false)
                "VP8L" -> {
                    val alpha = if (b.size >= 25) ((u8(24) shr 4) and 1) == 1 else null
                    SniffResult(ImageFormat.WEBP, "WebP", false, true, alpha)
                }
                "VP8X" -> {
                    val flags = if (b.size > 20) u8(20) else 0
                    val animated = (flags and 0x02) != 0
                    val alpha = (flags and 0x10) != 0
                    var p = 12
                    var lossless: Boolean? = null
                    while (p + 8 <= b.size) {
                        val type = ascii(p, 4)
                        val len = (u8(p + 4) or (u8(p + 5) shl 8) or (u8(p + 6) shl 16) or (u8(p + 7) shl 24)).toLong() and 0xFFFFFFFFL
                        if (type == "VP8L") { lossless = true; break }
                        if (type == "VP8 ") { lossless = false; break }
                        if (len > Int.MAX_VALUE - 9) break
                        p += 8 + len.toInt() + (len.toInt() and 1)
                    }
                    SniffResult(ImageFormat.WEBP, "WebP", animated, lossless, alpha)
                }
                else -> SniffResult(null, "WebP (unknown)", false, null, null)
            }
        }

        if (b.size >= 12 && ascii(4, 4) == "ftyp") {
            val boxLen = be32(0).toInt().coerceIn(8, b.size)
            val major = ascii(8, 4)
            val brands = mutableListOf(major)
            var p = 16
            while (p + 4 <= boxLen) { brands += ascii(p, 4); p += 4 }
            val heif = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1")
            if (major == "avif" || major == "avis" || ("avif" in brands && "heic" !in brands)) {
                return SniffResult(null, "AVIF", major == "avis", null, null)
            }
            if (major in heif || brands.any { it in heif }) {
                val sequence = major == "msf1" || major == "hevc" || major == "hevx"
                return SniffResult(ImageFormat.HEIC, "HEIF", sequence, null, null)
            }
            return UNKNOWN
        }

        if (ascii(0, 4) == "GIF8") return SniffResult(null, "GIF", false, null, null)
        if (ascii(0, 2) == "BM") return SniffResult(null, "BMP", false, null, null)
        if (ascii(0, 4) == "II*\u0000" || ascii(0, 4) == "MM\u0000*") return SniffResult(null, "TIFF", false, null, null)
        if (ascii(0, 4) == "%PDF") return SniffResult(null, "PDF", false, null, null)
        return UNKNOWN
    }
}

package app.photocompressor.model

import kotlinx.serialization.Serializable

/**
 * Image formats the app can read and (device permitting) write.
 *
 * CONTRACT FILE: shared by every module. Do not change names or signatures.
 */
@Serializable
enum class ImageFormat(
    override val mimeType: String,
    override val extension: String,
    override val displayName: String,
) : MediaContainer {
    JPEG("image/jpeg", "jpg", "JPEG"),
    PNG("image/png", "png", "PNG"),
    WEBP("image/webp", "webp", "WebP"),
    HEIC("image/heic", "heic", "HEIC");

    /** True if this format can store an alpha channel. */
    val supportsAlpha: Boolean get() = this == PNG || this == WEBP

    /** True if ExifInterface can write metadata into this container. */
    val supportsExifWrite: Boolean get() = this == JPEG || this == PNG || this == WEBP

    companion object {
        /** Maps a MIME type (including image/heif, image/jpg, image/x-png) to a format, or null. */
        fun fromMimeType(mime: String?): ImageFormat? = when (mime?.lowercase()?.substringBefore(';')?.trim()) {
            "image/jpeg", "image/jpg", "image/pjpeg" -> JPEG
            "image/png", "image/x-png" -> PNG
            "image/webp" -> WEBP
            "image/heic", "image/heif", "image/heic-sequence", "image/heif-sequence" -> HEIC
            else -> null
        }

        /** MIME types offered to pickers / used when filtering folder contents. */
        val INPUT_MIME_TYPES: List<String> = listOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")
    }
}

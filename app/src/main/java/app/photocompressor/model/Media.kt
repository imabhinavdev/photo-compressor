package app.photocompressor.model

/**
 * A photo or video file format, as far as saving, naming and showing results are concerned.
 *
 * CONTRACT FILE: shared by every module. Do not change names or signatures.
 */
sealed interface MediaContainer {
    /** Enum constant name; stored in the job database. */
    val name: String
    val mimeType: String
    val extension: String
    val displayName: String

    companion object {
        fun fromMimeType(mime: String?): MediaContainer? = ImageFormat.fromMimeType(mime) ?: VideoFormat.fromMimeType(mime)

        /** Reads a stored [name]; names are unique across photo and video formats. */
        fun fromName(name: String?): MediaContainer? =
            ImageFormat.entries.firstOrNull { it.name == name } ?: VideoFormat.entries.firstOrNull { it.name == name }
    }
}

/** Video containers the app can read. Output is always [MP4]. */
enum class VideoFormat(
    override val mimeType: String,
    override val extension: String,
    override val displayName: String,
) : MediaContainer {
    MP4("video/mp4", "mp4", "MP4"),
    MOV("video/quicktime", "mov", "MOV"),
    THREE_GP("video/3gpp", "3gp", "3GP"),
    MKV("video/x-matroska", "mkv", "MKV"),
    WEBM("video/webm", "webm", "WebM"),
    TS("video/mp2ts", "ts", "MPEG-TS"),
    AVI("video/x-msvideo", "avi", "AVI");

    companion object {
        fun fromMimeType(mime: String?): VideoFormat? = when (mime?.lowercase()?.substringBefore(';')?.trim()) {
            "video/mp4", "video/x-m4v", "application/mp4" -> MP4
            "video/quicktime" -> MOV
            "video/3gpp", "video/3gpp2" -> THREE_GP
            "video/x-matroska", "video/matroska" -> MKV
            "video/webm" -> WEBM
            "video/mp2ts", "video/mp2t" -> TS
            "video/x-msvideo", "video/avi" -> AVI
            else -> null
        }

        /**
         * Identifies the container from the first bytes of a file. MOV and MP4 are told apart here because
         * providers often report both as video/mp4, and an MP4 must never be written into a .mov file.
         */
        fun sniff(header: ByteArray): VideoFormat? {
            fun ascii(from: Int, to: Int) = if (header.size >= to) String(header, from, to - from, Charsets.ISO_8859_1) else ""
            if (header.size >= 4 && header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
                header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
            ) {
                return if ("webm" in ascii(0, minOf(header.size, 64))) WEBM else MKV
            }
            return when (ascii(4, 8)) {
                "ftyp" -> {
                    val brand = ascii(8, 12)
                    when {
                        brand == "qt  " -> MOV
                        brand.startsWith("3g") -> THREE_GP
                        else -> MP4
                    }
                }
                // QuickTime files written without a file type box.
                "moov", "mdat", "wide", "free", "skip", "pnot" -> MOV
                else -> when {
                    ascii(0, 4) == "RIFF" && ascii(8, 12) == "AVI " -> AVI
                    header.size > 188 && header[0] == 0x47.toByte() && header[188] == 0x47.toByte() -> TS
                    else -> null
                }
            }
        }
    }
}

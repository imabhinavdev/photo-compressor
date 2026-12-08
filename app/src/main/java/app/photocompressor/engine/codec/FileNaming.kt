package app.photocompressor.engine.codec

/**
 * Output filename rules. Pure Kotlin/JVM. CONTRACT: keep signatures.
 */
object FileNaming {
    const val SUFFIX: String = "_compressed"

    /**
     * "IMG_1234.JPG" + "jpg" -> "IMG_1234_compressed.jpg". Strips any extension from [originalDisplayName]
     * (only the last ".xxx" if 1..5 chars), sanitises characters illegal in file names (/ \ : * ? " < > | and
     * control chars) to '_', trims, falls back to "image" when blank, and caps the base so the full name is
     * <= 120 chars.
     */
    fun compressedName(originalDisplayName: String, extension: String): String = TODO()

    /**
     * Returns [desired] if ![exists](desired); otherwise inserts " (1)", " (2)" ... before the extension
     * ("IMG_compressed (1).jpg") until ![exists]. Comparison semantics are delegated to [exists].
     */
    fun uniqueName(desired: String, exists: (String) -> Boolean): String = TODO()

    /** Replaces the extension: ("IMG_1.png", "jpg") -> "IMG_1.jpg". */
    fun withExtension(displayName: String, extension: String): String = TODO()
}

package app.photocompressor.engine.codec

/** Output filename rules. Pure Kotlin/JVM. */
object FileNaming {
    const val SUFFIX: String = "_compressed"
    private const val MAX_LEN = 120
    private val ILLEGAL = Regex("[/\\\\:*?\"<>|\\u0000-\\u001F]")

    /** "IMG_1234.JPG" + "jpg" -> "IMG_1234_compressed.jpg". */
    fun compressedName(originalDisplayName: String, extension: String): String {
        var base = stripExtension(originalDisplayName).replace(ILLEGAL, "_").trim()
        if (base.isBlank()) base = "image"
        val tail = "$SUFFIX.$extension"
        if (base.length + tail.length > MAX_LEN) base = base.take(MAX_LEN - tail.length).trimEnd()
        return base + tail
    }

    /** Returns [desired] or "name (n).ext" with the first n for which [exists] is false. */
    fun uniqueName(desired: String, exists: (String) -> Boolean): String {
        if (!exists(desired)) return desired
        val dot = extensionDot(desired)
        val base = if (dot >= 0) desired.substring(0, dot) else desired
        val ext = if (dot >= 0) desired.substring(dot) else ""
        var n = 1
        while (true) {
            val candidate = "$base ($n)$ext"
            if (!exists(candidate)) return candidate
            n++
        }
    }

    /** ("IMG_1.png", "jpg") -> "IMG_1.jpg". */
    fun withExtension(displayName: String, extension: String): String = "${stripExtension(displayName)}.$extension"

    private fun extensionDot(name: String): Int {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return -1
        val extLen = name.length - dot - 1
        return if (extLen in 1..5) dot else -1
    }

    private fun stripExtension(name: String): String {
        val dot = extensionDot(name)
        return if (dot >= 0) name.substring(0, dot) else name
    }
}

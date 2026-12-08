package app.photocompressor.storage

/** Plain-text (key=value per line) encoding of a replacement journal. Pure and JVM-testable. */
internal object ReplaceJournalFormat {
    private const val VERSION = "1"

    data class Record(
        val uri: String,
        val originalSize: Long,
        val originalSha: String,
        val newSize: Long,
        val newSha: String,
        val createdAtMillis: Long,
    )

    fun encode(r: Record): String = buildString {
        append("version=").append(VERSION).append('\n')
        append("uri=").append(r.uri.replace("\n", "")).append('\n')
        append("originalSize=").append(r.originalSize).append('\n')
        append("originalSha=").append(r.originalSha).append('\n')
        append("newSize=").append(r.newSize).append('\n')
        append("newSha=").append(r.newSha).append('\n')
        append("createdAt=").append(r.createdAtMillis).append('\n')
    }

    /** Parses [text]; returns null for anything incomplete, unknown-version or malformed. */
    fun decode(text: String): Record? {
        val map = text.lineSequence()
            .mapNotNull { line -> line.indexOf('=').takeIf { it > 0 }?.let { line.substring(0, it) to line.substring(it + 1) } }
            .toMap()
        if (map["version"] != VERSION) return null
        val sha = Regex("[0-9a-f]{64}")
        val originalSha = map["originalSha"]?.takeIf { sha.matches(it) } ?: return null
        val newSha = map["newSha"]?.takeIf { sha.matches(it) } ?: return null
        return Record(
            uri = map["uri"]?.takeIf { it.isNotBlank() } ?: return null,
            originalSize = map["originalSize"]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null,
            originalSha = originalSha,
            newSize = map["newSize"]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null,
            newSha = newSha,
            createdAtMillis = map["createdAt"]?.toLongOrNull() ?: return null,
        )
    }
}

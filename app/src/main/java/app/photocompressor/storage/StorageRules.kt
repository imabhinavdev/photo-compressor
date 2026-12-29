package app.photocompressor.storage

import app.photocompressor.model.ImageFormat
import app.photocompressor.model.SaveDestination
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Pure (JVM-testable) rules used by the storage implementations. Nothing here touches Android APIs, so every
 * input is a plain string/number.
 */
internal object StorageRules {

    /** MediaStore RELATIVE_PATH of the album, with the trailing slash MediaStore stores. */
    const val ALBUM_RELATIVE_PATH: String = "Pictures/" + SaveDestination.ALBUM_NAME + "/"

    /** Human-readable album location shown to users. */
    const val ALBUM_LOCATION_LABEL: String = "Pictures/" + SaveDestination.ALBUM_NAME

    const val VIDEO_ALBUM_RELATIVE_PATH: String = "Movies/" + SaveDestination.VIDEO_ALBUM_NAME + "/"
    const val VIDEO_ALBUM_LOCATION_LABEL: String = "Movies/" + SaveDestination.VIDEO_ALBUM_NAME

    /** Fixed safety margin kept free on every volume we write to. */
    const val SPACE_MARGIN_BYTES: Long = 32L * 1024 * 1024

    /** Size assumed for an image whose original size is unknown. */
    const val UNKNOWN_ORIGINAL_BYTES: Long = 20L * 1024 * 1024

    /** Folder enumeration page size. */
    const val ENUMERATION_BATCH_SIZE: Int = 200

    /** Extensions accepted when a provider reports a generic or missing MIME type. */
    val SUPPORTED_EXTENSIONS: Set<String> = setOf("jpg", "jpeg", "jpe", "png", "webp", "heic", "heif")

    private val GENERIC_MIME_TYPES = setOf("application/octet-stream", "image/*", "*/*", "")

    // ---------------------------------------------------------------------------------------------------------
    // Photo Picker detection
    // ---------------------------------------------------------------------------------------------------------

    /**
     * True if a content URI (given as authority + path segments) was produced by the system Photo Picker.
     * Covers `content://media/picker/...`, `content://media/picker_get_content/...` (and any other `picker*`
     * path under the MediaStore authority) plus the dedicated photopicker provider authorities, including the
     * Google Play services back-port.
     */
    fun isPickerUri(authority: String?, pathSegments: List<String>): Boolean {
        val auth = authority?.lowercase(Locale.ROOT) ?: return false
        if (auth.contains("photopicker")) return true
        if (auth == MEDIA_AUTHORITY) {
            val first = pathSegments.firstOrNull()?.lowercase(Locale.ROOT) ?: return false
            return first.startsWith("picker")
        }
        return false
    }

    /** MediaStore.AUTHORITY, duplicated so this object stays free of Android classes. */
    const val MEDIA_AUTHORITY: String = "media"

    // ---------------------------------------------------------------------------------------------------------
    // Folder enumeration eligibility
    // ---------------------------------------------------------------------------------------------------------

    /** Hidden entries (".nomedia", ".thumbnails", ".trashed-…", ".pending-…") are never enumerated. */
    fun isHidden(displayName: String?): Boolean = displayName.isNullOrEmpty() || displayName.startsWith(".")

    /** Lower-cased extension of [displayName] (text after the last '.'), or null. */
    fun extensionOf(displayName: String?): String? {
        if (displayName.isNullOrEmpty()) return null
        val dot = displayName.lastIndexOf('.')
        if (dot <= 0 || dot == displayName.length - 1) return null
        return displayName.substring(dot + 1).lowercase(Locale.ROOT)
    }

    /**
     * A folder file is eligible when its MIME type is one we accept as input, or when the provider reported a
     * generic image / unknown MIME but the name carries a supported extension. Content sniffing happens later
     * in the engine, so a mislabelled file is reported there rather than silently dropped here.
     */
    fun isEligibleImage(displayName: String?, mimeType: String?): Boolean {
        if (isHidden(displayName)) return false
        val mime = mimeType?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()
        if (mime != null && (mime in INPUT_MIMES || ImageFormat.fromMimeType(mime) != null)) return true
        val generic = mime == null || mime in GENERIC_MIME_TYPES || mime.startsWith("image/")
        return generic && extensionOf(displayName) in SUPPORTED_EXTENSIONS
    }

    private val INPUT_MIMES: Set<String> = ImageFormat.INPUT_MIME_TYPES.map { it.lowercase(Locale.ROOT) }.toSet()

    // ---------------------------------------------------------------------------------------------------------
    // Naming helpers
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Fallback display name from a URI's last path segment. Document ids such as `primary:DCIM/Camera/a.jpg`
     * or `image:1234` are reduced to the part after the last '/' or ':'. Blank → "image".
     */
    fun fallbackDisplayName(lastPathSegment: String?): String {
        val seg = lastPathSegment?.trim().orEmpty()
        val tail = seg.substringAfterLast('/').substringAfterLast(':').trim()
        return tail.ifEmpty { "image" }
    }

    /** Part of [name] before its extension, used as a LIKE prefix when looking for collisions. */
    fun baseName(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    /** Escape char used with [likePrefixPattern] (`... LIKE ? ESCAPE '\'`). */
    const val LIKE_ESCAPE: Char = '\\'

    /** SQL LIKE pattern matching every name that starts with [prefix] literally. */
    fun likePrefixPattern(prefix: String): String {
        val sb = StringBuilder(prefix.length + 2)
        for (c in prefix) {
            if (c == '%' || c == '_' || c == LIKE_ESCAPE) sb.append(LIKE_ESCAPE)
            sb.append(c)
        }
        return sb.append('%').toString()
    }

    /** Authority of the platform's local storage DocumentsProvider, whose document ids are "volume:path". */
    const val EXTERNAL_STORAGE_AUTHORITY: String = "com.android.externalstorage.documents"

    /**
     * Parent of a "volume:dir/sub/file" document id (ExternalStorageProvider convention), but only when that
     * parent lies inside the tree rooted at [treeDocumentId]; otherwise null.
     */
    fun parentDocumentIdByPath(documentId: String, treeDocumentId: String): String? {
        val colon = documentId.indexOf(':')
        if (colon < 0) return null
        val volume = documentId.substring(0, colon + 1)
        val path = documentId.substring(colon + 1).trimEnd('/')
        if (path.isEmpty()) return null
        val parent = if ('/' in path) volume + path.substringBeforeLast('/') else volume
        val inside = parent == treeDocumentId ||
            (treeDocumentId.endsWith(":") && parent.startsWith(treeDocumentId)) ||
            parent.startsWith(treeDocumentId.trimEnd('/') + "/")
        return if (inside) parent else null
    }

    /** Case-insensitive key used for collision checks (file systems on Android are case-insensitive). */
    fun nameKey(name: String): String = name.lowercase(Locale.ROOT)

    // ---------------------------------------------------------------------------------------------------------
    // Space math
    // ---------------------------------------------------------------------------------------------------------

    /** Bytes needed to process an image of [originalBytes]: 2 × original + margin (20 MiB assumed if unknown). */
    fun requiredBytes(originalBytes: Long): Long {
        val original = if (originalBytes > 0) originalBytes else UNKNOWN_ORIGINAL_BYTES
        val doubled = if (original > (Long.MAX_VALUE - SPACE_MARGIN_BYTES) / 2) Long.MAX_VALUE else original * 2
        return if (doubled == Long.MAX_VALUE) Long.MAX_VALUE else doubled + SPACE_MARGIN_BYTES
    }

    /**
     * Free bytes needed to compress a video: the work file plus its published copy, or, when [replacing], the work
     * file plus a full backup of the original.
     */
    fun requiredVideoBytes(originalBytes: Long, outputBytes: Long, replacing: Boolean): Long =
        outputBytes + (if (replacing) maxOf(originalBytes, outputBytes) else outputBytes) + SPACE_MARGIN_BYTES

    /** True if both volumes have at least [requiredBytes] for [originalBytes]. */
    fun hasRoom(originalBytes: Long, internalAvailable: Long, sharedAvailable: Long): Boolean {
        val needed = requiredBytes(originalBytes)
        return internalAvailable >= needed && sharedAvailable >= needed
    }

    /** True if a backup of [originalBytes] fits in [available] while keeping the margin free. */
    fun canStageBackup(originalBytes: Long, available: Long): Boolean {
        if (originalBytes < 0) return false
        return available - SPACE_MARGIN_BYTES >= originalBytes
    }

    /** Heuristic for "disk full" errors surfaced as IOExceptions by providers / the kernel. */
    fun looksLikeOutOfSpace(message: String?): Boolean {
        val m = message?.lowercase(Locale.ROOT) ?: return false
        return "enospc" in m || "no space left" in m || "not enough space" in m || "edquot" in m
    }

    // ---------------------------------------------------------------------------------------------------------
    // Dates
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Parses the UTC capture date Android reports for videos ("20240305T102030.000Z") into epoch millis. Null when
     * absent, malformed, or before 1980 (cameras without a clock write the 1904 container epoch).
     */
    fun parseVideoDate(value: String?): Long? {
        val m = Regex("""(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2}).*""").matchEntire(value?.trim().orEmpty()) ?: return null
        val (y, mo, d, h, mi, s) = m.destructured
        if (y.toInt() < 1980) return null
        return try {
            java.time.LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), s.toInt())
                .toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        } catch (_: java.time.DateTimeException) {
            null
        }
    }

    /**
     * Parses an EXIF date ("yyyy:MM:dd HH:mm:ss", local time unless [offset] like "+05:30" is given) into epoch
     * millis, or null when absent/invalid/all zeros.
     */
    fun parseExifDateTime(value: String?, offset: String? = null, subSecond: String? = null): Long? {
        val v = value?.trim() ?: return null
        if (v.length < 19 || v.startsWith("0000")) return null
        val fmt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
            isLenient = false
            timeZone = parseOffset(offset) ?: TimeZone.getDefault()
        }
        val base = try {
            fmt.parse(v.substring(0, 19))?.time
        } catch (_: ParseException) {
            null
        } ?: return null
        val millis = subSecond?.trim()?.takeWhile { it.isDigit() }?.take(3)?.padEnd(3, '0')?.toIntOrNull() ?: 0
        return base + millis
    }

    private fun parseOffset(offset: String?): TimeZone? {
        val o = offset?.trim() ?: return null
        if (!Regex("[+-]\\d{2}:\\d{2}").matches(o)) return null
        return TimeZone.getTimeZone("GMT$o")
    }
}

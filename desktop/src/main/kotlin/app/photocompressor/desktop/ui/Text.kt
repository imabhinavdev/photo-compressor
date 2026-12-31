package app.photocompressor.desktop.ui

import java.util.Locale
import kotlin.math.roundToInt

internal fun bytesText(b: Long): String = when {
    b >= 1L shl 30 -> String.format(Locale.getDefault(), "%.2f GB", b / 1073741824.0)
    b >= 1L shl 20 -> String.format(Locale.getDefault(), "%.1f MB", b / 1048576.0)
    b >= 1L shl 10 -> String.format(Locale.getDefault(), "%.0f KB", b / 1024.0)
    else -> "$b bytes"
}

/** "about 3 minutes" or "less than a minute". */
internal fun timeText(ms: Long): String {
    val minutes = (ms / 60_000.0).roundToInt()
    return when {
        minutes < 1 -> "less than a minute"
        minutes == 1 -> "about 1 minute"
        minutes < 90 -> "about $minutes minutes"
        else -> "about ${(minutes / 60.0).roundToInt()} hours"
    }
}

internal fun durationText(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** "3 photos", "1 video" or "4 files" for a mix. */
internal fun countText(photos: Int, videos: Int): String = when {
    videos == 0 -> if (photos == 1) "1 photo" else "$photos photos"
    photos == 0 -> if (videos == 1) "1 video" else "$videos videos"
    else -> "${photos + videos} files"
}

internal fun savedPercent(before: Long, after: Long): Int = if (before <= 0) 0 else ((before - after) * 100.0 / before).roundToInt()

package app.photocompressor.engine.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import app.photocompressor.engine.codec.Ssim
import app.photocompressor.model.Preset
import java.io.File
import kotlin.math.min

/** Perceptual acceptance thresholds and Smart resize sizes. One place to tune after benchmarking. */
internal data class SmartThresholds(val minTile: Double, val meanTile: Double, val floorQuality: Int) {
    companion object {
        /** Smart Auto: strict enough that compression artifacts stay invisible at normal viewing. */
        val SMART = SmartThresholds(0.95, 0.97, 55)

        /** Long side used by Smart Auto when "Reduce resolution" is on (first pass). */
        const val SMART_LONG_SIDE = 2560

        /** If the first Smart pass is still larger than this, a second pass at [SMART_FALLBACK_LONG_SIDE] runs. */
        const val SMART_SOFT_CAP_BYTES = 700L * 1024
        const val SMART_FALLBACK_LONG_SIDE = 1920

        fun forPreset(p: Preset) = when (p) {
            Preset.HIGH_QUALITY -> SmartThresholds(0.965, 0.98, 65)
            Preset.BALANCED -> SmartThresholds(0.92, 0.95, 40)
            Preset.MAXIMUM -> SmartThresholds(0.86, 0.90, 25)
        }

        fun longSideFor(p: Preset) = when (p) {
            Preset.HIGH_QUALITY -> 3072
            Preset.BALANCED -> 2048
            Preset.MAXIMUM -> 1600
        }
    }
}

internal data class QualityScore(val minTile: Double, val meanTile: Double) {
    fun passes(t: SmartThresholds) = minTile >= t.minTile && meanTile >= t.meanTile
}

/**
 * Compares a candidate file with the reference bitmap it was encoded from, using SSIM on representative
 * full-resolution tiles: the most detailed areas, a spread across the frame, and smooth areas (where banding and
 * blocking show). Only the tiles of the candidate are decoded (BitmapRegionDecoder), so memory stays small even for
 * very large photos.
 */
internal class QualityChecker(private val reference: Bitmap) {
    private val tiles: List<Rect> = pickTiles()
    private val refTilePixels: List<IntArray> = tiles.map { pixels(reference, it) }

    /** Returns null if the candidate can't be decoded (treated as failing). */
    fun score(candidate: File): QualityScore? {
        val decoder = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(candidate.absolutePath)
            } else {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(candidate.absolutePath, false)
            }
        } catch (_: Exception) {
            null
        } ?: return null
        try {
            if (decoder.width != reference.width || decoder.height != reference.height) return null
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val scores = tiles.mapIndexed { i, r ->
                val bmp = decoder.decodeRegion(r, opts) ?: return null
                try {
                    if (bmp.width != r.width() || bmp.height != r.height()) return null
                    Ssim.ssim(refTilePixels[i], pixels(bmp, Rect(0, 0, r.width(), r.height())), r.width(), r.height())
                } finally {
                    bmp.recycle()
                }
            }
            return QualityScore(scores.minOrNull() ?: 1.0, if (scores.isEmpty()) 1.0 else scores.average())
        } finally {
            decoder.recycle()
        }
    }

    private fun pixels(b: Bitmap, r: Rect): IntArray {
        val out = IntArray(r.width() * r.height())
        b.getPixels(out, 0, r.width(), r.left, r.top, r.width(), r.height())
        return out
    }

    private fun pickTiles(): List<Rect> {
        val size = 256
        val w = reference.width
        val h = reference.height
        if (w <= size && h <= size) return listOf(Rect(0, 0, w, h))
        val cells = ArrayList<Pair<Rect, Double>>()
        var y = 0
        while (y < h) {
            var x = 0
            val th = min(size, h - y)
            while (x < w) {
                val tw = min(size, w - x)
                if (tw >= 32 && th >= 32) cells += Rect(x, y, x + tw, y + th) to variance(x, y, tw, th)
                x += size
            }
            y += size
        }
        if (cells.isEmpty()) return listOf(Rect(0, 0, w, h))
        val chosen = LinkedHashSet<Rect>()
        val byDetail = cells.sortedByDescending { it.second }
        byDetail.take(6).forEach { chosen += it.first }
        // A spread of mid-detail tiles so one area doesn't dominate.
        val step = maxOf(1, cells.size / 4)
        cells.indices.step(step).take(4).forEach { chosen += cells[it].first }
        // Smooth but not flat areas: gradients show banding and blocking first.
        byDetail.filter { it.second > 4.0 }.takeLast(2).forEach { chosen += it.first }
        return chosen.toList()
    }

    /** Luma variance sampled on a 4-pixel grid. */
    private fun variance(x: Int, y: Int, tw: Int, th: Int): Double {
        val row = IntArray(tw)
        var sum = 0.0
        var sq = 0.0
        var n = 0
        var yy = y
        while (yy < y + th) {
            reference.getPixels(row, 0, tw, x, yy, tw, 1)
            var i = 0
            while (i < tw) {
                val c = row[i]
                val l = 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
                sum += l; sq += l * l; n++
                i += 4
            }
            yy += 4
        }
        if (n == 0) return 0.0
        val mean = sum / n
        return sq / n - mean * mean
    }
}

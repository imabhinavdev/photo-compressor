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
        /*
         * Scores are SSIM at viewing scale (see [QualityChecker]). Measured on real photos, quality-90 JPEG scores
         * ~0.99 min / ~0.995 mean, and differences only start to become visible below ~0.96 min.
         */

        /** Smart Auto: quality first. Artifacts must stay invisible even when zoomed in on the most detailed areas. */
        val SMART = SmartThresholds(0.975, 0.988, 70)

        /** Full-resolution SSIM a colour-reduced PNG must keep (Maximum preset only). */
        const val PNG_QUANTIZED_MIN_SSIM = 0.90

        /**
         * Long side used by Smart Auto when resizing is left on automatic. 1600 px fills a phone screen at native resolution
         * (a full-screen photo on a 1080p phone is shown at ~1080 x 1620), the same size WhatsApp's "HD" sends.
         */
        const val SMART_LONG_SIDE = 1600

        /** If the first Smart pass is still larger than this, a second pass at [SMART_FALLBACK_LONG_SIDE] runs. */
        const val SMART_SOFT_CAP_BYTES = 700L * 1024
        const val SMART_FALLBACK_LONG_SIDE = 1920

        fun forPreset(p: Preset) = when (p) {
            Preset.HIGH_QUALITY -> SmartThresholds(0.985, 0.993, 80)
            Preset.BALANCED -> SmartThresholds(0.97, 0.985, 60)
            Preset.MAXIMUM -> SmartThresholds(0.94, 0.97, 40)
        }

        fun longSideFor(p: Preset) = when (p) {
            Preset.HIGH_QUALITY -> 3072
            Preset.BALANCED -> 2048
            Preset.MAXIMUM -> 1280
        }
    }
}

internal data class QualityScore(val minTile: Double, val meanTile: Double) {
    fun passes(t: SmartThresholds) = minTile >= t.minTile && meanTile >= t.meanTile
}

/**
 * Compares a candidate file with the reference bitmap it was encoded from, using SSIM at viewing scale (each tile is
 * 2x2 box-averaged first, which is still closer than a phone screen shows a whole photo). Plain per-pixel SSIM counts
 * invisible grain and sensor noise in detailed areas as damage and rejects even quality-92 JPEGs. SSIM runs on representative
 * full-resolution tiles: the most detailed areas, a spread across the frame, and smooth areas (where banding and
 * blocking show). Only the tiles of the candidate are decoded (BitmapRegionDecoder), so memory stays small even for
 * very large photos.
 */
internal class QualityChecker(private val reference: Bitmap) {
    private val tiles: List<Rect> = pickTiles()
    private val refTiles: List<Tile> = tiles.map { Tile.of(pixels(reference, it), it.width(), it.height()) }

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
                    val ref = refTiles[i]
                    val cand = Tile.of(pixels(bmp, Rect(0, 0, r.width(), r.height())), r.width(), r.height())
                    Ssim.ssim(ref.pixels, cand.pixels, ref.width, ref.height)
                } finally {
                    bmp.recycle()
                }
            }
            return QualityScore(scores.minOrNull() ?: 1.0, if (scores.isEmpty()) 1.0 else scores.average())
        } finally {
            decoder.recycle()
        }
    }

    /** Tile pixels at viewing scale: 2x2 box-averaged ARGB, or as-is when the tile is too small to halve. */
    private class Tile(val pixels: IntArray, val width: Int, val height: Int) {
        companion object {
            fun of(p: IntArray, w: Int, h: Int): Tile {
                if (w < 32 || h < 32) return Tile(p, w, h)
                val ow = w / 2
                val oh = h / 2
                val out = IntArray(ow * oh)
                for (y in 0 until oh) {
                    val r0 = 2 * y * w
                    val r1 = r0 + w
                    for (x in 0 until ow) {
                        val a = p[r0 + 2 * x]; val b = p[r0 + 2 * x + 1]; val c = p[r1 + 2 * x]; val d = p[r1 + 2 * x + 1]
                        var argb = 0
                        for (shift in intArrayOf(24, 16, 8, 0)) {
                            val sum = ((a ushr shift) and 0xFF) + ((b ushr shift) and 0xFF) + ((c ushr shift) and 0xFF) + ((d ushr shift) and 0xFF)
                            argb = argb or (((sum + 2) / 4) shl shift)
                        }
                        out[y * ow + x] = argb
                    }
                }
                return Tile(out, ow, oh)
            }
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

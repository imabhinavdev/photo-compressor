package app.photocompressor.desktop.engine

import app.photocompressor.engine.codec.Ssim
import app.photocompressor.model.Preset
import kotlin.math.min

/** How similar a result must look, and how large it may be. Values match the Android app. */
internal data class Thresholds(val minTile: Double, val meanTile: Double, val floorQuality: Int, val longSide: Int) {
    companion object {
        /** Recommended settings (Smart Auto in the Android app). */
        val SMART = Thresholds(0.975, 0.988, 70, 1600)

        fun of(preset: Preset?) = when (preset) {
            null -> SMART
            Preset.HIGH_QUALITY -> Thresholds(0.985, 0.993, 80, 3072)
            Preset.BALANCED -> Thresholds(0.97, 0.985, 60, 2048)
            Preset.MAXIMUM -> Thresholds(0.94, 0.97, 40, 1280)
        }
    }
}

/**
 * Compares a result with the picture it was made from: SSIM at viewing scale (2x2 averaged) on tiles from the most
 * detailed areas, a spread over the frame, and smooth areas where banding shows first.
 */
internal class QualityChecker(private val reference: Pixels) {
    private class Tile(val x: Int, val y: Int, val w: Int, val h: Int)

    private val tiles = pickTiles()
    private val refTiles = tiles.map { halved(reference, it) }

    fun passes(candidate: Pixels, t: Thresholds): Boolean {
        if (candidate.width != reference.width || candidate.height != reference.height) return false
        val scores = tiles.mapIndexed { i, tile ->
            val (a, w, h) = refTiles[i]
            Ssim.ssim(a, halved(candidate, tile).first, w, h)
        }
        return scores.min() >= t.minTile && scores.average() >= t.meanTile
    }

    private fun halved(p: Pixels, t: Tile): Triple<IntArray, Int, Int> {
        if (t.w < 32 || t.h < 32) {
            val out = IntArray(t.w * t.h) { p.argb[(t.y + it / t.w) * p.width + t.x + it % t.w] }
            return Triple(out, t.w, t.h)
        }
        val w = t.w / 2
        val h = t.h / 2
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = (t.y + 2 * y) * p.width + t.x + 2 * x
            val a = p.argb[i]; val b = p.argb[i + 1]; val c = p.argb[i + p.width]; val d = p.argb[i + p.width + 1]
            var v = 0
            for (s in 0..24 step 8) {
                val sum = ((a ushr s) and 0xFF) + ((b ushr s) and 0xFF) + ((c ushr s) and 0xFF) + ((d ushr s) and 0xFF)
                v = v or (((sum + 2) / 4) shl s)
            }
            out[y * w + x] = v
        }
        return Triple(out, w, h)
    }

    private fun pickTiles(): List<Tile> {
        val size = 256
        val w = reference.width
        val h = reference.height
        val whole = listOf(Tile(0, 0, w, h))
        if (w <= size && h <= size) return whole
        val cells = buildList {
            for (y in 0 until h step size) for (x in 0 until w step size) {
                val tile = Tile(x, y, min(size, w - x), min(size, h - y))
                if (tile.w >= 32 && tile.h >= 32) add(tile to variance(tile))
            }
        }
        if (cells.isEmpty()) return whole
        val byDetail = cells.sortedByDescending { it.second }
        val spread = cells.indices.step(maxOf(1, cells.size / 4)).take(4).map { cells[it] }
        return (byDetail.take(6) + spread + byDetail.filter { it.second > 4.0 }.takeLast(2)).map { it.first }.distinct()
    }

    /** Brightness variance, sampled every 4 pixels. */
    private fun variance(t: Tile): Double {
        var sum = 0.0
        var squares = 0.0
        var n = 0
        for (y in t.y until t.y + t.h step 4) for (x in t.x until t.x + t.w step 4) {
            val c = reference.argb[y * reference.width + x]
            val l = 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
            sum += l; squares += l * l; n++
        }
        val mean = sum / n
        return squares / n - mean * mean
    }
}

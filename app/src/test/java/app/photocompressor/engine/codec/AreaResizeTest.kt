package app.photocompressor.engine.codec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AreaResizeTest {

    private fun run(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int): IntArray {
        val out = IntArray(dw * dh)
        AreaResize.resize(
            sw, sh, dw, dh,
            readRow = { y, row -> src.copyInto(row, 0, y * sw, y * sw + sw) },
            writeRow = { y, row -> row.copyInto(out, y * dw, 0, dw) },
        )
        return out
    }

    @Test
    fun weightsCoverEachOutputExactly() {
        for ((s, d) in listOf(3089 to 1600, 7000 to 2000, 10 to 3, 5 to 5)) {
            val ax = AreaResize.axis(s, d)
            ax.weights.forEach { assertEquals(1.0, it.sum().toDouble(), 1e-4) }
        }
    }

    @Test
    fun halvingAveragesTwoByTwoBlocks() {
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        // Checkerboard: bilinear sampling would pick pure black or white; area averaging gives mid-grey.
        val src = IntArray(16) { i -> if ((i % 4 + i / 4) % 2 == 0) black else white }
        val out = run(src, 4, 4, 2, 2)
        out.forEach { c ->
            assertEquals(0xFF, c ushr 24)
            assertTrue(((c shr 16) and 0xFF) in 127..128)
        }
    }

    @Test
    fun transparentPixelsDoNotDarkenColour() {
        val red = 0xFFFF0000.toInt()
        val clear = 0x00000000
        val out = run(intArrayOf(red, clear), 2, 1, 1, 1)
        assertEquals(0xFF, (out[0] shr 16) and 0xFF)
        assertTrue((out[0] ushr 24) in 127..128)
    }
}

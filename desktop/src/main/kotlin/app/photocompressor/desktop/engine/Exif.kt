package app.photocompressor.desktop.engine

/** Carries camera details from one JPEG to another. */
object Exif {
    private val HEADER = byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0)
    private const val ORIENTATION = 0x0112

    /** The Exif block of [jpeg] with its orientation set to "upright" (the pixels already are), or null. */
    fun read(jpeg: ByteArray): ByteArray? {
        fun u16(i: Int) = ((jpeg[i].toInt() and 0xFF) shl 8) or (jpeg[i + 1].toInt() and 0xFF)
        if (jpeg.size < 4 || u16(0) != 0xFFD8) return null
        var p = 2
        while (p + 4 <= jpeg.size) {
            val marker = u16(p)
            if (marker ushr 8 != 0xFF || marker == 0xFFDA) return null
            val length = u16(p + 2)
            if (length < 2 || p + 2 + length > jpeg.size) return null
            val start = p + 4
            if (marker == 0xFFE1 && length >= 16 && HEADER.indices.all { jpeg[start + it] == HEADER[it] }) {
                return jpeg.copyOfRange(start, p + 2 + length).also(::makeUpright)
            }
            p += 2 + length
        }
        return null
    }

    /** [jpeg] with [exif] as its first block. */
    fun write(jpeg: ByteArray, exif: ByteArray): ByteArray {
        val length = exif.size + 2
        return jpeg.copyOfRange(0, 2) +
            byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length ushr 8).toByte(), length.toByte()) +
            exif + jpeg.copyOfRange(2, jpeg.size)
    }

    private fun makeUpright(exif: ByteArray) {
        val tiff = HEADER.size
        val little = exif[tiff] == 'I'.code.toByte()
        fun u8(i: Int) = exif[i].toInt() and 0xFF
        fun u16(i: Int) = if (little) u8(i) or (u8(i + 1) shl 8) else (u8(i) shl 8) or u8(i + 1)
        fun u32(i: Int) = if (little) u16(i) or (u16(i + 2) shl 16) else (u16(i) shl 16) or u16(i + 2)
        val ifd = tiff + u32(tiff + 4)
        if (ifd < tiff || ifd + 2 > exif.size) return
        for (n in 0 until u16(ifd)) {
            val entry = ifd + 2 + n * 12
            if (entry + 12 > exif.size) return
            if (u16(entry) == ORIENTATION) {
                exif[entry + 8] = if (little) 1 else 0
                exif[entry + 9] = if (little) 0 else 1
            }
        }
    }
}

package app.photocompressor.desktop

import app.photocompressor.desktop.engine.Exif
import app.photocompressor.desktop.engine.Heic
import app.photocompressor.desktop.engine.Tools
import app.photocompressor.desktop.engine.PhotoEngine
import app.photocompressor.desktop.engine.PhotoOptions
import app.photocompressor.desktop.engine.PhotoSize
import app.photocompressor.desktop.engine.Pixels
import app.photocompressor.desktop.engine.Result
import app.photocompressor.desktop.engine.runProgram
import app.photocompressor.model.ImageFormat
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoEngineTest {
    private val dir = Media.dir()
    private fun compress(file: File, options: PhotoOptions = PhotoOptions()) = runBlocking { PhotoEngine().compress(file, options, Media.dir()) }

    /** An Exif block holding only an orientation. */
    private fun exif(orientation: Int) = "Exif".toByteArray() + byteArrayOf(0, 0) + "MM".toByteArray() +
        byteArrayOf(0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0, 0, 0, 0, 0)

    private fun isRed(p: Pixels, x: Int, y: Int) = p.argb[y * p.width + x].let { ((it shr 16) and 0xFF) > 150 && ((it shr 8) and 0xFF) < 90 }

    @Test fun jpegGetsSmallerAndIsScaledDown() {
        val file = Media.jpeg(File(dir, "a.jpg"))
        val r = assertIs<Result.Compressed>(compress(file))
        assertEquals(1600 to 1067, r.width to r.height)
        assertTrue(r.file.length() < file.length() / 2)
    }

    @Test fun originalSizeIsKeptWhenAsked() {
        val r = assertIs<Result.Compressed>(compress(Media.jpeg(File(dir, "a.jpg"), quality = 100), PhotoOptions(size = PhotoSize.ORIGINAL)))
        assertEquals(3000 to 2000, r.width to r.height)
    }

    @Test fun rotatedPhotoComesOutUprightAndKeepsItsDetailsOnRequest() {
        // Stored sideways: "turn 90° clockwise to show".
        val file = File(dir, "r.jpg").apply { writeBytes(Exif.write(Media.jpeg(File(dir, "s.jpg")).readBytes(), exif(6))) }
        val r = assertIs<Result.Compressed>(compress(file, PhotoOptions(keepDetails = true)))
        assertEquals(1067 to 1600, r.width to r.height)
        val out = r.file.readBytes()
        val p = Pixels.decode(out)
        assertEquals(1067, p.width)
        assertTrue(isRed(p, 900, 300) && !isRed(p, 200, 300) && !isRed(p, 900, 1300))
        assertEquals(1, assertNotNull(Exif.read(out))[25].toInt())
        val stripped = assertIs<Result.Compressed>(compress(file))
        assertNull(Exif.read(stripped.file.readBytes()))
    }

    @Test fun heicFromAPhoneIsReadUpright() = runBlocking {
        // Made on a Mac from a photo stored sideways, 1200 x 800.
        val heic = File(dir, "phone.heic").apply { writeBytes(checkNotNull(PhotoEngineTest::class.java.getResource("/turned.heic")).readBytes()) }
        val p = Pixels.decode(Heic.ffmpeg(heic, File(dir, "phone.png")).readBytes())
        assertEquals(800 to 1200, p.width to p.height)
        assertTrue(isRed(p, 700, 200) && !isRed(p, 100, 200))
        val r = compress(heic, PhotoOptions(format = ImageFormat.JPEG, size = PhotoSize.PX_1280))
        assertTrue(r is Result.Compressed || r is Result.Skipped, r.toString())
    }

    @Test fun heicStaysHeicAndCanBecomeJpeg() = runBlocking {
        assumeTrue(Tools.isMac)
        val heic = File(dir, "h.heic")
        val jpg = Media.jpeg(File(dir, "h.jpg"))
        runProgram(listOf("/usr/bin/sips", "-s", "format", "heic", "-s", "formatOptions", "95", jpg.path, "--out", heic.path))
        val r = assertIs<Result.Compressed>(compress(heic))
        assertEquals(ImageFormat.HEIC, r.format)
        assertTrue(r.file.length() < heic.length())
        assertEquals(ImageFormat.JPEG, assertIs<Result.Compressed>(compress(heic, PhotoOptions(format = ImageFormat.JPEG))).format)
    }

    @Test fun transparencyIsNeverLost() {
        val png = File(dir, "t.png").apply { writeBytes(Media.picture(2400, 1600, alpha = true).encode(EncodedImageFormat.PNG, 100)) }
        val r = assertIs<Result.Compressed>(compress(png, PhotoOptions(format = ImageFormat.WEBP)))
        val p = Pixels.decode(r.file.readBytes())
        assertTrue((p.argb[p.width - 5] ushr 24) in 0x78..0x88)
        assertIs<Result.Skipped>(compress(png, PhotoOptions(format = ImageFormat.JPEG)))
    }

    @Test fun smallAndBrokenFilesAreLeftAlone() {
        val small = File(dir, "s.jpg").apply { writeBytes(Media.picture(800, 600).encode(EncodedImageFormat.JPEG, 40)) }
        assertIs<Result.Skipped>(compress(small))
        assertIs<Result.Failed>(compress(File(dir, "x.jpg").apply { writeText("not a photo") }))
        val cut = Media.jpeg(File(dir, "c.jpg")).readBytes()
        assertIs<Result.Failed>(compress(File(dir, "c2.jpg").apply { writeBytes(cut.copyOf(300)) }))
        assertIs<Result.Failed>(compress(File(dir, "gone.jpg")))
    }
}

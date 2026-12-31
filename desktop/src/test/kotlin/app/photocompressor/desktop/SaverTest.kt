package app.photocompressor.desktop

import app.photocompressor.desktop.engine.Result
import app.photocompressor.desktop.engine.SourceInfo
import app.photocompressor.model.ImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SaverTest {
    private val dir = Media.dir()
    private val trash = Media.dir()
    private val source = File(dir, "IMG 1.JPEG").apply { writeText("original"); setLastModified(1_600_000_000_000) }
    private val working = Saver { it.renameTo(File(trash, it.name)) }

    private fun result(format: ImageFormat = ImageFormat.JPEG, keep: String? = null) = Result.Compressed(
        SourceInfo(ImageFormat.JPEG, 8, 1, 1), File(Media.dir(), "output").apply { writeText("new") }, format, 1, 1, emptyList(), keep,
    )

    @Test fun copiesNeverOverwriteAndKeepTheDate() {
        val first = working.save(source, result(), null, false)
        val second = working.save(source, result(), null, false)
        assertEquals(listOf("IMG 1_compressed.jpg", "IMG 1_compressed (1).jpg"), listOf(first.file.name, second.file.name))
        assertEquals(1_600_000_000_000, first.file.lastModified())
        assertEquals("original", source.readText())
        assertEquals(3, dir.list()!!.size)
    }

    @Test fun copiesGoToTheChosenFolder() {
        val folder = File(dir, "small/ones")
        assertEquals(folder, working.save(source, result(), folder, false).file.parentFile)
    }

    @Test fun replacingMovesTheOriginalToTheTrash() {
        val saved = working.save(source, result(), null, true)
        assertTrue(saved.replaced)
        assertEquals("new", source.readText())
        assertEquals("original", File(trash, source.name).readText())
    }

    @Test fun convertedReplacementGetsTheNewExtension() {
        assertEquals("IMG 1.webp", working.save(source, result(ImageFormat.WEBP), null, true).file.name)
        assertFalse(source.exists())
    }

    @Test fun originalStaysWhenItCantBeReplaced() {
        val blocked = Saver { false }.save(source, result(), null, true)
        assertFalse(blocked.replaced)
        assertEquals("original", source.readText())
        assertFalse(working.save(source, result(keep = "Extra tracks."), null, true).replaced)
        assertEquals("original", source.readText())
        assertTrue(dir.list()!!.none { it.endsWith(".part") })
    }
}

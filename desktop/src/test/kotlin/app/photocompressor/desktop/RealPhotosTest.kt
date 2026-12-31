package app.photocompressor.desktop

import app.photocompressor.desktop.engine.PhotoEngine
import app.photocompressor.desktop.engine.PhotoOptions
import app.photocompressor.desktop.engine.PhotoSize
import app.photocompressor.desktop.engine.Result
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test

/** Prints what happens to the photos in the folder named by PHOTOS_DIR. Skipped without one. */
class RealPhotosTest {
    @Test fun report() = runBlocking {
        val dir = System.getenv("PHOTOS_DIR")?.let(::File)
        assumeTrue(dir != null)
        for (file in dir!!.listFiles()!!.filter { it.extension in setOf("jpg", "png", "heic", "webp") }.sorted().take(12)) {
            for (size in listOf(PhotoSize.AUTOMATIC, PhotoSize.ORIGINAL)) {
                val start = System.nanoTime()
                val r = PhotoEngine().compress(file, PhotoOptions(size = size), Media.dir())
                val text = if (r is Result.Compressed) "${file.length() / 1024} KB -> ${r.file.length() / 1024} KB, ${r.width}x${r.height}" else r.toString().take(90)
                println("${file.name} $size: $text, ${(System.nanoTime() - start) / 1_000_000} ms")
            }
        }
    }
}

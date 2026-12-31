package app.photocompressor.desktop

import app.photocompressor.desktop.engine.Encoders
import app.photocompressor.desktop.engine.Pixels
import app.photocompressor.desktop.engine.Tools
import app.photocompressor.desktop.engine.runProgram
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.math.sin
import kotlin.random.Random

/** Test files made on the spot. */
object Media {
    fun dir(): File = Files.createTempDirectory("pc-test").toFile().apply { deleteOnExit() }

    /** Soft shapes with some grain; the top left quarter is red so turns can be checked. */
    fun picture(w: Int, h: Int, alpha: Boolean = false): Pixels {
        val random = Random(1)
        return Pixels(IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val grain = random.nextInt(-2, 3)
            fun c(v: Double) = (v + grain).toInt().coerceIn(0, 255)
            val a = if (alpha && x > w / 2) 0x80 else 0xFF
            if (x < w / 2 && y < h / 2) (a shl 24) or (c(200.0) shl 16) or (c(30.0) shl 8) or c(30.0)
            else (a shl 24) or (c(90 + 60 * sin(x / 90.0)) shl 16) or (c(120 + 60 * sin(y / 70.0)) shl 8) or c(140 + 50 * sin((x + y) / 110.0))
        }, w, h)
    }

    fun jpeg(file: File, w: Int = 3000, h: Int = 2000, quality: Int = 95): File =
        file.apply { writeBytes(picture(w, h).encode(EncodedImageFormat.JPEG, quality)) }

    suspend fun video(file: File, seconds: Int = 4, size: String = "1280x720", rate: String = "12M", extra: List<String> = emptyList(), filter: String = "format=yuv420p", grain: Int = 10, encoder: List<String>? = null): File {
        val run = runProgram(
            listOf(
                Tools.ffmpeg, "-v", "error", "-y",
                "-filter_complex", "testsrc2=s=$size:r=30:d=$seconds,noise=alls=$grain:allf=t,$filter[v];sine=d=$seconds[a]", "-map", "[v]", "-map", "[a]", "-c:a", "aac", "-b:v", rate,
            ) + (encoder ?: checkNotNull(Encoders.h264())) + extra + file.path,
        )
        check(run.exitCode == 0) { run.errors }
        return file
    }
}

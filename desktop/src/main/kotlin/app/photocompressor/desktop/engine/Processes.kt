package app.photocompressor.desktop.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import java.io.File

class ProcessOutput(val exitCode: Int, val stdout: ByteArray, val errors: String)

/** Runs a program to the end. Cancelling the coroutine stops the program. [onLine] gets each line it prints. */
suspend fun runProgram(command: List<String>, onLine: ((String) -> Unit)? = null): ProcessOutput = coroutineScope {
    val process = ProcessBuilder(command).start()
    try {
        process.outputStream.close()
        val errors = async(Dispatchers.IO) { process.errorStream.bufferedReader().use { it.readText() } }
        val out = async(Dispatchers.IO) {
            if (onLine == null) {
                process.inputStream.use { it.readBytes() }
            } else {
                process.inputStream.bufferedReader().useLines { lines -> lines.forEach(onLine) }
                ByteArray(0)
            }
        }
        val code = runInterruptible(Dispatchers.IO) { process.waitFor() }
        ProcessOutput(code, out.await(), errors.await())
    } finally {
        // Closes the pipes too, so the readers above can't keep a cancelled job waiting.
        if (process.isAlive) process.destroyForcibly().waitFor()
    }
}

object Tools {
    val isMac: Boolean = System.getProperty("os.name").startsWith("Mac")
    val isWindows: Boolean = System.getProperty("os.name").startsWith("Windows")

    /** What this system calls the place for deleted files. */
    val trash: String = if (isWindows) "Recycle Bin" else "Trash"

    val ffmpeg: String by lazy { bundled("ffmpeg") }
    val ffprobe: String by lazy { bundled("ffprobe") }

    /** The copy inside the app. */
    private fun bundled(name: String): String {
        val dir = System.getProperty("compose.application.resources.dir")
        val file = File(dir ?: "resources", if (isWindows) "$name.exe" else name)
        check(file.isFile) { "$name is missing from the app" }
        if (!file.canExecute()) file.setExecutable(true)
        return file.path
    }
}

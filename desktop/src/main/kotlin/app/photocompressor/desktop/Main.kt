package app.photocompressor.desktop

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import app.photocompressor.desktop.engine.PhotoEngine
import app.photocompressor.desktop.engine.PhotoOptions
import app.photocompressor.desktop.engine.Result
import app.photocompressor.desktop.engine.Tools
import app.photocompressor.desktop.engine.VideoEngine
import app.photocompressor.desktop.ui.AppTheme
import app.photocompressor.desktop.ui.MainScreen
import app.photocompressor.model.VideoSettings
import kotlinx.coroutines.runBlocking
import java.awt.Dimension
import java.io.File
import java.nio.file.Files
import javax.swing.UIManager
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--check") exitProcess(if (check(args.drop(1).map(::File))) 0 else 1)
    // Makes the folder window look like the rest of Windows.
    if (Tools.isWindows) runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    show(args)
}

/** Compresses [files] without a window. The installers are tested with this, bundled programs included. */
private fun check(files: List<File>): Boolean = runBlocking {
    val work = Files.createTempDirectory("photo-compressor-check").toFile()
    try {
        files.isNotEmpty() && MediaFiles.find(files).files.map { media ->
            val dir = File(work, media.file.name).apply { mkdirs() }
            val result = if (media.isVideo) VideoEngine().compress(media.file, VideoSettings(), dir) {} else PhotoEngine().compress(media.file, PhotoOptions(), dir)
            println("${media.file.name}: $result")
            result is Result.Compressed && Saver().save(media.file, result, null, false).file.length() > 0
        }.all { it }
    } finally {
        work.deleteRecursively()
    }
}

private fun show(args: Array<String>) = application {
    val scope = rememberCoroutineScope()
    val state = remember {
        AppState(scope, SettingsStore.default()).apply {
            val files = args.map(::File).filter { it.exists() }
            if (files.isNotEmpty()) add(files)
        }
    }
    Window(
        onCloseRequest = { state.cancel(); exitApplication() },
        title = "Photo Compressor",
        state = remember { WindowState(size = DpSize(860.dp, 720.dp)) },
    ) {
        window.minimumSize = Dimension(620, 520)
        AppTheme { MainScreen(state, window) }
    }
}

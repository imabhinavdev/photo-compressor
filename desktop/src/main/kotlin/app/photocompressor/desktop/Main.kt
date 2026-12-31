package app.photocompressor.desktop

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import app.photocompressor.desktop.engine.Tools
import app.photocompressor.desktop.ui.AppTheme
import app.photocompressor.desktop.ui.MainScreen
import java.awt.Dimension
import java.io.File
import javax.swing.UIManager

fun main(args: Array<String>) {
    // Makes the folder window look like the rest of Windows.
    if (Tools.isWindows) runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    show(args)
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

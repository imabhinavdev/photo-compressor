package app.photocompressor.desktop.ui

import app.photocompressor.desktop.engine.Tools
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser

/** The system's own file windows. */
internal object Dialogs {
    fun chooseFiles(owner: Frame): List<File> = FileDialog(owner, "Choose photos and videos", FileDialog.LOAD).run {
        isMultipleMode = true
        isVisible = true
        files.toList()
    }

    fun chooseFolder(owner: Frame): File? {
        if (!Tools.isMac) {
            return JFileChooser().run {
                dialogTitle = "Choose a folder"
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                if (showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) selectedFile else null
            }
        }
        System.setProperty("apple.awt.fileDialogForDirectories", "true")
        try {
            return FileDialog(owner, "Choose a folder", FileDialog.LOAD).run {
                isVisible = true
                files.firstOrNull()
            }
        } finally {
            System.setProperty("apple.awt.fileDialogForDirectories", "false")
        }
    }

    fun show(file: File) {
        runCatching {
            if (Tools.isWindows) {
                ProcessBuilder("explorer.exe", "/select,", file.path).start()
                return
            }
            val desktop = Desktop.getDesktop()
            if (desktop.isSupported(Desktop.Action.BROWSE_FILE_DIR)) desktop.browseFileDirectory(file) else desktop.open(file.parentFile)
        }
    }
}

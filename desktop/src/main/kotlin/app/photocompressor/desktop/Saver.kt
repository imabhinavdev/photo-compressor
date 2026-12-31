package app.photocompressor.desktop

import app.photocompressor.desktop.engine.Result
import app.photocompressor.desktop.engine.Tools
import app.photocompressor.engine.codec.FileNaming
import java.awt.Desktop
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

data class Saved(val file: File, val replaced: Boolean, val note: String? = null)

/** Puts finished results where the user wants them. Nothing is ever overwritten. */
class Saver(private val moveToTrash: (File) -> Boolean = ::trash) {
    /** Saves next to the original, in [folder] if given, or in place of the original with [replace]. */
    @Synchronized
    fun save(source: File, result: Result.Compressed, folder: File?, replace: Boolean): Saved {
        if (replace && result.keepOriginalReason == null) {
            replace(source, result)?.let { return it }
            return copy(source, result, null, "The original couldn't be moved to the ${Tools.trash}, so a copy was saved instead.")
        }
        return copy(source, result, folder.takeUnless { replace }, if (replace) result.keepOriginalReason else null)
    }

    private fun copy(source: File, result: Result.Compressed, folder: File?, note: String?): Saved {
        val dir = folder ?: source.absoluteFile.parentFile
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("No folder")
        val staged = stage(source, result, dir)
        try {
            val name = FileNaming.uniqueName(FileNaming.compressedName(source.name, result.format.extension)) { File(dir, it).exists() }
            val target = File(dir, name)
            Files.move(staged.toPath(), target.toPath(), ATOMIC_MOVE)
            return Saved(target, replaced = false, note)
        } finally {
            staged.delete()
        }
    }

    /** The new file is complete on the same disk before the original goes to the Trash. */
    private fun replace(source: File, result: Result.Compressed): Saved? {
        val dir = source.absoluteFile.parentFile
        val staged = stage(source, result, dir)
        try {
            val sameType = source.extension.lowercase() in extensionsOf(result.format.extension)
            val wanted = if (sameType) source.name else FileNaming.withExtension(source.name, result.format.extension)
            if (!moveToTrash(source)) return null
            val target = File(dir, FileNaming.uniqueName(wanted) { File(dir, it).exists() })
            Files.move(staged.toPath(), target.toPath(), ATOMIC_MOVE)
            return Saved(target, replaced = true)
        } finally {
            staged.delete()
        }
    }

    private fun stage(source: File, result: Result.Compressed, dir: File): File {
        val staged = File.createTempFile(".photo-compressor-", ".part", dir)
        try {
            result.file.copyTo(staged, overwrite = true)
            if (staged.length() != result.file.length()) throw IOException("Incomplete copy")
            // Private by default for temporary files; use the original's permissions instead.
            runCatching { Files.setPosixFilePermissions(staged.toPath(), Files.getPosixFilePermissions(source.toPath())) }
            staged.setLastModified(source.lastModified())
            return staged
        } catch (e: IOException) {
            staged.delete()
            throw e
        }
    }

    private fun extensionsOf(extension: String) = when (extension) {
        "jpg" -> setOf("jpg", "jpeg")
        "heic" -> setOf("heic", "heif")
        "mp4" -> setOf("mp4", "m4v")
        else -> setOf(extension)
    }

    private companion object {
        fun trash(file: File): Boolean = try {
            Desktop.isDesktopSupported() && Desktop.getDesktop().moveToTrash(file) && !file.exists()
        } catch (_: Exception) {
            false
        }
    }
}

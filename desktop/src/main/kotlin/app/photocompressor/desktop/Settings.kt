package app.photocompressor.desktop

import app.photocompressor.desktop.engine.PhotoOptions
import app.photocompressor.model.VideoSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class AppSettings(
    val photo: PhotoOptions = PhotoOptions(),
    val video: VideoSettings = VideoSettings(),
    /** Null: next to the originals. */
    val folder: String? = null,
)

/** Remembers the settings between starts. Replacing originals is never remembered. */
class SettingsStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): AppSettings = runCatching { json.decodeFromString<AppSettings>(file.readText()) }.getOrDefault(AppSettings())

    fun save(settings: AppSettings) {
        runCatching {
            file.parentFile.mkdirs()
            file.writeText(json.encodeToString(AppSettings.serializer(), settings))
        }
    }

    companion object {
        fun default(): SettingsStore {
            val home = System.getProperty("user.home")
            val os = System.getProperty("os.name")
            val base = when {
                os.startsWith("Mac") -> "$home/Library/Application Support"
                os.startsWith("Windows") -> System.getenv("APPDATA") ?: "$home/AppData/Roaming"
                else -> System.getenv("XDG_CONFIG_HOME") ?: "$home/.config"
            }
            return SettingsStore(File(base, "Photo Compressor/settings.json"))
        }
    }
}

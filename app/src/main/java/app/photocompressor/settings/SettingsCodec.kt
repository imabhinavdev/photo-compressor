package app.photocompressor.settings

import app.photocompressor.model.JobSettings
import app.photocompressor.model.SaveMode
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Pure (JVM-testable) encoding rules for persisted preferences.
 *
 * Replacement of originals is never a stored default, so [SaveMode.COPY] is forced both when writing and when
 * reading (an older or tampered file can therefore never turn replacement on).
 */
internal object SettingsCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeDefaults(settings: JobSettings): String =
        json.encodeToString(JobSettings.serializer(), settings.withCopyMode())

    /** Missing, corrupt or incompatible JSON yields the built-in defaults. */
    fun decodeDefaults(raw: String?): JobSettings {
        if (raw.isNullOrBlank()) return JobSettings()
        val decoded = try {
            json.decodeFromString(JobSettings.serializer(), raw)
        } catch (_: SerializationException) {
            JobSettings()
        } catch (_: IllegalArgumentException) {
            JobSettings()
        }
        return decoded.withCopyMode()
    }

    /** Unknown / missing values fall back to [ThemeMode.SYSTEM]. */
    fun decodeTheme(raw: String?): ThemeMode =
        ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM

    fun JobSettings.withCopyMode(): JobSettings =
        if (save.mode == SaveMode.COPY) this else copy(save = save.copy(mode = SaveMode.COPY))
}

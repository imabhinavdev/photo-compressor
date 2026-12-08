package app.photocompressor.settings

import android.content.Context
import app.photocompressor.model.JobSettings
import kotlinx.coroutines.flow.Flow

/* CONTRACT FILE. Do not change names or signatures. */

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Defaults applied to new jobs. save.mode is always SaveMode.COPY (replacement is never a stored default). */
    val defaultSettings: JobSettings = JobSettings(),
)

interface SettingsRepository {
    val preferences: Flow<AppPreferences>
    suspend fun setThemeMode(mode: ThemeMode)

    /** Stores defaults; implementations force save.mode = COPY before persisting. */
    suspend fun setDefaultSettings(settings: JobSettings)
}

/** DataStore-backed implementation (JSON-encoded JobSettings). CONTRACT: keep name/constructor. */
class DataStoreSettingsRepository(private val context: Context) : SettingsRepository {
    override val preferences: Flow<AppPreferences> get() = TODO()
    override suspend fun setThemeMode(mode: ThemeMode): Unit = TODO()
    override suspend fun setDefaultSettings(settings: JobSettings): Unit = TODO()
}

package app.photocompressor.settings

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

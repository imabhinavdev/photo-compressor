package app.photocompressor.settings

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.photocompressor.model.JobSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** DataStore-backed implementation (JSON-encoded JobSettings). CONTRACT: keep name/constructor. */
class DataStoreSettingsRepository(private val context: Context) : SettingsRepository {

    private val store: DataStore<Preferences> get() = context.applicationContext.settingsDataStore

    override val preferences: Flow<AppPreferences>
        get() = store.data
            .catch { error ->
                // A damaged preferences file must never stop the app: fall back to defaults.
                if (error is IOException) {
                    Log.w(TAG, "Could not read settings; using defaults", error)
                    emit(emptyPreferences())
                } else {
                    throw error
                }
            }
            .map { prefs ->
                AppPreferences(
                    themeMode = SettingsCodec.decodeTheme(prefs[KEY_THEME]),
                    defaultSettings = SettingsCodec.decodeDefaults(prefs[KEY_DEFAULTS]),
                )
            }
            .distinctUntilChanged()

    override suspend fun setThemeMode(mode: ThemeMode) {
        store.edit { it[KEY_THEME] = mode.name }
    }

    override suspend fun setDefaultSettings(settings: JobSettings) {
        val encoded = SettingsCodec.encodeDefaults(settings)
        store.edit { it[KEY_DEFAULTS] = encoded }
    }

    private companion object {
        const val TAG = "SettingsRepository"
        val KEY_THEME = stringPreferencesKey("theme_mode")
        val KEY_DEFAULTS = stringPreferencesKey("default_job_settings")
    }
}

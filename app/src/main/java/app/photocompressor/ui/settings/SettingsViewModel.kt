package app.photocompressor.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.photocompressor.PhotoCompressorApp
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.model.CompressionMode
import app.photocompressor.model.JobSettings
import app.photocompressor.model.ManualObjective
import app.photocompressor.model.Preset
import app.photocompressor.settings.AppPreferences
import app.photocompressor.settings.SettingsRepository
import app.photocompressor.settings.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The single "preferred mode" choice offered in settings. */
enum class PreferredMode {
    SMART, HIGH_QUALITY, BALANCED, MAXIMUM, MANUAL;

    companion object {
        fun of(mode: CompressionMode): PreferredMode = when (mode) {
            CompressionMode.SmartAuto -> SMART
            is CompressionMode.Manual -> MANUAL
            is CompressionMode.PresetMode -> when (mode.preset) {
                Preset.HIGH_QUALITY -> HIGH_QUALITY
                Preset.BALANCED -> BALANCED
                Preset.MAXIMUM -> MAXIMUM
            }
        }
    }
}

class SettingsViewModel(
    private val repository: SettingsRepository,
    private val capabilities: CodecCapabilities,
) : ViewModel() {

    /** Null until the stored preferences have been read (avoids flashing defaults). */
    val preferences: StateFlow<AppPreferences?> = repository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val heic = MutableStateFlow<Boolean?>(null)

    /** Null while probing the device's HEIC encoder. */
    val canEncodeHeic: StateFlow<Boolean?> = heic.asStateFlow()

    /** Serializes read-modify-write updates so quick successive changes are never lost. */
    private val writeLock = Mutex()

    init {
        viewModelScope.launch {
            heic.value = withContext(Dispatchers.Default) {
                try {
                    capabilities.canEncodeHeic
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "HEIC capability probe failed", e)
                    false
                }
            }
        }
    }

    fun setTheme(mode: ThemeMode) {
        viewModelScope.launch { persist { repository.setThemeMode(mode) } }
    }

    fun setPreferredMode(mode: PreferredMode) = updateDefaults { current ->
        val newMode = when (mode) {
            PreferredMode.SMART -> CompressionMode.SmartAuto
            PreferredMode.HIGH_QUALITY -> CompressionMode.PresetMode(Preset.HIGH_QUALITY)
            PreferredMode.BALANCED -> CompressionMode.PresetMode(Preset.BALANCED)
            PreferredMode.MAXIMUM -> CompressionMode.PresetMode(Preset.MAXIMUM)
            // Keep an existing manual objective; otherwise start from a quality objective.
            PreferredMode.MANUAL -> current.compression.mode as? CompressionMode.Manual
                ?: CompressionMode.Manual(ManualObjective.Quality(DEFAULT_MANUAL_QUALITY))
        }
        current.copy(compression = current.compression.copy(mode = newMode))
    }

    fun setManualQuality(percent: Int) = updateDefaults { current ->
        current.copy(
            compression = current.compression.copy(
                mode = CompressionMode.Manual(ManualObjective.Quality(percent.coerceIn(1, 100))),
            ),
        )
    }

    fun updateDefaults(transform: (JobSettings) -> JobSettings) {
        viewModelScope.launch {
            persist {
                writeLock.withLock {
                    val current = repository.preferences.first().defaultSettings
                    repository.setDefaultSettings(transform(current))
                }
            }
        }
    }

    private suspend fun persist(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Settings are a convenience; a failed write keeps the previous value, which the UI keeps showing.
            Log.w(TAG, "Could not save settings", e)
        }
    }

    companion object {
        private const val TAG = "SettingsViewModel"
        const val DEFAULT_MANUAL_QUALITY = 80

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val graph = PhotoCompressorApp.graph(checkNotNull(this[APPLICATION_KEY]))
                SettingsViewModel(graph.settings, graph.capabilities)
            }
        }
    }
}

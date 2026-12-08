package app.photocompressor.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.photocompressor.R
import app.photocompressor.model.CompressionMode
import app.photocompressor.model.JobSettings
import app.photocompressor.model.ManualObjective
import app.photocompressor.settings.AppPreferences
import app.photocompressor.settings.ThemeMode
import app.photocompressor.ui.components.DestinationOptions
import app.photocompressor.ui.components.Fmt
import app.photocompressor.ui.components.InfoNote
import app.photocompressor.ui.components.MetadataOptions
import app.photocompressor.ui.components.NoteTone
import app.photocompressor.ui.components.OptionsLogic
import app.photocompressor.ui.components.OutputFormatOptions
import app.photocompressor.ui.components.RadioGroup
import app.photocompressor.ui.components.RadioOptionRow
import app.photocompressor.ui.components.SectionCard
import kotlin.math.roundToInt

/** CONTRACT (owned by the app-shell UI module): defaults, theme, about & privacy. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val canEncodeHeic by viewModel.canEncodeHeic.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.shell_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.shell_back))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        val current = prefs
        if (current == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            SettingsContent(
                prefs = current,
                canEncodeHeic = canEncodeHeic,
                viewModel = viewModel,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
private fun SettingsContent(
    prefs: AppPreferences,
    canEncodeHeic: Boolean?,
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
) {
    val defaults = prefs.defaultSettings
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.shell_settings_defaults_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PreferredModeCard(defaults, viewModel)

            SectionCard(title = stringResource(R.string.shell_format_title)) {
                OutputFormatOptions(
                    choice = defaults.compression.outputFormat,
                    onChoiceChange = { choice ->
                        viewModel.updateDefaults { it.copy(compression = it.compression.copy(outputFormat = choice)) }
                    },
                    canEncodeHeic = canEncodeHeic,
                )
            }

            SectionCard(
                title = stringResource(R.string.shell_settings_destination_title),
                subtitle = stringResource(R.string.shell_settings_destination_subtitle),
            ) {
                DestinationOptions(
                    destination = defaults.save.destination,
                    onDestinationChange = { destination ->
                        viewModel.updateDefaults { it.copy(save = it.save.copy(destination = destination)) }
                    },
                )
            }

            SectionCard(title = stringResource(R.string.shell_metadata_title)) {
                MetadataOptions(
                    policy = defaults.compression.metadata,
                    onPolicyChange = { policy ->
                        viewModel.updateDefaults { it.copy(compression = it.compression.copy(metadata = policy)) }
                    },
                )
            }

            ThemeCard(prefs.themeMode, viewModel::setTheme)
            AboutCard()
            SectionCard(title = stringResource(R.string.shell_privacy_title)) {
                Text(stringResource(R.string.shell_privacy_body), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun PreferredModeCard(defaults: JobSettings, viewModel: SettingsViewModel) {
    val mode = defaults.compression.mode
    val selected = PreferredMode.of(mode)
    SectionCard(title = stringResource(R.string.shell_settings_mode_title)) {
        RadioGroup {
            PreferredMode.entries.forEach { entry ->
                val (title, description) = preferredModeText(entry)
                RadioOptionRow(
                    title = title,
                    description = description,
                    selected = selected == entry,
                    onClick = { viewModel.setPreferredMode(entry) },
                )
            }
        }
        if (selected == PreferredMode.MAXIMUM) {
            InfoNote(stringResource(R.string.shell_preset_max_warning), tone = NoteTone.WARNING)
        }
        if (mode is CompressionMode.Manual) {
            when (val objective = mode.objective) {
                is ManualObjective.Quality -> ManualQualitySlider(objective.percent, viewModel::setManualQuality)
                is ManualObjective.TargetSize -> Text(
                    stringResource(R.string.shell_settings_manual_target, Fmt.bytes(objective.maxBytes)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                is ManualObjective.Reduction -> Text(
                    stringResource(R.string.shell_settings_manual_reduction, objective.percent),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** Slider with local state while dragging; the value is persisted once the drag ends. */
@Composable
private fun ManualQualitySlider(percent: Int, onCommit: (Int) -> Unit) {
    var dragging by remember(percent) { mutableFloatStateOf(percent.toFloat()) }
    val value = dragging.roundToInt().coerceIn(1, 100)
    val label = stringResource(R.string.shell_quality_value, value)
    Text(label, style = MaterialTheme.typography.titleSmall)
    Slider(
        value = dragging,
        onValueChange = { dragging = it },
        onValueChangeFinished = { onCommit(dragging.roundToInt().coerceIn(1, 100)) },
        valueRange = 1f..100f,
        steps = 98,
        modifier = Modifier.semantics { contentDescription = label },
    )
    if (value < OptionsLogic.LOW_QUALITY_THRESHOLD) {
        InfoNote(stringResource(R.string.shell_quality_caption_low), tone = NoteTone.WARNING)
    }
}

@Composable
private fun preferredModeText(mode: PreferredMode): Pair<String, String> = when (mode) {
    PreferredMode.SMART -> stringResource(R.string.shell_mode_smart) to stringResource(R.string.shell_mode_smart_explain)
    PreferredMode.HIGH_QUALITY -> stringResource(R.string.shell_preset_high) to stringResource(R.string.shell_preset_high_desc)
    PreferredMode.BALANCED -> stringResource(R.string.shell_preset_balanced) to stringResource(R.string.shell_preset_balanced_desc)
    PreferredMode.MAXIMUM -> stringResource(R.string.shell_preset_max) to stringResource(R.string.shell_preset_max_desc)
    PreferredMode.MANUAL -> stringResource(R.string.shell_mode_manual) to stringResource(R.string.shell_settings_manual_desc)
}

@Composable
private fun ThemeCard(theme: ThemeMode, onThemeChange: (ThemeMode) -> Unit) {
    SectionCard(title = stringResource(R.string.shell_theme_title)) {
        RadioGroup {
            RadioOptionRow(
                title = stringResource(R.string.shell_theme_system),
                selected = theme == ThemeMode.SYSTEM,
                onClick = { onThemeChange(ThemeMode.SYSTEM) },
            )
            RadioOptionRow(
                title = stringResource(R.string.shell_theme_light),
                selected = theme == ThemeMode.LIGHT,
                onClick = { onThemeChange(ThemeMode.LIGHT) },
            )
            RadioOptionRow(
                title = stringResource(R.string.shell_theme_dark),
                selected = theme == ThemeMode.DARK,
                onClick = { onThemeChange(ThemeMode.DARK) },
            )
        }
    }
}

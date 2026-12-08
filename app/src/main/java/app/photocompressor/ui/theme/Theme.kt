package app.photocompressor.ui.theme

import androidx.compose.runtime.Composable
import app.photocompressor.settings.ThemeMode

/** CONTRACT: owned by the app-shell UI module. Material 3 theme honouring [themeMode] (dynamic color on 31+). */
@Composable
fun PhotoCompressorTheme(themeMode: ThemeMode, content: @Composable () -> Unit): Unit = TODO()

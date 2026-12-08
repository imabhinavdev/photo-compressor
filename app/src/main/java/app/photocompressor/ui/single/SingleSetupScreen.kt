package app.photocompressor.ui.single

import androidx.compose.runtime.Composable

/**
 * CONTRACT (owned by the setup/job UI module): pick one photo (Photo Picker, "Browse files" fallback), show
 * thumbnail, name, size, dimensions, format; options panel (Smart Auto default); Start -> createAndStart(SINGLE).
 */
@Composable
fun SingleSetupScreen(onBack: () -> Unit, onJobStarted: (Long) -> Unit): Unit = TODO()

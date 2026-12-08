package app.photocompressor.ui.home

import androidx.compose.runtime.Composable

/** CONTRACT (owned by the app-shell UI module). */
@Composable
fun HomeScreen(
    onCompressPhoto: () -> Unit,
    onCompressMultiple: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenJob: (Long) -> Unit,
): Unit = TODO()

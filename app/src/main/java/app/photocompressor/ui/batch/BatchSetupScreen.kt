package app.photocompressor.ui.batch

import androidx.compose.runtime.Composable

/**
 * CONTRACT (owned by the setup/job UI module): build a batch from repeated Photo Picker selections, "Browse
 * files" (OpenMultipleDocuments) and folders (OpenDocumentTree); count + total size; remove/clear/add more;
 * options panel; Start -> createAndStart(BATCH).
 */
@Composable
fun BatchSetupScreen(onBack: () -> Unit, onJobStarted: (Long) -> Unit): Unit = TODO()

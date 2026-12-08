package app.photocompressor.ui.job

import androidx.compose.runtime.Composable
import app.photocompressor.model.JobKind

/**
 * CONTRACT (owned by the setup/job UI module): progress while active; single result or batch summary when done;
 * interrupted/paused state with Resume; cancel; retry; before/after comparison; open/share; pending deletions.
 */
@Composable
fun JobScreen(jobId: Long, onBack: () -> Unit, onCompressAnother: (JobKind) -> Unit): Unit = TODO()

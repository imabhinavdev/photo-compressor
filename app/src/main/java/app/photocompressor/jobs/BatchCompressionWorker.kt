package app.photocompressor.jobs

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Long-running foreground worker that processes one job's items sequentially. CONTRACT: keep name/constructor. */
class BatchCompressionWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = TODO()

    companion object {
        const val KEY_JOB_ID = "job_id"
    }
}

package app.photocompressor

import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * CONTRACT (owned by the app-shell UI module): edge-to-edge Compose host with navigation routes
 * home, single, batch, settings, job/{jobId}. Handles EXTRA_JOB_ID from notification intents in onCreate and
 * onNewIntent (launchMode singleTop) by navigating to job/{jobId}. Calls jobRepository.reconcile() at start.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TODO()
    }
}

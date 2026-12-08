package app.photocompressor

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.rememberNavController
import app.photocompressor.jobs.EXTRA_JOB_ID
import app.photocompressor.settings.ThemeMode
import app.photocompressor.ui.AppNavHost
import app.photocompressor.ui.navigateToJob
import app.photocompressor.ui.theme.PhotoCompressorTheme
import app.photocompressor.ui.theme.isDarkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * CONTRACT (owned by the app-shell UI module): edge-to-edge Compose host with navigation routes
 * home, single, batch, settings, job/{jobId}. Handles EXTRA_JOB_ID from notification intents in onCreate and
 * onNewIntent (launchMode singleTop) by navigating to job/{jobId}. Calls jobRepository.reconcile() at start.
 */
class MainActivity : ComponentActivity() {

    /** Job ids requested by notification intents, consumed by the nav host once it exists. */
    private val jobRequests = Channel<Long>(Channel.CONFLATED)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = PhotoCompressorApp.graph(this)
        reconcileOncePerProcess(graph)

        // On recreation the restored back stack already contains the job screen.
        if (savedInstanceState == null) handleJobIntent(intent)

        val themeFlow = graph.settings.preferences
            .map { it.themeMode }
            .catch { e ->
                Log.w(TAG, "Could not read theme preference", e)
                emit(ThemeMode.SYSTEM)
            }

        setContent {
            val themeMode by themeFlow.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val dark = isDarkTheme(themeMode)
            // Keep system bar icons readable when the in-app theme differs from the system theme.
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            PhotoCompressorTheme(themeMode = themeMode) {
                val navController = rememberNavController()
                LaunchedEffect(navController) {
                    jobRequests.receiveAsFlow().collect { jobId -> navController.navigateToJob(jobId) }
                }
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppNavHost(navController = navController)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleJobIntent(intent)
    }

    private fun handleJobIntent(intent: Intent?) {
        if (intent == null) return
        // Relaunching from Recents replays the original intent; don't jump back into an old job then.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val jobId = intent.getLongExtra(EXTRA_JOB_ID, NO_JOB)
        if (jobId > 0L) jobRequests.trySend(jobId)
    }

    private fun reconcileOncePerProcess(graph: AppGraph) {
        if (!reconcileStarted.compareAndSet(false, true)) return
        lifecycleScope.launch {
            try {
                graph.jobRepository.reconcile()
            } catch (e: CancellationException) {
                // Activity destroyed before it finished (e.g. rotation): let the next instance retry.
                reconcileStarted.set(false)
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Job reconciliation failed", e)
            }
        }
    }

    private companion object {
        const val TAG = "MainActivity"
        const val NO_JOB = -1L

        /** Process-wide: reconcile() runs once per process start, not on every configuration change. */
        val reconcileStarted = AtomicBoolean(false)
    }
}

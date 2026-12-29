package app.photocompressor

import app.photocompressor.ui.navigateToSharedVideos
import app.photocompressor.ui.SharedVideoInbox
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.widget.Toast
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.compose.rememberNavController
import app.photocompressor.jobs.EXTRA_JOB_ID
import app.photocompressor.settings.ThemeMode
import app.photocompressor.ui.AppNavHost
import app.photocompressor.ui.SharedPhotoInbox
import app.photocompressor.ui.navigateToJob
import app.photocompressor.ui.navigateToSharedPhotos
import app.photocompressor.ui.sharedMedia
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
 * onNewIntent (launchMode singleTop) by navigating to job/{jobId}. Image shares (ACTION_SEND/SEND_MULTIPLE) open
 * the single or batch setup screen with the shared photos. Calls jobRepository.reconcile() at start.
 */
class MainActivity : ComponentActivity() {

    /** Job ids requested by notification intents, consumed by the nav host once it exists. */
    private val jobRequests = Channel<Long>(Channel.CONFLATED)

    /** Photo counts of incoming shares; the photos themselves wait in [SharedPhotoInbox]. */
    private val shareRequests = Channel<Int>(Channel.CONFLATED)

    private val videoShareRequests = Channel<Unit>(Channel.CONFLATED)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = PhotoCompressorApp.graph(this)
        reconcileOncePerProcess(graph)
        graph.updater.checkOnce()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                graph.updater.installRequests.collect { apk ->
                    try {
                        startActivity(graph.updater.installIntent(apk))
                    } catch (e: ActivityNotFoundException) {
                        Log.w(TAG, "No installer available", e)
                    }
                }
            }
        }

        // On recreation the restored back stack already contains the job screen.
        if (savedInstanceState == null) handleIntent(intent)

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
                LaunchedEffect(navController) {
                    shareRequests.receiveAsFlow().collect { count -> navController.navigateToSharedPhotos(count) }
                }
                LaunchedEffect(navController) {
                    videoShareRequests.receiveAsFlow().collect { navController.navigateToSharedVideos() }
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
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        // Relaunching from Recents replays the original intent; don't jump back into an old job or share then.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val shared = sharedMedia(intent) { uri -> runCatching { contentResolver.getType(uri) }.getOrNull() }
        SharedPhotoInbox.offer(shared.photos)
        SharedVideoInbox.offer(shared.videos)
        if (shared.photos.isNotEmpty()) {
            shareRequests.trySend(shared.photos.size)
            // The two are set up separately; the videos wait until that screen is opened.
            if (shared.videos.isNotEmpty()) Toast.makeText(this, R.string.video_shared_with_photos, Toast.LENGTH_LONG).show()
            return
        }
        if (shared.videos.isNotEmpty()) {
            videoShareRequests.trySend(Unit)
            return
        }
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

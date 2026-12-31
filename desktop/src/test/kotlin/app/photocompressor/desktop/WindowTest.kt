package app.photocompressor.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.photocompressor.desktop.ui.AppTheme
import app.photocompressor.desktop.ui.MainScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Goes through the whole app and leaves pictures of each screen in build/screens. */
class WindowTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private val dir = Media.dir()
    private val state = AppState(scope, SettingsStore(File(Media.dir(), "settings.json")))
    private val screens = File("build/screens").apply { mkdirs() }

    @AfterTest fun end() = scope.cancel()

    private suspend fun picture(name: String, dark: Boolean = false, content: @Composable () -> Unit = { MainScreen(state, null) }) = withContext(Dispatchers.Swing) {
        ImageComposeScene(1720, 1440, Density(2f)) { AppTheme(dark) { content() } }.use { scene ->
            var image = scene.render(0)
            repeat(4) { image = scene.render((it + 1) * 500_000_000L) }
            File(screens, "$name.png").writeBytes(assertNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
        }
    }

    private suspend fun waitFor(what: () -> Boolean) = withTimeout(60_000) { while (!withContext(Dispatchers.Swing) { what() }) delay(30) }

    @Test fun mixedFolderFromStartToFinish() = runBlocking {
        picture("1-empty")
        Media.jpeg(File(dir, "beach.jpg"))
        Media.jpeg(File(dir, "sub/hills.jpg").apply { parentFile.mkdirs() }, 2400, 3000)
        File(dir, "broken.jpg").writeText("x")
        File(dir, "notes.txt").writeText("x")
        Media.video(File(dir, "one.mp4"), seconds = 8, size = "1920x1080", rate = "16M")
        Media.video(File(dir, "two.mov"), seconds = 12, size = "1920x1080", rate = "16M")
        withContext(Dispatchers.Swing) { state.add(listOf(dir)) }
        waitFor { state.entries.count { it.thumbnail != null } == 4 }
        assertEquals(5, state.entries.size)
        picture("2-chosen")
        picture("2-chosen-dark", dark = true)
        picture("2-settings") { app.photocompressor.desktop.ui.AdvancedSettings(state, null) }

        withContext(Dispatchers.Swing) { state.start() }
        waitFor { state.videoTimeLeftMs != null }
        picture("3-running")
        waitFor { state.phase == Phase.FINISHED }
        picture("4-finished")
        assertEquals(4, state.entries.count { it.status == Status.DONE })
        assertEquals(1, state.entries.count { it.status == Status.FAILED })
        assertTrue(File(dir, "sub/hills_compressed.jpg").exists() && File(dir, "two_compressed.mp4").exists())
    }

    @Test fun stoppingKeepsWhatIsDone() = runBlocking {
        Media.jpeg(File(dir, "a.jpg"))
        Media.video(File(dir, "v.mp4"), seconds = 40, size = "1920x1080", rate = "16M")
        withContext(Dispatchers.Swing) { state.add(listOf(dir)) }
        waitFor { state.entries.size == 2 }
        withContext(Dispatchers.Swing) { state.start() }
        waitFor { state.entries.any { it.isVideo && it.progress > 0f } }
        withContext(Dispatchers.Swing) { state.cancel() }
        waitFor { state.phase == Phase.FINISHED }
        assertTrue(state.stopped)
        assertEquals(setOf("a.jpg", "v.mp4", "a_compressed.jpg"), dir.list()!!.toSet())
    }
}

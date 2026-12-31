package app.photocompressor.desktop

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.photocompressor.desktop.engine.Heic
import app.photocompressor.desktop.engine.PhotoEngine
import app.photocompressor.desktop.engine.Result
import app.photocompressor.desktop.engine.VideoEngine
import app.photocompressor.jobs.JobPace
import app.photocompressor.jobs.QueuedWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.File
import java.io.IOException
import java.nio.file.Files

enum class Status { READY, WORKING, DONE, SKIPPED, FAILED }

data class Entry(
    val id: Long,
    val file: File,
    val isVideo: Boolean,
    val bytes: Long,
    val thumbnail: ImageBitmap? = null,
    val durationMs: Long = 0,
    val status: Status = Status.READY,
    val progress: Float = 0f,
    val message: String? = null,
    val saved: File? = null,
    val savedBytes: Long = 0,
    val replaced: Boolean = false,
)

enum class Phase { CHOOSING, RUNNING, FINISHED }

/** Everything the window shows. All changes happen on the UI thread of [scope]. */
class AppState(
    private val scope: CoroutineScope,
    private val store: SettingsStore,
    private val saver: Saver = Saver(),
    private val photoEngine: PhotoEngine = PhotoEngine(),
    private val videoEngine: VideoEngine = VideoEngine(),
) {
    val entries = mutableStateListOf<Entry>()
    var settings by mutableStateOf(store.load())
        private set
    var replaceOriginals by mutableStateOf(false)
    var phase by mutableStateOf(Phase.CHOOSING)
        private set
    /** Time left for all videos of the run; null while unknown. */
    var videoTimeLeftMs by mutableStateOf<Long?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
    var stopped by mutableStateOf(false)
        private set

    val hasPhotos by derivedStateOf { entries.any { !it.isVideo } }
    val hasVideos by derivedStateOf { entries.any { it.isVideo } }
    val finishedCount by derivedStateOf { entries.count { it.status != Status.READY && it.status != Status.WORKING } }
    val overall by derivedStateOf {
        if (entries.isEmpty()) 0f else entries.sumOf { (if (it.status == Status.WORKING) it.progress else if (it.status == Status.READY) 0f else 1f).toDouble() }.toFloat() / entries.size
    }

    private var nextId = 0L
    private var run: Job? = null
    private val thumbnailSlots = Semaphore(3)

    fun change(new: AppSettings) {
        settings = new
        store.save(new)
    }

    /** Adds files, and the photos and videos inside folders. */
    fun add(files: List<File>) {
        if (phase == Phase.RUNNING) return
        if (phase == Phase.FINISHED) reset()
        scope.launch {
            val found = withContext(Dispatchers.IO) { MediaFiles.find(files) }
            val known = entries.mapTo(HashSet()) { it.file }
            val new = found.files.filter { known.add(it.file) }
            notice = when {
                found.files.isEmpty() -> "No photos or videos found there."
                found.ignored > 0 -> "${found.ignored} ${if (found.ignored == 1) "file isn't a photo or video, so it was" else "files aren't photos or videos, so they were"} left out."
                else -> null
            }
            val added = new.map { Entry(nextId++, it.file, it.isVideo, it.bytes) }
            entries += added
            added.forEach(::loadThumbnail)
        }
    }

    private fun loadThumbnail(entry: Entry) = scope.launch {
        thumbnailSlots.withPermit {
            if (entries.none { it.id == entry.id }) return@withPermit
            try {
                var duration = 0L
                val image = withContext(Dispatchers.IO) {
                    val bytes = if (entry.isVideo) {
                        duration = videoEngine.probe(entry.file)?.durationMs ?: 0L
                        videoEngine.thumbnail(entry.file, duration)
                    } else if (entry.file.extension.lowercase() in setOf("heic", "heif")) {
                        inWorkDir { Heic.toPng(entry.file, it).readBytes() }
                    } else {
                        entry.file.readBytes()
                    }
                    bytes?.let(::smallImage)
                }
                update(entry.id) { it.copy(thumbnail = image, durationMs = duration) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The list shows an icon instead; compressing reports the real problem.
            }
        }
    }

    fun remove(id: Long) {
        if (phase == Phase.CHOOSING) entries.removeAll { it.id == id }
    }

    fun reset() {
        entries.clear()
        phase = Phase.CHOOSING
        notice = null
        videoTimeLeftMs = null
        stopped = false
        replaceOriginals = false
    }

    fun start() {
        if (phase != Phase.CHOOSING || entries.isEmpty()) return
        phase = Phase.RUNNING
        notice = null
        videoTimeLeftMs = null
        val replace = replaceOriginals
        val settings = settings
        run = scope.launch {
            try {
                // Photos are quick, so they go first. Videos need the whole computer: one at a time.
                val lanes = Semaphore(PHOTO_LANES)
                coroutineScope {
                    entries.filter { !it.isVideo }.forEach { entry ->
                        launch { lanes.withPermit { process(entry, settings, replace) } }
                    }
                }
                val videos = entries.filter { it.isVideo }
                val pace = JobPace()
                videos.forEachIndexed { i, entry ->
                    val waiting = videos.drop(i + 1)
                    process(entry, settings, replace, pace, QueuedWork(waiting.size, waiting.sumOf { it.bytes }, 0))
                }
            } finally {
                stopped = entries.any { it.status == Status.READY || it.status == Status.WORKING }
                entries.replaceAll {
                    if (it.status == Status.WORKING || it.status == Status.READY) it.copy(status = Status.SKIPPED, message = "Stopped before it was done.") else it
                }
                phase = Phase.FINISHED
            }
        }
    }

    fun cancel() {
        run?.cancel()
    }

    private suspend fun process(entry: Entry, settings: AppSettings, replace: Boolean, pace: JobPace? = null, queued: QueuedWork = QueuedWork.NONE) {
        update(entry.id) { it.copy(status = Status.WORKING) }
        val outcome = try {
            withContext(Dispatchers.IO) {
                inWorkDir { dir ->
                    val started = System.nanoTime()
                    val result = if (entry.isVideo) {
                        videoEngine.compress(entry.file, settings.video, dir) { fraction ->
                            val elapsed = (System.nanoTime() - started) / 1_000_000
                            val left = pace?.remainingMs(elapsed, fraction, entry.bytes, queued)
                            if (fraction >= 1f) pace?.finished(elapsed, entry.bytes, queued)
                            scope.launch {
                                update(entry.id) { if (it.status == Status.WORKING) it.copy(progress = fraction) else it }
                                if (left != null) videoTimeLeftMs = left
                            }
                        }
                    } else {
                        photoEngine.compress(entry.file, settings.photo, dir)
                    }
                    // Once saving starts it is finished, so stopping never leaves half a file behind.
                    withContext(NonCancellable) { save(entry, result, settings, replace) }
                }
            }
        } catch (_: IOException) {
            entry.copy(status = Status.FAILED, message = "The result couldn't be saved. Check the folder and the free space.")
        }
        update(entry.id) {
            outcome.copy(thumbnail = it.thumbnail, durationMs = it.durationMs)
        }
    }

    private fun save(entry: Entry, result: Result, settings: AppSettings, replace: Boolean): Entry = when (result) {
        is Result.Skipped -> entry.copy(status = Status.SKIPPED, message = result.message)
        is Result.Failed -> entry.copy(status = Status.FAILED, message = result.message)
        is Result.Compressed -> {
            val size = result.file.length()
            val saved = saver.save(entry.file, result, settings.folder?.let(::File), replace)
            entry.copy(
                status = Status.DONE, saved = saved.file, savedBytes = size, replaced = saved.replaced,
                message = (listOfNotNull(saved.note) + result.notes).joinToString(" "),
            )
        }
    }

    private fun update(id: Long, change: (Entry) -> Entry) {
        val i = entries.indexOfFirst { it.id == id }
        if (i >= 0) entries[i] = change(entries[i])
    }

    private inline fun <T> inWorkDir(block: (File) -> T): T {
        val dir = Files.createTempDirectory("photo-compressor").toFile()
        try {
            return block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private companion object {
        val PHOTO_LANES = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(1, 3)

        fun smallImage(bytes: ByteArray): ImageBitmap = Image.makeFromEncoded(bytes).use { image ->
            val side = minOf(image.width, image.height).toFloat()
            Surface.makeRasterN32Premul(144, 144).use { surface ->
                surface.canvas.drawImageRect(
                    image,
                    Rect.makeXYWH((image.width - side) / 2, (image.height - side) / 2, side, side),
                    Rect.makeWH(144f, 144f), SamplingMode.MITCHELL, null, true,
                )
                surface.makeImageSnapshot().toComposeImageBitmap()
            }
        }
    }
}

/** Finds photos and videos by file name; the engines check what is really inside. */
object MediaFiles {
    class Found(val files: List<Media>, val ignored: Int)
    class Media(val file: File, val isVideo: Boolean, val bytes: Long)

    private val PHOTOS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")
    private val VIDEOS = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp", "avi", "ts", "mts", "m2ts")

    fun find(files: List<File>): Found {
        val found = ArrayList<Media>()
        var ignored = 0
        for (file in files) {
            if (file.isDirectory) {
                // Hidden folders and packages such as photo libraries are not looked into.
                file.walkTopDown().onEnter { it == file || (!it.isHidden && it.extension !in PACKAGES) }
                    .filter { it.isFile && !it.isHidden }.mapNotNullTo(found, ::media)
            } else {
                media(file)?.let(found::add) ?: ignored++
            }
        }
        return Found(found.distinctBy { it.file }, ignored)
    }

    private fun media(file: File): Media? {
        val extension = file.extension.lowercase()
        val video = extension in VIDEOS
        return if (video || extension in PHOTOS) Media(file.absoluteFile, video, file.length()) else null
    }

    private val PACKAGES = setOf("photoslibrary", "app", "fcpbundle", "imovielibrary")
}

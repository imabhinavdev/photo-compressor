package app.photocompressor

import app.photocompressor.jobs.ItemProgressTracker
import app.photocompressor.engine.video.TransformerVideoEngine
import app.photocompressor.engine.VideoEngine
import android.content.Context
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.engine.CompressionEngine
import app.photocompressor.engine.android.DefaultCompressionEngine
import app.photocompressor.engine.android.DeviceCodecCapabilities
import app.photocompressor.jobs.JobRepository
import app.photocompressor.jobs.JobStore
import app.photocompressor.jobs.WorkManagerJobRepository
import app.photocompressor.settings.DataStoreSettingsRepository
import app.photocompressor.settings.SettingsRepository
import app.photocompressor.storage.AndroidStorageSpace
import app.photocompressor.storage.ContentSourceResolver
import app.photocompressor.storage.FolderEnumerator
import app.photocompressor.storage.MediaStoreOutputSaver
import app.photocompressor.storage.OriginalReplacer
import app.photocompressor.storage.OutputSaver
import app.photocompressor.storage.SafFolderEnumerator
import app.photocompressor.storage.SafOriginalReplacer
import app.photocompressor.storage.SourceResolver
import app.photocompressor.storage.StorageSpace
import app.photocompressor.update.AppUpdater

/**
 * Manual dependency container (no DI framework). One instance per process, owned by [PhotoCompressorApp].
 * Access from anywhere with a Context: `PhotoCompressorApp.graph(context)`.
 */
class AppGraph(context: Context) {
    private val app: Context = context.applicationContext

    val capabilities: CodecCapabilities by lazy { DeviceCodecCapabilities(app) }
    val engine: CompressionEngine by lazy { DefaultCompressionEngine(app, capabilities) }
    val videoEngine: VideoEngine by lazy { TransformerVideoEngine(app) }
    val itemProgress = ItemProgressTracker()
    val storageSpace: StorageSpace by lazy { AndroidStorageSpace(app) }
    val outputSaver: OutputSaver by lazy { MediaStoreOutputSaver(app) }
    val replacer: OriginalReplacer by lazy { SafOriginalReplacer(app, outputSaver, storageSpace) }
    val folderEnumerator: FolderEnumerator by lazy { SafFolderEnumerator(app) }
    val sourceResolver: SourceResolver by lazy { ContentSourceResolver(app) }
    val jobStore: JobStore by lazy { JobStore(app) }
    val jobRepository: JobRepository by lazy { WorkManagerJobRepository(app, jobStore) }
    val settings: SettingsRepository by lazy { DataStoreSettingsRepository(app) }
    val updater: AppUpdater by lazy { AppUpdater(app) }
}

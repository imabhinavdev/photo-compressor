package app.photocompressor.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/** A newer release published on GitHub, with the APK to download. */
data class AvailableUpdate(val versionName: String, val apkUrl: String, val apkSize: Long)

sealed interface UpdateState {
    /** Not checked yet, offline, up to date, or dismissed for this session. */
    data object None : UpdateState
    data class Available(val update: AvailableUpdate) : UpdateState
    /** [progress] is 0..1, or null while the size is unknown. */
    data class Downloading(val update: AvailableUpdate, val progress: Float?) : UpdateState
    data class ReadyToInstall(val update: AvailableUpdate, val apk: File) : UpdateState
    data class Failed(val update: AvailableUpdate) : UpdateState
}

/**
 * Checks GitHub Releases for a newer version once per process, downloads the APK into the app's cache and hands
 * it to the system package installer. Android only accepts the update if it is signed with the same key as the
 * installed app, so a tampered download cannot replace it. Every network failure is silent: no internet simply
 * means no banner.
 */
class AppUpdater(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val checked = AtomicBoolean(false)
    private var download: Job? = null

    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val installEvents = Channel<File>(Channel.CONFLATED)

    /** Emits a downloaded APK when the installer should be shown. */
    val installRequests: Flow<File> = installEvents.receiveAsFlow()

    private val updatesDir get() = File(app.cacheDir, UPDATES_DIR)

    /** Queries the latest release in the background. Only the first call per process does anything. */
    fun checkOnce() {
        if (!checked.compareAndSet(false, true)) return
        scope.launch {
            try {
                updatesDir.listFiles()?.forEach { it.delete() } // APKs from an earlier update are no longer needed.
                val installed = installedVersionName() ?: return@launch
                val update = fetchLatest() ?: return@launch
                if (compareVersions(update.versionName, installed) > 0) {
                    _state.value = UpdateState.Available(update)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "Update check skipped: ${e.message}")
            }
        }
    }

    /** Downloads the update, then asks for it to be installed. If it is already downloaded, asks again. */
    fun startUpdate() {
        when (val current = _state.value) {
            is UpdateState.ReadyToInstall -> installEvents.trySend(current.apk)
            is UpdateState.Available -> download(current.update)
            is UpdateState.Failed -> download(current.update)
            else -> Unit
        }
    }

    /** Hides the banner until the next launch. */
    fun dismiss() {
        download?.cancel()
        _state.value = UpdateState.None
    }

    /** An intent that opens the system installer for [apk]. */
    fun installIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun download(update: AvailableUpdate) {
        if (download?.isActive == true) return
        _state.value = UpdateState.Downloading(update, null)
        download = scope.launch {
            val dir = updatesDir.apply { mkdirs() }
            val target = File(dir, "PhotoCompressor-${update.versionName}.apk")
            val partial = File(dir, "${target.name}.part")
            try {
                val conn = open(update.apkUrl, readTimeoutMs = 30_000)
                try {
                    if (conn.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong.takeIf { it > 0 } ?: update.apkSize.takeIf { it > 0 }
                    conn.inputStream.use { input ->
                        partial.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            var lastReported = -1
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                done += read
                                if (total != null) {
                                    val percent = (done * 100 / total).toInt()
                                    if (percent != lastReported) {
                                        lastReported = percent
                                        _state.value = UpdateState.Downloading(update, (done.toFloat() / total).coerceIn(0f, 1f))
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                if (!partial.renameTo(target)) throw IOException("Could not save the update")
                _state.value = UpdateState.ReadyToInstall(update, target)
                installEvents.trySend(target)
            } catch (e: CancellationException) {
                partial.delete()
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update download failed", e)
                partial.delete()
                _state.value = UpdateState.Failed(update)
            }
        }
    }

    private fun fetchLatest(): AvailableUpdate? {
        val conn = open(LATEST_RELEASE_URL, readTimeoutMs = 10_000)
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            val release = json.decodeFromString<GitHubRelease>(conn.inputStream.bufferedReader().use { it.readText() })
            if (release.draft || release.prerelease) return null
            val apk = release.assets.firstOrNull {
                it.name.endsWith(".apk", ignoreCase = true) && it.url.startsWith(DOWNLOAD_URL_PREFIX)
            } ?: return null
            return AvailableUpdate(release.tagName.removePrefix("v"), apk.url, apk.size)
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, readTimeoutMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true // GitHub redirects asset downloads to its HTTPS CDN.
            setRequestProperty("User-Agent", "PhotoCompressor-Android")
        }

    private fun installedVersionName(): String? = try {
        val pm = app.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(app.packageName, 0)
        }
        info.versionName
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    @Serializable
    private data class GitHubRelease(
        @SerialName("tag_name") val tagName: String,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<GitHubAsset> = emptyList(),
    )

    @Serializable
    private data class GitHubAsset(
        val name: String,
        val size: Long = 0,
        @SerialName("browser_download_url") val url: String,
    )

    companion object {
        private const val TAG = "AppUpdater"
        private const val REPO = "imabhinavdev/photo-compressor"
        private const val LATEST_RELEASE_URL = "https://api.github.com/repos/$REPO/releases/latest"
        private const val DOWNLOAD_URL_PREFIX = "https://github.com/$REPO/releases/download/"
        private const val UPDATES_DIR = "updates"
        private const val APK_MIME = "application/vnd.android.package-archive"
        private val json = Json { ignoreUnknownKeys = true }

        /** Compares dotted numeric versions ("1.0.10" > "1.0.9"); non-numeric parts count as 0. */
        fun compareVersions(a: String, b: String): Int {
            val pa = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
            val pb = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(pa.size, pb.size)) {
                val diff = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
                if (diff != 0) return diff
            }
            return 0
        }
    }
}

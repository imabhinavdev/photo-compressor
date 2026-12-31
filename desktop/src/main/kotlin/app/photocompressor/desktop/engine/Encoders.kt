package app.photocompressor.desktop.engine

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Picks the fastest video encoder that really works on this computer, by trying each one once. */
object Encoders {
    private val lock = Mutex()
    private val working = HashMap<String, List<String>?>()

    private val h264 = if (Tools.isMac) {
        listOf(listOf("-c:v", "h264_videotoolbox", "-profile:v", "high", "-allow_sw", "1"))
    } else {
        listOf(
            listOf("-c:v", "h264_mf", "-hw_encoding", "1", "-rate_control", "u_vbr"),
            listOf("-c:v", "h264_mf", "-hw_encoding", "0", "-rate_control", "u_vbr"),
        )
    }
    private val hevc = if (Tools.isMac) {
        listOf(listOf("-c:v", "hevc_videotoolbox", "-allow_sw", "1"))
    } else {
        listOf(listOf("-c:v", "hevc_mf", "-hw_encoding", "1", "-rate_control", "u_vbr"))
    }

    suspend fun h264(): List<String>? = first("h264", h264)

    /** Null on computers without a chip that can do it. */
    suspend fun hevc(): List<String>? = first("hevc", hevc)

    private suspend fun first(name: String, options: List<List<String>>): List<String>? = lock.withLock {
        if (name !in working) working[name] = options.firstOrNull { works(it) }
        working[name]
    }

    private suspend fun works(encoder: List<String>): Boolean = runProgram(
        listOf(Tools.ffmpeg, "-v", "error", "-nostdin", "-filter_complex", "color=gray:s=1280x720:r=30:d=0.5,format=yuv420p[v]", "-map", "[v]") +
            encoder + listOf("-b:v", "2M", "-f", "null", "-"),
    ).exitCode == 0
}

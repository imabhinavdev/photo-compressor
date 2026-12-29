package app.photocompressor.engine.video

import android.media.MediaCodecList
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Manual speed check: push clips to /data/local/tmp/videobench/ first. Skipped when they are absent. */
@RunWith(AndroidJUnit4::class)
class VideoSpeedBenchmark {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext

    @Test fun keep1080p() = measure("bench1080.mp4", null, 5_000_000)
    @Test fun keep4k() = measure("bench4k.mp4", null, 14_000_000)
    @Test fun reduce4kTo1080p() = measure("bench4k.mp4", 1080, 5_000_000)

    private fun measure(name: String, shortSide: Int?, bitrate: Int) {
        val dir = File(context.cacheDir, "bench").apply { mkdirs() }
        try {
            val input = File(dir, name)
            ParcelFileDescriptor.AutoCloseInputStream(
                inst.uiAutomation.executeShellCommand("cat /data/local/tmp/videobench/$name"),
            ).use { i -> input.outputStream().use(i::copyTo) }
            assumeTrue("$name not pushed", input.length() > 0)
            val seconds = VideoInspector(context).probe(Uri.fromFile(input), input.length())!!.durationMs / 1000.0
            val out = File(dir, "out.mp4")
            val start = SystemClock.elapsedRealtime()
            val result = runBlocking {
                VideoTranscoder(context).run(Uri.fromFile(input), VideoPlan.Encode(VideoCodec.H264, bitrate, shortSide), false, out) {}
            }
            val took = (SystemClock.elapsedRealtime() - start) / 1000.0
            val hardware = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
                .firstOrNull { it.name == result.videoEncoderName }?.isHardwareAccelerated
            Log.i(
                "VideoBench",
                "$name to ${shortSide ?: "same"}: %.1fs video in %.1fs = %.2fx realtime, encoder=%s hardware=%s, %d -> %d bytes"
                    .format(seconds, took, seconds / took, result.videoEncoderName, hardware, input.length(), out.length()),
            )
        } finally {
            dir.deleteRecursively()
        }
    }
}

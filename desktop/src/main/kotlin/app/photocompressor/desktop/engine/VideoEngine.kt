package app.photocompressor.desktop.engine

import app.photocompressor.engine.video.VideoCodec
import app.photocompressor.engine.video.VideoFacts
import app.photocompressor.engine.video.VideoPlan
import app.photocompressor.engine.video.VideoPlanner
import app.photocompressor.model.ItemReason
import app.photocompressor.model.VideoFormat
import app.photocompressor.model.VideoSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** Facts about a video file. Dimensions are as displayed. */
data class VideoProbe(
    val codec: String,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val durationMs: Long,
    val videoBitrate: Long,
    val audioBitrate: Long,
    val audioCodec: String?,
    val audioTracks: Int,
    val hasExtraTracks: Boolean,
    val isHdr: Boolean,
    val hasLocation: Boolean,
    val captureDate: String?,
)

/** Compresses videos with FFmpeg, using the encoder built into the system. */
class VideoEngine {
    suspend fun probe(file: File): VideoProbe? {
        val out = runProgram(
            listOf(Tools.ffprobe, "-v", "error", "-print_format", "json", "-show_format", "-show_streams", path(file)),
        )
        if (out.exitCode != 0) return null
        return parseProbe(String(out.stdout), file.length())
    }

    suspend fun compress(source: File, settings: VideoSettings, workDir: File, onProgress: (Float) -> Unit): Result = withContext(Dispatchers.IO) {
        try {
            run(source, settings, workDir, onProgress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (source.canRead()) {
                System.err.println("Video failed: $e")
                Result.Failed(ItemReason.UNKNOWN, "This video couldn't be compressed.")
            } else {
                Result.Failed(ItemReason.ACCESS_DENIED, "This video can't be opened. It may have been moved or deleted.")
            }
        } catch (_: Exception) {
            Result.Failed(ItemReason.UNKNOWN, "This video couldn't be compressed.")
        }
    }

    private suspend fun run(source: File, settings: VideoSettings, workDir: File, onProgress: (Float) -> Unit): Result {
        val size = source.length()
        val probe = probe(source)
            ?: return Result.Failed(ItemReason.UNSUPPORTED_FORMAT, "This video can't be read. It may be damaged or in a format that isn't supported.")
        val header = source.inputStream().use { it.readNBytes(4096) }
        val format = VideoFormat.sniff(header)
            ?: return Result.Failed(ItemReason.UNSUPPORTED_FORMAT, "This kind of video isn't supported.")
        val info = SourceInfo(format, size, probe.width, probe.height, probe.durationMs)
        val facts = VideoFacts(
            probe.width, probe.height, probe.frameRate, probe.durationMs, size, probe.videoBitrate, probe.audioBitrate,
            // HDR needs HEVC: H.264 can't carry it.
            isHevc = probe.codec == "hevc" || probe.isHdr,
        )
        val hevc = if (facts.isHevc) Encoders.hevc() else null
        if (probe.isHdr && hevc == null) {
            return Result.Skipped("This is an HDR video, and this computer can't keep its colors, so it was left as it is.")
        }
        val plan = VideoPlanner.plan(facts, settings.preset, settings.maxResolution.shortSide, settings.removeAudio, canEncodeHevc = hevc != null)
        if (plan == VideoPlan.AlreadySmall) return alreadySmall()
        if (workDir.usableSpace < VideoPlanner.estimateOutputBytes(plan, facts, settings.removeAudio) + SPARE_BYTES) {
            return Result.Failed(ItemReason.INSUFFICIENT_STORAGE, "There isn't enough free space on this computer for this video.")
        }

        val encoder = when {
            plan !is VideoPlan.Encode -> emptyList()
            plan.codec == VideoCodec.HEVC -> checkNotNull(hevc)
            else -> Encoders.h264() ?: return Result.Failed(
                ItemReason.FORMAT_UNAVAILABLE,
                "Windows has no video support installed. Add the Media Feature Pack in Windows settings, then try again.",
            )
        }
        val out = File(workDir, "output.mp4")
        val command = command(source, out, probe, plan, settings.removeAudio, encoder)
        // FFmpeg sometimes reports a slightly earlier time than before. The bar should never go back.
        var done = 0f
        val run = runProgram(command) { line ->
            val us = line.substringAfter("out_time_us=", "").toLongOrNull()
            if (us != null && probe.durationMs > 0) {
                done = maxOf(done, (us / 1000f / probe.durationMs).coerceIn(0f, 0.99f))
                onProgress(done)
            }
        }
        if (run.exitCode != 0) {
            return if (workDir.usableSpace < SPARE_BYTES) {
                Result.Failed(ItemReason.INSUFFICIENT_STORAGE, "The disk filled up, so this video couldn't be compressed.")
            } else {
                System.err.println("ffmpeg: ${run.errors.takeLast(500)}")
                Result.Failed(ItemReason.UNKNOWN, "This video couldn't be compressed. It may be damaged.")
            }
        }
        onProgress(1f)

        val smaller = if (plan == VideoPlan.DropAudioOnly) out.length() < size else isMeaningfullySmaller(out.length(), size)
        if (!smaller) return alreadySmall()
        val result = probe(out)
        val tolerance = maxOf(1_000L, probe.durationMs / 50)
        if (result == null || abs(result.durationMs - probe.durationMs) > tolerance) {
            return Result.Failed(ItemReason.CORRUPT, "The compressed video didn't pass its check, so nothing was saved.")
        }

        val losesAudio = !settings.removeAudio && probe.audioTracks > 1
        val notes = buildList {
            if (result.width != probe.width) add("Resized from ${probe.width} × ${probe.height} to ${result.width} × ${result.height}.")
            if (settings.removeAudio && probe.audioTracks > 0) add("Audio was removed.")
            if (probe.hasLocation) add("The location stored in the video was removed.")
            if (losesAudio) add("Only the first audio track was kept.")
            if (probe.hasExtraTracks) add("Extra tracks such as subtitles were not kept.")
        }
        val keep = if (losesAudio || probe.hasExtraTracks) {
            "This video has extra audio, video or subtitle tracks that would be lost, so the original was kept."
        } else null
        return Result.Compressed(info, out, VideoFormat.MP4, result.width, result.height, notes, keep)
    }

    private fun alreadySmall() = Result.Skipped("This video is already about as small as these settings would make it.")

    /** One frame as PNG, for the list. */
    suspend fun thumbnail(file: File, durationMs: Long): ByteArray? {
        val at = min(1.0, durationMs / 2000.0)
        val out = runProgram(
            listOf(Tools.ffmpeg, "-v", "error", "-nostdin", "-ss", "$at", "-i", path(file), "-frames:v", "1", "-vf", "scale=-2:160", "-c:v", "png", "-f", "image2pipe", "-"),
        )
        return out.stdout.takeIf { out.exitCode == 0 && it.isNotEmpty() }
    }

    companion object {
        private const val SPARE_BYTES = 200L * 1024 * 1024
        private const val DEFAULT_AUDIO_BITRATE = 128_000L
        /** Audio an MP4 can hold as it is. */
        private val MP4_AUDIO = setOf("aac", "mp3", "ac3", "eac3", "alac")

        /** Never mistaken for an option or a protocol, whatever the file is called. */
        private fun path(file: File) = "file:" + file.absolutePath

        internal fun command(source: File, out: File, probe: VideoProbe, plan: VideoPlan, removeAudio: Boolean, encoder: List<String>): List<String> = buildList {
            addAll(listOf(Tools.ffmpeg, "-v", "error", "-nostdin", "-y", "-progress", "pipe:1", "-nostats"))
            if (plan is VideoPlan.Encode) addAll(listOf("-hwaccel", if (Tools.isMac) "videotoolbox" else "auto"))
            addAll(listOf("-i", path(source), "-map", "0:v:0"))
            if (!removeAudio) addAll(listOf("-map", "0:a:0?"))
            if (plan is VideoPlan.Encode) {
                val (w, h) = outputSize(probe, plan.shortSide)
                val filters = buildList {
                    if (w != probe.width || h != probe.height) add("scale=$w:$h:flags=bicubic")
                    add(if (probe.isHdr) "format=p010le" else "format=yuv420p")
                }
                addAll(listOf("-vf", filters.joinToString(",")))
                addAll(encoder)
                if (plan.codec == VideoCodec.HEVC) addAll(listOf("-tag:v", "hvc1"))
                addAll(listOf("-b:v", "${plan.bitrate}"))
            } else {
                addAll(listOf("-c:v", "copy"))
            }
            if (probe.audioCodec in MP4_AUDIO) addAll(listOf("-c:a", "copy")) else addAll(listOf("-c:a", "aac", "-b:a", "160k"))
            // Keeps the date so galleries stay in order; everything else, location included, is left out.
            addAll(listOf("-map_metadata", "-1", "-map_chapters", "-1"))
            probe.captureDate?.let { addAll(listOf("-metadata", "creation_time=$it")) }
            addAll(listOf("-movflags", "+faststart", path(out)))
        }

        /** Encoders need even sides. */
        internal fun outputSize(probe: VideoProbe, shortSide: Int?): Pair<Int, Int> {
            val scale = if (shortSide == null) 1.0 else shortSide.toDouble() / min(probe.width, probe.height)
            fun even(v: Int) = ((v * scale) / 2).roundToInt().coerceAtLeast(1) * 2
            fun evenDown(v: Int) = (v / 2).coerceAtLeast(1) * 2
            return if (shortSide == null) evenDown(probe.width) to evenDown(probe.height) else even(probe.width) to even(probe.height)
        }

        internal fun parseProbe(json: String, fileSize: Long): VideoProbe? {
            val root = Json.parseToJsonElement(json).jsonObject
            fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull
            fun JsonObject.obj(key: String) = this[key] as? JsonObject
            val streams = (root["streams"] as? JsonArray ?: return null).map { it.jsonObject }
            fun isCover(s: JsonObject) = s.obj("disposition")?.text("attached_pic") == "1"
            val videos = streams.filter { it.text("codec_type") == "video" && !isCover(it) }
            val video = videos.firstOrNull() ?: return null
            val audio = streams.filter { it.text("codec_type") == "audio" }
            val w = video.text("width")?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val h = video.text("height")?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val rotation = (video["side_data_list"] as? JsonArray)?.firstNotNullOfOrNull { it.jsonObject.text("rotation")?.toDoubleOrNull() } ?: 0.0
            val sideways = abs(rotation.roundToInt()) % 180 == 90
            val container = root.obj("format")
            val durationMs = ((container?.text("duration") ?: video.text("duration"))?.toDoubleOrNull() ?: 0.0).times(1000).toLong()
            val total = if (durationMs > 0) fileSize * 8_000 / durationMs else 0L
            val audioRate = if (audio.isEmpty()) 0L else audio.first().text("bit_rate")?.toLongOrNull() ?: DEFAULT_AUDIO_BITRATE
            val fps = video.text("avg_frame_rate")?.split('/')?.mapNotNull { it.toFloatOrNull() }
                ?.takeIf { it.size == 2 && it[1] > 0 }?.let { it[0] / it[1] } ?: 30f
            val tags = listOfNotNull(container?.obj("tags"), video.obj("tags"))
            return VideoProbe(
                codec = video.text("codec_name").orEmpty(),
                width = if (sideways) h else w,
                height = if (sideways) w else h,
                frameRate = fps,
                durationMs = durationMs,
                videoBitrate = video.text("bit_rate")?.toLongOrNull()?.takeIf { it in 1..total } ?: (total - audioRate).coerceAtLeast(0),
                audioBitrate = audioRate,
                audioCodec = audio.firstOrNull()?.text("codec_name"),
                audioTracks = audio.size,
                hasExtraTracks = videos.size > 1 || streams.any { it.text("codec_type") == "subtitle" },
                isHdr = video.text("color_transfer") in setOf("smpte2084", "arib-std-b67"),
                hasLocation = tags.any { t -> t.keys.any { "location" in it.lowercase() } },
                captureDate = tags.firstNotNullOfOrNull { it.text("creation_time") },
            )
        }
    }
}

package app.photocompressor.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.util.Log
import android.util.LruCache
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.max

/**
 * Loads display-sized, orientation-correct thumbnails for content URIs with a process-wide memory cache.
 * Decoding runs on a bounded slice of [Dispatchers.IO] so long lists can't flood the IO pool.
 */
internal object ThumbnailLoader {
    private const val TAG = "ThumbnailLoader"

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val dispatcher = Dispatchers.IO.limitedParallelism(4)

    /** Sized in KiB, ~1/16 of the heap. */
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024L / 16L).toInt().coerceAtLeast(1024),
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    private fun key(uri: Uri, sizePx: Int) = "$sizePx|$uri"

    fun cached(uri: Uri, sizePx: Int): Bitmap? = cache.get(key(uri, sizePx))

    /** Returns null when the image can't be read or decoded. Cancellation propagates. */
    suspend fun load(context: Context, uri: Uri, sizePx: Int): Bitmap? {
        cached(uri, sizePx)?.let { return it }
        val size = sizePx.coerceAtLeast(16)
        val bitmap = withContext(dispatcher) {
            loadPlatformThumbnail(context, uri, size) ?: run {
                currentCoroutineContext().ensureActive()
                decodeSampled(context, uri, size) ?: videoFrame(context, uri, size)
            }
        }
        if (bitmap != null) cache.put(key(uri, sizePx), bitmap)
        return bitmap
    }

    /** ContentResolver.loadThumbnail (API 29+) handles orientation for MediaStore and document providers. */
    private suspend fun loadPlatformThumbnail(context: Context, uri: Uri, size: Int): Bitmap? {
        val signal = CancellationSignal()
        val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) signal.cancel()
        }
        return try {
            context.contentResolver.loadThumbnail(uri, Size(size, size), signal)
        } catch (e: OperationCanceledException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: IOException) {
            null
        } catch (e: SecurityException) {
            Log.w(TAG, "No access to $uri", e)
            null
        } catch (e: RuntimeException) {
            // Providers may throw IllegalArgumentException/UnsupportedOperationException for unknown URIs.
            null
        } finally {
            handle?.dispose()
        }
    }

    /** Fallback for videos from providers without thumbnails (e.g. "Browse files" on device storage). */
    private fun videoFrame(context: Context, uri: Uri, size: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size, size)
        } catch (e: RuntimeException) {
            // Not a video, unreadable, or no access: there is simply no preview.
            null
        } catch (e: OutOfMemoryError) {
            null
        } finally {
            retriever.release()
        }
    }

    /** Fallback: sampled BitmapFactory decode plus EXIF orientation. */
    private fun decodeSampled(context: Context, uri: Uri, size: Int): Bitmap? = try {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            val orientation = resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
            decoded?.let { applyOrientation(it, orientation) }
        }
    } catch (e: IOException) {
        null
    } catch (e: SecurityException) {
        Log.w(TAG, "No access to $uri", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "Out of memory decoding thumbnail for $uri", e)
        null
    } catch (e: RuntimeException) {
        null
    }

    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }
}

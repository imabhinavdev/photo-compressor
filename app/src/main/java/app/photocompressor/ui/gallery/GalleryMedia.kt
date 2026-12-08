package app.photocompressor.ui.gallery

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import app.photocompressor.model.ImageFormat

/** One photo in the device's MediaStore. Only ids are kept so even tens of thousands of photos stay cheap. */
data class GalleryPhoto(val id: Long, val bucketId: Long) {
    val uri: Uri get() = galleryUri(id)
}

/** An album (MediaStore bucket). [bucketId] null means "All photos". */
data class GalleryAlbum(val bucketId: Long?, val name: String?, val count: Int, val coverId: Long)

data class GalleryContent(val photos: List<GalleryPhoto>, val albums: List<GalleryAlbum>)

/** How much of the photo library the app may read. */
enum class GalleryAccess { FULL, PARTIAL, NONE }

fun galleryUri(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

/**
 * The MediaStore id of a URI handed out by the in-app gallery, or null for any other URI.
 * Matches content://media/<volume>/images/media/<id>.
 */
fun galleryIdOf(uri: Uri): Long? {
    if (uri.authority != MediaStore.AUTHORITY) return null
    val segments = uri.pathSegments
    if (segments.size != 4 || segments[1] != "images" || segments[2] != "media") return null
    return segments[3].toLongOrNull()
}

fun galleryAccess(context: Context): GalleryAccess {
    fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && granted(Manifest.permission.READ_MEDIA_IMAGES) ->
            GalleryAccess.FULL
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> GalleryAccess.PARTIAL
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && granted(Manifest.permission.READ_EXTERNAL_STORAGE) ->
            GalleryAccess.FULL
        else -> GalleryAccess.NONE
    }
}

/** Permissions to request for gallery access. On Android 14+ the user may also allow only some photos. */
fun galleryPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

/** Queries every supported photo, newest first, plus its albums. Call off the main thread. */
internal fun queryGallery(context: Context): GalleryContent {
    val columns = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.BUCKET_ID,
        MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
    )
    val mimeTypes = ImageFormat.INPUT_MIME_TYPES
    val selection = "${MediaStore.Images.Media.MIME_TYPE} IN (${mimeTypes.joinToString(",") { "?" }})"
    val sortOrder = "${MediaStore.Images.Media.DATE_TAKEN} DESC, ${MediaStore.Images.Media.DATE_ADDED} DESC, " +
        "${MediaStore.Images.Media._ID} DESC"

    val photos = ArrayList<GalleryPhoto>()
    // Insertion-ordered so albums appear in order of their newest photo.
    val albums = LinkedHashMap<Long, AlbumBuilder>()
    context.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        columns,
        selection,
        mimeTypes.toTypedArray(),
        sortOrder,
    )?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val bucketCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
        val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
        photos.ensureCapacity(cursor.count)
        while (cursor.moveToNext()) {
            val id = cursor.getLong(idCol)
            val bucket = if (cursor.isNull(bucketCol)) 0L else cursor.getLong(bucketCol)
            photos += GalleryPhoto(id, bucket)
            val album = albums.getOrPut(bucket) { AlbumBuilder(cursor.getString(nameCol), id) }
            album.count++
        }
    }
    val albumList = buildList {
        if (photos.isNotEmpty()) add(GalleryAlbum(null, null, photos.size, photos.first().id))
        albums.forEach { (bucket, album) -> add(GalleryAlbum(bucket, album.name, album.count, album.coverId)) }
    }
    return GalleryContent(photos, albumList)
}

private class AlbumBuilder(val name: String?, val coverId: Long) {
    var count = 0
}

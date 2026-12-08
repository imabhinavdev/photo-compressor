package app.photocompressor.engine.android

import androidx.exifinterface.media.ExifInterface
import java.io.File

/** EXIF tags copied when metadata is preserved (dimension/orientation tags are rewritten separately). */
internal object ExifTags {
    val ALL: List<String> = listOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE, ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_PROGRAM,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_EXIF_VERSION, ExifInterface.TAG_SHUTTER_SPEED_VALUE,
        ExifInterface.TAG_APERTURE_VALUE, ExifInterface.TAG_BRIGHTNESS_VALUE, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_MAX_APERTURE_VALUE, ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_LIGHT_SOURCE,
        ExifInterface.TAG_FLASH, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_COLOR_SPACE, ExifInterface.TAG_EXPOSURE_MODE, ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_DIGITAL_ZOOM_RATIO, ExifInterface.TAG_SCENE_CAPTURE_TYPE, ExifInterface.TAG_CONTRAST,
        ExifInterface.TAG_SATURATION, ExifInterface.TAG_SHARPNESS, ExifInterface.TAG_SUBJECT_DISTANCE_RANGE,
        ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_LENS_SPECIFICATION,
        ExifInterface.TAG_BODY_SERIAL_NUMBER, ExifInterface.TAG_CAMERA_OWNER_NAME, ExifInterface.TAG_IMAGE_UNIQUE_ID,
        ExifInterface.TAG_GPS_VERSION_ID, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_SPEED_REF, ExifInterface.TAG_GPS_SPEED, ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
        ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_MAP_DATUM,
        ExifInterface.TAG_GPS_DOP, ExifInterface.TAG_GPS_MEASURE_MODE, ExifInterface.TAG_XMP,
    )
}

/** Snapshot of source EXIF values, read once per item. */
internal class ExifSnapshot(val values: Map<String, String>) {
    companion object {
        fun read(exif: ExifInterface): ExifSnapshot =
            ExifSnapshot(ExifTags.ALL.mapNotNull { tag -> exif.getAttribute(tag)?.let { tag to it } }.toMap())
    }
}

/** Writes preserved metadata into an output file (JPEG/PNG/WebP), fixing orientation and dimension tags. */
internal object MetadataWriter {
    /** Returns true on success; false means metadata could not be written (caller adds a note). */
    fun write(file: File, snapshot: ExifSnapshot, orientation: Int, storedWidth: Int, storedHeight: Int): Boolean = try {
        val exif = ExifInterface(file)
        snapshot.values.forEach { (tag, value) -> exif.setAttribute(tag, value) }
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
        exif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, storedWidth.toString())
        exif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, storedHeight.toString())
        exif.saveAttributes()
        true
    } catch (_: Exception) {
        false
    }
}

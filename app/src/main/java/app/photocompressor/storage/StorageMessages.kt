package app.photocompressor.storage

/** User-facing texts returned in [SaveResult.Failed] / [ReplaceResult.NotReplaced] messages. Plain, honest English. */
internal object StorageMessages {
    const val NO_SPACE = "There isn't enough free storage to save this photo. Free up some space and try again."
    const val ALBUM_UNAVAILABLE = "The photo couldn't be saved to the gallery album. Shared storage isn't available right now."
    const val FOLDER_UNAVAILABLE =
        "The chosen folder can't be written to anymore — it may have been removed or access was revoked. Choose the folder again."
    const val SAVE_FAILED = "The compressed photo couldn't be saved. Nothing was overwritten."
    const val SIZE_MISMATCH = "The saved file didn't match the compressed result, so it was removed. Nothing was overwritten."
    const val OUTPUT_MISSING = "The compressed result was no longer available, so nothing was saved."

    const val PICKER_READ_ONLY =
        "Photos chosen with the photo picker can't be replaced. The original was kept — you can save a copy instead."
    const val REPLACE_UNSUPPORTED =
        "This app or storage location doesn't allow the photo to be changed. The original was kept — you can save a copy instead."
    const val REPLACE_DENIED =
        "Permission to change this photo isn't available. The original was kept — you can save a copy instead."
    const val REPLACE_NOT_SMALLER = "The compressed version isn't smaller than the original, so the original was kept."
    const val REPLACE_INVALID_OUTPUT = "The compressed result couldn't be verified, so the original was kept."
    const val REPLACE_NO_SPACE =
        "There isn't enough free storage to safely back up the original before replacing it. The original was kept."
    const val REPLACE_SOURCE_UNREADABLE =
        "The original photo can't be opened anymore — it may have been moved or deleted. Nothing was changed."
    const val REPLACE_FAILED_RESTORED =
        "Replacing the photo failed, so the original was restored. You can save a copy instead."

    fun replaceFailedRecoveryCopy(location: String, name: String, video: Boolean = false) =
        "Replacing the ${if (video) "video" else "photo"} failed and the original couldn't be restored in place. A copy of the original was " +
            "saved to $location as $name."

    const val REPLACE_FAILED_BACKUP_KEPT =
        "Replacing the photo failed and the original couldn't be restored in place. A backup of the original is " +
            "kept inside the app and will be restored automatically next time."

    /** Fixed messages that name the kind of file. Built messages are excluded: they contain file names. */
    private val NAMES_KIND = setOf(
        NO_SPACE, ALBUM_UNAVAILABLE, SAVE_FAILED, PICKER_READ_ONLY, REPLACE_UNSUPPORTED, REPLACE_DENIED,
        REPLACE_SOURCE_UNREADABLE, REPLACE_FAILED_RESTORED, REPLACE_FAILED_BACKUP_KEPT,
    )

    /** [message], saying "video" instead of "photo" when [video]. */
    fun worded(message: String, video: Boolean): String =
        if (video && message in NAMES_KIND) message.replace("photo", "video").replace("Photo", "Video") else message
}

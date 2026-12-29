package app.photocompressor.jobs

import app.photocompressor.mediaRes
import android.content.Context
import app.photocompressor.R

/** Job-level status messages shared by the worker and the repository. */
internal object JobMessages {
    /** "Android stopped this job before it finished. N photos remain — tap Resume." */
    fun interrupted(context: Context, remaining: Int, scanningUnfinished: Boolean, video: Boolean = false): String =
        if (remaining == 0 && scanningUnfinished) {
            context.getString(R.string.jobs_msg_interrupted_scanning)
        } else {
            context.resources.getQuantityString(mediaRes(R.plurals.jobs_msg_interrupted, video), remaining, remaining)
        }

    /** Message for a run that ended because of an unexpected internal error. */
    fun unexpectedStop(context: Context, remaining: Int, scanningUnfinished: Boolean, video: Boolean = false): String =
        if (remaining == 0 && scanningUnfinished) {
            context.getString(R.string.jobs_msg_unexpected_stop_scanning)
        } else {
            context.resources.getQuantityString(mediaRes(R.plurals.jobs_msg_unexpected_stop, video), remaining, remaining)
        }
}

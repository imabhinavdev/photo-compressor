package app.photocompressor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

/*
 * Photo and video jobs share screens and notifications. Texts that name the kind of file have a video version in
 * strings_video.xml; everything else is used as is.
 */

/** True inside screens showing a video job. */
val LocalIsVideo = staticCompositionLocalOf { false }

/** The video version of a string or plurals resource when [video], or [id] itself if it has none. */
fun mediaRes(id: Int, video: Boolean): Int = if (video) VIDEO_TEXTS[id] ?: id else id

/** stringResource that follows [LocalIsVideo]. */
@Composable
fun mediaString(id: Int, vararg args: Any): String = stringResource(mediaRes(id, LocalIsVideo.current), *args)

/** pluralStringResource that follows [LocalIsVideo]. */
@Composable
fun mediaPlural(id: Int, count: Int, vararg args: Any): String =
    pluralStringResource(mediaRes(id, LocalIsVideo.current), count, *args)

private val VIDEO_TEXTS: Map<Int, Int> = mapOf(
    R.string.flows_share_chooser_title to R.string.video_flows_share_chooser_title,
    R.string.flows_compress_another to R.string.video_flows_compress_another,
    R.string.flows_error_no_share to R.string.video_flows_error_no_share,
    R.string.flows_replace_picker_title to R.string.video_flows_replace_picker_title,
    R.plurals.flows_replace_picker_all to R.plurals.video_flows_replace_picker_all,
    R.plurals.flows_replace_picker_some to R.plurals.video_flows_replace_picker_some,
    R.string.flows_progress_single to R.string.video_flows_progress_single,
    R.string.flows_cancel_body to R.string.video_flows_cancel_body,
    R.string.flows_interrupted_body to R.string.video_flows_interrupted_body,
    R.string.flows_paused_body to R.string.video_flows_paused_body,
    R.plurals.flows_remaining to R.plurals.video_flows_remaining,
    R.string.flows_original_unchanged to R.string.video_flows_original_unchanged,
    R.string.flows_skipped_optimized_body to R.string.video_flows_skipped_optimized_body,
    R.string.flows_single_canceled_body to R.string.video_flows_single_canceled_body,
    R.string.flows_problem_failed_title to R.string.video_flows_problem_failed_title,
    R.string.flows_open_saved to R.string.video_flows_open_saved,
    R.string.flows_summary_canceled_body to R.string.video_flows_summary_canceled_body,
    R.plurals.flows_retry_failed to R.plurals.video_flows_retry_failed,
    R.plurals.flows_pending_body to R.plurals.video_flows_pending_body,
    R.plurals.flows_delete_body to R.plurals.video_flows_delete_body,
    R.string.flows_reason_corrupt to R.string.video_flows_reason_corrupt,
    R.string.flows_reason_replace_not_supported to R.string.video_flows_reason_replace_not_supported,
    R.string.flows_suggest_reselect to R.string.video_flows_suggest_reselect,
    R.string.flows_suggest_offline to R.string.video_flows_suggest_offline,
    R.string.flows_suggest_other_photo to R.string.video_flows_suggest_other_photo,
    R.string.shell_recent_active_single to R.string.video_shell_recent_active_single,
    R.string.shell_recent_active_batch to R.string.video_shell_recent_active_batch,
    R.string.shell_recent_done_of to R.string.video_shell_recent_done_of,
    R.plurals.shell_recent_attention to R.plurals.video_shell_recent_attention,
    R.string.shell_save_copy_desc to R.string.video_shell_save_copy_desc,
    R.string.shell_save_replace to R.string.video_shell_save_replace,
    R.string.shell_save_replace_warning to R.string.video_shell_save_replace_warning,
    R.string.shell_destination_title_replace to R.string.video_shell_destination_title_replace,
    R.string.shell_destination_album to R.string.video_shell_destination_album,
    R.plurals.shell_replace_dialog_title to R.plurals.video_shell_replace_dialog_title,
    R.plurals.shell_replace_dialog_body to R.plurals.video_shell_replace_dialog_body,
    R.string.shell_replace_dialog_converted to R.string.video_shell_replace_dialog_converted,
    R.string.shell_replace_dialog_safety to R.string.video_shell_replace_dialog_safety,
    R.plurals.shell_replace_dialog_confirm to R.plurals.video_shell_replace_dialog_confirm,
    R.string.jobs_notif_title_running_batch to R.string.video_jobs_notif_title_running_batch,
    R.string.jobs_notif_title_running_single to R.string.video_jobs_notif_title_running_single,
    R.plurals.jobs_msg_interrupted to R.plurals.video_jobs_msg_interrupted,
    R.plurals.jobs_msg_unexpected_stop to R.plurals.video_jobs_msg_unexpected_stop,
    R.string.jobs_msg_replace_picker to R.string.video_jobs_msg_replace_picker,
    R.string.jobs_msg_replace_unsupported to R.string.video_jobs_msg_replace_unsupported,
    R.string.jobs_msg_access_denied to R.string.video_jobs_msg_access_denied,
    R.string.jobs_msg_out_of_memory to R.string.video_jobs_msg_out_of_memory,
    R.string.jobs_msg_unexpected_item_error to R.string.video_jobs_msg_unexpected_item_error,
    R.string.flows_suggest_format to R.string.video_flows_suggest_format,
    R.string.flows_suggest_not_smaller to R.string.video_flows_suggest_not_smaller,
    R.string.flows_suggest_resize to R.string.video_flows_suggest_resize,
    R.string.flows_reason_format_unavailable to R.string.video_flows_reason_format_unavailable,
    R.string.shell_replace_dialog_permanent to R.string.video_shell_replace_dialog_permanent,
    R.string.shell_summary_save_replace to R.string.video_shell_summary_save_replace,
    R.string.shell_destination_album_desc to R.string.video_shell_destination_album_desc,
)

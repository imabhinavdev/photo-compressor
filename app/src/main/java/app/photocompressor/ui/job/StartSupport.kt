package app.photocompressor.ui.job

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import app.photocompressor.model.JobSettings
import app.photocompressor.model.SaveMode
import kotlinx.serialization.json.Json

/** JSON used to keep selections/settings in SavedStateHandle across process death. */
internal val FlowsJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** Upper bound of picked items mirrored into SavedStateHandle (keeps the saved Bundle small). */
internal const val MAX_SAVED_SELECTION: Int = 500

/**
 * Returns an action that asks for POST_NOTIFICATIONS once (API 33+, per screen instance, survives rotation)
 * and then calls [onReady] whether or not the permission was granted. Progress notifications are optional:
 * the job runs either way.
 */
@Composable
fun rememberNotificationPermissionGate(onReady: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val currentOnReady by rememberUpdatedState(onReady)
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        currentOnReady()
    }
    return remember(context, launcher) {
        {
            val needsAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !asked &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            if (needsAsk) {
                asked = true
                try {
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } catch (_: ActivityNotFoundException) {
                    currentOnReady()
                }
            } else {
                currentOnReady()
            }
        }
    }
}

/** Launches [input] and reports false instead of crashing when no system activity can handle it. */
fun <I> ActivityResultLauncher<I>.tryLaunch(input: I): Boolean = try {
    launch(input)
    true
} catch (_: ActivityNotFoundException) {
    false
}

/**
 * True for URIs handed out by the Android Photo Picker (platform, Play-services backport, or the
 * GET_CONTENT bridge). These grants are read-only, so such photos can never be replaced in place.
 */
fun isPhotoPickerUri(uri: Uri): Boolean {
    val authority = uri.authority ?: return false
    if (authority.contains("photopicker", ignoreCase = true)) return true
    if (authority == "media") {
        val first = uri.pathSegments.firstOrNull() ?: return false
        return first == "picker" || first == "picker_get_content"
    }
    return false
}

/** Settings loaded as job defaults: replacement is never an implicit default. */
internal fun JobSettings.withSafeSaveMode(): JobSettings =
    if (save.mode == SaveMode.COPY) this else copy(save = save.copy(mode = SaveMode.COPY))

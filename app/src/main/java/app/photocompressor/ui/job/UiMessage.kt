package app.photocompressor.ui.job

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.flow.Flow

/**
 * A one-shot, resource-backed message emitted by a ViewModel and shown as a Snackbar.
 * Keeps ViewModels free of Context while still producing localized text.
 */
sealed interface UiMessage {
    fun resolve(resources: Resources): String

    data class Text(@param:StringRes val res: Int, val args: List<Any> = emptyList()) : UiMessage {
        override fun resolve(resources: Resources): String =
            if (args.isEmpty()) resources.getString(res) else resources.getString(res, *args.toTypedArray())
    }

    data class Plural(@param:PluralsRes val res: Int, val count: Int, val args: List<Any> = listOf(count)) : UiMessage {
        override fun resolve(resources: Resources): String =
            resources.getQuantityString(res, count, *args.toTypedArray())
    }
}

/** Collects [messages] for the lifetime of the composition and shows each as a Snackbar. */
@Composable
fun SnackbarMessages(messages: Flow<UiMessage>, hostState: SnackbarHostState) {
    val resources = LocalResources.current
    LaunchedEffect(messages, hostState) {
        messages.collect { hostState.showSnackbar(it.resolve(resources)) }
    }
}

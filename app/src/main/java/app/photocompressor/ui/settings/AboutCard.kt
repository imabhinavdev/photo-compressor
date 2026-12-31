package app.photocompressor.ui.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import app.photocompressor.R
import app.photocompressor.ui.components.SectionCard

private const val AUTHOR = "Abhinav Singh"
private const val AUTHOR_URL = "https://imabhinav.dev/"

/** App name, version (from PackageManager) and what the app does. */
@Composable
internal fun AboutCard() {
    val context = LocalContext.current
    val version = remember(context) { appVersionName(context) }
    SectionCard(title = stringResource(R.string.shell_about_title)) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleSmall)
        Text(
            if (version != null) stringResource(R.string.shell_about_version, version)
            else stringResource(R.string.shell_about_version_unknown),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(stringResource(R.string.shell_about_body), style = MaterialTheme.typography.bodyMedium)
        val link = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
        Text(
            buildAnnotatedString {
                append(stringResource(R.string.shell_about_credit))
                append(" ")
                withLink(LinkAnnotation.Url(AUTHOR_URL, link)) { append(AUTHOR) }
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private fun appVersionName(context: Context): String? = try {
    val pm = context.packageManager
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(context.packageName, 0)
    }
    info.versionName
} catch (_: PackageManager.NameNotFoundException) {
    null
}

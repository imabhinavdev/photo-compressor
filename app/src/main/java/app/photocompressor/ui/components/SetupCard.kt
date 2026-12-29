package app.photocompressor.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import kotlinx.coroutines.delay

/** One plain-language line about what the job will do. [warning] marks a choice that changes the originals. */
internal data class SummaryLine(val text: String, val warning: Boolean = false)

/** One advanced option: a single line with its current [value], opening to [content]. */
internal class SetupOption(
    val key: String,
    val title: String,
    val value: String,
    val content: @Composable ColumnScope.() -> Unit,
)

/**
 * What a setup screen shows about settings: a short summary of what will happen, and every choice tucked into
 * "Advanced settings", closed until asked for. Most people only read the summary and start.
 */
@Composable
internal fun SetupCard(
    recommended: Boolean,
    summary: List<SummaryLine>,
    onReset: () -> Unit,
    options: List<SetupOption>,
    modifier: Modifier = Modifier,
) {
    var advanced by rememberSaveable { mutableStateOf(false) }
    OptionsCard(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(
                    stringResource(if (recommended) R.string.shell_setup_recommended else R.string.shell_setup_custom),
                    Modifier.weight(1f),
                )
                if (!recommended) TextButton(onClick = onReset) { Text(stringResource(R.string.shell_setup_reset)) }
            }
            for (line in summary) SummaryRow(line)
        }
        HorizontalDivider(color = dividerColor())
        ExpandableRow(
            title = stringResource(R.string.shell_advanced_title),
            value = null,
            icon = Icons.Outlined.Tune,
            expanded = advanced,
            onToggle = { advanced = !advanced },
        )
        Reveal(advanced) { SetupOptions(options) }
    }
}

/** The options without a summary, for places the user opened in order to change something. */
@Composable
internal fun SetupOptionsCard(options: List<SetupOption>, modifier: Modifier = Modifier) {
    OptionsCard(modifier) { SetupOptions(options, initiallyOpen = options.first().key) }
}

@Composable
private fun OptionsCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        content = content,
    )
}

@Composable
private fun dividerColor() = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)

/** At most one option is open, so the list never grows into a wall of choices. */
@Composable
private fun SetupOptions(options: List<SetupOption>, initiallyOpen: String? = null) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    Column {
        options.forEachIndexed { index, option ->
            if (index > 0 || initiallyOpen == null) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = dividerColor())
            val expanded = open == option.key
            ExpandableRow(
                title = option.title,
                value = option.value,
                expanded = expanded,
                onToggle = { open = if (expanded) null else option.key },
            )
            Reveal(expanded) {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = option.content,
                )
            }
        }
    }
}

private const val REVEAL_MS = 200

@Composable
private fun Reveal(visible: Boolean, content: @Composable () -> Unit) {
    val requester = remember { BringIntoViewRequester() }
    // Scroll to what was just opened; it usually unfolds below the edge of the screen.
    var wasVisible by remember { mutableStateOf(visible) }
    LaunchedEffect(visible) {
        if (visible && !wasVisible) {
            delay(REVEAL_MS.toLong())
            requester.bringIntoView()
        }
        wasVisible = visible
    }
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.bringIntoViewRequester(requester),
        enter = fadeIn(tween(REVEAL_MS)) + expandVertically(tween(REVEAL_MS)),
        exit = fadeOut(tween(REVEAL_MS)) + shrinkVertically(tween(REVEAL_MS)),
    ) { content() }
}

@Composable
private fun SummaryRow(line: SummaryLine) {
    val color = if (line.warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            if (line.warning) Icons.Outlined.WarningAmber else Icons.Outlined.Check,
            // Decorative: the text carries the meaning.
            contentDescription = null,
            tint = if (line.warning) color else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(line.text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun ExpandableRow(
    title: String,
    value: String?,
    expanded: Boolean,
    onToggle: () -> Unit,
    icon: ImageVector? = null,
) {
    val state = stringResource(if (expanded) R.string.shell_state_expanded else R.string.shell_state_collapsed)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = state }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = if (value == null) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge)
            if (value != null) {
                Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
    }
}

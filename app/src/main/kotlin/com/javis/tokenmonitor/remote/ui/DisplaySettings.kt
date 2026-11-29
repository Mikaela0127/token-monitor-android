package com.javis.tokenmonitor.remote.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.javis.tokenmonitor.remote.R
import com.javis.tokenmonitor.remote.core.LimitLayout
import com.javis.tokenmonitor.remote.core.LimitProvider
import com.javis.tokenmonitor.remote.core.LimitWindow
import com.javis.tokenmonitor.remote.core.layoutKey

/** Language picker; hidden before Android 13, where the app follows the system language. */
@Composable
internal fun LanguagePanel(onChanged: () -> Unit) {
    if (!AppLanguage.supported) return
    val context = LocalContext.current
    var selected by remember { mutableStateOf(AppLanguage.current(context)) }
    ChoicePanel(
        title = stringResource(R.string.language_title),
        choices = AppLanguage.entries,
        selected = selected,
        label = { languageLabel(it) }
    ) { choice ->
        if (AppLanguage.apply(context, choice)) {
            selected = choice
            onChanged()
        }
    }
}

/** Light / dark / follow system; hidden before Android 12, where the app follows the system. */
@Composable
internal fun ThemePanel(onChanged: () -> Unit) {
    if (!AppTheme.supported) return
    val context = LocalContext.current
    var selected by remember { mutableStateOf(AppTheme.current(context)) }
    ChoicePanel(
        title = stringResource(R.string.theme_title),
        choices = AppTheme.entries,
        selected = selected,
        label = { themeLabel(it) }
    ) { choice ->
        if (AppTheme.apply(context, choice)) {
            selected = choice
            onChanged()
        }
    }
}

@Composable
private fun themeLabel(choice: AppTheme): String = when (choice) {
    AppTheme.System -> stringResource(R.string.theme_system)
    AppTheme.Light -> stringResource(R.string.theme_light)
    AppTheme.Dark -> stringResource(R.string.theme_dark)
}

@Composable
private fun <T> ChoicePanel(
    title: String,
    choices: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    GraphitePanel {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            choices.forEach { choice ->
                val active = choice == selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        // selectable (not clickable) so TalkBack announces the selected state.
                        .selectable(
                            selected = active,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.RadioButton
                        ) { onSelect(choice) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        label(choice),
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.weight(1f)
                    )
                    if (active) {
                        Text(
                            "✓",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clearAndSetSemantics {}
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun languageLabel(choice: AppLanguage): String = when (choice) {
    AppLanguage.System -> stringResource(R.string.language_system)
    // Each language is named in itself, so it can be found whatever the current language.
    AppLanguage.English -> stringResource(R.string.language_english)
    AppLanguage.SimplifiedChinese -> stringResource(R.string.language_zh_cn)
    AppLanguage.TraditionalChinese -> stringResource(R.string.language_zh_tw)
    AppLanguage.Japanese -> stringResource(R.string.language_ja)
}

/**
 * What Home shows of each limit provider: show or hide the account, move it, and pick
 * its windows (the desktop's "Home limit providers" and "Visible usage items").
 */
@Composable
internal fun LimitProvidersPanel(
    providers: List<LimitProvider>,
    layout: LimitLayout,
    onVisible: (String, Boolean) -> Unit,
    onMove: (String, Int) -> Unit,
    onResetOrder: () -> Unit,
    onWindow: (LimitProvider, LimitWindow, Boolean) -> Unit
) {
    GraphitePanel {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.limit_providers_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.limit_providers_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (providers.isEmpty()) {
                Text(
                    stringResource(R.string.limit_providers_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            providers.forEachIndexed { index, provider ->
                val key = provider.layoutKey()
                val name = providerLabel(provider)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (layout.isHidden(provider)) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    MoveButton("↑", stringResource(R.string.move_up, name), enabled = index > 0) { onMove(key, -1) }
                    MoveButton("↓", stringResource(R.string.move_down, name), enabled = index < providers.lastIndex) { onMove(key, 1) }
                    androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                    val showLabel = stringResource(R.string.show_provider, name)
                    androidx.compose.foundation.layout.Box(Modifier.semantics(mergeDescendants = true) { contentDescription = showLabel }) {
                        GlassSwitch(!layout.isHidden(provider)) { visible -> onVisible(key, visible) }
                    }
                }
                if (!layout.isHidden(provider) && provider.windows.isNotEmpty()) {
                    val chosen = layout.homeWindows(provider)
                    Column(Modifier.padding(start = 12.dp, bottom = 6.dp)) {
                        provider.windows.forEach { window ->
                            WindowChoice(windowLabel(window), checked = window in chosen) { checked ->
                                onWindow(provider, window, checked)
                            }
                        }
                    }
                }
            }
            if (layout.customOrder && providers.isNotEmpty()) {
                QuietAction(stringResource(R.string.limit_providers_reset), onResetOrder)
            }
        }
    }
}

@Composable
private fun WindowChoice(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .toggleable(
                value = checked,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Checkbox,
                onValueChange = onChange
            )
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (checked) "☑" else "☐",
            color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(28.dp).clearAndSetSemantics {}
        )
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (checked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** A window's title; bare kind names (Claude sends "session", "weekly") are translated. */
@Composable
internal fun windowLabel(window: LimitWindow): String {
    val label = window.label.ifBlank { window.kind }
    if (!label.equals(window.kind, ignoreCase = true)) return label
    return when (window.kind.lowercase()) {
        "session" -> stringResource(R.string.window_session)
        "daily" -> stringResource(R.string.window_daily)
        "weekly" -> stringResource(R.string.window_weekly)
        "billing" -> stringResource(R.string.window_billing)
        else -> label
    }
}

@Composable
private fun MoveButton(glyph: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        glyph,
        color = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.25f),
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .size(44.dp)
            .semantics { contentDescription = description }
            .clickable(remember { MutableInteractionSource() }, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(top = 11.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center
    )
}

/** "Codex · Plus"; the plan tells two accounts of one provider apart. */
internal fun providerLabel(provider: LimitProvider): String =
    listOf(providerName(provider.provider), provider.planLabel).filter { it.isNotBlank() }.joinToString(" · ")

/**
 * Asks before pairing with the hub a `tokenmonitor://pair` link names. The address the
 * phone will connect to sits on its own line, left-to-right and monospace, apart from
 * the name the link supplies, so text in the name cannot reorder, imitate or cover it.
 */
@Composable
internal fun PairLinkConfirm(raw: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val link = remember(raw) { com.javis.tokenmonitor.remote.core.parsePairLink(raw) }
    if (link == null) {
        // Not a valid link: nothing to confirm; drop it.
        androidx.compose.runtime.LaunchedEffect(raw) { onDismiss() }
        return
    }
    // One pairing per link, even if Pair is tapped twice before the dialog closes.
    var confirmed by remember(raw) { mutableStateOf(false) }
    val name = link.hubName.ifBlank { "Token Monitor" }
    val label = MaterialTheme.typography.labelMedium
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pair_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.pair_confirm_body))
                Text(stringResource(R.string.pair_confirm_name), style = label, modifier = Modifier.padding(top = 8.dp))
                // First-strong isolate: the name's own direction stays inside it.
                Text("\u2068$name\u2069", maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.pair_confirm_address), style = label, modifier = Modifier.padding(top = 8.dp))
                Text(
                    "${link.host}:${link.port}",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
                    )
                )
            }
        },
        confirmButton = {
            QuietAction(stringResource(R.string.pair_action), {
                if (!confirmed) {
                    confirmed = true
                    onConfirm()
                }
            }, emphasis = true)
        },
        dismissButton = { QuietAction(stringResource(R.string.cancel), onDismiss) }
    )
}

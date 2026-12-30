package me.rerere.rikkahub.plugin.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.plugin.model.PluginScope
import me.rerere.rikkahub.plugin.model.PluginScope.Mode
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalSettings

@Composable
internal fun pluginScopeSummary(scope: PluginScope): String {
    if (scope.mode == Mode.ALL) return stringResource(R.string.plugin_scope_all)
    val assistants = LocalSettings.current.assistants
    val count = remember(assistants, scope) { scope.visibleCount(assistants) }
    return stringResource(if (scope.mode == Mode.ONLY) R.string.plugin_scope_only_count else R.string.plugin_scope_except_count, count)
}

@Composable
internal fun PluginScopeSection(plugin: PluginInfo, onToggle: (Boolean) -> Unit, onSave: suspend (PluginScope) -> Unit) {
    var editing by remember(plugin.manifest.id) { mutableStateOf(false) }
    CardGroup {
        switchItem(checked = plugin.isEnabled, onCheckedChange = onToggle) {
            Text(stringResource(R.string.plugin_scope_master))
        }
        item(
            onClick = { editing = true },
            supportingContent = { Text(pluginScopeSummary(plugin.scope)) },
            trailingContent = { Icon(HugeIcons.ArrowRight01, contentDescription = null) },
        ) { Text(stringResource(R.string.plugin_scope_title)) }
    }
    Text(
        stringResource(R.string.plugin_scope_hint),
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (editing) PluginScopeDialog(plugin.scope, onSave, onDismiss = { editing = false })
}

@Composable
private fun PluginScopeDialog(initial: PluginScope, onSave: suspend (PluginScope) -> Unit, onDismiss: () -> Unit) {
    val assistants = LocalSettings.current.assistants
    var mode by remember { mutableStateOf(initial.mode) }
    var selected by remember { mutableStateOf(initial.assistantIds) }
    var query by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val unnamed = stringResource(R.string.assistant_page_default_assistant)
    val matches = remember(assistants, query, unnamed) {
        assistants.filter { it.name.ifBlank { unnamed }.contains(query.trim(), ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.plugin_scope_title)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                items(Mode.entries) { option ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = mode == option, enabled = !saving, role = Role.RadioButton,
                            onClick = { mode = option },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = mode == option, onClick = null)
                        val label = when (option) {
                            Mode.ALL -> R.string.plugin_scope_all
                            Mode.ONLY -> R.string.plugin_scope_only
                            Mode.EXCEPT -> R.string.plugin_scope_except
                        }
                        Text(stringResource(label), Modifier.padding(start = 12.dp))
                    }
                }
                if (mode != Mode.ALL) {
                    item {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(stringResource(R.string.plugin_scope_search)) },
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(pluginScopeSummary(PluginScope(mode, selected)), Modifier.weight(1f))
                            TextButton(enabled = !saving, onClick = { selected = emptySet() }) {
                                Text(stringResource(R.string.plugin_scope_clear))
                            }
                        }
                    }
                    items(matches, key = { it.id.toString() }) { assistant ->
                        val checked = assistant.id in selected
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(
                                value = checked, enabled = !saving, role = Role.Checkbox,
                                onValueChange = { selected = if (it) selected + assistant.id else selected - assistant.id },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked, onCheckedChange = null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(assistant.name.ifBlank { unnamed }, style = MaterialTheme.typography.bodyLarge)
                                val kind = if (assistant.tavernData == null) R.string.plugin_scope_assistant else R.string.plugin_scope_card
                                Text(stringResource(kind, assistant.id.toString().take(8)), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (matches.isEmpty()) item { Text(stringResource(R.string.plugin_scope_empty)) }
                }
            }
        },
        confirmButton = {
            if (failed) Text(stringResource(R.string.plugin_scope_error), color = MaterialTheme.colorScheme.error)
            TextButton(enabled = !saving, onClick = {
                saving = true
                coroutineScope.launch {
                    try {
                        onSave(if (mode == Mode.ALL) PluginScope.All else PluginScope(mode, selected))
                        onDismiss()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed = true
                        saving = false
                    }
                }
            }) { Text(stringResource(R.string.plugin_action_save)) }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text(stringResource(R.string.plugin_action_cancel)) }
        },
    )
}

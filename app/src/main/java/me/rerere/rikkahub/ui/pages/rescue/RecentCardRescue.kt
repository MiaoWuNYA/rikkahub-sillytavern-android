package me.rerere.rikkahub.ui.pages.rescue

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import kotlin.uuid.Uuid

@Composable
internal fun RecentCardRescue(
    settings: Settings,
    store: SettingsStore,
    enabled: Boolean,
    onSavingChanged: (Boolean) -> Unit,
) {
    if (settings.init) return
    if (!settings.canEditAssistants) {
        Text(stringResource(R.string.safe_cards_unavailable), color = MaterialTheme.colorScheme.error)
        return
    }
    val cards = settings.recentImportedCards()
    val defaultName = stringResource(R.string.safe_mode_default_assistant)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var pendingRemoval by remember { mutableStateOf<Uuid?>(null) }

    fun applyAction(id: Uuid, action: CardRescueAction) {
        if (saving || !enabled) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            saving = true
            onSavingChanged(true)
            val message = try {
                // 移除后即使列表项离开组合，也要完成当前卡的启动会话清理。
                withContext(NonCancellable + Dispatchers.Default) {
                    var wasCurrent = false
                    store.update { latest ->
                        wasCurrent = latest.assistantId == id
                        latest.rescueCard(id, action)
                    }
                    if (wasCurrent) context.writeStringPreference("lastConversationId", null)
                }
                R.string.rescue_page_action_success
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                R.string.rescue_page_action_failed
            } finally {
                saving = false
                onSavingChanged(false)
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    CardGroup(title = { Text(stringResource(R.string.safe_cards_title)) }) {
        item(headlineContent = {
            Text(stringResource(if (cards.isEmpty()) R.string.safe_cards_empty else R.string.safe_cards_hint))
        })
        cards.forEach { card ->
            val label = card.rescueLabel(defaultName)
            formItem {
                Text(
                    if (settings.assistantId == card.id) stringResource(R.string.safe_mode_current_assistant, label) else label,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        enabled = enabled && !saving && !card.isDowngraded,
                        onClick = { applyAction(card.id, CardRescueAction.DOWNGRADE) },
                    ) {
                        Text(stringResource(if (card.isDowngraded) R.string.safe_cards_downgraded else R.string.safe_cards_downgrade))
                    }
                    TextButton(
                        enabled = enabled && !saving && settings.assistants.size > 1,
                        onClick = { pendingRemoval = card.id },
                    ) { Text(stringResource(R.string.safe_cards_remove)) }
                }
                if (pendingRemoval == card.id) {
                    AlertDialog(
                        onDismissRequest = { pendingRemoval = null },
                        title = { Text(stringResource(R.string.safe_cards_remove_title, label)) },
                        text = { Text(stringResource(R.string.safe_cards_remove_warning)) },
                        confirmButton = {
                            TextButton(
                                enabled = enabled && !saving && settings.assistants.size > 1,
                                onClick = {
                                    pendingRemoval = null
                                    applyAction(card.id, CardRescueAction.REMOVE)
                                },
                            ) { Text(stringResource(R.string.safe_cards_remove), color = MaterialTheme.colorScheme.error) }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingRemoval = null }) { Text(stringResource(R.string.cancel)) }
                        },
                    )
                }
            }
        }
    }
}

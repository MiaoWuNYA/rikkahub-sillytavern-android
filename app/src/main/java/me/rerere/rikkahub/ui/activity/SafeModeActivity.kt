package me.rerere.rikkahub.ui.activity

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.SheetValue
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.R
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ACTION_DATA_RESCUE
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import me.rerere.rikkahub.ui.pages.rescue.RecentCardRescue
import me.rerere.rikkahub.ui.pages.rescue.canEditAssistants
import me.rerere.rikkahub.ui.pages.rescue.rescueLabel
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.utils.CrashHandler
import me.rerere.rikkahub.utils.l10n
import org.koin.android.ext.android.inject
import kotlin.uuid.Uuid

// 盘上单个字段超过这么多字符才算「超大」：正常使用到不了这个量级，到了就可能在读写设置时撑爆内存
private const val LARGE_FIELD_MIN_CHARS = 5_000_000

class SafeModeActivity : ComponentActivity() {
    private val settingsStore by inject<SettingsStore>()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stackTrace = runCatching { CrashHandler.getStackTrace(this) }.getOrNull()
        runCatching { CrashHandler.clearCrashed(this) }
        enableEdgeToEdge()
        setContent {
            // 安全模式不读取可能已损坏的主题和配色偏好。
            MaterialExpressiveTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
                var showAssistantPicker by remember { mutableStateOf(false) }
                var readFailed by remember { mutableStateOf(false) }
                val largeFields by remember {
                    settingsStore.largeStoredFieldsFlow(LARGE_FIELD_MIN_CHARS).catch {
                        readFailed = true
                        emit(emptyList())
                    }
                }.collectAsStateWithLifecycle(emptyList())
                var pendingClearKey by remember { mutableStateOf<String?>(null) }
                var writing by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                val context = LocalContext.current

                fun writeSettings(block: suspend () -> Unit) {
                    if (writing) return
                    writing = true
                    scope.launch {
                        try {
                            block()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            Toast.makeText(context, R.string.rescue_page_action_failed, Toast.LENGTH_SHORT).show()
                        } finally {
                            writing = false
                        }
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    topBar = {
                        TopAppBar(title = { Text(stringResource(R.string.safe_mode_title)) })
                    }
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.safe_mode_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FilledTonalButton(
                            enabled = !writing,
                            onClick = {
                                startActivity(
                                    Intent(this@SafeModeActivity, RouteActivity::class.java)
                                        .setAction(ACTION_DATA_RESCUE)
                                )
                                finish()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.rescue_page_title))
                        }

                        if (readFailed && settings.init) {
                            Text(stringResource(R.string.safe_cards_unavailable), color = MaterialTheme.colorScheme.error)
                        } else if (settings.canEditAssistants) {
                            val current = settings.assistants.first { it.id == settings.assistantId }
                            Text(
                                text = stringResource(
                                    R.string.safe_mode_current_assistant,
                                    current.rescueLabel(stringResource(R.string.safe_mode_default_assistant)),
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 2,
                            )
                        }

                        Button(
                            onClick = { showAssistantPicker = true },
                            enabled = settings.canEditAssistants && !writing,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.safe_mode_switch_assistant))
                        }

                        OutlinedButton(
                            enabled = !writing,
                            onClick = {
                                startActivity(Intent(this@SafeModeActivity, RouteActivity::class.java))
                                finish()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.safe_mode_enter_app))
                        }

                        RecentCardRescue(settings, settingsStore, enabled = !writing) { writing = it }

                        if (largeFields.isNotEmpty()) {
                            CardGroup(
                                modifier = Modifier.fillMaxWidth(),
                                title = { Text(l10n("超大设置数据", "Oversized data")) },
                            ) {
                                largeFields.forEach { (key, chars) ->
                                    item(
                                        headlineContent = { Text(storedFieldLabel(key)) },
                                        supportingContent = {
                                            Text(
                                                l10n(
                                                    "%.1f 百万字符".format(chars / 1_000_000f),
                                                    "%.1f million characters".format(chars / 1_000_000f),
                                                )
                                            )
                                        },
                                        trailingContent = {
                                            FilledTonalButton(
                                                onClick = { pendingClearKey = key },
                                                enabled = !settings.init && !writing,
                                            ) {
                                                Text(l10n("清除", "Clear"))
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (stackTrace != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.safe_mode_crash_report),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                OutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("crash", stackTrace))
                                    }
                                ) {
                                    Text(stringResource(R.string.safe_mode_copy))
                                }
                            }
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 360.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                val vScroll = rememberScrollState()
                                val hScroll = rememberScrollState()
                                Text(
                                    text = stackTrace,
                                    modifier = Modifier
                                        .padding(12.dp)
                                        .verticalScroll(vScroll)
                                        .horizontalScroll(hScroll),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }

                pendingClearKey?.let { key ->
                    AlertDialog(
                        onDismissRequest = { pendingClearKey = null },
                        title = { Text(l10n("清除 ${storedFieldLabel(key)}？", "Clear ${storedFieldLabel(key)}?")) },
                        text = {
                            Text(
                                l10n(
                                    "这份数据大到读写设置时可能内存溢出。清除会把它恢复成默认值，且不可撤销。",
                                    "This data is large enough to make the app run out of memory. " +
                                        "Clearing resets it to the default and cannot be undone.",
                                )
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    pendingClearKey = null
                                    writeSettings { settingsStore.resetStoredField(key) }
                                }
                            ) {
                                Text(l10n("清除", "Clear"), color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingClearKey = null }) { Text(stringResource(R.string.cancel)) }
                        },
                    )
                }

                if (showAssistantPicker && settings.canEditAssistants) {
                    AssistantPickerSheet(
                        settings = settings,
                        onAssistantSelected = { assistantId ->
                            writeSettings {
                                settingsStore.update { latest ->
                                    check(latest.canEditAssistants && latest.assistants.any { it.id == assistantId })
                                    latest.copy(assistantId = assistantId)
                                }
                                context.writeStringPreference("lastConversationId", null)
                            }
                            showAssistantPicker = false
                        },
                        onDismiss = { showAssistantPicker = false }
                    )
                }
            }
        }
    }
}

// 认得的 key 显示成界面上的名字，其余直接显示 key
@Composable
private fun storedFieldLabel(key: String): String = when (key) {
    SettingsStore.LOREBOOKS.name -> stringResource(R.string.prompt_page_lorebook_tab)
    SettingsStore.ASSISTANTS.name -> stringResource(R.string.safe_mode_assistants)
    else -> key
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AssistantPickerSheet(
    settings: Settings,
    onAssistantSelected: (Uuid) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    var selectedTagIds by remember { mutableStateOf(emptySet<Uuid>()) }
    val filteredAssistants = remember(settings.assistants, selectedTagIds) {
        if (selectedTagIds.isEmpty()) settings.assistants
        else settings.assistants.filter { it.tags.any { id -> id in selectedTagIds } }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.8f)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.safe_mode_assistants),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            if (settings.assistantTags.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    items(settings.assistantTags.distinctBy { it.id }, key = { it.id.toString() }) { tag ->
                        FilterChip(
                            onClick = {
                                selectedTagIds = if (tag.id in selectedTagIds) {
                                    selectedTagIds - tag.id
                                } else {
                                    selectedTagIds + tag.id
                                }
                            },
                            label = { Text(tag.name.take(80), maxLines = 1) },
                            selected = tag.id in selectedTagIds,
                            shape = RoundedCornerShape(50),
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filteredAssistants, key = { it.id.toString() }) { assistant ->
                    val checked = assistant.id == settings.assistantId
                    Card(
                        onClick = {
                            scope.launch {
                                sheetState.hide()
                                onAssistantSelected(assistant.id)
                            }
                        },
                        modifier = Modifier.animateItem(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = if (checked) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surface,
                            contentColor = if (checked) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurface,
                        ),
                    ) {
                        Text(
                            text = assistant.rescueLabel(stringResource(R.string.safe_mode_default_assistant)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
    }
}

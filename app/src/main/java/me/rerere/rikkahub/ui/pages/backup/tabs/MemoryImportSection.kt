package me.rerere.rikkahub.ui.pages.backup.tabs

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.sync.MemoryBackupPreview
import me.rerere.rikkahub.data.sync.MemoryConsolidationSnapshots
import me.rerere.rikkahub.data.sync.MemoryMerge
import me.rerere.rikkahub.data.sync.mergeMemories
import me.rerere.rikkahub.data.sync.planMemoryMerge
import me.rerere.rikkahub.data.sync.readMemoryBackup
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.backup.BackupVM
import me.rerere.rikkahub.ui.pages.backup.components.BackupActionIcon
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
internal fun MemoryImportSection(vm: BackupVM, busy: Boolean, setBusy: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    var groups by remember { mutableStateOf<MemoryBackupPreview?>(null) }
    var working by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<File>>(emptyList()) }

    fun runImport(action: suspend () -> Unit) {
        if (busy || working) return
        scope.launch {
            working = true
            setBusy(true)
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                groups = null
                val reason = if (e is IllegalArgumentException || e is IllegalStateException) e.message else null
                toaster.show(reason ?: "记忆导入失败，请检查备份文件", type = ToastType.Error)
            } finally {
                working = false
                setBusy(false)
            }
        }
    }

    // A separate picker keeps this operation isolated from full restore across activity recreation.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runImport {
            groups = withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openInputStream(uri)) { "无法读取备份" }.use {
                    readMemoryBackup(context.cacheDir, it)
                }
            }
        }
    }
    CardGroup(title = { Text("记忆恢复") }) {
        item(
            onClick = if (busy) null else ({ picker.launch(arrayOf("application/zip")) }),
            headlineContent = { Text(if (working) "正在处理记忆…" else "仅导入记忆") },
            supportingContent = { Text("从本地 ZIP 预览，按助手合并。保留现有记忆、对话和设置。") },
            leadingContent = { BackupActionIcon(HugeIcons.FileImport, loading = working) },
        )
        item(
            onClick = if (busy) null else ({
                runImport {
                    history = withContext(Dispatchers.IO) {
                        MemoryConsolidationSnapshots(context.noBackupFilesDir).history()
                    }
                    if (history.isEmpty()) toaster.show("暂无整理前快照")
                }
            }),
            headlineContent = { Text("从整理前快照恢复") },
            supportingContent = { Text("每个记忆库在本机保留最近 5 份。预览后合并，同名文件另存。") },
            leadingContent = { BackupActionIcon(HugeIcons.FileImport, loading = false) },
        )
    }

    if (history.isNotEmpty()) {
        val settings by vm.settings.collectAsStateWithLifecycle()
        val format = remember { DateFormat.getDateTimeInstance() }
        AlertDialog(
            onDismissRequest = { history = emptyList() },
            title = { Text("选择整理前快照") },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(history) { file ->
                        val owner = file.parentFile!!.name
                        val label = if (owner == MemoryRepository.GLOBAL_MEMORY_ID) "全局记忆" else {
                            val name = settings.assistants.find { it.id.toString() == owner }?.name.orEmpty()
                            "${name.ifBlank { "助手" }} ${owner.take(8)}"
                        }
                        TextButton(onClick = {
                            history = emptyList()
                            runImport {
                                groups = withContext(Dispatchers.IO) {
                                    file.inputStream().use { readMemoryBackup(context.cacheDir, it) }
                                }
                            }
                        }) { Text("$label · ${format.format(Date(file.lastModified()))}") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { history = emptyList() }) { Text("取消") } },
        )
    }

    groups?.let { sources ->
        val database = koinInject<AppDatabase>()
        val settings by vm.settings.collectAsStateWithLifecycle()
        val targets = remember(settings.assistants) {
            settings.assistants.associate { assistant ->
                val id = assistant.id.toString()
                val hint = if (assistant.useGlobalMemory) "（独立库，当前使用全局）" else ""
                id to "${assistant.name.ifBlank { "未命名助手" }} ${id.take(8)}$hint"
            } + (MemoryRepository.GLOBAL_MEMORY_ID to "全局记忆（共享）")
        }
        var source by remember(sources) { mutableStateOf(sources.keys.firstOrNull()) }
        var target by remember(source) { mutableStateOf(source?.takeIf { it in targets }) }
        val files = source?.let { sources.getValue(it) }.orEmpty()
        val destination = target?.takeIf { it in targets }
        key(sources, source, destination) {
            var preview by remember { mutableStateOf<MemoryMerge?>(null) }
            LaunchedEffect(Unit) {
                if (destination != null) {
                    try {
                        preview = withContext(Dispatchers.IO) {
                            planMemoryMerge(files, destination, database.memoryDao().getFilesOfAssistant(destination))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        groups = null
                        toaster.show("无法读取目标记忆", type = ToastType.Error)
                    }
                }
            }
            val plan = preview
            AlertDialog(
                onDismissRequest = { if (!working) groups = null },
                title = { Text("仅导入记忆 · 预览") },
                text = {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (sources.isEmpty()) {
                            item { Text("没有可导入的记忆。") }
                        } else {
                            item {
                                MemoryChoice("来源助手", source, sources.mapValues { (id, rows) ->
                                    "${targets[id] ?: id} · ${rows.size} 个文件"
                                }, !working) { source = it }
                            }
                            item { MemoryChoice("合并到", destination, targets, !working) { target = it } }
                            item {
                                Text(when {
                                    destination == null -> "请选择目标助手"
                                    plan == null -> "正在核对已有记忆…"
                                    else -> "新增 ${plan.additions.size}，其中同名另存 ${plan.renamed}；跳过相同内容 ${plan.duplicates}。"
                                })
                            }
                        }
                        if (sources.skipped.isNotEmpty()) {
                            item { Text("已跳过 ${sources.skipped.size} 个文件：") }
                            items(sources.skipped) { skipped ->
                                val owner = skipped.assistantId?.let { targets[it] ?: it } ?: "未知助手"
                                Text("$owner · ${skipped.path ?: "未知路径"}：${skipped.reason}")
                            }
                        }
                        items(files) { file ->
                            Column {
                                Text(file.path)
                                Text(file.content.take(180), maxLines = 4)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !working && !plan?.additions.isNullOrEmpty(),
                        onClick = {
                            if (destination != null && plan != null) runImport {
                                withContext(Dispatchers.IO) { database.mergeMemories(files, destination, plan) }
                                groups = null
                                toaster.show("已新增 ${plan.additions.size} 个记忆文件", type = ToastType.Success)
                            }
                        },
                    ) { Text(if (working) "合并中…" else "确认合并") }
                },
                dismissButton = { TextButton(enabled = !working, onClick = { groups = null }) { Text("取消") } },
            )
        }
    }
}

@Composable
private fun MemoryChoice(
    label: String,
    selected: String?,
    choices: Map<String, String>,
    enabled: Boolean,
    select: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    TextButton(enabled = enabled, onClick = { expanded = true }) {
        Text("$label：${choices[selected] ?: "请选择"} ▾")
    }
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text(label) },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(choices.keys.toList()) { id ->
                    TextButton(onClick = { expanded = false; select(id) }) { Text(choices.getValue(id)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text("取消") } },
    )
}

package me.rerere.rikkahub.ui.pages.memory

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ui.toast.ToastType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.CheckmarkCircle02
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.memoryTitleOf
import me.rerere.rikkahub.data.repository.MemoryWriteResult
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import me.rerere.rikkahub.utils.toLocalDateTime
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import java.time.Instant

/**
 * 记忆文件的详情页：查看时按「更新时间 / 摘要 / 别名 / 正文」分段展示，编辑时也是这几项各填各的，
 * 保存时再拼回带 frontmatter 的原文。
 *
 * @param memoryId 记忆库的 id（助手 id 或全局记忆库）
 * @param path 文件路径，为 null 时新建
 */
@Composable
fun MemoryFilePage(memoryId: String, path: String?) {
    val vm: MemoryFileVM = koinViewModel(
        parameters = {
            parametersOf(memoryId, path)
        }
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val toaster = LocalToaster.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val isNew = path == null
    // 版本由原文决定。只在开始编辑或自己的保存成功时更新基准，不跟随仓库刷新。
    var originalPath by rememberSaveable { mutableStateOf<String?>(null) }
    var originalContent by rememberSaveable { mutableStateOf("") }
    val original = remember(originalPath, originalContent) {
        originalPath?.let { MemoryFile(it, originalContent, 0) }
    }
    val editing = isNew || original != null
    val file = when {
        isNew -> null
        editing -> original
        else -> (state as? MemoryFileState.Loaded)?.file
    }
    var draftPath by rememberSaveable { mutableStateOf("") }
    var draftTitle by rememberSaveable { mutableStateOf("") }
    var draftDescription by rememberSaveable { mutableStateOf("") }
    var draftAliases by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // 别名输入框里还没加进列表的那个
    var draftAliasInput by rememberSaveable { mutableStateOf("") }
    var draftBody by rememberSaveable { mutableStateOf("") }
    fun currentDraft() = MemoryFileDraft(
        draftPath, draftTitle, draftDescription, draftAliases, draftAliasInput, draftBody,
    )
    val draft = currentDraft()
    var deleteVersion by remember { mutableStateOf<String?>(null) }
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    val initialDraft = remember(file) { MemoryFileDraft.initial(file) }

    val pathConflictMessage = stringResource(R.string.memory_file_page_path_conflict)

    val normalizedDraftPath = MemoryFile.normalizePath(draftPath)
    val draftPathValid = normalizedDraftPath != null
    // 新建时还没有文件，拿路径造一个空的来拼内容
    val base = file ?: remember(normalizedDraftPath) {
        MemoryFile(path = normalizedDraftPath.orEmpty(), content = "", updatedAt = 0)
    }
    // 输入框里打了字没点添加就保存的，也算一个别名，不然就悄悄丢了
    val draftContent = remember(base, draft) {
        base.contentWith(draft.title, draft.description, draft.aliases.withAlias(draft.aliasInput), draft.body)
    }
    // 和没改过的各项拼出来的内容比，而不是和原文比：原文的 YAML 写法可能和这里拼的不一样，
    // 直接比的话什么都没改也会显示成可以保存
    val unchangedContent = remember(file) {
        file?.run { contentWith(title, description, aliases, editableBody) }
    }
    // 和仓库层一样只拦变大的超限：迁移来的旧记忆可能本来就超限，得允许分几次删小
    val currentSize = remember(file) { file?.content?.toByteArray()?.size ?: 0 }
    val draftSize = remember(draftContent, draftBody) { MemoryFileSize(draftContent, draftBody) }
    val draftContentValid = draftSize.allowsWrite(currentSize)
    val save by vm.draftSave.collectAsStateWithLifecycle()
    val inFlight = save != null
    val canSave = draftContentValid && if (isNew) draftPathValid else draftContent != unchangedContent

    fun exitEditor() {
        showDiscardDialog = false
        if (isNew) navController.popBackStack() else {
            originalPath = null
            originalContent = ""
        }
    }

    LaunchedEffect(save) {
        val request = save ?: return@LaunchedEffect
        val result = request.result ?: return@LaunchedEffect
        if (!vm.consumeSave(request)) return@LaunchedEffect
        when (result) {
            is MemoryWriteResult.Success -> {
                // 比较输入框原值，包括尚未添加的别名和路径，不能只比格式化后的文件内容。
                if (currentDraft() == request.draft) {
                    exitEditor()
                } else {
                    val saved = requireNotNull(result.file)
                    originalPath = saved.path
                    originalContent = saved.content
                }
            }
            is MemoryWriteResult.Conflict -> toaster.show(
                message = when {
                    isNew && originalPath != MemoryFile.normalizePath(request.draft.path) -> pathConflictMessage
                    result.current == null -> "文件已被删除，未保存。草稿已保留，请先复制内容再退出。"
                    else -> "文件已被修改，未覆盖最新版本。草稿已保留，请复制内容后重新编辑。"
                },
                type = ToastType.Error,
            )

            is MemoryWriteResult.Rejected -> toaster.show(message = result.reason, type = ToastType.Error)
        }
    }

    fun requestExit() {
        if (vm.draftSave.value != null) return
        if (currentDraft() != initialDraft || (isNew && original != null)) showDiscardDialog = true else exitEditor()
    }

    BackHandler(enabled = editing, onBack = ::requestExit)

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        text = (file?.title ?: MemoryFile(path = path ?: draftPath, content = "", updatedAt = 0).title)
                            .ifEmpty { stringResource(R.string.memory_file_page_new) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                subtitle = {
                    if (path != null) {
                        Text(text = file?.path ?: path, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = {
                    if (editing) {
                        MemoryToolbarAction(
                            icon = if (isNew) HugeIcons.ArrowLeft01 else HugeIcons.Cancel01,
                            description = stringResource(if (isNew) R.string.back else R.string.cancel),
                            navigation = true,
                            enabled = !inFlight,
                            onClick = ::requestExit,
                        )
                    } else {
                        BackButton()
                    }
                },
                actions = {
                    if (editing) {
                        MemoryToolbarAction(
                            icon = HugeIcons.CheckmarkCircle02,
                            description = stringResource(R.string.assistant_page_save),
                            textOnly = true,
                            enabled = canSave && !inFlight,
                            onClick = {
                                if (canSave && !inFlight) vm.saveDraft(draft, draftContent, original)
                            },
                        )
                    } else if (file != null) {
                        MemoryToolbarAction(
                            icon = HugeIcons.PencilEdit01,
                            description = stringResource(R.string.edit),
                            onClick = {
                                draftTitle = initialDraft.title
                                draftDescription = initialDraft.description
                                draftAliases = initialDraft.aliases
                                draftAliasInput = ""
                                draftBody = initialDraft.body
                                originalContent = file.content
                                originalPath = file.path
                            },
                        )
                        MemoryToolbarAction(
                            icon = HugeIcons.Delete01,
                            description = stringResource(R.string.delete),
                            onClick = { deleteVersion = file.version },
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        when {
            editing -> MemoryFileEditor(
                innerPadding = innerPadding,
                path = draftPath.takeIf { isNew },
                onPathChange = { draftPath = it },
                pathValid = draftPathValid,
                title = draftTitle,
                onTitleChange = { draftTitle = it },
                titlePlaceholder = memoryTitleOf(base.name),
                description = draftDescription,
                onDescriptionChange = { draftDescription = it },
                aliases = draftAliases,
                onAliasesChange = { draftAliases = it },
                aliasInput = draftAliasInput,
                onAliasInputChange = { draftAliasInput = it },
                body = draftBody,
                onBodyChange = { draftBody = it },
                size = draftSize,
                contentValid = draftContentValid,
            )

            file != null -> MemoryFileDetail(innerPadding = innerPadding, file = file)

            state is MemoryFileState.Missing -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.memory_file_page_missing),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    RikkaConfirmDialog(
        show = showDiscardDialog,
        title = "放弃未保存的修改？",
        confirmText = "放弃修改",
        dismissText = "继续编辑",
        onConfirm = ::exitEditor,
        onDismiss = { showDiscardDialog = false },
        text = { Text("退出编辑后，草稿内容将丢失。") },
    )

    RikkaConfirmDialog(
        show = deleteVersion != null,
        title = stringResource(R.string.confirm_delete),
        confirmText = stringResource(R.string.confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            val version = deleteVersion ?: return@RikkaConfirmDialog
            deleteVersion = null
            vm.delete(ifVersion = version) { result ->
                when (result) {
                    is MemoryWriteResult.Success -> navController.popBackStack()
                    is MemoryWriteResult.Conflict -> toaster.show(
                        message = if (result.current == null) "文件已被删除。" else "文件已被修改，未删除。请核对最新内容。",
                        type = ToastType.Error,
                    )
                    is MemoryWriteResult.Rejected -> toaster.show(message = result.reason, type = ToastType.Error)
                }
            }
        },
        onDismiss = { deleteVersion = null },
        text = {
            Text(text = file?.path ?: path.orEmpty())
        }
    )
}

@Composable
private fun MemoryToolbarAction(
    icon: ImageVector,
    description: String,
    enabled: Boolean = true,
    navigation: Boolean = false,
    textOnly: Boolean = false,
    onClick: () -> Unit,
) {
    when {
        navigation -> FilledTonalIconButton(
            onClick = onClick,
            enabled = enabled,
            shapes = IconButtonDefaults.shapes(),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = CustomColors.listItemColors.containerColor,
            ),
        ) { Icon(icon, description) }
        textOnly -> TextButton(onClick = onClick, enabled = enabled) { Text(description) }
        else -> IconButton(onClick = onClick, enabled = enabled) { Icon(icon, description) }
    }
}

@Composable
private fun MemoryFileDetail(
    innerPadding: PaddingValues,
    file: MemoryFile,
) {
    val size = remember(file) { MemoryFileSize(file.content, file.editableBody) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(innerPadding)
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp),
    ) {
        CardGroup {
            item(
                overlineContent = { Text(stringResource(R.string.memory_file_page_last_updated)) },
                headlineContent = { Text(Instant.ofEpochMilli(file.updatedAt).toLocalDateTime()) },
                supportingContent = { MemorySizeLabel(size) },
            )
            if (file.description.isNotEmpty()) {
                item(
                    overlineContent = { Text(stringResource(R.string.memory_file_page_summary)) },
                    headlineContent = { Text(file.description) },
                )
            }
            if (file.aliases.isNotEmpty()) {
                item(
                    overlineContent = { Text(stringResource(R.string.memory_file_page_aliases)) },
                    headlineContent = { Text(file.aliases.joinToString(", ")) },
                )
            }
            if (file.body.isNotBlank()) {
                formItem {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        // 和上面几项的 overline 保持一致
                        Text(
                            text = stringResource(R.string.memory_file_page_details),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        SelectionContainer {
                            MarkdownBlock(
                                content = file.displayBody,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemorySizeLabel(size: MemoryFileSize, contentValid: Boolean = true) {
    val limit = MemoryFile.MAX_BYTES / 1024
    val hint = when {
        !size.overLimit -> ""
        !contentValid -> "\n超过 $limit KiB，请缩减内容后再保存。"
        else -> "\n超过 $limit KiB，仍可分次删减，文件大小不能增加。"
    }
    Text(
        text = "正文 ${size.characters} 字 · 文件 ${size.bytes} 字节（UTF-8）/ $limit KiB$hint",
        style = MaterialTheme.typography.bodySmall,
        color = if (size.overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun MemoryEditorLayout(
    innerPadding: PaddingValues,
    size: MemoryFileSize,
    contentValid: Boolean,
    content: @Composable () -> Unit,
) {
    // 在滚动区域外处理键盘和导航栏边距，长正文滚动时仍能看到文件大小。
    Column(Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            MemorySizeLabel(size, contentValid)
        }
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) { content() }
    }
}

/**
 * @param path 新建时要填的路径，编辑已有文件时为 null
 * @param titlePlaceholder 标题留空时界面上会显示的名字，从路径推出来
 * @param aliasInput 别名输入框里还没加进 [aliases] 的那个
 * @param contentValid 拼出的文件大小是否允许保存
 */
@Composable
private fun MemoryFileEditor(
    innerPadding: PaddingValues,
    path: String?,
    onPathChange: (String) -> Unit,
    pathValid: Boolean,
    title: String,
    onTitleChange: (String) -> Unit,
    titlePlaceholder: String,
    description: String,
    onDescriptionChange: (String) -> Unit,
    aliases: List<String>,
    onAliasesChange: (List<String>) -> Unit,
    aliasInput: String,
    onAliasInputChange: (String) -> Unit,
    body: String,
    onBodyChange: (String) -> Unit,
    size: MemoryFileSize,
    contentValid: Boolean,
) {
    MemoryEditorLayout(innerPadding, size, contentValid) {
        Text(
            text = stringResource(R.string.memory_file_page_edit_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CardGroup {
            if (path != null) {
                formItem(
                    headlineContent = { Text(stringResource(R.string.memory_file_page_path)) },
                ) {
                    OutlinedTextField(
                        value = path,
                        onValueChange = onPathChange,
                        placeholder = { Text("/topics/food.md") },
                        supportingText = { Text(memoryPathHint(path)) },
                        isError = path.isNotEmpty() && !pathValid,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            formItem(
                headlineContent = { Text(stringResource(R.string.memory_file_page_title)) },
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = onTitleChange,
                    placeholder = { Text(titlePlaceholder) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            formItem(
                headlineContent = { Text(stringResource(R.string.memory_file_page_summary)) },
            ) {
                OutlinedTextField(
                    value = description,
                    onValueChange = onDescriptionChange,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            formItem(
                headlineContent = { Text(stringResource(R.string.memory_file_page_aliases)) },
            ) {
                val addAlias = {
                    onAliasesChange(aliases.withAlias(aliasInput))
                    onAliasInputChange("")
                }
                if (aliases.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        aliases.forEach { alias ->
                            InputChip(
                                selected = false,
                                onClick = { onAliasesChange(aliases - alias) },
                                label = { Text(text = alias, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = {
                                    Icon(
                                        imageVector = HugeIcons.Cancel01,
                                        contentDescription = stringResource(R.string.delete),
                                        modifier = Modifier.size(InputChipDefaults.IconSize),
                                    )
                                },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = onAliasInputChange,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addAlias() }),
                    trailingIcon = {
                        IconButton(onClick = addAlias, enabled = aliasInput.isNotBlank()) {
                            Icon(
                                imageVector = HugeIcons.Add01,
                                contentDescription = stringResource(R.string.add),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        CardGroup {
            formItem(
                headlineContent = { Text(stringResource(R.string.memory_file_page_details)) },
            ) {
                OutlinedTextField(
                    value = body,
                    onValueChange = onBodyChange,
                    isError = !contentValid,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetbrainsMono),
                    minLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

// 把输入框里的 [input] 加进别名；空的或者已经有了就不加
private fun List<String>.withAlias(input: String): List<String> {
    val alias = input.trim()
    return if (alias.isEmpty() || alias in this) this else this + alias
}

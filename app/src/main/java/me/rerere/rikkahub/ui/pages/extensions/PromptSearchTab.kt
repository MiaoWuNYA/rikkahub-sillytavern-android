package me.rerere.rikkahub.ui.pages.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.assistant.detail.EmbeddedEntryEditor
import me.rerere.rikkahub.ui.theme.CustomColors

private val PromptSource.label get() = when (this) {
    PromptSource.LOREBOOK -> R.string.prompt_search_lorebook
    PromptSource.EMBEDDED -> R.string.prompt_page_embedded_lorebook
    PromptSource.PRESET -> R.string.prompt_search_preset
    PromptSource.CARD_ORIGINAL -> R.string.prompt_search_original
}

private val PromptField.label get() = when (this) {
    PromptField.NAME -> R.string.prompt_page_name
    PromptField.DESCRIPTION -> R.string.prompt_page_description
    PromptField.CHARACTER -> R.string.prompt_search_character
    PromptField.GROUP -> R.string.prompt_page_group
    PromptField.KEYWORD -> R.string.prompt_page_keywords_label
    PromptField.SECONDARY_KEY -> R.string.prompt_page_secondary_keys_label
    PromptField.CONTENT -> R.string.prompt_page_injection_content
}

@Composable
internal fun PromptSearchTab(
    settings: Settings,
    onSave: ((Settings) -> Settings?, () -> Unit) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf<PromptSource?>(null) }
    var selected by remember { mutableStateOf<PromptSearchHit?>(null) }
    val term = query.trim()
    val list = key(term, source) { rememberLazyListState() }
    val focus = LocalFocusManager.current
    val toaster = LocalToaster.current
    val conflict = stringResource(R.string.prompt_search_conflict)
    val rawPresets = settings.huadengSettings.tavernPresets
    var results by remember(term, source, settings.lorebooks, settings.assistants, settings.modeInjections, rawPresets) {
        mutableStateOf<List<PromptSearchHit>?>(null)
    }
    LaunchedEffect(term, source, settings.lorebooks, settings.assistants, settings.modeInjections, rawPresets) {
        if (term.isBlank()) return@LaunchedEffect
        delay(180)
        val filter = source
        results = withContext(Dispatchers.Default) { settings.searchPrompts(term, filter) }
    }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.prompt_search_label)) },
            singleLine = true,
            leadingIcon = { Icon(HugeIcons.Search01, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(HugeIcons.Cancel01, stringResource(R.string.prompt_search_clear))
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf<PromptSource?>(null) + PromptSource.entries) { option ->
                FilterChip(
                    selected = option == source,
                    onClick = { source = option },
                    label = { Text(stringResource(option?.label ?: R.string.prompt_search_all)) },
                    shape = RoundedCornerShape(16.dp),
                )
            }
        }
        if (source == PromptSource.CARD_ORIGINAL) {
            Text(stringResource(R.string.prompt_search_original_hint), style = MaterialTheme.typography.bodySmall)
        }
        val hits = results
        when {
            term.isEmpty() -> Text(stringResource(R.string.prompt_search_hint), style = MaterialTheme.typography.bodyMedium)
            hits == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            hits.isEmpty() -> Text(stringResource(R.string.prompt_search_empty))
            else -> {
                Text(
                    stringResource(R.string.prompt_search_count, hits.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(
                    state = list,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(hits) { hit ->
                        PromptResultCard(hit) {
                            focus.clearFocus()
                            selected = hit
                        }
                    }
                }
            }
        }
    }
    selected?.let { hit ->
        PromptResultEditor(
            hit = hit,
            onDismiss = { selected = null },
            onSave = { edit ->
                onSave(edit) { toaster.show(conflict) }
                selected = null
            },
        )
    }
}

@Composable
private fun PromptResultCard(hit: PromptSearchHit, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = CustomColors.listItemColors.containerColor),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val source = if (hit.target is PromptTarget.RawPreset) {
                    stringResource(hit.source.label) + " · " + stringResource(R.string.code_block_preview)
                } else stringResource(hit.source.label)
                Text(
                    if (hit.path.isBlank()) source else "$source · ${hit.path}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    hit.title.ifBlank { stringResource(R.string.prompt_page_unnamed) },
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val label = stringResource(hit.match.field.label)
                val colors = MaterialTheme.colorScheme
                Text(
                    buildAnnotatedString {
                        append("$label · ")
                        val offset = length
                        append(hit.match.snippet)
                        addStyle(
                            SpanStyle(background = colors.primaryContainer, color = colors.onPrimaryContainer),
                            offset + hit.match.highlight.first,
                            offset + hit.match.highlight.last + 1,
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!hit.enabled) {
                    Text(stringResource(R.string.prompt_page_disabled), style = MaterialTheme.typography.labelSmall)
                }
            }
            Icon(HugeIcons.ArrowRight01, contentDescription = null)
        }
    }
}

@Composable
private fun PromptResultEditor(
    hit: PromptSearchHit,
    onDismiss: () -> Unit,
    onSave: ((Settings) -> Settings?) -> Unit,
) {
    val contentMatch = hit.match.range.takeIf { hit.match.field == PromptField.CONTENT }
    when (val target = hit.target) {
        is PromptTarget.RawPreset -> RawPresetPreview(target, contentMatch, onDismiss)
        is PromptTarget.Mode -> {
            var draft by remember { mutableStateOf(target.mode) }
            ModeInjectionEditSheet(
                injection = draft,
                onDismiss = onDismiss,
                onConfirm = { onSave { target.save(it, draft) } },
                initialContentMatch = contentMatch,
                onEdit = { draft = it },
            )
        }
        is PromptTarget.Book -> {
            var draft by remember { mutableStateOf(target.book) }
            LorebookEditSheet(
                book = draft,
                onDismiss = onDismiss,
                onConfirm = { onSave { target.save(it, draft) } },
                onEdit = { draft = it },
            )
        }
        is PromptTarget.Entry -> {
            var draft by remember { mutableStateOf(target.entry) }
            RegexInjectionEditDialog(
                entry = draft,
                onDismiss = onDismiss,
                onConfirm = { onSave { target.save(it, draft) } },
                initialMatch = hit.match,
                onEdit = { draft = it },
            )
        }
        is PromptTarget.Embedded -> ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(hit.path, style = MaterialTheme.typography.titleMediumEmphasized)
                val entry = target.entry
                when {
                    hit.source == PromptSource.CARD_ORIGINAL -> {
                        Text(stringResource(R.string.prompt_search_original_hint), style = MaterialTheme.typography.bodySmall)
                        SelectionContainer {
                            Column {
                                Text(hit.title)
                                if (entry != null) {
                                    Text(entry.group)
                                    Text(entry.keys.joinToString())
                                    Text(entry.secondaryKeys.joinToString())
                                }
                            }
                        }
                        PromptContentField(
                            value = entry?.content ?: target.book.description,
                            onValueChange = {},
                            initialMatch = contentMatch,
                            readOnly = true,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        )
                    }
                    entry != null -> EmbeddedEntryEditor(
                        entry = entry,
                        onUpdate = { edited -> onSave { target.saveEntry(it, edited) } },
                        onCollapse = onDismiss,
                        initialMatch = hit.match,
                    )
                    else -> {
                        var name by remember { mutableStateOf(target.book.name) }
                        var description by remember { mutableStateOf(target.book.description) }
                        Text(stringResource(R.string.prompt_page_entries_format, target.book.entries.size))
                        OutlinedTextField(
                            name, { name = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.prompt_page_name)) },
                        )
                        OutlinedTextField(
                            description, { description = it }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.prompt_page_description)) },
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onDismiss) { Text(stringResource(R.string.prompt_page_cancel)) }
                            Button(onClick = { onSave { target.saveMetadata(it, name, description) } }) {
                                Text(stringResource(R.string.prompt_page_confirm))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RawPresetPreview(target: PromptTarget.RawPreset, contentMatch: IntRange?, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val prompts = target.index?.let { listOf(target.prompts[it]) } ?: target.prompts
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SelectionContainer {
                    Column {
                        Text(target.key, style = MaterialTheme.typography.titleMediumEmphasized)
                        if (target.name.isNotBlank() && target.name != target.key) Text(target.name)
                        Text(stringResource(R.string.prompt_page_entries_format, target.prompts.size))
                    }
                }
            }
            items(prompts) { prompt ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SelectionContainer {
                        Text(prompt.name.ifBlank { stringResource(R.string.prompt_page_unnamed) }, style = MaterialTheme.typography.titleSmallEmphasized)
                    }
                    if (!prompt.enabled) Text(stringResource(R.string.prompt_page_disabled), style = MaterialTheme.typography.labelSmall)
                    PromptContentField(
                        value = prompt.content,
                        onValueChange = {},
                        initialMatch = contentMatch,
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun Modifier.revealPromptField(selected: Boolean): Modifier {
    if (!selected) return this
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(requester) {
        withFrameNanos { }
        requester.bringIntoView()
    }
    return bringIntoViewRequester(requester)
}

/** Select the body match once when opening the editor, even when it is far below the fold. */
@Composable
internal fun PromptContentField(
    value: String,
    onValueChange: (String) -> Unit,
    initialMatch: IntRange?,
    modifier: Modifier = Modifier,
    minLines: Int = 1,
    textStyle: TextStyle = LocalTextStyle.current,
    readOnly: Boolean = false,
) {
    var text by remember {
        val selection = initialMatch?.let { TextRange(it.first, it.last + 1) } ?: TextRange.Zero
        mutableStateOf(TextFieldValue(value, selection))
    }
    val focus = remember { FocusRequester() }
    OutlinedTextField(
        value = if (text.text == value) text else text.copy(text = value),
        onValueChange = {
            text = it
            if (it.text != value) onValueChange(it.text)
        },
        label = { Text(stringResource(R.string.prompt_page_injection_content)) },
        modifier = modifier.focusRequester(focus).revealPromptField(initialMatch != null),
        keyboardOptions = if (initialMatch != null) KeyboardOptions(showKeyboardOnFocus = false) else KeyboardOptions.Default,
        textStyle = textStyle,
        readOnly = readOnly,
        minLines = minLines,
    )
    LaunchedEffect(Unit) { if (initialMatch != null) focus.requestFocus() }
}

package me.rerere.rikkahub.ui.pages.extensions

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection.ModeInjection
import me.rerere.rikkahub.data.model.PromptInjection.RegexInjection
import me.rerere.rikkahub.data.model.TavernBookEntry
import me.rerere.rikkahub.data.model.TavernEmbeddedBook
import kotlin.uuid.Uuid

internal enum class PromptSource { LOREBOOK, EMBEDDED, PRESET, CARD_ORIGINAL }

internal enum class PromptField { NAME, DESCRIPTION, CHARACTER, GROUP, KEYWORD, SECONDARY_KEY, CONTENT }

internal data class PromptMatch(
    val field: PromptField,
    val range: IntRange,
    val snippet: String,
    val highlight: IntRange,
)

internal data class PromptSearchHit(
    val source: PromptSource,
    val path: String,
    val title: String,
    val enabled: Boolean,
    val match: PromptMatch,
    val target: PromptTarget,
)

// Keep the original for conflict detection. An edit must never re-create a deleted item,
// replace another book's identically named entry, or overwrite an unrelated settings change.
internal sealed interface PromptTarget {
    // Only keep displayable prompt fields. The raw object can also contain connection settings.
    data class RawPreset(val key: String, val name: String, val prompts: List<RawPrompt>, val index: Int?) : PromptTarget

    data class Mode(val mode: ModeInjection) : PromptTarget {
        fun save(latest: Settings, edited: ModeInjection): Settings? {
            if (edited.id != mode.id) return null
            return latest.copy(modeInjections = latest.modeInjections.replacing(mode, edited) ?: return null)
        }
    }

    data class Book(val book: Lorebook) : PromptTarget {
        fun save(latest: Settings, edited: Lorebook): Settings? {
            if (edited.id != book.id) return null
            return latest.copy(lorebooks = latest.lorebooks.replacing(book, edited) ?: return null)
        }
    }

    data class Entry(val bookId: Uuid, val entry: RegexInjection) : PromptTarget {
        fun save(latest: Settings, edited: RegexInjection): Settings? {
            if (edited.id != entry.id) return null
            val book = latest.lorebooks.singleOrNull { it.id == bookId } ?: return null
            val entries = book.entries.replacing(entry, edited) ?: return null
            return Book(book).save(latest, book.copy(entries = entries))
        }
    }

    // Imported character books may contain repeated numeric IDs (including 0). Use the
    // owning assistant and original position, and check the entry again before writing.
    data class Embedded(val assistantId: Uuid, val book: TavernEmbeddedBook, val index: Int?) : PromptTarget {
        val entry: TavernBookEntry? get() = index?.let { book.entries[it] }

        fun saveMetadata(latest: Settings, name: String, description: String): Settings? = update(latest) { current ->
            if (index != null || current.name != book.name || current.description != book.description) return null
            current.copy(name = name, description = description)
        }

        fun saveEntry(latest: Settings, edited: TavernBookEntry): Settings? = update(latest) { current ->
            val position = index ?: return null
            val original = book.entries[position]
            if (current.entries.getOrNull(position) != original || edited.id != original.id) return null
            current.copy(entries = current.entries.toMutableList().apply { set(position, edited) })
        }

        private inline fun update(latest: Settings, edit: (TavernEmbeddedBook) -> TavernEmbeddedBook): Settings? {
            val owner = latest.assistants.singleOrNull { it.id == assistantId } ?: return null
            val card = owner.tavernData ?: return null
            val hasMaterialized = owner.lorebookIds.any { id ->
                latest.lorebooks.any { it.id == id && it.isCharacterBook }
            }
            val current = card.embeddedBook?.takeUnless { hasMaterialized } ?: return null
            val assistant = owner.copy(tavernData = card.copy(embeddedBook = edit(current)))
            return latest.copy(assistants = latest.assistants.replacing(owner, assistant) ?: return null)
        }
    }
}

private fun <T> List<T>.replacing(original: T, edited: T): List<T>? {
    val index = indexOf(original)
    if (index < 0) return null
    return toMutableList().apply { set(index, edited) }
}

/** Literal search over the full source; only the preview is bounded. */
private fun String.matchPrompt(term: String, field: PromptField): PromptMatch? {
    val at = indexOf(term, ignoreCase = true)
    if (at < 0) return null
    var start = (at - 18).coerceAtLeast(0)
    var end = at + minOf(108, length - at)
    if (start > 0 && this[start].isLowSurrogate()) start--
    if (end < length && this[end].isLowSurrogate()) end--
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < length) "…" else ""
    val preview = prefix + substring(start, end).replace('\n', ' ').replace('\r', ' ') + suffix
    val offset = prefix.length + at - start
    return PromptMatch(field, at until at + term.length, preview, offset until offset + minOf(term.length, end - at))
}

private fun matchEntry(
    term: String,
    name: String,
    group: String,
    keys: List<String>,
    secondaryKeys: List<String>,
    content: String,
): PromptMatch? = name.matchPrompt(term, PromptField.NAME)
    ?: group.matchPrompt(term, PromptField.GROUP)
    ?: keys.firstNotNullOfOrNull { it.matchPrompt(term, PromptField.KEYWORD) }
    ?: secondaryKeys.firstNotNullOfOrNull { it.matchPrompt(term, PromptField.SECONDARY_KEY) }
    ?: content.matchPrompt(term, PromptField.CONTENT)

internal suspend fun Settings.searchPrompts(query: String, filter: PromptSource? = null): List<PromptSearchHit> {
    val term = query.trim()
    if (term.isEmpty()) return emptyList()
    val context = currentCoroutineContext()
    val hits = mutableListOf<PromptSearchHit>()
    for (book in lorebooks) {
        context.ensureActive()
        val source = PromptSource.LOREBOOK
        if (filter != null && source != filter) continue
        val parent = ""
        val metadata = book.name.matchPrompt(term, PromptField.NAME)
            ?: book.description.matchPrompt(term, PromptField.DESCRIPTION)
        if (metadata != null) {
            hits += PromptSearchHit(source, parent, book.name, book.enabled, metadata, PromptTarget.Book(book))
        }
        for (entry in book.entries) {
            context.ensureActive()
            val match = matchEntry(term, entry.name, entry.group, entry.keywords, entry.secondaryKeys, entry.content)
                ?: continue
            hits += PromptSearchHit(
                source, promptPath(parent, book.name, entry.group), entry.name, book.enabled && entry.enabled,
                match, PromptTarget.Entry(book.id, entry),
            )
        }
    }
    for (assistant in assistants) {
        if (filter == PromptSource.LOREBOOK || filter == PromptSource.PRESET) break
        context.ensureActive()
        val card = assistant.tavernData ?: continue
        val book = card.embeddedBook ?: continue
        // Materialized copies live in lorebooks above. Keep the card export snapshot separate.
        val original = assistant.lorebookIds.any { id -> lorebooks.any { it.id == id && it.isCharacterBook } }
        if (original != (filter == PromptSource.CARD_ORIGINAL)) continue
        val source = if (original) PromptSource.CARD_ORIGINAL else PromptSource.EMBEDDED
        val owner = assistant.name.ifBlank { card.name }
        val metadata = book.name.matchPrompt(term, PromptField.NAME)
            ?: book.description.matchPrompt(term, PromptField.DESCRIPTION)
            ?: owner.matchPrompt(term, PromptField.CHARACTER)
            ?: card.name.matchPrompt(term, PromptField.CHARACTER)
        if (metadata != null) {
            hits += PromptSearchHit(
                source, owner, book.name, true, metadata, PromptTarget.Embedded(assistant.id, book, null),
            )
        }
        for ((index, entry) in book.entries.withIndex()) {
            context.ensureActive()
            val match = matchEntry(term, entry.comment, entry.group, entry.keys, entry.secondaryKeys, entry.content)
                ?: continue
            hits += PromptSearchHit(
                source, promptPath(owner, book.name, entry.group), entry.comment.ifBlank { entry.keys.firstOrNull().orEmpty() },
                !entry.disable, match, PromptTarget.Embedded(assistant.id, book, index),
            )
        }
    }
    if (filter != null && filter != PromptSource.PRESET) return hits
    for (mode in modeInjections) {
        context.ensureActive()
        val group = mode.presetGroup.orEmpty()
        val match = mode.name.matchPrompt(term, PromptField.NAME)
            ?: group.matchPrompt(term, PromptField.GROUP)
            ?: mode.content.matchPrompt(term, PromptField.CONTENT) ?: continue
        hits += PromptSearchHit(PromptSource.PRESET, group, mode.name, mode.enabled, match, PromptTarget.Mode(mode))
    }
    if (huadengSettings.tavernPresets.isNotEmpty()) hits += searchRawPresets(term)
    return hits
}

private fun promptPath(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString(" › ")

internal data class RawPrompt(val name: String, val content: String, val enabled: Boolean)

private fun JsonElement.presetObject(): JsonObject? = when (this) {
    is JsonObject -> this
    is JsonPrimitive -> if (isString) runCatching { Json.parseToJsonElement(content) as? JsonObject }.getOrNull() else null
    else -> null
}

private fun JsonObject.text(key: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

// Allowlist only: never search serialized JSON, settings, extensions, or arbitrary nested fields.
private suspend fun JsonObject.rawPrompts(): List<RawPrompt> {
    val context = currentCoroutineContext()
    val prompts = mutableListOf<RawPrompt>()
    for (field in listOf("prompts", "prompts_unused")) {
        val entries = this[field] as? JsonArray ?: continue
        for (item in entries) {
            context.ensureActive()
            val prompt = item as? JsonObject ?: continue
            if ((prompt["marker"] as? JsonPrimitive)?.booleanOrNull == true) continue
            val name = prompt.text("name")
            val content = prompt.text("content")
            if (name.isBlank() && content.isBlank()) continue
            val enabled = field == "prompts" && (prompt["enabled"] as? JsonPrimitive)?.booleanOrNull != false
            prompts += RawPrompt(name, content, enabled)
        }
    }
    // Legacy Chat Completion presets use flat fields instead of a prompts array.
    for (field in listOf("main_prompt", "nsfw_prompt", "jailbreak_prompt", "impersonation_prompt", "system_prompt")) {
        val content = text(field)
        if (content.isBlank()) continue
        val enabled = field != "nsfw_prompt" || (this["nsfw_toggle"] as? JsonPrimitive)?.booleanOrNull == true
        prompts += RawPrompt(field, content, enabled)
    }
    return prompts
}

private suspend fun Settings.searchRawPresets(term: String): List<PromptSearchHit> {
    val context = currentCoroutineContext()
    val hits = mutableListOf<PromptSearchHit>()
    val books = emptyMap<String?, List<Lorebook>>()
    val modes = modeInjections.filterNot { it.presetGroup.isNullOrBlank() }.groupBy { it.presetGroup }
    for ((key, value) in huadengSettings.tavernPresets) {
        context.ensureActive()
        val root = value.presetObject() ?: continue
        val name = root.text("name")
        val prompts = root.rawPrompts()
        val groupBooks = books[key].orEmpty()
        val groupModes = modes[key].orEmpty()
        val path = promptPath(key, name.takeUnless { it == key }.orEmpty())
        val keyMatch = key.matchPrompt(term, PromptField.NAME)
        val nameMatch = name.matchPrompt(term, PromptField.NAME)
        val metadata = keyMatch ?: nameMatch
        val alreadyListed = (keyMatch != null && (groupBooks.isNotEmpty() || groupModes.isNotEmpty())) ||
            (nameMatch != null && groupBooks.any { it.name == name })
        if (metadata != null && !alreadyListed) {
            hits += PromptSearchHit(
                PromptSource.PRESET, if (name.isNotBlank() && name != key) key else "", name.ifBlank { key },
                true, metadata, PromptTarget.RawPreset(key, name, prompts, null),
            )
        }
        // A group may have been only partially imported. Suppress mirrored bodies in that
        // group, while retaining unimported prompts and copies in independent presets.
        val materialized = mutableMapOf<String, MutableSet<String>>()
        for (book in groupBooks) {
            for (entry in book.entries) {
                context.ensureActive()
                materialized.getOrPut(entry.content) { mutableSetOf() }.add(entry.name)
            }
        }
        for (mode in groupModes) {
            materialized.getOrPut(mode.content) { mutableSetOf() }.add(mode.name)
        }
        for ((index, prompt) in prompts.withIndex()) {
            context.ensureActive()
            val title = prompt.name.matchPrompt(term, PromptField.NAME)
            val match = title ?: prompt.content.matchPrompt(term, PromptField.CONTENT) ?: continue
            val names = materialized[prompt.content]
            if (names != null && (title == null || prompt.name in names)) continue
            hits += PromptSearchHit(
                PromptSource.PRESET, path, prompt.name, prompt.enabled, match, PromptTarget.RawPreset(key, name, prompts, index),
            )
        }
    }
    return hits
}

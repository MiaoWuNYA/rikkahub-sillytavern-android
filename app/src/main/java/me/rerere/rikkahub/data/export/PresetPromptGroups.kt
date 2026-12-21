package me.rerere.rikkahub.data.export

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.LorebookCategory
import me.rerere.rikkahub.data.model.LorebookOrderNode
import me.rerere.rikkahub.data.model.PromptInjection

private fun JsonElement?.stringValue(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content

private fun JsonElement?.groups(): List<JsonObject> =
    (this as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

private fun JsonObject.category(): LorebookCategory? =
    this["name"].stringValue()?.let { LorebookCategory(name = it.trim()) }

/** Resolve extension references only after the normal marker/content filters have run. */
internal fun groupedPresetBook(
    prompts: List<Pair<String, PromptInjection.RegexInjection>>,
    extensions: JsonObject?,
): Lorebook {
    val toolkit = (extensions?.get("baibaiToolkit") as? JsonObject)
        ?.get("presetPromptGroups") as? JsonObject
    val definitions = buildMap {
        for (group in toolkit?.get("groups").groups()) {
            putIfAbsent(group["id"].stringValue() ?: continue, group.category() ?: continue)
        }
    }
    val membership = mutableMapOf<String, LorebookCategory>()
    val assignments = toolkit?.get("prompts") as? JsonObject
    for ((identifier, _) in prompts) {
        val assignment = assignments?.get(identifier) as? JsonObject
        val category = definitions[assignment?.get("groupId").stringValue()] ?: continue
        if (identifier.isNotBlank()) membership[identifier] = category
    }

    // A stale or malformed toolkit section must not mask usable entryGrouping data.
    if (membership.isEmpty()) {
        for (group in extensions?.get("entryGrouping").groups()) {
            val category = group.category() ?: continue
            val members = group["memberIdentifiers"] as? JsonArray ?: continue
            for (member in members) membership.putIfAbsent(member.stringValue() ?: continue, category)
        }
    }

    // One root represents one contiguous run. Gathering separated runs into a folder
    // would reorder the final Prompt, so leave only those ambiguous groups unclassified.
    val runs = mutableSetOf<LorebookCategory>()
    val split = mutableSetOf<LorebookCategory>()
    var previous: LorebookCategory? = null
    for ((identifier, _) in prompts) {
        val category = membership[identifier]
        if (category != null && category != previous && !runs.add(category)) split.add(category)
        previous = category
    }
    val categories = runs - split
    if (categories.isEmpty()) return Lorebook(entries = prompts.map { it.second })

    val roots = mutableListOf<LorebookOrderNode>()
    val entries = prompts.map { (identifier, entry) ->
        val category = membership[identifier]?.takeIf { it in categories }
        val node = category?.let { LorebookOrderNode(categoryId = it.id) }
            ?: LorebookOrderNode(entryId = entry.id)
        if (roots.lastOrNull() != node) roots.add(node)
        entry.copy(categoryId = category?.id)
    }
    return Lorebook(entries = entries, categories = categories.toList(), rootOrder = roots)
}

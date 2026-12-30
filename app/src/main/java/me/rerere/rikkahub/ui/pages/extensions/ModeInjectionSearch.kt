package me.rerere.rikkahub.ui.pages.extensions

import me.rerere.rikkahub.data.model.PromptInjection.ModeInjection

internal fun List<ModeInjection>.searchModeInjections(query: String): List<ModeInjection> {
    val term = query.trim()
    if (term.isEmpty()) return this
    return filter {
        it.name.contains(term, ignoreCase = true) ||
            it.presetGroup?.contains(term, ignoreCase = true) == true ||
            it.content.contains(term, ignoreCase = true)
    }
}

internal fun List<ModeInjection>.setModesEnabled(matches: List<ModeInjection>, enabled: Boolean): List<ModeInjection> {
    val ids = matches.mapTo(mutableSetOf()) { it.id }
    return map { if (it.id in ids) it.copy(enabled = enabled) else it }
}

internal fun List<ModeInjection>.moveModeInjection(query: String, fromKey: Any, toKey: Any): List<ModeInjection>? {
    if (query.isNotBlank()) return null
    val from = indexOfFirst { it.id == fromKey }
    val to = indexOfFirst { it.id == toKey }
    if (from < 0 || to < 0 || from == to) return null
    return toMutableList().apply { add(to, removeAt(from)) }
}

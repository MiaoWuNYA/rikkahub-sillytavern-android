package me.rerere.rikkahub.ui.pages.rescue

import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.FrontendCardMode
import kotlin.uuid.Uuid

internal val Settings.canEditAssistants: Boolean
    get() = !init && SettingsStore.ASSISTANTS.name !in failedFields &&
        SettingsStore.SELECT_ASSISTANT.name !in failedFields && assistants.any { it.id == assistantId }

// 旧备份没有本机导入时间，同批或旧卡保持列表倒序。安全模式只保留五项，避免排序整个列表。
internal fun Settings.recentImportedCards(): List<Assistant> {
    if (!canEditAssistants) return emptyList()
    val recent = ArrayList<Assistant>(6)
    for (card in assistants.asReversed()) {
        if (card.tavernData == null) continue
        val index = recent.indexOfFirst { (it.cardImportedAtMillis ?: 0) < (card.cardImportedAtMillis ?: 0) }
        if (index >= 0) recent.add(index, card) else if (recent.size < 5) recent.add(card)
        if (recent.size > 5) recent.removeAt(5)
    }
    return recent
}

// 仅显示有长度限制的纯文本；短 ID 用于区分同名卡片。
internal fun Assistant.rescueLabel(defaultName: String): String {
    val label = name.take(80).ifBlank { tavernData?.name.orEmpty().take(80) }
        .replace('\n', ' ').replace('\r', ' ').trim()
    val shortId = id.toString().take(8)
    return "${label.ifEmpty { defaultName }} · $shortId"
}

internal val Assistant.isDowngraded: Boolean
    get() = frontendCardMode == FrontendCardMode.NATIVE && !frontendCardPreferred && !regexesEnabled

internal enum class CardRescueAction { DOWNGRADE, REMOVE }

// 在 SettingsStore.update 内校验最新列表，避免写回打开确认框时的快照。
internal fun Settings.rescueCard(id: Uuid, action: CardRescueAction): Settings {
    check(canEditAssistants)
    val target = assistants.single { it.id == id }
    check(target.tavernData != null)
    return when (action) {
        CardRescueAction.DOWNGRADE -> copy(
            assistants = assistants.map {
                if (it.id != id) it else it.copy(
                    frontendCardMode = FrontendCardMode.NATIVE,
                    frontendCardPreferred = false,
                    regexesEnabled = false,
                )
            },
        )
        CardRescueAction.REMOVE -> {
            val remaining = assistants.filterNot { it.id == id }
            check(remaining.isNotEmpty())
            val selected = if (assistantId != id) assistantId else {
                (remaining.firstOrNull { it.tavernData == null } ?: remaining.first()).id
            }
            copy(assistants = remaining, assistantId = selected)
        }
    }
}

package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.CustomThoughtSettings

/** 只从助手正文副本中排除完整的自定义思考段。 */
fun List<UIMessage>.withoutCustomThoughtForRequest(settings: CustomThoughtSettings): List<UIMessage> {
    if (!settings.enabled || !settings.excludeFromRequests) return this
    return map { message ->
        if (message.role != MessageRole.ASSISTANT) return@map message
        message.copy(parts = message.parts.map partMap@{ part ->
            if (part !is UIMessagePart.Text) return@partMap part
            val matches = findCustomThoughts(part.text, settings)
            if (matches.isEmpty()) return@partMap part
            part.copy(text = buildString {
                var cursor = 0
                for (match in matches) {
                    append(part.text, cursor, match.start)
                    cursor = match.endExclusive
                }
                append(part.text, cursor, part.text.length)
            })
        })
    }
}

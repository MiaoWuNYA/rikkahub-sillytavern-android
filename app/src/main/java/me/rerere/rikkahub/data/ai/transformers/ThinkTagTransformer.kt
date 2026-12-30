package me.rerere.rikkahub.data.ai.transformers

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.findThoughtBlocks
import kotlin.time.Clock
import kotlin.time.Instant

private val THINKING_TAGS = listOf("think", "thinking", "thought").map { "<$it>" to "</$it>" }

// 部分供应商不会返回reasoning parts, 所以需要这个transformer
object ThinkTagTransformer : OutputMessageTransformer {
    override suspend fun visualTransform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        return messages.transformThinkTags(
            now = Clock.System.now(),
            generationFinished = false,
        )
    }

    override suspend fun onGenerationFinish(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        return messages.transformThinkTags(
            now = Clock.System.now(),
            generationFinished = true,
        )
    }
}

internal fun List<UIMessage>.transformThinkTags(
    now: Instant,
    generationFinished: Boolean,
): List<UIMessage> = map { message ->
    if (message.role != MessageRole.ASSISTANT) {
        return@map message
    }
    val parts = buildList<UIMessagePart> {
        var hasBody = false
        for (part in message.parts) {
            if (part !is UIMessagePart.Text) {
                add(if (generationFinished && part is UIMessagePart.Reasoning && part.finishedAt == null) {
                    part.copy(finishedAt = now)
                } else part)
                continue
            }
            val text = part.text
            val blocks = findThoughtBlocks(text, THINKING_TAGS, allowUnclosed = true, ignoreCase = true, allowEmpty = true)
            var cursor = 0
            // 签名只随第一个正文片段保留一次，不复制到合成的推理段。
            var metadata = part.metadata
            for (block in blocks) {
                val before = text.substring(cursor, block.start)
                // 正文中孤立的开标签可能只是说明文字。
                if (!block.closed && (hasBody || before.isNotBlank())) {
                    val startsLine = '\n' in before && before.substringAfterLast('\n').isBlank()
                    if (generationFinished || (!startsLine && cursor == 0)) break
                }
                if (before.isNotEmpty() && (hasBody || before.isNotBlank())) {
                    add(UIMessagePart.Text(before, metadata))
                    metadata = null
                    hasBody = true
                }
                add(UIMessagePart.Reasoning(
                    reasoning = block.content.trim(),
                    createdAt = message.createdAt.toInstant(TimeZone.currentSystemDefault()),
                    finishedAt = if (generationFinished || block.closed) now else null,
                ))
                cursor = block.endExclusive
            }
            if (cursor == 0) add(part)
            else if (cursor < text.length || metadata != null) add(UIMessagePart.Text(text.substring(cursor), metadata))
            if (!hasBody && text.substring(cursor).isNotBlank()) hasBody = true
        }
    }
    if (parts == message.parts) message else message.copy(parts = parts)
}

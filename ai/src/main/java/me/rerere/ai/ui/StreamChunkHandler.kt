package me.rerere.ai.ui

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.merge
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.util.json
import kotlin.time.Clock

/**
 * 将 Provider 产生的通用流事件合并为一条 [UIMessage]。
 *
 * 文本、推理和图片可能交错到达，因此不能只更新最后一个 part。本类会在收到对应的 `Start`
 * 事件时，记录事件 id 在 [UIMessage.parts] 中的位置；后续 `Delta`、`Snapshot` 和 `End`
 * 事件再通过同一 id 定位并更新该 part。本地工具的协议 id 只在本次响应内定位；
 * 服务端工具则可能在下一次请求中才返回结果（如 Claude 的 pause_turn）。
 *
 * [handle] 不会修改传入的消息列表，而是返回包含更新后消息的新列表。如果列表末尾不是助手
 * 消息，第一个事件会自动创建一条空的助手消息。收到 [StreamChunk.Finish] 后，会标记消息完成
 * 并清除内部状态。
 *
 * ## 工作过程
 *
 * 1. 接收一个 [StreamChunk]，检查消息列表非空。
 * 2. 如果列表末尾不是助手消息，创建一条带有当前 [model] id 的空助手消息。
 * 3. 根据事件类型更新助手消息：
 *    - `TextStart/Delta/End`：创建、追加并结束文本 part。
 *    - `ReasoningStart/Delta/End`：创建、追加并标记推理 part 的完成时间。
 *    - `ToolCallStart/Delta/End`：按调用 id 创建工具 part，并逐步拼接工具名和输入参数。
 *    - `ServerToolStart/InputDelta/InputEnd/End`：追踪服务端工具的 JSON 输入、结果和状态。
 *    - `ImageStart/Delta/End`：创建图片 part，并逐步追加 Base64 数据。
 *    - `ImageSnapshot`：用最新的完整 Base64 快照替换同 id 图片的旧数据。
 *    - `Annotations`：追加并去重消息注解。
 *    - `Usage`：将本次用量合并到消息已有的 Token 用量中。
 *    - `Finish`：设置消息完成时间，结束尚未关闭的推理 part，并清空事件索引。
 * 4. 使用 [UIMessage.copy] 生成更新后的助手消息，将其替换到列表末尾并返回新列表。
 *
 * 一段文本流的典型调用顺序如下：
 *
 * ```
 * TextStart(id) -> TextDelta(id, ...) -> TextDelta(id, ...) -> TextEnd(id) -> Finish
 * ```
 *
 * [StreamChunk.Finish] 只代表响应流正常结束，并不保证一定到达。网络错误、协议解析失败或上层取消
 * Flow 时，流可能直接异常结束。此时已经合并的内容仍然保留，但消息的 `finishedAt` 可能为空，尚未
 * 收到 `ReasoningEnd` 的推理 part 也不会由本类自动结束。调用方应在 Flow 的完成或异常处理中执行
 * 必要的 UI 收尾，并丢弃当前 handler；不要将它复用于下一条响应流。
 *
 * 该类保存着一次响应流的合并状态，不是无状态转换器。每条并发响应流都必须使用独立实例，且
 * 事件应按 Provider 产生的顺序交给同一实例处理。
 */
class StreamChunkHandler(private val model: Model? = null) {
    // Map 的值是对应 part 在当前助手消息 parts 列表中的下标。
    private val textPartIndexes = mutableMapOf<String, Int>()
    private val reasoningPartIndexes = mutableMapOf<String, Int>()
    private val imagePartIndexes = mutableMapOf<String, Int>()
    private val toolPartIndexes = mutableMapOf<String, Int>()
    private val serverToolPartIndexes = mutableMapOf<String, Int>()
    private val serverToolInputBuffers = mutableMapOf<String, StringBuilder>()
    private var firstChunk = true

    /**
     * 将一个 [chunk] 合并进消息列表末尾的助手消息，并返回新的消息列表。
     *
     * @throws IllegalArgumentException 当 [messages] 为空时抛出
     */
    fun handle(messages: List<UIMessage>, chunk: StreamChunk): List<UIMessage> {
        require(messages.isNotEmpty()) { "messages must not be empty" }

        val targetMessages = if (messages.last().role != MessageRole.ASSISTANT) {
            messages + UIMessage(modelId = model?.id, role = MessageRole.ASSISTANT, parts = emptyList())
        } else {
            messages
        }
        // A handler belongs to one request. Only its first event can inherit a previous step's reason.
        val target = targetMessages.last()
        if (firstChunk) {
            target.parts.forEachIndexed { index, part ->
                if (part is UIMessagePart.ServerTool && !part.isFinished) {
                    serverToolPartIndexes[part.toolCallId] = index
                }
            }
        }
        val base = if (firstChunk && target.finishReason != null) target.copy(finishReason = null) else target
        val updatedMessage = append(base, chunk)
        firstChunk = false
        return targetMessages.dropLast(1) + updatedMessage
    }

    private fun append(message: UIMessage, chunk: StreamChunk): UIMessage = with(message) {
        when (chunk) {
            is StreamChunk.TextStart -> {
                if (chunk.id in textPartIndexes) {
                    this
                } else {
                    copy(parts = parts + UIMessagePart.Text("", chunk.metadata)).also {
                        textPartIndexes[chunk.id] = parts.size
                    }
                }
            }
            is StreamChunk.TextDelta -> {
                val index = textPartIndexes[chunk.id]
                val text = index?.let { parts.getOrNull(it) as? UIMessagePart.Text }
                // 容忍 Provider 未发送 Start：首次收到 Delta 时直接创建对应 part。
                if (index == null || text == null || text.hasDifferentGoogleSignature(chunk.metadata)) {
                    copy(parts = parts + UIMessagePart.Text(chunk.text, chunk.metadata)).also {
                        textPartIndexes[chunk.id] = parts.size
                    }
                } else {
                    copy(parts = parts.toMutableList().apply {
                        set(
                            index,
                            text.copy(
                                text = text.text + chunk.text,
                                metadata = mergeMetadata(text.metadata, chunk.metadata),
                            )
                        )
                    })
                }
            }

            is StreamChunk.TextEnd -> this.also { textPartIndexes.remove(chunk.id) }
            is StreamChunk.ReasoningStart -> {
                if (chunk.id in reasoningPartIndexes) {
                    this
                } else {
                    copy(parts = parts + UIMessagePart.Reasoning(
                        reasoning = "",
                        createdAt = Clock.System.now(),
                        finishedAt = null,
                        metadata = chunk.metadata,
                        reasoningType = chunk.reasoningType,
                    )).also { reasoningPartIndexes[chunk.id] = parts.size }
                }
            }

            is StreamChunk.ReasoningDelta -> {
                val index = reasoningPartIndexes[chunk.id]
                val previous = index?.let { parts.getOrNull(it) as? UIMessagePart.Reasoning }
                if (index == null || previous == null || previous.hasDifferentGoogleSignature(chunk.metadata)) {
                    val now = Clock.System.now()
                    val completed = if (index != null && previous != null) parts.toMutableList().apply {
                        set(index, previous.copy(finishedAt = previous.finishedAt ?: now))
                    } else parts
                    copy(parts = completed + UIMessagePart.Reasoning(
                        reasoning = chunk.text,
                        createdAt = now,
                        finishedAt = null,
                        metadata = chunk.metadata,
                        reasoningType = chunk.reasoningType,
                    )).also { reasoningPartIndexes[chunk.id] = parts.size }
                } else {
                    copy(parts = parts.toMutableList().apply {
                        set(index, previous.copy(
                            reasoning = previous.reasoning + chunk.text,
                            metadata = mergeMetadata(previous.metadata, chunk.metadata),
                            reasoningType = chunk.reasoningType,
                        ))
                    })
                }
            }

            is StreamChunk.ReasoningEnd -> {
                val index = reasoningPartIndexes.remove(chunk.id)
                if (index == null || parts.getOrNull(index) !is UIMessagePart.Reasoning) {
                    this
                } else {
                    copy(parts = parts.toMutableList().apply {
                        val reasoning = get(index) as UIMessagePart.Reasoning
                        set(index, reasoning.copy(
                            finishedAt = Clock.System.now(),
                            metadata = mergeMetadata(reasoning.metadata, chunk.metadata),
                        ))
                    })
                }
            }

            is StreamChunk.ToolCallStart -> {
                if (chunk.id in toolPartIndexes) {
                    this
                } else {
                    copy(parts = parts + UIMessagePart.Tool(
                        toolCallId = chunk.id,
                        toolName = chunk.toolName,
                        input = "",
                        metadata = chunk.metadata,
                    )).also { toolPartIndexes[chunk.id] = parts.size }
                }
            }

            is StreamChunk.ToolCallDelta -> updateTool(chunk.id) { part ->
                part.copy(
                    toolName = part.toolName + chunk.toolNameDelta,
                    input = part.input + chunk.inputDelta,
                    metadata = chunk.metadata ?: part.metadata,
                )
            }

            // 服务端执行的结果可以在 ToolCallEnd 之后到达，索引保留到 Finish。
            is StreamChunk.ToolCallEnd -> this
            is StreamChunk.ToolCallOutput -> updateTool(chunk.id) { part ->
                part.copy(output = listOf(UIMessagePart.Text(chunk.output)))
            }
            is StreamChunk.ServerToolStart -> {
                if (chunk.id !in serverToolPartIndexes) {
                    copy(parts = parts + UIMessagePart.ServerTool(
                        toolCallId = chunk.id,
                        toolName = chunk.toolName,
                        input = chunk.input,
                        status = ServerToolStatus.IN_PROGRESS,
                        metadata = chunk.metadata,
                    )).also { serverToolPartIndexes[chunk.id] = parts.size }
                } else {
                    updateServerTool(chunk.id) { tool ->
                        tool.copy(
                            toolName = chunk.toolName.ifBlank { tool.toolName },
                            input = chunk.input ?: tool.input,
                            metadata = mergeMetadata(tool.metadata, chunk.metadata),
                        )
                    }
                }
            }

            is StreamChunk.ServerToolInputDelta -> {
                val buffer = serverToolInputBuffers.getOrPut(chunk.id) { StringBuilder() }
                buffer.append(chunk.inputDelta)
                updateServerTool(chunk.id) { tool ->
                    tool.copy(metadata = mergeMetadata(tool.metadata, chunk.metadata))
                }
            }

            is StreamChunk.ServerToolInputEnd -> {
                val input = serverToolInputBuffers.remove(chunk.id)?.toString()?.takeIf { it.isNotBlank() }
                    ?.let(::parseServerToolJson)
                if (input == null) this else updateServerTool(chunk.id) { it.copy(input = input) }
            }

            is StreamChunk.ServerToolEnd -> {
                val bufferedInput = serverToolInputBuffers.remove(chunk.id)?.toString()?.takeIf { it.isNotBlank() }
                    ?.let(::parseServerToolJson)
                if (chunk.id !in serverToolPartIndexes) {
                    copy(parts = parts + UIMessagePart.ServerTool(
                        toolCallId = chunk.id,
                        toolName = "",
                        input = chunk.input ?: bufferedInput,
                        output = chunk.output,
                        status = chunk.status,
                        metadata = chunk.metadata,
                    )).also { serverToolPartIndexes[chunk.id] = parts.size }
                } else {
                    updateServerTool(chunk.id) { tool ->
                        tool.copy(
                            input = chunk.input ?: bufferedInput ?: tool.input,
                            output = chunk.output ?: tool.output,
                            status = chunk.status,
                            metadata = mergeMetadata(tool.metadata, chunk.metadata),
                        )
                    }
                }
            }
            is StreamChunk.ImageStart -> {
                if (chunk.id in imagePartIndexes) {
                    this
                } else {
                    copy(parts = parts + UIMessagePart.Image(
                        url = "data:${chunk.mimeType};base64,",
                        metadata = chunk.metadata,
                    )).also { imagePartIndexes[chunk.id] = parts.size }
                }
            }

            is StreamChunk.ImageDelta -> {
                val index = imagePartIndexes[chunk.id]
                if (index == null || parts.getOrNull(index) !is UIMessagePart.Image) {
                    copy(parts = parts + UIMessagePart.Image(chunk.data, chunk.metadata)).also {
                        imagePartIndexes[chunk.id] = parts.size
                    }
                } else {
                    copy(parts = parts.toMutableList().apply {
                        val image = get(index) as UIMessagePart.Image
                        set(index, image.copy(
                            url = image.url + chunk.data,
                            metadata = chunk.metadata ?: image.metadata,
                        ))
                    })
                }
            }

            is StreamChunk.ImageSnapshot -> {
                val index = imagePartIndexes[chunk.id]
                if (index == null || parts.getOrNull(index) !is UIMessagePart.Image) {
                    copy(
                        parts = parts + UIMessagePart.Image(
                            url = "data:image/png;base64,${chunk.data}",
                            metadata = chunk.metadata,
                        )
                    ).also { imagePartIndexes[chunk.id] = parts.size }
                } else {
                    copy(parts = parts.toMutableList().apply {
                        val image = get(index) as UIMessagePart.Image
                        // Snapshot 是一张完整的可渲染图片，只替换 data URL 的数据部分；
                        // 与 ImageDelta 不同，它不会把数据追加到上一帧之后。
                        val dataUrlPrefix = image.url.substringBefore(",").takeIf { it.startsWith("data:") }
                            ?: "data:image/png;base64"
                        set(index, image.copy(
                            url = "$dataUrlPrefix,${chunk.data}",
                            metadata = chunk.metadata ?: image.metadata,
                        ))
                    })
                }
            }

            is StreamChunk.ImageEnd -> this.also { imagePartIndexes.remove(chunk.id) }
            is StreamChunk.Annotations -> copy(annotations = (annotations + chunk.annotations).distinct())
            is StreamChunk.Usage -> copy(usage = usage.merge(chunk.usage))
            is StreamChunk.Finish -> copy(
                finishReason = finishReason.withFinishReason(chunk.finishReason),
                finishedAt = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            ).finishReasoning().also {
                // Finish 同时结束尚未显式结束的 reasoning，并释放本次响应流的索引状态。
                textPartIndexes.clear()
                reasoningPartIndexes.clear()
                imagePartIndexes.clear()
                toolPartIndexes.clear()
                serverToolPartIndexes.clear()
                serverToolInputBuffers.clear()
            }
        }
    }

    private fun UIMessage.updateTool(
        id: String,
        transform: (UIMessagePart.Tool) -> UIMessagePart.Tool,
    ): UIMessage {
        val index = toolPartIndexes[id] ?: return this
        val tool = parts.getOrNull(index) as? UIMessagePart.Tool ?: return this
        return copy(parts = parts.toMutableList().apply { set(index, transform(tool)) })
    }

    private fun UIMessage.updateServerTool(
        id: String,
        transform: (UIMessagePart.ServerTool) -> UIMessagePart.ServerTool,
    ): UIMessage {
        val index = serverToolPartIndexes[id] ?: return this
        val tool = parts.getOrNull(index) as? UIMessagePart.ServerTool ?: return this
        return copy(parts = parts.toMutableList().apply { set(index, transform(tool)) })
    }
}

private fun parseServerToolJson(value: String) = runCatching {
    json.parseToJsonElement(value)
}.getOrElse { JsonPrimitive(value) }

private fun UIMessagePart.hasDifferentGoogleSignature(incoming: JsonObject?): Boolean {
    val signature = incoming?.get("thoughtSignature") ?: return false
    val current = metadata?.get("thoughtSignature") ?: return false
    return current != signature
}

private fun mergeMetadata(old: JsonObject?, new: JsonObject?): JsonObject? = when {
    old == null -> new
    new == null -> old
    else -> JsonObject(old + new)
}

fun List<UIMessage>.handleTextGenerationResult(
    result: TextGenerationResult,
    model: Model? = null,
): List<UIMessage> {
    require(isNotEmpty()) { "messages must not be empty" }
    val incoming = result.message.copy(
        finishReason = result.effectiveFinishReason,
        modelId = model?.id,
        usage = result.usage,
        finishedAt = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()),
    ).finishReasoning()
    return if (last().role != incoming.role) {
        this + incoming
    } else {
        dropLast(1) + last().appendMessage(incoming).copy(
            modelId = model?.id ?: last().modelId,
            usage = last().usage.merge(result.usage ?: TokenUsage()),
            finishedAt = incoming.finishedAt,
            finishReason = incoming.finishReason,
        ).finishReasoning()
    }
}

private fun UIMessage.appendMessage(delta: UIMessage): UIMessage {
    var newParts = delta.parts.fold(parts) { acc, deltaPart ->
        when (deltaPart) {
            is UIMessagePart.Text -> {
                if (deltaPart.text.isEmpty() && deltaPart.metadata == null) {
                    acc
                } else {
                    val lastPart = acc.lastOrNull()
                    if (lastPart is UIMessagePart.Text && lastPart.metadata == null && deltaPart.metadata == null) {
                        acc.dropLast(1) + lastPart.copy(text = lastPart.text + deltaPart.text)
                    } else {
                        acc + deltaPart
                    }
                }
            }

            // 非流式解析已经产出完整可渲染的 URL(data URI 或 http)，
            // 这里每张图片都是独立的完整图片，不能拼接 URL 或补 data 前缀。
            is UIMessagePart.Image -> acc + deltaPart

            is UIMessagePart.Reasoning -> {
                // 非流式结果里每个推理块都是完整的，签名等 metadata 只对自己那一块有效，
                // 拼到相邻的块上回传时会校验失败。
                if (deltaPart.reasoning.isEmpty() && deltaPart.metadata == null) acc else acc + deltaPart
            }

            is UIMessagePart.Tool -> {
                // 保留本次响应内的分片合并（空 id 接续最近一次调用），不查找历史步骤。
                val index = (parts.size until acc.size).lastOrNull { i ->
                    val part = acc[i]
                    part is UIMessagePart.Tool && (deltaPart.toolCallId.isBlank() || part.toolCallId == deltaPart.toolCallId)
                }
                if (index == null) {
                    acc + deltaPart
                } else {
                    acc.toMutableList().apply { set(index, (get(index) as UIMessagePart.Tool).merge(deltaPart)) }
                }
            }

            is UIMessagePart.ServerTool -> {
                // pause_turn 续接时，结果要配回前一次请求尚未完成的服务端调用。
                val index = acc.indices.lastOrNull { i ->
                    val part = acc[i]
                    part is UIMessagePart.ServerTool && part.toolCallId == deltaPart.toolCallId &&
                        (i >= parts.size || !part.isFinished)
                }
                if (index == null) {
                    acc + deltaPart
                } else {
                    acc.toMutableList().apply {
                        val part = get(index) as UIMessagePart.ServerTool
                        set(index, part.copy(
                            toolName = deltaPart.toolName.ifBlank { part.toolName },
                            input = deltaPart.input ?: part.input,
                            output = deltaPart.output ?: part.output,
                            status = deltaPart.status,
                            metadata = mergeMetadata(part.metadata, deltaPart.metadata),
                        ))
                    }
                }
            }

            else -> acc
        }
    }

    if (parts.filterIsInstance<UIMessagePart.Reasoning>().isNotEmpty() &&
        delta.parts.filterIsInstance<UIMessagePart.Reasoning>().isEmpty()
    ) {
        newParts = newParts.map { part ->
            if (part is UIMessagePart.Reasoning && part.finishedAt == null) {
                part.copy(finishedAt = Clock.System.now())
            } else {
                part
            }
        }
    }

    return copy(
        parts = newParts,
        annotations = delta.annotations.ifEmpty { annotations },
    )
}

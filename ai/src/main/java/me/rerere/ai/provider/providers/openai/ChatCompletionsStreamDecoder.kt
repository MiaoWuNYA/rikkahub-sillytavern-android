package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.stream.DecodeResult
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.provider.stream.StreamChunkDecoder
import me.rerere.ai.ui.OpenRouterReasoningMetadata
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.toMetadata
import me.rerere.ai.util.json
import me.rerere.ai.util.parseErrorDetail
import me.rerere.common.http.jsonArrayOrNull
import me.rerere.common.http.jsonObjectOrNull
import me.rerere.common.http.jsonPrimitiveOrNull
import java.util.UUID
import kotlin.time.Clock

internal class ChatCompletionsStreamDecoder(
    private val enableProxyFix: Boolean = false,
    toolNames: Set<String> = emptySet(),
) : StreamChunkDecoder {
    private val streamState = ChatCompletionsStreamState(enableProxyFix, toolNames)
    private val toolIdsByIndex = mutableMapOf<Int, String>()
    private val reasoningDetailsByIndex = linkedMapOf<Int, JsonObject>()
    private var responseId: String? = null
    private var responseModel: String? = null
    private var finishReason: String? = null
    private var finished = false

    override fun accept(event: SseEvent): DecodeResult {
        if (finished) return DecodeResult(completed = true)
        if (event.data == "[DONE]") return DecodeResult(finish(), completed = true)

        val chunks = buildList {
            event.data.trim().split("\n").filter(String::isNotBlank).forEach { line ->
                // 部分中转会在流中夹杂 `data: null` 之类的非对象行，直接跳过
                val payload = json.parseToJsonElement(line).jsonObjectOrNull ?: return@forEach
                payload["error"]?.let { throw it.parseErrorDetail() }
                responseId = payload["id"]?.jsonPrimitive?.contentOrNull ?: responseId
                responseModel = payload["model"]?.jsonPrimitive?.contentOrNull ?: responseModel

                payload["choices"]?.jsonArrayOrNull?.firstOrNull()?.jsonObjectOrNull?.let { choice ->
                    val message = choice["delta"]?.jsonObjectOrNull ?: choice["message"]?.jsonObjectOrNull
                    if (message != null) {
                        val messageWithoutTools = JsonObject(message.filterKeys { it != "tool_calls" })
                        addAll(streamState.append(parseMessage(messageWithoutTools), responseId))

                        message["tool_calls"]?.jsonArrayOrNull?.forEachIndexed { fallbackIndex, element ->
                            val toolCall = element.jsonObjectOrNull ?: return@forEachIndexed
                            val index = toolCall["index"]?.jsonPrimitive?.intOrNull ?: fallbackIndex
                            val toolId = toolCall["id"]?.jsonPrimitive?.contentOrNull
                                ?.takeIf { it.isNotBlank() }
                                ?.also { toolIdsByIndex[index] = it }
                                ?: toolIdsByIndex.getOrPut(index) {
                                    // 多步生成共用一条助手消息，缺失响应 ID 时不能跨轮复用同一索引。
                                    val prefix = responseId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                                    "$prefix:tool-$index"
                                }
                            val function = toolCall["function"]?.jsonObjectOrNull
                            addAll(streamState.append(
                                UIMessage(
                                    role = MessageRole.ASSISTANT,
                                    parts = listOf(UIMessagePart.Tool(
                                        toolCallId = toolId,
                                        toolName = function?.get("name")?.jsonPrimitive?.contentOrNull ?: "",
                                        input = function?.get("arguments")?.jsonPrimitive?.contentOrNull ?: "",
                                        output = emptyList(),
                                    )),
                                ),
                                responseId,
                            ))
                        }
                    } else {
                        // NovelAI /oa/v1/chat/completions may emit completions-style `choices[0].text`
                        choice["text"]?.jsonPrimitiveOrNull?.contentOrNull
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { text ->
                                addAll(
                                    streamState.append(
                                        UIMessage(
                                            role = MessageRole.ASSISTANT,
                                            parts = listOf(UIMessagePart.Text(text)),
                                        ),
                                        responseId,
                                    )
                                )
                            }
                    }
                    choice["finish_reason"]?.jsonPrimitive?.contentOrNull?.let { finishReason = it }
                }
                parseUsage(payload["usage"] as? JsonObject)?.let { add(StreamChunk.Usage(it)) }
            }
        }
        return DecodeResult(chunks)
    }

    override fun onClosed(): List<StreamChunk> = finish(transportEof = true)

    private fun finish(transportEof: Boolean = false): List<StreamChunk> {
        if (finished) return emptyList()
        finished = true
        return streamState.finish(finishReason, responseId, responseModel, transportEof)
    }

    private fun parseMessage(payload: JsonObject): UIMessage {
        val role = MessageRole.fromValueOrNull(payload["role"]?.jsonPrimitiveOrNull?.contentOrNull)
            ?: MessageRole.ASSISTANT
        val parsedContent = parseChatCompletionsContent(payload["content"])
        var content = parsedContent.text
        var reasoning = payload["reasoning_content"]?.jsonPrimitiveOrNull?.contentOrNull
            ?: payload["reasoning"]?.jsonPrimitiveOrNull?.contentOrNull
            ?: parsedContent.reasoning
        val reasoningMetadata = accumulateReasoningDetails(payload["reasoning_details"]?.jsonArrayOrNull)
        val images = payload["images"] as? JsonArray ?: JsonArray(emptyList())

        // 中转站兼容：不再在逐条 delta 上剥离 "response" 前缀——delta 恰好等于 "response"
        // 时正则的 $ 前瞻会立即命中被剥空，后续 delta（": hi"）反而漏发；
        // 流式剥离统一在 textHoldback 缓冲里做，非流式在 fixProxyGeminiContent 做。
        // 注意：不能在这里做 reasoning→content 提升——流式思考阶段每条 delta 的 content
        // 本来就为空，逐条提升会把正常思考全部误判为正文；整体提升在流结束时统一处理
        // （见 fixProxyPromotedReply）。

        return UIMessage(
            role = role,
            parts = buildList {
                if (!reasoning.isNullOrEmpty() || reasoningMetadata != null) {
                    add(UIMessagePart.Reasoning(
                        reasoning = reasoning.orEmpty(),
                        createdAt = Clock.System.now(),
                        finishedAt = null,
                        metadata = reasoningMetadata,
                    ))
                }
                if (content.isNotEmpty()) add(UIMessagePart.Text(content))
                images.forEach { image ->
                    val imageObject = image.jsonObjectOrNull ?: return@forEach
                    if (imageObject["type"]?.jsonPrimitive?.contentOrNull != "image_url") return@forEach
                    val url = imageObject["image_url"]?.jsonObjectOrNull
                        ?.get("url")?.jsonPrimitive?.contentOrNull ?: return@forEach
                    require(url.startsWith("data:image")) { "Only data uri is supported" }
                    add(UIMessagePart.Image(url.substringAfter("data:image/png;base64,")))
                }
            },
            annotations = parseAnnotations(payload["annotations"]?.jsonArrayOrNull ?: JsonArray(emptyList())),
        )
    }

    private fun accumulateReasoningDetails(details: JsonArray?): JsonObject? {
        if (details == null) return null
        details.forEachIndexed { fallbackIndex, element ->
            val incoming = element.jsonObjectOrNull ?: return@forEachIndexed
            val index = incoming["index"]?.jsonPrimitive?.intOrNull ?: fallbackIndex
            reasoningDetailsByIndex[index] = mergeReasoningDetail(reasoningDetailsByIndex[index], incoming)
        }
        return OpenRouterReasoningMetadata(
            reasoningDetails = JsonArray(reasoningDetailsByIndex.toSortedMap().values.toList()),
        ).toMetadata()
    }

    private fun mergeReasoningDetail(existing: JsonObject?, incoming: JsonObject): JsonObject = buildJsonObject {
        existing?.forEach { (key, value) -> put(key, value) }
        incoming.forEach { (key, value) ->
            val delta = value.jsonPrimitiveOrNull?.contentOrNull
            if (existing != null && key in REASONING_DETAIL_DELTA_FIELDS && delta != null) {
                val previous = existing[key]?.jsonPrimitiveOrNull?.contentOrNull.orEmpty()
                put(key, JsonPrimitive(previous + delta))
            } else {
                put(key, value)
            }
        }
    }

    private fun parseAnnotations(array: JsonArray): List<UIMessageAnnotation> = array.mapNotNull { element ->
        val annotation = element.jsonObjectOrNull ?: return@mapNotNull null
        val type = annotation["type"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
        when (type) {
            "url_citation" -> UIMessageAnnotation.UrlCitation(
                title = annotation["url_citation"]?.jsonObjectOrNull
                    ?.get("title")?.jsonPrimitive?.contentOrNull ?: "",
                url = annotation["url_citation"]?.jsonObjectOrNull
                    ?.get("url")?.jsonPrimitive?.contentOrNull ?: "",
            )
            else -> null
        }
    }

    private fun parseUsage(usage: JsonObject?): TokenUsage? {
        if (usage == null) return null
        return TokenUsage(
            promptTokens = usage["prompt_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            completionTokens = usage["completion_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            totalTokens = usage["total_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            cachedTokens = usage["prompt_tokens_details"]?.jsonObjectOrNull
                ?.get("cached_tokens")?.jsonPrimitive?.intOrNull
                ?: usage["cached_tokens"]?.jsonPrimitive?.intOrNull
                ?: usage["prompt_cache_hit_tokens"]?.jsonPrimitive?.intOrNull
                ?: 0,
        )
    }

    private class ChatCompletionsStreamState(
        private val enableProxyFix: Boolean,
        private val toolNames: Set<String>,
    ) {
        private var sequence = 0
        private var textId: String? = null
        private var reasoningId: String? = null
        private var imageId: String? = null
        private val openToolNames = linkedMapOf<String, String>()

        // 中转站兼容：缓冲首段文本开头，凑满 "response" 长度或判定不匹配后再发出，
        // 使被拆分在多个 delta 中的前缀也能被完整剥离
        private var textHoldback: StringBuilder? = if (enableProxyFix) StringBuilder() else null

        fun append(message: UIMessage, sourceId: String?): List<StreamChunk> = buildList {
            message.parts.forEach { part ->
                when (part) {
                    is UIMessagePart.Text -> if (part.text.isNotEmpty()) {
                        addAll(closeReasoning())
                        addAll(closeImage())
                        addAll(closeTools())
                        val delta: String? = if (textHoldback != null) {
                            val buffer = textHoldback!!.append(part.text)
                            val lower = buffer.toString().lowercase()
                            // 严格大于 tag 长度才判定：恰好等于 "response" 时正则 $ 前瞻会
                            // 立即命中而漏掉分隔符，下一个 delta（如 ": hi"）就会原样漏发。
                            // 流结束时 flushTextHoldback 会冲刷未判定的缓冲，不会丢文本。
                            if (buffer.length > RESPONSE_PREFIX_TAG.length || !RESPONSE_PREFIX_TAG.startsWith(lower)) {
                                val cleaned = RESPONSE_PREFIX_REGEX.replace(buffer.toString(), "").trimStart()
                                textHoldback = null
                                cleaned.ifEmpty { null }
                            } else {
                                null // 仍是 "response" 的前缀片段，继续缓冲
                            }
                        } else {
                            part.text
                        }
                        if (delta != null) {
                            val id = textId ?: nextId(sourceId, "text").also {
                                textId = it
                                add(StreamChunk.TextStart(it))
                            }
                            add(StreamChunk.TextDelta(id, delta))
                        }
                    }
                    is UIMessagePart.Reasoning -> if (part.reasoning.isNotEmpty() || part.metadata != null) {
                        addAll(closeText())
                        addAll(closeImage())
                        addAll(closeTools())
                        val id = reasoningId ?: nextId(sourceId, "reasoning").also {
                            reasoningId = it
                            add(StreamChunk.ReasoningStart(it, part.metadata))
                        }
                        add(StreamChunk.ReasoningDelta(id, part.reasoning, part.metadata))
                    }
                    is UIMessagePart.Tool -> {
                        addAll(closeText())
                        addAll(closeReasoning())
                        addAll(closeImage())
                        val id = part.toolCallId
                        val previous = openToolNames[id]
                        val nameDelta = if (previous == null) {
                            openToolNames[id] = part.toolName
                            add(StreamChunk.ToolCallStart(id, part.toolName, part.metadata))
                            ""
                        } else {
                            toolNameDelta(previous, part.toolName).also { delta ->
                                if (delta.isNotEmpty()) openToolNames[id] = previous + delta
                            }
                        }
                        if (nameDelta.isNotEmpty() || part.input.isNotEmpty()) {
                            add(StreamChunk.ToolCallDelta(id, nameDelta, part.input, part.metadata))
                        }
                    }
                    is UIMessagePart.Image -> {
                        addAll(closeText())
                        addAll(closeReasoning())
                        addAll(closeTools())
                        val id = imageId ?: nextId(sourceId, "image").also {
                            imageId = it
                            add(StreamChunk.ImageStart(it, metadata = part.metadata))
                        }
                        add(StreamChunk.ImageDelta(id, part.url.substringAfter(";base64,", part.url), part.metadata))
                    }
                    else -> Unit
                }
            }
            if (message.annotations.isNotEmpty()) add(StreamChunk.Annotations(message.annotations))
        }

        fun finish(reason: String?, responseId: String?, model: String?, transportEof: Boolean = false): List<StreamChunk> = buildList {
            addAll(flushTextHoldback(responseId))
            addAll(closeText())
            addAll(closeReasoning())
            addAll(closeImage())
            val truncatedTool = transportEof && openToolNames.isNotEmpty() && reason.isNullOrBlank()
            if (!truncatedTool) {
                addAll(closeTools())
            } else {
                openToolNames.clear()
            }
            add(StreamChunk.Finish(if (truncatedTool) "incomplete:tool_stream_eof" else reason, responseId, model))
        }

        /** 流结束时缓冲仍未判定（总回复极短），冲刷剩余文本。 */
        private fun flushTextHoldback(sourceId: String?): List<StreamChunk> {
            val buffer = textHoldback ?: return emptyList()
            textHoldback = null
            val cleaned = RESPONSE_PREFIX_REGEX.replace(buffer.toString(), "").trimStart()
            if (cleaned.isEmpty()) return emptyList()
            return buildList {
                val id = textId ?: nextId(sourceId, "text").also {
                    textId = it
                    add(StreamChunk.TextStart(it))
                }
                add(StreamChunk.TextDelta(id, cleaned))
            }
        }

        private fun closeText() = textId?.let {
            textId = null
            listOf(StreamChunk.TextEnd(it))
        }.orEmpty()
        private fun closeReasoning() = reasoningId?.let {
            reasoningId = null
            listOf(StreamChunk.ReasoningEnd(it))
        }.orEmpty()
        private fun closeImage() = imageId?.let {
            imageId = null
            listOf(StreamChunk.ImageEnd(it))
        }.orEmpty()
        private fun toolNameDelta(previous: String, incoming: String): String {
            // 部分中转会随参数重发完整名称。若正常拼接仍可能得到已声明的工具名，优先保留增量。
            if (incoming.isEmpty() || previous.isEmpty()) return incoming
            val joined = previous + incoming
            if (incoming == previous && toolNames.none { it.startsWith(joined) }) return ""
            if (!incoming.startsWith(previous) || toolNames.none { it.startsWith(incoming) }) return incoming
            return if (toolNames.any { it.startsWith(joined) }) incoming else incoming.removePrefix(previous)
        }

        private fun closeTools() = openToolNames.keys.map { StreamChunk.ToolCallEnd(it) }.also {
            openToolNames.clear()
        }
        private fun nextId(sourceId: String?, kind: String): String =
            "${sourceId?.takeIf(String::isNotBlank)?.let { "$it:" }.orEmpty()}$kind-${++sequence}"
    }

    private companion object {
        val REASONING_DETAIL_DELTA_FIELDS = setOf("text", "summary", "data", "signature")

        /** 前缀判定标签：缓冲文本达到此长度或不再是其前缀时即可做出剥离决定。 */
        const val RESPONSE_PREFIX_TAG = "response"

        /**
         * 中转站 response 前缀：匹配开头的 "response"，要求其后紧跟空白/冒号/结尾/中日韩字符
         * （中转站常输出 "response对，..." 这类无分隔形式），避免误伤 "responses" 等英文单词。
         */
        val RESPONSE_PREFIX_REGEX = Regex("(?i)^response(?=\\s|:|\$|[\\u4e00-\\u9fff\\u3040-\\u30ff])\\s*:?\\s*")
    }
}

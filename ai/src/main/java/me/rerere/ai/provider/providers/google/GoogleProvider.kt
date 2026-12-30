package me.rerere.ai.provider.providers.google

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.onFailure
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderQuota
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.runQuotaQuery
import me.rerere.ai.provider.providers.PartGroup
import me.rerere.ai.provider.providers.google.vertex.ServiceAccountTokenProvider
import me.rerere.ai.provider.providers.groupPartsByToolBoundary
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.registry.ModelRegistry
import me.rerere.ai.ui.GoogleThoughtMetadata
import me.rerere.ai.ui.ServerToolMetadata
import me.rerere.ai.ui.ServerToolProtocol
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.finishWarning
import me.rerere.ai.ui.metadataAs
import me.rerere.ai.ui.toMetadata
import me.rerere.ai.util.KeyRoulette
import me.rerere.ai.util.configureReferHeaders
import me.rerere.ai.util.configureSessionHeaders
import me.rerere.ai.util.encodeBase64
import me.rerere.ai.util.json
import me.rerere.ai.util.logRequestBody
import me.rerere.ai.util.logResponseContent
import me.rerere.ai.util.mergeCustomBody
import me.rerere.ai.util.mergeCustomHeaders
import me.rerere.ai.util.stringSafe
import me.rerere.common.http.await
import me.rerere.common.http.jsonPrimitiveOrNull
import me.rerere.common.http.sse.newEventSource
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import org.apache.commons.text.StringEscapeUtils
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val TAG = "GoogleProvider"
private const val PARALLEL_CALLS = "google_parallel_function_ids"

private val unsupportedSchemaKeys = setOf(
    "const", "exclusiveMaximum", "exclusiveMinimum", "format", "additionalProperties",
    "propertyNames", "enum", "deprecated",
)

internal fun JsonElement.googleToolSchema(): JsonElement = when (this) {
    is JsonArray -> JsonArray(map { it.googleToolSchema() })
    is JsonObject -> JsonObject(filterKeys { it !in unsupportedSchemaKeys }.mapValues { (key, value) ->
        when (key) {
            "properties", "patternProperties", "definitions", "\$defs", "dependentSchemas" ->
                if (value is JsonObject) JsonObject(value.mapValues { it.value.googleToolSchema() }) else value
            "default", "example", "examples" -> value
            else -> value.googleToolSchema()
        }
    })
    else -> this
}

// SSE part indices restart in each frame. Record only calls actually seen together,
// before StreamChunkHandler folds the later server result into its call.
internal fun List<StreamChunk>.markGoogleParallelCalls(): List<StreamChunk> {
    val server = singleOrNull { it is StreamChunk.ServerToolStart } as? StreamChunk.ServerToolStart ?: return this
    val calls = filterIsInstance<StreamChunk.ToolCallStart>()
    if (calls.isEmpty() || any { it is StreamChunk.ServerToolEnd }) return this
    val ids = JsonArray(calls.map { JsonPrimitive(it.id) })
    return map {
        if (it === server) server.copy(metadata = JsonObject(server.metadata.orEmpty() + (PARALLEL_CALLS to ids)))
        else it
    }
}

class GoogleProvider(private val client: OkHttpClient, context: Context? = null) : Provider<ProviderSetting.Google> {
    private val keyRoulette = if (context != null) KeyRoulette.lru(context) else KeyRoulette.default()
    private val serviceAccountTokenProvider by lazy {
        ServiceAccountTokenProvider(client)
    }
    private val interactionsAPI = InteractionsAPI(client = client, authorize = ::transformRequest)

    override suspend fun getQuota(providerSetting: ProviderSetting.Google): ProviderQuota? =
        client.runQuotaQuery(providerSetting) {
            keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString())
        }

    // Vertex AI 只有服务账号走 Interactions，且区域须为 global/us/eu，否则仍走 generateContent
    private fun ProviderSetting.Google.usesInteractionsApi() = useInteractionsApi &&
        (!vertexAI || (useServiceAccount && location in VERTEX_INTERACTIONS_LOCATIONS))

    private fun buildUrl(providerSetting: ProviderSetting.Google, path: String): HttpUrl {
        return if (!providerSetting.vertexAI) {
            "${providerSetting.baseUrl}/$path".toHttpUrl()
        } else if (providerSetting.useServiceAccount) {
            "https://aiplatform.googleapis.com/v1/projects/${providerSetting.projectId}/locations/${providerSetting.location}/$path".toHttpUrl()
        } else {
            "https://aiplatform.googleapis.com/v1/$path".toHttpUrl()
        }
    }

    private suspend fun transformRequest(
        providerSetting: ProviderSetting.Google,
        request: Request,
        sessionId: String? = null,
    ): Request {
        return if (providerSetting.vertexAI && providerSetting.useServiceAccount) {
            val accessToken = serviceAccountTokenProvider.fetchAccessToken(
                serviceAccountEmail = providerSetting.serviceAccountEmail.trim(),
                privateKeyPem = StringEscapeUtils.unescapeJson(providerSetting.privateKey.trim()),
            )
            request.newBuilder()
                .addHeader("Authorization", "Bearer $accessToken")
                .build()
        } else {
            val key = keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString(), sessionId)
            if (providerSetting.vertexAI) {
                request.newBuilder()
                    .url(request.url.newBuilder().addQueryParameter("key", key).build())
                    .build()
            } else {
                request.newBuilder()
                    .addHeader("x-goog-api-key", key)
                    .build()
            }
        }
    }

    override suspend fun listModels(providerSetting: ProviderSetting.Google): List<Model> =
        withContext(Dispatchers.IO) {
            val url = buildUrl(providerSetting = providerSetting, path = "models?pageSize=100")
            val request = transformRequest(
                providerSetting = providerSetting,
                request = Request.Builder()
                    .url(url)
                    .headers(providerSetting.mergeCustomHeaders())
                    .get()
                    .build()
            )
            val response = client.newCall(request).await()
            if (response.isSuccessful) {
                val body = response.body?.string() ?: error("empty body")
                logResponseContent(TAG) { "listModels: $body" }
                val bodyObject = json.parseToJsonElement(body).jsonObject
                val models = bodyObject["models"]?.jsonArray ?: return@withContext emptyList()

                models.mapNotNull {
                    val modelObject = it.jsonObject

                    // 忽略非chat/embedding模型；部分模型不返回 supportedGenerationMethods，无法判断类型，直接跳过
                    val supportedGenerationMethods =
                        (modelObject["supportedGenerationMethods"] as? JsonArray)
                            ?.mapNotNull { method -> method.jsonPrimitiveOrNull?.contentOrNull }
                            ?: return@mapNotNull null
                    if ("generateContent" !in supportedGenerationMethods && "embedContent" !in supportedGenerationMethods) {
                        return@mapNotNull null
                    }

                    val modelId = modelObject["name"]?.jsonPrimitiveOrNull?.contentOrNull
                        ?.substringAfter("/")
                        ?.takeIf { it.isNotBlank() }
                        ?: return@mapNotNull null
                    Model(
                        modelId = modelId,
                        // 部分兼容接口不返回 displayName，回退到 modelId
                        displayName = modelObject["displayName"]?.jsonPrimitiveOrNull?.contentOrNull
                            ?.takeIf { it.isNotBlank() } ?: modelId,
                        type = if ("generateContent" in supportedGenerationMethods) ModelType.CHAT else ModelType.EMBEDDING,
                    )
                }
            } else {
                emptyList()
            }
        }

    override suspend fun generateText(
        providerSetting: ProviderSetting.Google,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult = withContext(Dispatchers.IO) {
        if (providerSetting.usesInteractionsApi()) {
            return@withContext interactionsAPI.generateText(providerSetting, messages, params)
        }

        val requestBody = buildCompletionRequestBody(messages, params)

        val url = buildUrl(
            providerSetting = providerSetting,
            path = if (providerSetting.vertexAI) {
                "publishers/google/models/${params.model.modelId}:generateContent"
            } else {
                "models/${params.model.modelId}:generateContent"
            }
        )

        val request = transformRequest(
            providerSetting = providerSetting,
            request = Request.Builder()
                .url(url)
                .headers(providerSetting.mergeCustomHeaders(params.customHeaders))
                .configureSessionHeaders(url.toString(), params.sessionId)
                .post(
                    json.encodeToString(requestBody).toRequestBody("application/json".toMediaType())
                )
                .configureReferHeaders(providerSetting.baseUrl)
                .build(),
            sessionId = params.sessionId,
        )

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            throw Exception("Failed to get response: ${response.code} ${response.body?.string()}")
        }

        val bodyStr = response.body?.string() ?: ""
        val bodyJson = json.parseToJsonElement(bodyStr).jsonObject

        val candidate = bodyJson["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: error("No candidates in response")
        TextGenerationResult(
            id = Uuid.random().toString(),
            model = params.model.modelId,
            message = parseMessage(candidate),
            finishReason = candidate["finishReason"]?.jsonPrimitive?.contentOrNull,
            usage = parseUsageMeta(bodyJson["usageMetadata"] as? JsonObject),
        )
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting.Google,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> = if (providerSetting.usesInteractionsApi()) {
        interactionsAPI.streamText(providerSetting, messages, params)
    } else {
        streamGenerateContent(providerSetting, messages, params)
    }

    private fun streamGenerateContent(
        providerSetting: ProviderSetting.Google,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> = callbackFlow {
        val requestBody = buildCompletionRequestBody(messages, params)

        val url = buildUrl(
            providerSetting = providerSetting,
            path = if (providerSetting.vertexAI) {
                "publishers/google/models/${params.model.modelId}:streamGenerateContent"
            } else {
                "models/${params.model.modelId}:streamGenerateContent"
            }
        ).newBuilder().addQueryParameter("alt", "sse").build()

        val request = transformRequest(
            providerSetting = providerSetting,
            request = Request.Builder()
                .url(url)
                .headers(providerSetting.mergeCustomHeaders(params.customHeaders))
                .configureSessionHeaders(url.toString(), params.sessionId)
                .post(
                    json.encodeToString(requestBody).toRequestBody("application/json".toMediaType())
                )
                .configureReferHeaders(providerSetting.baseUrl)
                .build(),
            sessionId = params.sessionId,
        )

        logRequestBody(TAG, "streamText") { json.encodeToString(requestBody) }

        val responseId = Uuid.random().toString()
        val decoder = GoogleStreamDecoder(responseId, params.model.modelId)

        fun sendChunks(chunks: Iterable<StreamChunk>) {
            chunks.forEach { chunk ->
                trySend(chunk).onFailure { e ->
                    Log.w(TAG, "onEvent: chunk dropped (${e?.message})")
                }
            }
        }

        val listener = object : EventSourceListener() {
            override fun onEvent(
                eventSource: EventSource,
                id: String?,
                type: String?,
                data: String
            ) {
                logResponseContent(TAG) { "onEvent: $data" }

                try {
                    val result = decoder.accept(SseEvent(id = id, event = type, data = data))
                    sendChunks(result.chunks.markGoogleParallelCalls())
                    if (result.completed) close()
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to parse stream event", e)
                    close(e)
                }
            }

            override fun onFailure(
                eventSource: EventSource,
                t: Throwable?,
                response: Response?
            ) {
                var exception = t

                t?.printStackTrace()
                println("[onFailure] 发生错误: ${t?.message}")

                try {
                    if (t == null && response != null) {
                        val bodyStr = response.body.stringSafe()
                        if (!bodyStr.isNullOrEmpty()) {
                            val bodyElement = json.parseToJsonElement(bodyStr)
                            logResponseContent(TAG) { "onFailure: $bodyElement" }
                            if (bodyElement is JsonObject) {
                                exception = Exception(
                                    bodyElement["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
                                        ?: "unknown"
                                )
                            }
                        } else {
                            exception = Exception("Unknown error: ${response.code}")
                        }
                    }
                } catch (e: Throwable) {
                    e.printStackTrace()
                    exception = e
                } finally {
                    close(exception ?: Exception("Stream failed"))
                }
            }

            override fun onClosed(eventSource: EventSource) {
                println("[onClosed] 连接已关闭")
                sendChunks(decoder.onClosed())
                close()
            }
        }

        val eventSource = client.newEventSource(request, listener)

        awaitClose {
            println("[awaitClose] 关闭eventSource")
            eventSource.cancel()
        }
        // trySend 在缓冲满时会静默丢弃 delta，导致回复中间缺字 (#1295)，因此缓冲必须无界
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    private fun buildCompletionRequestBody(
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): JsonObject = buildJsonObject {
        // System message if available
        // 防空回复（systemPromptInChat）：不走 systemInstruction，系统提示词改为进对话流（见 buildContents），
        // 论坛验证的 Gemini 空回复 workaround：以假 user/model 历史轮承载系统提示，长上下文更稳
        val systemMessage = messages.firstOrNull { it.role == MessageRole.SYSTEM }
        if (systemMessage != null &&
            !params.model.outputModalities.contains(Modality.IMAGE) &&
            !params.systemPromptInChat
        ) {
            put("systemInstruction", buildJsonObject {
                putJsonArray("parts") {
                    add(buildJsonObject {
                        put(
                            "text",
                            systemMessage.parts.filterIsInstance<UIMessagePart.Text>()
                                .joinToString { it.text })
                    })
                }
            })
        }

        // Generation config
        put("generationConfig", buildJsonObject {
            if (params.temperature != null) put("temperature", params.temperature)
            if (params.topP != null) put("topP", params.topP)
            if (params.topK != null) put("topK", params.topK)
            if (params.maxTokens != null) put("maxOutputTokens", params.maxTokens)
            if (params.model.outputModalities.contains(Modality.IMAGE)) {
                put("responseModalities", buildJsonArray {
                    add(JsonPrimitive("TEXT"))
                    add(JsonPrimitive("IMAGE"))
                })
            }
            if (params.model.abilities.contains(ModelAbility.REASONING)) {
                // 酒馆模式强制关闭与档位 OFF 等效：省略 thinkingConfig 时 Gemini 会沿用
                // 服务端默认（思考照开），必须显式下发关闭参数
                val level = if (params.disableReasoning) ReasoningLevel.OFF else params.reasoningLevel
                put("thinkingConfig", buildJsonObject {
                    put("includeThoughts", level != ReasoningLevel.OFF)

                    val isGeminiPro =
                        params.model.modelId.contains(Regex("2\\.5.*pro", RegexOption.IGNORE_CASE))
                    val useThinkingLevel =
                        ModelRegistry.GEMINI_3_SERIES.match(modelId = params.model.modelId) ||
                            ModelRegistry.GEMINI_4.match(modelId = params.model.modelId)

                    if (useThinkingLevel) {
                        when (level) {
                            ReasoningLevel.AUTO -> {} // 自动模式，不设置参数
                            ReasoningLevel.OFF -> put("thinkingLevel", "minimal")
                            ReasoningLevel.LOW -> put("thinkingLevel", "low")
                            ReasoningLevel.MEDIUM -> put("thinkingLevel", "medium")
                            ReasoningLevel.HIGH -> put("thinkingLevel", "high")
                            ReasoningLevel.XHIGH, ReasoningLevel.MAX -> put("thinkingLevel", "xhigh")
                        }
                    } else {
                        when (level) {
                            ReasoningLevel.AUTO -> {} // 自动模式，不设置参数
                            ReasoningLevel.OFF -> {
                                if (!isGeminiPro) {
                                    put("thinkingBudget", 0)
                                }
                            }

                            else -> put("thinkingBudget", level.budgetTokens)
                        }
                    }
                })
            }
        })

        // Contents (user messages)
        put(
            "contents",
            buildContents(
                messages = messages,
                systemPromptInChat = params.systemPromptInChat,
                imageOutput = params.model.outputModalities.contains(Modality.IMAGE),
            )
        )

        // Client function tools and model built-in tools share the same array.
        val useFunctionTools =
            params.tools.isNotEmpty() && params.model.abilities.contains(ModelAbility.TOOL)
        val useBuiltInTools = params.model.tools.any {
            it == BuiltInTools.Search || it == BuiltInTools.UrlContext
        }
        if (useFunctionTools || useBuiltInTools) {
            putJsonArray("tools") {
                if (useFunctionTools) {
                    add(buildJsonObject {
                        putJsonArray("functionDeclarations") {
                            params.tools.forEach { tool ->
                                add(buildJsonObject {
                                    put("name", JsonPrimitive(tool.name))
                                    put("description", JsonPrimitive(tool.description))
                                    put(
                                        key = "parameters",
                                        element = json.encodeToJsonElement(tool.parameters()).googleToolSchema()
                                    )
                                })
                            }
                        }
                    })
                }
                params.model.tools.forEach { builtInTool ->
                    when (builtInTool) {
                        BuiltInTools.Search -> {
                            add(buildJsonObject {
                                put("googleSearch", buildJsonObject {})
                            })
                        }

                        BuiltInTools.UrlContext -> {
                            add(buildJsonObject {
                                put("urlContext", buildJsonObject {})
                            })
                        }

                        else -> {}
                    }
                }
            }
        }
        if (useFunctionTools && useBuiltInTools) {
            put("toolConfig", buildJsonObject {
                put("includeServerSideToolInvocations", true)
            })
        }

        // Safety Settings
        putJsonArray("safetySettings") {
            add(buildJsonObject {
                put("category", "HARM_CATEGORY_HARASSMENT")
                put("threshold", "OFF")
            })
            add(buildJsonObject {
                put("category", "HARM_CATEGORY_HATE_SPEECH")
                put("threshold", "OFF")
            })
            add(buildJsonObject {
                put("category", "HARM_CATEGORY_SEXUALLY_EXPLICIT")
                put("threshold", "OFF")
            })
            add(buildJsonObject {
                put("category", "HARM_CATEGORY_DANGEROUS_CONTENT")
                put("threshold", "OFF")
            })
            add(buildJsonObject {
                put("category", "HARM_CATEGORY_CIVIC_INTEGRITY")
                put("threshold", "OFF")
            })
        }
    }.mergeCustomBody(params.customBody)

    private fun commonRoleToGoogleRole(role: MessageRole): String {
        return when (role) {
            MessageRole.USER -> "user"
            MessageRole.SYSTEM -> "system"
            MessageRole.ASSISTANT -> "model"
            MessageRole.TOOL -> "user" // google api中, tool结果是用户role发送的
        }
    }

    private fun googleRoleToCommonRole(role: String): MessageRole {
        return when (role) {
            "user" -> MessageRole.USER
            "system" -> MessageRole.SYSTEM
            "model" -> MessageRole.ASSISTANT
            else -> error("Unknown role $role")
        }
    }

    private fun parseMessage(message: JsonObject): UIMessage {
        val role = googleRoleToCommonRole(
            message["role"]?.jsonPrimitive?.contentOrNull ?: "model"
        )
        val content = message["content"] as? JsonObject
        // Blocked candidates may contain only a finishReason and safety ratings.
        if (content == null && message["finishReason"]?.jsonPrimitive?.contentOrNull.finishWarning() == null) {
            error("No content")
        }
        val parts = parseMessageParts(content?.get("parts")?.jsonArray)

        val groundingMetadata = message["groundingMetadata"]?.jsonObject
        logResponseContent(TAG) { "parseMessage: $groundingMetadata" }
        val annotations = parseSearchGroundingMetadata(groundingMetadata)

        return UIMessage(
            role = role,
            parts = parts,
            annotations = annotations
        )
    }

    private fun parseSearchGroundingMetadata(jsonObject: JsonObject?): List<UIMessageAnnotation> {
        if (jsonObject == null) return emptyList()
        val groundingChunks = jsonObject["groundingChunks"]?.jsonArray ?: emptyList()
        val chunks = groundingChunks.mapNotNull { chunk ->
            val web = chunk.jsonObject["web"]?.jsonObject ?: return@mapNotNull null
            val uri = web["uri"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val title = web["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            UIMessageAnnotation.UrlCitation(
                title = title,
                url = uri
            )
        }
        logResponseContent(TAG) { "parseSearchGroundingMetadata: $chunks" }
        return chunks
    }

    private fun parseMessageParts(parts: JsonArray?): List<UIMessagePart> = buildList {
        parts.orEmpty().forEachIndexed { index, element ->
            val part = parseMessagePart(element.jsonObject, index) ?: return@forEachIndexed
            if (part is UIMessagePart.Text && part.text.isEmpty() && part.metadata != null) {
                // 不带文本的签名 part：挂到前一个还没有签名的文本/思考 part 上，否则单独保留
                val previous = lastOrNull()
                when {
                    previous is UIMessagePart.Text && previous.metadata == null ->
                        set(lastIndex, previous.copy(metadata = part.metadata))

                    previous is UIMessagePart.Reasoning && previous.metadata == null ->
                        set(lastIndex, previous.copy(metadata = part.metadata))

                    else -> add(part)
                }
                return@forEachIndexed
            }
            if (part !is UIMessagePart.ServerTool) {
                add(part)
                return@forEachIndexed
            }

            val existingIndex = indexOfFirst {
                it is UIMessagePart.ServerTool && it.toolCallId == part.toolCallId
            }
            if (existingIndex < 0) {
                add(part)
            } else {
                val existing = get(existingIndex) as UIMessagePart.ServerTool
                set(
                    existingIndex, existing.copy(
                        toolName = part.toolName.ifBlank { existing.toolName },
                        input = part.input ?: existing.input,
                        output = part.output ?: existing.output,
                        status = if (part.isFinished) part.status else existing.status,
                        metadata = mergeGoogleMetadata(existing.metadata, part.metadata),
                    )
                )
            }
        }
    }

    private fun parseMessagePart(jsonObject: JsonObject, index: Int): UIMessagePart? {
        return when {
            jsonObject.containsKey("text") -> {
                val thought = jsonObject["thought"]?.jsonPrimitive?.booleanOrNull ?: false
                val text = jsonObject["text"]?.jsonPrimitive?.content ?: ""
                if (thought) UIMessagePart.Reasoning(
                    reasoning = text,
                    createdAt = Clock.System.now(),
                    finishedAt = null,
                    metadata = jsonObject.toGoogleThoughtMetadata(),
                ) else UIMessagePart.Text(
                    text = text,
                    metadata = jsonObject.toGoogleThoughtMetadata(),
                )
            }

            jsonObject.containsKey("functionCall") -> {
                val functionCall = jsonObject["functionCall"]!!.jsonObject
                val toolCallId = functionCall["id"]?.jsonPrimitive?.contentOrNull
                    ?: Uuid.random().toString()
                UIMessagePart.Tool(
                    toolCallId = toolCallId,
                    toolName = functionCall["name"]!!.jsonPrimitive.content,
                    input = json.encodeToString(functionCall["args"]),
                    output = emptyList(),
                    metadata = GoogleThoughtMetadata(
                        thoughtSignature = jsonObject["thoughtSignature"]?.jsonPrimitive?.contentOrNull,
                    ).toMetadata()
                )
            }

            jsonObject.containsKey("toolCall") -> {
                val toolCall = jsonObject["toolCall"]!!.jsonObject
                UIMessagePart.ServerTool(
                    toolCallId = toolCall["id"]?.jsonPrimitive?.contentOrNull
                        ?: Uuid.random().toString(),
                    toolName = toolCall["toolType"]?.jsonPrimitive?.contentOrNull ?: "",
                    input = toolCall["args"],
                    status = ServerToolStatus.IN_PROGRESS,
                    metadata = ServerToolMetadata(
                        protocol = ServerToolProtocol.GOOGLE_GENERATE_CONTENT,
                        call = jsonObject,
                        callIndex = index,
                    ).toMetadata(),
                )
            }

            jsonObject.containsKey("toolResponse") -> {
                val toolResponse = jsonObject["toolResponse"]!!.jsonObject
                UIMessagePart.ServerTool(
                    toolCallId = toolResponse["id"]?.jsonPrimitive?.contentOrNull
                        ?: Uuid.random().toString(),
                    toolName = toolResponse["toolType"]?.jsonPrimitive?.contentOrNull ?: "",
                    output = toolResponse["response"],
                    status = ServerToolStatus.COMPLETED,
                    metadata = ServerToolMetadata(
                        protocol = ServerToolProtocol.GOOGLE_GENERATE_CONTENT,
                        result = jsonObject,
                        resultIndex = index,
                    ).toMetadata(),
                )
            }

            jsonObject.containsKey("inlineData") -> {
                val inlineData = jsonObject["inlineData"]!!.jsonObject
                val mime = inlineData["mimeType"]?.jsonPrimitive?.content ?: "image/png"
                val data = inlineData["data"]?.jsonPrimitive?.content ?: ""
                val thought = jsonObject["thought"]?.jsonPrimitive?.booleanOrNull ?: false
                val thoughtSignature = jsonObject["thoughtSignature"]?.jsonPrimitive?.contentOrNull
                require(mime.startsWith("image/")) {
                    "Only image mime type is supported"
                }
                // 如果是思考过程中的草稿图，直接忽略
                if (thought) {
                    return UIMessagePart.Reasoning(
                        reasoning = "[Draft Image]\n",
                        createdAt = Clock.System.now(),
                        finishedAt = null
                    )
                }
                UIMessagePart.Image(
                    url = "data:$mime;base64,$data",
                    metadata = GoogleThoughtMetadata(thoughtSignature = thoughtSignature)
                        .takeIf { thoughtSignature != null }
                        ?.toMetadata()
                )
            }

            // Gemini 可能单独下发只含 thoughtSignature 的 part
            jsonObject.containsKey("thoughtSignature") -> UIMessagePart.Text(
                text = "",
                metadata = jsonObject.toGoogleThoughtMetadata(),
            )

            // 未知 part 直接跳过，避免整次请求失败
            else -> null
        }
    }

    private fun buildContents(messages: List<UIMessage>, systemPromptInChat: Boolean = false, imageOutput: Boolean = false): JsonArray {
        return buildJsonArray {
            var ackInserted = false
            var firstSystemSeen = false
            messages.forEach { message ->
                if (message.role == MessageRole.SYSTEM) {
                    // 防空回复（systemPromptInChat）：系统提示词进对话流 —— SYSTEM 消息原位转为
                    // user 轮，保留位置（世界书 AT_DEPTH / 人设 / 冻结锚点等注入不丢、不挪），
                    // 首个系统块后跟一条假 model 确认轮，避免模型把系统内容当成用户提问。
                    // 默认路径：首条 system 已进 systemInstruction，这里跳过；中部 SYSTEM
                    // （记忆注入/userContext/世界书等）转 user 轮原位保留（曾随防空回复
                    // 改造被整体丢弃，导致注入静默失效）
                    if (imageOutput) return@forEach
                    if (!systemPromptInChat) {
                        if (!firstSystemSeen) {
                            firstSystemSeen = true
                            return@forEach
                        }
                        addSystemAsUserTurn(message)
                        return@forEach
                    }
                    addSystemAsUserTurn(message)
                    if (!ackInserted) {
                        ackInserted = true
                        add(buildJsonObject {
                            put("role", "model")
                            putJsonArray("parts") {
                                add(buildJsonObject { put("text", "Understood.") })
                            }
                        })
                    }
                    return@forEach
                }
                if (!message.isValidToUpload()) return@forEach
                if (message.role == MessageRole.ASSISTANT) {
                    addModelMessage(message)
                } else {
                    addUserMessage(message)
                }
            }
        }.let(::mergeConsecutiveUserTurns)
    }

    /**
     * Gemini 要求 contents 严格 user/model 交替，连续 user 轮会 400。
     * SYSTEM 注入转为 user 轮后可能与相邻 user 轮相接（如冻结锚点在末条 user 之后），
     * 把「后一轮是纯文本 user」的相邻对合并（parts 拼接），保证请求合法。
     */
    private fun mergeConsecutiveUserTurns(contents: JsonArray): JsonArray {
        val items = contents.map { it.jsonObject }.toMutableList()
        var index = 1
        while (index < items.size) {
            val current = items[index]
            val previous = items[index - 1]
            val isMergeablePair = previous["role"]?.jsonPrimitive?.contentOrNull == "user" &&
                current["role"]?.jsonPrimitive?.contentOrNull == "user" &&
                current["parts"]?.jsonArray?.all { it.jsonObject.containsKey("text") } == true
            if (!isMergeablePair) {
                index++
                continue
            }
            items[index - 1] = buildJsonObject {
                put("role", "user")
                putJsonArray("parts") {
                    previous["parts"]?.jsonArray?.forEach { add(it) }
                    current["parts"]?.jsonArray?.forEach { add(it) }
                }
            }
            items.removeAt(index)
        }
        return JsonArray(items)
    }

    private fun JsonArrayBuilder.addModelMessage(message: UIMessage) {
        val groups = groupPartsByToolBoundary(message.parts)
        val partsBuffer = mutableListOf<JsonObject>()

        for ((index, group) in groups.withIndex()) {
            val previous = groups.getOrNull(index - 1)
            val next = groups.getOrNull(index + 1)
            when (group) {
                is PartGroup.Content -> {
                    group.parts.forEachIndexed { i, part ->
                        // Replay a matched server pair with its adjacent function calls below.
                        if (i == 0 && part.parallelServerParts(previous) != null) return@forEachIndexed
                        if (i == group.parts.lastIndex && part.parallelServerParts(next) != null) return@forEachIndexed
                        partsBuffer.addAll(part.toGoogleParts())
                    }
                }

                is PartGroup.Tools -> {
                    val before = (previous as? PartGroup.Content)?.parts?.lastOrNull()?.parallelServerParts(group)
                    val after = (next as? PartGroup.Content)?.parts?.firstOrNull()?.parallelServerParts(group)
                    before?.let { partsBuffer.add(it.first()) }
                    group.tools.forEach { partsBuffer.add(it.toFunctionCallPart()) }
                    before?.let { partsBuffer.add(it.last()) }
                    after?.let { partsBuffer.addAll(it) }

                    // 输出 model 消息
                    add(buildJsonObject {
                        put("role", "model")
                        putJsonArray("parts") { partsBuffer.forEach { add(it) } }
                    })
                    partsBuffer.clear()

                    // 紧跟 functionResponse
                    add(buildJsonObject {
                        put("role", "user")
                        putJsonArray("parts") {
                            group.tools.forEach { add(it.toFunctionResponsePart()) }
                        }
                    })
                }
            }
        }

        // 输出剩余内容
        if (partsBuffer.isNotEmpty()) {
            add(buildJsonObject {
                put("role", "model")
                    putJsonArray("parts") { partsBuffer.forEach { add(it) } }
            })
        }
    }

    /**
     * 中部 SYSTEM 消息转为 user 轮。空白/纯空 SYSTEM 跳过——
     * 空的 parts 数组会被 Gemini 400 拒绝。
     */
    private fun JsonArrayBuilder.addSystemAsUserTurn(message: UIMessage) {
        val textParts = message.parts.filterIsInstance<UIMessagePart.Text>()
            .filter { it.text.isNotBlank() }
        if (textParts.isEmpty()) return
        add(buildJsonObject {
            put("role", "user")
            putJsonArray("parts") {
                textParts.forEach { part ->
                    add(buildJsonObject { put("text", part.text) })
                }
            }
        })
    }

    private fun JsonArrayBuilder.addUserMessage(message: UIMessage) {
        add(buildJsonObject {
            put("role", commonRoleToGoogleRole(message.role))
            putJsonArray("parts") {
                message.parts.flatMap { it.toGoogleParts() }.forEach { add(it) }
            }
        })
    }

    private fun UIMessagePart.toGoogleParts(): List<JsonObject> = when (this) {
        is UIMessagePart.ServerTool -> toGoogleServerToolParts()
        else -> listOfNotNull(toGooglePart())
    }

    private fun UIMessagePart.toGooglePart(): JsonObject? = when (this) {
        is UIMessagePart.Text -> {
            val thoughtSignature = metadataAs<GoogleThoughtMetadata>()?.thoughtSignature
            buildJsonObject {
                put("text", text)
                thoughtSignature?.let { put("thoughtSignature", it) }
            }
        }

        is UIMessagePart.Reasoning -> {
            val thoughtSignature = metadataAs<GoogleThoughtMetadata>()?.thoughtSignature
            buildJsonObject {
                put("text", reasoning)
                put("thought", true)
                thoughtSignature?.let { put("thoughtSignature", it) }
            }
        }

        is UIMessagePart.Image -> {
            encodeBase64(false).getOrNull()?.let { encoded ->
                buildJsonObject {
                    put("inlineData", buildJsonObject {
                        put("mimeType", encoded.mimeType)
                        put("data", encoded.base64)
                    })
                    metadataAs<GoogleThoughtMetadata>()?.thoughtSignature?.let {
                        put("thoughtSignature", it)
                    }
                }
            }
        }

        is UIMessagePart.Video -> {
            encodeBase64(false).getOrNull()?.let { base64Data ->
                buildJsonObject {
                    put("inlineData", buildJsonObject {
                        put("mimeType", "video/mp4")
                        put("data", base64Data)
                    })
                }
            }
        }

        is UIMessagePart.Audio -> {
            encodeBase64(false).getOrNull()?.let { base64Data ->
                buildJsonObject {
                    put("inlineData", buildJsonObject {
                        put("mimeType", "audio/mp3")
                        put("data", base64Data)
                    })
                }
            }
        }

        else -> null
    }

    private fun UIMessagePart.Tool.toFunctionCallPart() = buildJsonObject {
        put("functionCall", buildJsonObject {
            put("name", toolName)
            put("args", inputAsJson())
            put("id", toolCallId)
        })
        metadataAs<GoogleThoughtMetadata>()?.thoughtSignature?.let {
            put("thoughtSignature", it)
        }
    }

    private fun UIMessagePart.Tool.toFunctionResponsePart() = buildJsonObject {
            put("functionResponse", buildJsonObject {
                put("name", toolName)
                put("id", toolCallId)

                // 1. 拆分出纯文本部分
                val textParts = output.filterIsInstance<UIMessagePart.Text>()
                
                // 2. 提取所有的多模态(图片/视频/音频)，并直接转为 Google 要求的格式
                // 过滤出最终包含 inlineData 的数据块
                val mediaGoogleParts = output
                    .filter { it !is UIMessagePart.Text }
                    .mapNotNull { it.toGooglePart() }
                    .filter { it.containsKey("inlineData") } 

                // 3. 构建给模型看的结构化 response 节点
                put("response", buildJsonObject {
                    // 处理文本结果
                    if (textParts.isNotEmpty()) {
                        put(
                            "result", 
                            textParts.joinToString("\n") { it.text }
                        )
                    } else if (mediaGoogleParts.isEmpty()) {
                        // 如果工具啥都没返回，给个兜底成功状态
                        put("result", " ")
                    }

                    // 处理媒体数据（图片、音频、视频），打上 $ref 标签
                    mediaGoogleParts.forEachIndexed { index, _ ->
                        val refName = "media_ref_$index"
                        put(refName, buildJsonObject {
                            put("\$ref", refName)
                        })
                    }
                })

                // 4. 将真实的 Base64 多媒体数据挂载到 parts 中，并建立指针绑定
                if (mediaGoogleParts.isNotEmpty()) {
                    putJsonArray("parts") {
                        mediaGoogleParts.forEachIndexed { index, googlePart ->
                            val refName = "media_ref_$index"
                            val inlineData = googlePart["inlineData"]!!.jsonObject

                            add(buildJsonObject {
                                // 重新组装 inlineData，并在内部注入 displayName
                                put("inlineData", buildJsonObject {
                                    // 复制原有的 mimeType 和 data
                                    inlineData.forEach { (k, v) -> put(k, v) }
                                    // 添加能够让 $ref 认出它的唯一名称
                                    put("displayName", refName)
                                })
                                
                                // 保留可能存在的其他字段
                                googlePart.forEach { (k, v) ->
                                    if (k != "inlineData") put(k, v)
                                }
                            })
                        }
                    }
                }
            })
        }

    private fun UIMessagePart.parallelServerParts(group: PartGroup?): List<JsonObject>? {
        if (this !is UIMessagePart.ServerTool || group !is PartGroup.Tools) return null
        val ids = metadata?.get(PARALLEL_CALLS) as? JsonArray ?: return null
        if (ids != JsonArray(group.tools.map { JsonPrimitive(it.toolCallId) })) return null
        return toGoogleServerToolParts().takeIf { it.size == 2 }
    }

    private fun UIMessagePart.ServerTool.toGoogleServerToolParts(): List<JsonObject> {
        val metadata = metadataAs<ServerToolMetadata>()
        val protocol = metadata?.protocol
        if (protocol != null && protocol != ServerToolProtocol.GOOGLE_GENERATE_CONTENT) {
            return emptyList()
        }

        return buildList {
            metadata?.call?.let(::add)
            metadata?.result?.let(::add)
        }
    }

    private fun JsonObject.toGoogleThoughtMetadata() =
        this["thoughtSignature"]?.jsonPrimitive?.contentOrNull?.let {
            GoogleThoughtMetadata(thoughtSignature = it).toMetadata()
        }

    private fun mergeGoogleMetadata(first: JsonObject?, second: JsonObject?): JsonObject? = when {
        first == null -> second
        second == null -> first
        else -> JsonObject(first + second)
    }

    private fun parseUsageMeta(jsonObject: JsonObject?): TokenUsage? {
        if (jsonObject == null) {
            return null
        }
        val promptTokens = jsonObject["promptTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0
        val thoughtTokens = jsonObject["thoughtsTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0
        val cachedTokens = jsonObject["cachedContentTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0
        val candidatesTokens = jsonObject["candidatesTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0
        val totalTokens = jsonObject["totalTokenCount"]?.jsonPrimitiveOrNull?.intOrNull ?: 0
        return TokenUsage(
            promptTokens = promptTokens,
            completionTokens = candidatesTokens + thoughtTokens,
            totalTokens = totalTokens,
            cachedTokens = cachedTokens
        )
    }
}

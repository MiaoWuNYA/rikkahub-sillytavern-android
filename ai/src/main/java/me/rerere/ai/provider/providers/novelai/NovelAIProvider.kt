package me.rerere.ai.provider.providers.novelai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.provider.DEFAULT_NOVELAI_IMAGE_MODELS
import me.rerere.ai.provider.DEFAULT_NOVELAI_TEXT_MODELS
import me.rerere.ai.provider.ImageEditParams
import me.rerere.ai.provider.ImageGenerationParams
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderQuota
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.providers.openai.ChatCompletionsAPI
import me.rerere.ai.ui.ImageGenerationItem
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.util.KeyRoulette
import me.rerere.ai.util.mergeCustomBody
import me.rerere.ai.util.mergeCustomHeaders
import me.rerere.common.http.await
import me.rerere.common.novelai.NovelAIAnlasGuard
import me.rerere.common.novelai.NovelAIAnlasGuardException
import me.rerere.common.novelai.NovelAIApiException
import me.rerere.common.novelai.NovelAIGenerationConfig
import me.rerere.common.novelai.NovelAIModels
import me.rerere.common.novelai.NovelAIPacer
import me.rerere.common.novelai.NovelAIProtocol
import me.rerere.common.novelai.NovelAIRequestPacer
import me.rerere.common.novelai.NovelAIResponseDecoder
import me.rerere.common.novelai.NovelAISubscriptionParser
import me.rerere.common.novelai.NovelAISubscriptionResponse
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class NovelAIProvider(
    baseClient: OkHttpClient,
    private val pacer: NovelAIPacer = NovelAIRequestPacer,
) : Provider<ProviderSetting.NovelAI> {

    private val chatClient: OkHttpClient = baseClient
    private val chatCompletionsAPI = ChatCompletionsAPI(
        client = chatClient,
        keyRoulette = KeyRoulette.default(),
    )

    private val client: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    override suspend fun listModels(providerSetting: ProviderSetting.NovelAI): List<Model> =
        withContext(Dispatchers.IO) {
            val token = NovelAIProtocol.normalizeToken(providerSetting.apiKey)
            val fetchedTextModels = if (token.isNotBlank()) {
                runCatching {
                    fetchTextModels(providerSetting, token)
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val textModels = fetchedTextModels.ifEmpty { DEFAULT_NOVELAI_TEXT_MODELS }
            (textModels + DEFAULT_NOVELAI_IMAGE_MODELS).distinctBy { it.modelId }
        }

    override suspend fun getQuota(providerSetting: ProviderSetting.NovelAI): ProviderQuota? {
        val token = NovelAIProtocol.normalizeToken(providerSetting.apiKey)
        if (token.isBlank()) return null
        val subscription = fetchSubscription(providerSetting, token)
        return ProviderQuota.Balance(NovelAISubscriptionParser.formatQuotaSummary(subscription))
    }

    override suspend fun generateText(
        providerSetting: ProviderSetting.NovelAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult {
        val adapter = buildTextOpenAIAdapter(providerSetting, params.model)
        return chatCompletionsAPI.generateText(
            providerSetting = adapter,
            messages = messages,
            params = params,
            forceNovelAICompat = true,
        )
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting.NovelAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> {
        val adapter = buildTextOpenAIAdapter(providerSetting, params.model)
        return chatCompletionsAPI.streamText(
            providerSetting = adapter,
            messages = messages,
            params = params,
            forceNovelAICompat = true,
        )
    }

    private fun buildTextOpenAIAdapter(
        providerSetting: ProviderSetting.NovelAI,
        model: Model,
    ): ProviderSetting.OpenAI {
        val token = NovelAIProtocol.normalizeToken(providerSetting.apiKey)
        require(token.isNotBlank()) { "NovelAI API token is required" }
        require(!NovelAIModels.isImageModel(model.modelId) && model.type != ModelType.IMAGE) {
            "Model '${model.modelId}' is an image generation model and cannot be used for text chat."
        }
        require(!NovelAIModels.isLegacyCompletionOnlyTextModel(model.modelId)) {
            "Model '${model.modelId}' only supports legacy /ai/generate completion, not /oa/v1/chat/completions. Use xialong-v1 or glm-4-6."
        }
        return ProviderSetting.OpenAI(
            id = providerSetting.id,
            enabled = providerSetting.enabled,
            name = providerSetting.name,
            apiKey = token,
            baseUrl = NovelAIProtocol.resolveTextBaseUrl(providerSetting.textBaseUrl),
            chatCompletionsPath = "/chat/completions",
            useResponseApi = false,
            includeHistoryReasoning = false,
            customHeaders = providerSetting.customHeaders,
        )
    }

    private suspend fun fetchTextModels(
        providerSetting: ProviderSetting.NovelAI,
        token: String,
    ): List<Model> {
        val url = NovelAIProtocol.resolveTextModelsUrl(providerSetting.textBaseUrl)
        val request = Request.Builder()
            .url(url)
            .headers(providerSetting.mergeCustomHeaders())
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .get()
            .build()
        val bodyStr = chatClient.newCall(request).await().use { response ->
            if (!response.isSuccessful) {
                return emptyList()
            }
            response.body.string()
        }
        if (bodyStr.isBlank()) return emptyList()
        val bodyJson = json.parseToJsonElement(bodyStr).jsonObject
        val data = bodyJson["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { element ->
            val obj = element.jsonObject
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (id.isEmpty() || NovelAIModels.isImageModel(id)) return@mapNotNull null
            val profile = NovelAIModels.resolveTextProfile(id)
            val contextLen = profile?.contextLength ?: 28_672
            val supportsReasoning = profile?.supportsEnableThinking ?: true
            Model(
                modelId = id,
                displayName = profile?.displayName ?: id,
                type = ModelType.CHAT,
                inputModalities = listOf(Modality.TEXT),
                outputModalities = listOf(Modality.TEXT),
                abilities = if (supportsReasoning) listOf(ModelAbility.REASONING) else emptyList(),
                contextWindowTokens = contextLen,
                contextLength = contextLen,
            )
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    override suspend fun generateImage(
        providerSetting: ProviderSetting,
        params: ImageGenerationParams,
    ): Flow<ImageGenerationItem> = flow {
        require(providerSetting is ProviderSetting.NovelAI) {
            "Expected ProviderSetting.NovelAI, got ${providerSetting::class.simpleName}"
        }
        val token = NovelAIProtocol.normalizeToken(providerSetting.apiKey)
        require(token.isNotBlank()) { "NovelAI API token is required" }

        if (!providerSetting.allowPaidGeneration) {
            val subscription = fetchSubscription(providerSetting, token, params.customHeaders)
            NovelAIAnlasGuard.verifySubscriptionForFreeGeneration(
                subscription = subscription,
                modelId = params.model.modelId,
            ).getOrThrow()
        }

        val (width, height) = resolveDimensions(
            size = params.size,
            defaultWidth = providerSetting.defaultWidth,
            defaultHeight = providerSetting.defaultHeight,
        )
        val modelExtra = JsonObject(emptyMap()).mergeCustomBody(params.customBody)
            .takeIf { it.isNotEmpty() }

        val payload = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(
                modelId = params.model.modelId,
                prompt = params.prompt,
                negativePrompt = providerSetting.defaultNegativePrompt,
                width = width,
                height = height,
                steps = providerSetting.defaultSteps,
                scale = providerSetting.defaultScale,
                sampler = providerSetting.defaultSampler,
                noiseSchedule = providerSetting.defaultNoiseSchedule,
                nSamples = params.numOfImages,
                ucPresetId = providerSetting.ucPresetId,
                qualityPresetId = providerSetting.qualityPresetId,
                action = "generate",
                allowPaidGeneration = providerSetting.allowPaidGeneration,
                extraParametersJson = providerSetting.extraParametersJson,
                extraParametersObject = modelExtra,
            )
        )

        val decoded = executeGeneration(
            providerSetting = providerSetting,
            token = token,
            payload = payload,
            customHeaders = params.customHeaders,
        )
        emit(
            ImageGenerationItem(
                data = Base64.encode(decoded.bytes),
                mimeType = decoded.mimeType,
            )
        )
    }.flowOn(Dispatchers.IO)

    @OptIn(ExperimentalEncodingApi::class)
    override suspend fun editImage(
        providerSetting: ProviderSetting,
        params: ImageEditParams,
    ): Flow<ImageGenerationItem> = flow {
        require(providerSetting is ProviderSetting.NovelAI) {
            "Expected ProviderSetting.NovelAI, got ${providerSetting::class.simpleName}"
        }
        if (!providerSetting.allowPaidGeneration) {
            throw NovelAIAnlasGuardException(
                "Anlas Guard is enabled: image editing (img2img/infill) consumes Anlas. " +
                    "Enable 'Allow Paid Generation' in NovelAI settings to use editImage."
            )
        }
        val token = NovelAIProtocol.normalizeToken(providerSetting.apiKey)
        require(token.isNotBlank()) { "NovelAI API token is required" }

        val sourcePath = params.images.firstOrNull()
            ?: throw IllegalArgumentException("At least one source image is required for NovelAI editImage")
        val sourceFile = File(sourcePath.removePrefix("file://"))
        require(sourceFile.exists() && sourceFile.isFile) {
            "Source image file does not exist: $sourcePath"
        }
        val imageBase64 = Base64.encode(sourceFile.readBytes())

        val (width, height) = resolveDimensions(
            size = params.size,
            defaultWidth = providerSetting.defaultWidth,
            defaultHeight = providerSetting.defaultHeight,
        )
        val modelExtra = JsonObject(emptyMap()).mergeCustomBody(params.customBody)
            .takeIf { it.isNotEmpty() }

        val payload = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(
                modelId = params.model.modelId,
                prompt = params.prompt,
                negativePrompt = providerSetting.defaultNegativePrompt,
                width = width,
                height = height,
                steps = providerSetting.defaultSteps,
                scale = providerSetting.defaultScale,
                sampler = providerSetting.defaultSampler,
                noiseSchedule = providerSetting.defaultNoiseSchedule,
                nSamples = params.numOfImages,
                ucPresetId = providerSetting.ucPresetId,
                qualityPresetId = providerSetting.qualityPresetId,
                action = "img2img",
                allowPaidGeneration = true,
                extraParametersJson = providerSetting.extraParametersJson,
                extraParametersObject = modelExtra,
                img2ImgImageBase64 = imageBase64,
            )
        )

        val decoded = executeGeneration(
            providerSetting = providerSetting,
            token = token,
            payload = payload,
            customHeaders = params.customHeaders,
        )
        emit(
            ImageGenerationItem(
                data = Base64.encode(decoded.bytes),
                mimeType = decoded.mimeType,
            )
        )
    }.flowOn(Dispatchers.IO)

    internal suspend fun fetchSubscription(
        providerSetting: ProviderSetting.NovelAI,
        token: String,
        customHeaders: List<CustomHeader> = emptyList(),
    ): NovelAISubscriptionResponse = withContext(Dispatchers.IO) {
        val url = NovelAIProtocol.resolveSubscriptionUrl(providerSetting.baseUrl)
        val request = Request.Builder()
            .url(url)
            .headers(providerSetting.mergeCustomHeaders(customHeaders))
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .get()
            .build()
        val body = client.newCall(request).await().use { response ->
            val rawBytes = response.body.bytes()
            if (!response.isSuccessful) {
                val errMsg = NovelAIResponseDecoder.extractErrorMessage(rawBytes)
                throw NovelAIApiException(
                    statusCode = response.code,
                    message = errMsg,
                    retryable = false,
                )
            }
            rawBytes.toString(Charsets.UTF_8)
        }
        NovelAISubscriptionParser.parse(body)
    }

    private suspend fun executeGeneration(
        providerSetting: ProviderSetting.NovelAI,
        token: String,
        payload: JsonObject,
        customHeaders: List<CustomHeader>,
    ) = withContext(Dispatchers.IO) {
        val url = NovelAIProtocol.resolveGenerateImageUrl(providerSetting.baseUrl)
        val bodyString = json.encodeToString(JsonObject.serializer(), payload)
        val result = pacer.executeWithPacingAndRetry(client) {
            Request.Builder()
                .url(url)
                .headers(providerSetting.mergeCustomHeaders(customHeaders))
                .header("Authorization", "Bearer $token")
                .header("Accept", "*/*")
                .header("Content-Type", "application/json")
                .post(bodyString.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        }
        NovelAIResponseDecoder.decodeResponse(result.bodyBytes)
    }

    internal fun resolveDimensions(
        size: String,
        defaultWidth: Int,
        defaultHeight: Int,
    ): Pair<Int, Int> {
        val trimmed = size.trim()
        if (trimmed.isNotEmpty() && !trimmed.equals("auto", ignoreCase = true)) {
            val match = DIMENSIONS_REGEX.matchEntire(trimmed)
            if (match != null) {
                val w = match.groupValues[1].toIntOrNull()
                val h = match.groupValues[2].toIntOrNull()
                if (w != null && h != null && w >= 64 && h >= 64) {
                    return w to h
                }
            }
        }
        return defaultWidth.coerceAtLeast(64) to defaultHeight.coerceAtLeast(64)
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json".toMediaType()
        val DIMENSIONS_REGEX = Regex("""^(\d+)\s*[xX*]\s*(\d+)$""")
        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }
    }
}

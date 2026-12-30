package me.rerere.mediagen.provider.providers.novelai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.common.http.await
import me.rerere.common.novelai.NovelAIAnlasGuard
import me.rerere.common.novelai.NovelAIApiException
import me.rerere.common.novelai.NovelAIGenerationConfig
import me.rerere.common.novelai.NovelAIPacer
import me.rerere.common.novelai.NovelAIProtocol
import me.rerere.common.novelai.NovelAIRequestPacer
import me.rerere.common.novelai.NovelAIResponseDecoder
import me.rerere.common.novelai.NovelAISubscriptionParser
import me.rerere.common.novelai.NovelAISubscriptionResponse
import me.rerere.mediagen.model.MediaGenerationModel
import me.rerere.mediagen.model.MediaGenerationOutput
import me.rerere.mediagen.model.MediaGenerationRequest
import me.rerere.mediagen.model.MediaGenerationStatus
import me.rerere.mediagen.model.MediaGenerationTask
import me.rerere.mediagen.provider.MediaGenerationProvider
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid

class NovelAIMediaGenerationProvider(
    baseClient: OkHttpClient,
    private val pacer: NovelAIPacer = NovelAIRequestPacer,
) : MediaGenerationProvider<MediaGenerationProviderSetting.NovelAI> {

    override val id: String = PROVIDER_ID

    private val client: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    override suspend fun create(
        setting: MediaGenerationProviderSetting.NovelAI,
        model: MediaGenerationModel,
        request: MediaGenerationRequest,
    ): Result<MediaGenerationTask> = runCatching {
        val token = NovelAIProtocol.normalizeToken(setting.apiKey)
        require(token.isNotBlank()) { "NovelAI API token is required" }

        val payload = buildBody(setting, model, request)

        if (!setting.allowPaidGeneration) {
            val subscription = fetchSubscription(setting, token)
            NovelAIAnlasGuard.verifySubscriptionForFreeGeneration(
                subscription = subscription,
                modelId = model.modelId,
            ).getOrThrow()
        }

        val url = NovelAIProtocol.resolveGenerateImageUrl(setting.baseUrl)
        val bodyString = json.encodeToString(JsonObject.serializer(), payload)
        val result = withContext(Dispatchers.IO) {
            pacer.executeWithPacingAndRetry(client) {
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "*/*")
                    .header("Content-Type", "application/json")
                    .post(bodyString.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
            }
        }

        val decoded = NovelAIResponseDecoder.decodeResponse(result.bodyBytes)
        val paramsObj = payload["parameters"]?.jsonObject
        val outW = paramsObj?.get("width")?.jsonPrimitive?.intOrNull ?: DEFAULT_WIDTH
        val outH = paramsObj?.get("height")?.jsonPrimitive?.intOrNull ?: DEFAULT_HEIGHT

        MediaGenerationTask(
            id = Uuid.random().toString(),
            hasRemoteId = false,
            provider = id,
            model = model.modelId,
            status = MediaGenerationStatus.SUCCEEDED,
            outputs = listOf(
                MediaGenerationOutput(
                    data = decoded.bytes,
                    mimeType = decoded.mimeType,
                    resolution = "${outW}x$outH",
                )
            ),
        )
    }

    internal fun buildBody(
        setting: MediaGenerationProviderSetting.NovelAI,
        model: MediaGenerationModel,
        request: MediaGenerationRequest,
    ): JsonObject {
        validate(request)
        val (width, height) = resolveDimensions(request.resolution, request.aspectRatio)
        return NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(
                modelId = model.modelId,
                prompt = request.prompt.orEmpty(),
                negativePrompt = setting.defaultNegativePrompt,
                width = width,
                height = height,
                steps = setting.defaultSteps,
                scale = setting.defaultScale,
                sampler = setting.defaultSampler,
                noiseSchedule = setting.defaultNoiseSchedule,
                seed = request.seed,
                nSamples = request.count ?: 1,
                ucPresetId = setting.ucPresetId,
                qualityPresetId = setting.qualityPresetId,
                action = "generate",
                allowPaidGeneration = setting.allowPaidGeneration,
                extraParametersJson = setting.extraParametersJson,
                extraParametersObject = request.extraParameters.takeIf { it.isNotEmpty() },
            )
        )
    }

    internal suspend fun fetchSubscription(
        setting: MediaGenerationProviderSetting.NovelAI,
        token: String,
    ): NovelAISubscriptionResponse = withContext(Dispatchers.IO) {
        val url = NovelAIProtocol.resolveSubscriptionUrl(setting.baseUrl)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .get()
            .build()
        val body = client.newCall(request).await().use { response ->
            val rawBytes = response.body.bytes()
            if (!response.isSuccessful) {
                throw NovelAIApiException(
                    statusCode = response.code,
                    message = NovelAIResponseDecoder.extractErrorMessage(rawBytes),
                    retryable = false,
                )
            }
            rawBytes.toString(Charsets.UTF_8)
        }
        NovelAISubscriptionParser.parse(body)
    }

    private fun validate(request: MediaGenerationRequest) {
        require(!request.prompt.isNullOrBlank()) { "NovelAI image generation requires a non-empty prompt" }
        require(request.inputs.isEmpty()) { "NovelAI image generation does not support input images" }
        require(request.durationSeconds == null) { "NovelAI image generation does not expose duration" }
        require(request.generateAudio == null) { "NovelAI image generation does not expose generateAudio" }
        require(request.watermark == null) { "NovelAI image generation does not expose watermark" }
        require(request.promptEnhancement == null) { "NovelAI image generation does not expose prompt enhancement" }
        require(request.callbackUrl == null) { "NovelAI image generation returns results synchronously" }
    }

    internal fun resolveDimensions(resolution: String?, aspectRatio: String?): Pair<Int, Int> {
        val res = resolution?.trim().orEmpty()
        if (res.isNotEmpty() && !res.equals("auto", ignoreCase = true)) {
            val match = DIMENSIONS_REGEX.matchEntire(res)
            if (match != null) {
                val w = match.groupValues[1].toIntOrNull()
                val h = match.groupValues[2].toIntOrNull()
                if (w != null && h != null && w >= 64 && h >= 64) {
                    return w to h
                }
            }
        }
        return when (aspectRatio?.trim()?.lowercase()) {
            "1:1" -> 1024 to 1024
            "2:3", "3:4", "4:5", "9:16" -> 832 to 1216
            "3:2", "4:3", "5:4", "16:9" -> 1216 to 832
            else -> DEFAULT_WIDTH to DEFAULT_HEIGHT
        }
    }

    private companion object {
        const val PROVIDER_ID = "novelai"
        const val DEFAULT_WIDTH = 832
        const val DEFAULT_HEIGHT = 1216
        val JSON_MEDIA_TYPE = "application/json".toMediaType()
        val DIMENSIONS_REGEX = Regex("""^(\d+)\s*[xX*]\s*(\d+)$""")
        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }
    }
}

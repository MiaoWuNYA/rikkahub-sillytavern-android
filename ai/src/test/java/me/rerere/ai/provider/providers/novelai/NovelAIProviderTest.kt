package me.rerere.ai.provider.providers.novelai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.ImageEditParams
import me.rerere.ai.provider.ImageGenerationParams
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderQuota
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.openai.OpenAIProvider
import me.rerere.ai.provider.supportsBuiltInSearch
import me.rerere.ai.provider.supportsQuota
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.common.novelai.NovelAIAnlasGuardException
import me.rerere.common.novelai.NovelAIPacer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
class NovelAIProviderTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val samplePng = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0x02, 0x03, 0x04
    )

    private fun zipPayload(bytes: ByteArray): ByteArray = ByteArrayOutputStream().use { baos ->
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("image_0.png"))
            zos.write(bytes)
            zos.closeEntry()
        }
        baos.toByteArray()
    }

    private fun fakePacer(): NovelAIPacer {
        var clock = 0L
        return NovelAIPacer(
            clockMs = { clock },
            delayFn = { clock += it },
            jitterMs = { 0L },
        )
    }

    private fun subscriptionJson(
        tier: Int = 3,
        active: Boolean = true,
        isNegative: Boolean = false,
        percent: Int = 100,
    ): String = """
        {
          "tier": $tier,
          "active": $active,
          "expiresAt": 4000000000,
          "trainingStepsLeft": { "fixedTrainingStepsLeft": 8000, "purchasedTrainingSteps": 500 },
          "usage": { "percent": $percent, "purchasedPercent": 0, "isNegative": $isNegative }
        }
    """.trimIndent()

    @Test
    fun providerSettingNovelAIRoundTripsSerializationAndCapabilities() {
        val setting: ProviderSetting = ProviderSetting.NovelAI(
            apiKey = "pst-secret",
            defaultSteps = 20,
            allowPaidGeneration = false,
            extraParametersJson = """{"cfg_rescale": 0.25}""",
        )

        val encoded = json.encodeToString(ProviderSetting.serializer(), setting)
        assertTrue(encoded.contains("\"type\":\"novelai\""))
        val decoded = json.decodeFromString(ProviderSetting.serializer(), encoded)
        assertTrue(decoded is ProviderSetting.NovelAI)
        assertEquals(setting.id, decoded.id)
        assertEquals("pst-secret", (decoded as ProviderSetting.NovelAI).apiKey)
        assertEquals(20, decoded.defaultSteps)
        assertFalse(decoded.supportsBuiltInSearch)
        assertTrue(decoded.supportsQuota)
        assertFalse(ProviderSetting.NovelAI(apiKey = "").supportsQuota)
    }

    @Test
    fun listModelsAndGetQuotaReturnPresetsAndSubscriptionSummary() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                requests += req
                val body = if (req.url.encodedPath.endsWith("/oa/v1/models")) {
                    """{"object":"list","data":[{"id":"xialong-v1"},{"id":"glm-4-6"}]}"""
                } else {
                    subscriptionJson()
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val provider = NovelAIProvider(client, fakePacer())
        val setting = ProviderSetting.NovelAI(apiKey = "Bearer pst-token-123")

        val models = provider.listModels(setting)
        val chatModels = models.filter { it.type == ModelType.CHAT }
        val imageModels = models.filter { it.type == ModelType.IMAGE }
        assertEquals(2, chatModels.size)
        assertEquals(7, imageModels.size)
        assertTrue(chatModels.any { it.modelId == "xialong-v1" && it.contextLength == 28_672 })
        assertTrue(chatModels.any { it.modelId == "glm-4-6" })
        assertTrue(imageModels.any { it.modelId == "nai-diffusion-5-full" })
        assertTrue(imageModels.any { it.modelId == "nai-diffusion-5-full-medium" })

        val quota = provider.getQuota(setting) as ProviderQuota.Balance
        assertTrue(quota.value.contains("8500"))
        assertTrue(quota.value.contains("Opus"))
        assertTrue(quota.value.contains("100%"))
        assertEquals("https://text.novelai.net/oa/v1/models", requests[0].url.toString())
        assertEquals("https://image.novelai.net/user/subscription", requests[1].url.toString())
        assertEquals("Bearer pst-token-123", requests[1].header("Authorization"))
    }

    @Test
    fun generateImageRunsPreflightThenPostsNormalizedPayloadAndDecodesZip() = runBlocking {
        val requests = mutableListOf<Request>()
        val requestBodies = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                requests += req
                if (req.method == "POST") {
                    val buf = Buffer()
                    req.body!!.writeTo(buf)
                    requestBodies += buf.readUtf8()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("")
                        .body(zipPayload(samplePng).toResponseBody("application/zip".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("")
                        .body(subscriptionJson().toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val provider = NovelAIProvider(client, fakePacer())
        val setting = ProviderSetting.NovelAI(
            apiKey = "pst-key",
            baseUrl = "https://proxy.example.com/",
            defaultNegativePrompt = "ugly",
            allowPaidGeneration = false,
            extraParametersJson = """{"steps": 45, "n_samples": 4, "cfg_rescale": 0.2}""",
        )
        val model = Model(modelId = "nai-diffusion-5-full", type = ModelType.IMAGE)

        val items = provider.generateImage(
            setting,
            ImageGenerationParams(model = model, prompt = "1girl, smile", size = "1024x1024"),
        ).toList()

        assertEquals(1, items.size)
        assertEquals("image/png", items[0].mimeType)
        assertEquals(Base64.encode(samplePng), items[0].data)

        assertEquals(2, requests.size)
        assertEquals("https://proxy.example.com/user/subscription", requests[0].url.toString())
        assertEquals("https://proxy.example.com/ai/generate-image", requests[1].url.toString())

        val sentJson = json.parseToJsonElement(requestBodies.single()).jsonObject
        val sentParams = sentJson["parameters"]!!.jsonObject
        // Anlas Guard clamped steps from 45 -> 23 and n_samples from 4 -> 1
        assertEquals(23, sentParams["steps"]!!.jsonPrimitive.int)
        assertEquals(1, sentParams["n_samples"]!!.jsonPrimitive.int)
        assertEquals(1024, sentParams["width"]!!.jsonPrimitive.int)
        assertEquals(1024, sentParams["height"]!!.jsonPrimitive.int)
    }

    @Test
    fun generateImageBlocksWhenV5UsageDepletedAndEditImageBlockedWhenGuardActive() {
        val postCalled = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.method == "POST") postCalled += req.url.toString()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("")
                    .body(
                        subscriptionJson(
                            isNegative = true,
                            percent = 0
                        ).toResponseBody("application/json".toMediaType())
                    )
                    .build()
            }
            .build()

        val provider = NovelAIProvider(client, fakePacer())
        val setting = ProviderSetting.NovelAI(apiKey = "pst-key", allowPaidGeneration = false)
        val model = Model(modelId = "nai-diffusion-5-full", type = ModelType.IMAGE)

        assertThrows(NovelAIAnlasGuardException::class.java) {
            runBlocking {
                provider.generateImage(setting, ImageGenerationParams(model = model, prompt = "cat")).toList()
            }
        }
        assertTrue("POST must not be called when preflight fails", postCalled.isEmpty())

        assertThrows(NovelAIAnlasGuardException::class.java) {
            runBlocking {
                provider.editImage(
                    setting,
                    ImageEditParams(model = model, prompt = "edit", images = listOf("a.png")),
                ).toList()
            }
        }
    }

    @Test
    fun generateTextUsesStreamingBufferAndStrictOaPayload() = runBlocking {
        val capturedUrls = mutableListOf<String>()
        val capturedBodies = mutableListOf<String>()
        val sseBody = """
            data: {"id":"cmpl-nai-1","model":"xialong-v1","choices":[{"index":0,"delta":{"role":"assistant","content":""}}]}

            data: {"id":"cmpl-nai-1","model":"xialong-v1","choices":[{"index":0,"delta":{"content":"Hello from "}}]}

            data: {"id":"cmpl-nai-1","model":"xialong-v1","choices":[{"index":0,"delta":{"content":"xialong"},"finish_reason":"stop"}]}

            data: [DONE]

        """.trimIndent()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedUrls += req.url.toString()
                val buf = Buffer()
                req.body!!.writeTo(buf)
                capturedBodies += buf.readUtf8()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sseBody.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }
            .build()

        val provider = NovelAIProvider(client, fakePacer())
        val setting = ProviderSetting.NovelAI(
            apiKey = "pst-text-key",
            textBaseUrl = "https://text.novelai.net/v1",
        )
        val model = Model(
            modelId = "xialong-v1",
            type = ModelType.CHAT,
            inputModalities = listOf(Modality.TEXT),
            outputModalities = listOf(Modality.TEXT),
            abilities = listOf(ModelAbility.REASONING, ModelAbility.TOOL),
            contextLength = 28_672,
        )
        val result = provider.generateText(
            providerSetting = setting,
            messages = listOf(
                UIMessage.system("System prompt"),
                UIMessage(
                    role = me.rerere.ai.core.MessageRole.USER,
                    parts = listOf(
                        UIMessagePart.Text("User message"),
                        UIMessagePart.Image("file:///tmp/ignored.png"),
                    ),
                ),
                UIMessage(
                    role = me.rerere.ai.core.MessageRole.ASSISTANT,
                    parts = listOf(
                        UIMessagePart.Reasoning("hidden thought"),
                        UIMessagePart.Text("Assistant reply"),
                    ),
                ),
            ),
            params = TextGenerationParams(
                model = model,
                tools = listOf(Tool(name = "dummy", description = "dummy", execute = { emptyList() })),
                reasoningLevel = ReasoningLevel.OFF,
            ),
        )

        assertEquals("https://text.novelai.net/oa/v1/chat/completions", capturedUrls.single())
        assertEquals("Hello from xialong", result.message.parts.filterIsInstance<UIMessagePart.Text>().single().text)

        val sentJson = json.parseToJsonElement(capturedBodies.single()).jsonObject
        assertTrue(sentJson["stream"]!!.jsonPrimitive.boolean)
        assertFalse(sentJson.containsKey("tools"))
        assertFalse(sentJson.containsKey("stream_options"))
        assertFalse(sentJson.containsKey("reasoning_effort"))
        assertFalse(sentJson.containsKey("thinking"))
        assertFalse(sentJson["enable_thinking"]!!.jsonPrimitive.boolean)

        val sentMessages = sentJson["messages"]!!.jsonArray
        assertEquals(3, sentMessages.size)
        sentMessages.forEach { msg ->
            val obj = msg.jsonObject
            assertTrue(obj["role"]!!.jsonPrimitive.content in setOf("system", "user", "assistant"))
            assertTrue(obj["content"]!!.jsonPrimitive.isString)
            assertFalse(obj.containsKey("reasoning_content"))
            assertFalse(obj.containsKey("tool_calls"))
        }
    }

    @Test
    fun nonNovelAiOpenAiProviderGenerateTextSupportsChoicesTextFallback() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """
                        {
                          "id": "cmpl-proxy-1",
                          "model": "proxy-model",
                          "choices": [
                            {
                              "index": 0,
                              "text": "Fallback prose",
                              "finish_reason": "stop"
                            }
                          ]
                        }
                        """.trimIndent().toResponseBody("application/json".toMediaType())
                    )
                    .build()
            }
            .build()

        val openAiProvider = OpenAIProvider(client)
        val result = openAiProvider.generateText(
            providerSetting = ProviderSetting.OpenAI(
                apiKey = "sk-proxy",
                baseUrl = "https://proxy.example.com/v1",
            ),
            messages = listOf(UIMessage.user("hi")),
            params = TextGenerationParams(model = Model(modelId = "proxy-model", type = ModelType.CHAT)),
        )
        assertEquals("Fallback prose", result.message.parts.filterIsInstance<UIMessagePart.Text>().single().text)
    }

    @Test
    fun streamTextSupportsDeltaAndTextFallbackChunks() = runBlocking {
        val sseBody = """
            data: {"id":"1","model":"xialong-v1","choices":[{"index":0,"delta":{"content":"Part 1 "}}]}

            data: {"id":"1","model":"xialong-v1","choices":[{"index":0,"text":"Part 2","finish_reason":"stop"}]}

            data: [DONE]

        """.trimIndent()
        val capturedBodies = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body!!.writeTo(buf)
                capturedBodies += buf.readUtf8()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sseBody.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }
            .build()

        val provider = NovelAIProvider(client, fakePacer())
        val setting = ProviderSetting.NovelAI(apiKey = "pst-text-key")
        val model = Model(
            modelId = "xialong-v1",
            type = ModelType.CHAT,
            abilities = listOf(ModelAbility.REASONING),
        )
        val chunks = provider.streamText(
            providerSetting = setting,
            messages = listOf(UIMessage.user("hi")),
            params = TextGenerationParams(model = model, reasoningLevel = ReasoningLevel.HIGH),
        ).toList()

        val text = chunks.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text }
        assertEquals("Part 1 Part 2", text)

        val sentJson = json.parseToJsonElement(capturedBodies.single()).jsonObject
        assertFalse(sentJson.containsKey("stream_options"))
        assertTrue(sentJson["enable_thinking"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun generateTextRejectsImageAndLegacyCompletionModels() {
        val provider = NovelAIProvider(OkHttpClient(), fakePacer())
        val setting = ProviderSetting.NovelAI(apiKey = "pst-key")

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                provider.generateText(
                    setting,
                    listOf(UIMessage.user("hi")),
                    TextGenerationParams(model = Model(modelId = "nai-diffusion-5-full", type = ModelType.IMAGE)),
                )
            }
        }

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                provider.generateText(
                    setting,
                    listOf(UIMessage.user("hi")),
                    TextGenerationParams(model = Model(modelId = "kayra-v1", type = ModelType.CHAT)),
                )
            }
        }
    }

    @Test
    fun openAiProviderNormalizesNovelAiHostAndReportsPlainText404Cleanly() {
        val requestedUrls = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                requestedUrls += req.url.toString()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("404 page not found\n".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val openAiProvider = OpenAIProvider(client)
        val setting = ProviderSetting.OpenAI(
            apiKey = "pst-key",
            baseUrl = "https://text.novelai.net/v1",
            useResponseApi = true,
        )
        val model = Model(modelId = "xialong-v1", type = ModelType.CHAT)

        val thrown = assertThrows(Exception::class.java) {
            runBlocking {
                openAiProvider.streamText(
                    providerSetting = setting,
                    messages = listOf(UIMessage.user("hello")),
                    params = TextGenerationParams(model = model),
                ).toList()
            }
        }
        assertEquals("https://text.novelai.net/oa/v1/chat/completions", requestedUrls.single())
        assertTrue(thrown.message?.contains("404") == true)
        assertTrue(thrown.message?.contains("404 page not found") == true)
    }
}

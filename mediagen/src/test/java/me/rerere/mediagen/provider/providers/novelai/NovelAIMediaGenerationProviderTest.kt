package me.rerere.mediagen.provider.providers.novelai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.common.novelai.NovelAIAnlasGuardException
import me.rerere.common.novelai.NovelAIPacer
import me.rerere.mediagen.model.MediaGenerationModel
import me.rerere.mediagen.model.MediaGenerationRequest
import me.rerere.mediagen.model.MediaGenerationStatus
import me.rerere.mediagen.model.MediaKind
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.mediagen.provider.providers.bodyAsString
import me.rerere.mediagen.provider.providers.fakeClient
import me.rerere.mediagen.provider.providers.jsonResponse
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NovelAIMediaGenerationProviderTest {

    private val samplePng = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x05, 0x06, 0x07, 0x08
    )

    private fun zipPayload(bytes: ByteArray): ByteArray = ByteArrayOutputStream().use { baos ->
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("out.png"))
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

    @Test
    fun settingSerializesAndResolvesAspectRatioDimensions() {
        val setting: MediaGenerationProviderSetting = MediaGenerationProviderSetting.NovelAI(
            apiKey = "pst-test",
            defaultNegativePrompt = "lowres",
            allowPaidGeneration = false,
            extraParametersJson = """{"cfg_rescale": 0.1}""",
        )
        val encoded = Json.encodeToString(MediaGenerationProviderSetting.serializer(), setting)
        assertTrue(encoded.contains("\"type\":\"novelai\""))
        val decoded = Json.decodeFromString(MediaGenerationProviderSetting.serializer(), encoded)
        assertEquals(setting, decoded)

        val provider = NovelAIMediaGenerationProvider(fakeClient { error("unused") }, fakePacer())
        assertEquals(1024 to 1024, provider.resolveDimensions(null, "1:1"))
        assertEquals(1216 to 832, provider.resolveDimensions(null, "16:9"))
        assertEquals(832 to 1216, provider.resolveDimensions("832x1216", "16:9"))
    }

    @Test
    fun createRunsPreflightAndReturnsDecodedZipImageBytes() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = fakeClient(requests) { req ->
            if (req.method == "POST") {
                Response.Builder()
                    .request(req)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("")
                    .body(zipPayload(samplePng).toResponseBody("application/zip".toMediaType()))
                    .build()
            } else {
                jsonResponse(
                    req,
                    """
                    {
                      "tier": 3,
                      "active": true,
                      "expiresAt": 4000000000,
                      "trainingStepsLeft": { "fixedTrainingStepsLeft": 5000, "purchasedTrainingSteps": 0 },
                      "usage": { "percent": 80, "purchasedPercent": 0, "isNegative": false }
                    }
                    """.trimIndent(),
                )
            }
        }

        val provider = NovelAIMediaGenerationProvider(client, fakePacer())
        val setting = MediaGenerationProviderSetting.NovelAI(
            apiKey = "pst-media",
            allowPaidGeneration = false,
            extraParametersJson = """{"n_samples": 3}""",
        )
        val model = MediaGenerationModel(modelId = "nai-diffusion-5-full-medium", kind = MediaKind.IMAGE)
        val request = MediaGenerationRequest(
            prompt = "1girl, cafe",
            aspectRatio = "1:1",
            seed = 12345L,
            extraParameters = buildJsonObject {
                put("steps", 30)
            },
        )

        val task = provider.create(setting, model, request).getOrThrow()
        assertEquals(MediaGenerationStatus.SUCCEEDED, task.status)
        assertEquals(1, task.outputs.size)
        assertEquals("image/png", task.outputs[0].mimeType)
        assertEquals("1024x1024", task.outputs[0].resolution)
        assertArrayEquals(samplePng, task.outputs[0].data)

        val postReq = requests.last()
        val bodyJson = Json.parseToJsonElement(postReq.bodyAsString()).jsonObject
        val params = bodyJson["parameters"]!!.jsonObject
        // V5 Medium pinned steps = 14, Anlas Guard clamped n_samples = 1
        assertEquals(14, params["steps"]!!.jsonPrimitive.int)
        assertEquals(1, params["n_samples"]!!.jsonPrimitive.int)
        assertEquals(12345, params["seed"]!!.jsonPrimitive.int)
    }

    @Test
    fun createFailsClosedWhenNonOpusAndGuardEnabled() = runBlocking {
        val client = fakeClient { req ->
            jsonResponse(
                req,
                """{"tier": 1, "active": true, "trainingStepsLeft": {"fixedTrainingStepsLeft": 500, "purchasedTrainingSteps": 0}}""",
            )
        }
        val provider = NovelAIMediaGenerationProvider(client, fakePacer())
        val setting = MediaGenerationProviderSetting.NovelAI(apiKey = "pst-media", allowPaidGeneration = false)
        val model = MediaGenerationModel(modelId = "nai-diffusion-4-5-full", kind = MediaKind.IMAGE)
        val result = provider.create(setting, model, MediaGenerationRequest(prompt = "cat"))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is NovelAIAnlasGuardException)
    }
}

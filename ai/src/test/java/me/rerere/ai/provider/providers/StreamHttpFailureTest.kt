package me.rerere.ai.provider.providers

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.google.InteractionsAPI
import me.rerere.ai.provider.providers.openai.ChatCompletionsAPI
import me.rerere.ai.provider.providers.openai.ResponseAPI
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.util.KeyRoulette
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.internal.http.RealResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class StreamHttpFailureTest {
    private val messages = listOf(UIMessage.user("hello"))
    private val params = TextGenerationParams(model = Model(modelId = "test"))
    private val openAI = ProviderSetting.OpenAI(apiKey = "test")

    @Test
    fun `chat completions closes flow when HTTP error body fails to read`() = assertReadFailure { client ->
        ChatCompletionsAPI(client, KeyRoulette.default()).streamText(openAI, messages, params)
    }

    @Test
    fun `responses closes flow when HTTP error body fails to read`() = assertReadFailure { client ->
        ResponseAPI(client).streamText(openAI, messages, params)
    }

    @Test
    fun `interactions closes flow when HTTP error body fails to read`() = assertReadFailure { client ->
        InteractionsAPI(client).streamText(ProviderSetting.Google(apiKey = "test"), messages, params)
    }

    private fun assertReadFailure(stream: suspend (OkHttpClient) -> Flow<StreamChunk>) = runBlocking {
        val readFailure = IOException("truncated error response")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val source = object : ForwardingSource(Buffer()) {
                override fun read(sink: Buffer, byteCount: Long): Long = throw readFailure
            }
            // stringSafe only reads RealResponseBody. No network connection is needed.
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(503)
                .message("Unavailable")
                .body(RealResponseBody("application/json", -1L, source.buffer()))
                .build()
        }.build()
        val failure = runCatching { withTimeout(5_000) { stream(client).collect() } }.exceptionOrNull()
        val causes = generateSequence(failure) { it.cause }.toList()
        assertTrue("Expected HTTP 503, got $failure", failure?.message.orEmpty().contains("HTTP 503"))
        assertTrue("Missing body read exception: $causes", readFailure in causes)
    }
}

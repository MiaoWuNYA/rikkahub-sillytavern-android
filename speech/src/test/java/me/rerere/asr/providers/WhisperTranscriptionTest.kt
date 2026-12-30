package me.rerere.asr.providers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import me.rerere.asr.ASRProviderSetting
import me.rerere.asr.ASRStatus
import me.rerere.asr.TranscriptStatus
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.buffer
import okio.source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.Executors

class WhisperTranscriptionTest {
    private val setting = ASRProviderSetting.OpenAIWhisper(apiKey = "test-key")
    private val pcm = byteArrayOf(0, 1, -1, 10).toByteString()

    @Test
    fun `provider round trips separately from realtime and cannot be used for calls`() {
        val provider = setting.copy(baseUrl = "https://proxy.invalid/v1", prompt = "华灯", language = "zh")
        val encoded = Json.encodeToString(ASRProviderSetting.serializer(), provider)
        assertTrue(encoded.contains("openai_whisper"))
        assertEquals(provider, Json.decodeFromString<ASRProviderSetting>(encoded))
        assertEquals(provider.copy(name = "local"), provider.copyProvider(name = "local"))
        assertTrue(ASRProviderSetting.OpenAIWhisper::class in ASRProviderSetting.Types)
        assertFalse(provider.supportsServerVadVoiceMode)
        assertFalse(provider.supportsVoiceCalls)
        assertTrue(ASRProviderSetting.OpenAIRealtime().supportsVoiceCalls)
        assertTrue(ASRProviderSetting.MiMo().supportsVoiceCalls)
    }

    @Test
    fun `multipart request has a real mono PCM16 WAV and optional parameters`() {
        val api = WhisperTranscription(setting.copy(model = " custom-id ", language = " zh ", prompt = "华灯"))
        val request = api.request(pcm)
        assertEquals("POST", request.method)
        assertEquals("https://api.openai.com/v1/audio/transcriptions", request.url.toString())
        assertEquals("Bearer test-key", request.header("Authorization"))
        val body = request.body as MultipartBody
        assertEquals(MultipartBody.FORM, body.type)
        val parts = body.parts.associateBy {
            it.headers!!["Content-Disposition"]!!.substringAfter("name=\"").substringBefore('"')
        }
        assertEquals(setOf("model", "response_format", "language", "prompt", "file"), parts.keys)
        fun content(name: String) = Buffer().also { parts.getValue(name).body.writeTo(it) }
        assertEquals("custom-id", content("model").readUtf8())
        assertEquals("json", content("response_format").readUtf8())
        assertEquals("zh", content("language").readUtf8())
        assertEquals("华灯", content("prompt").readUtf8())
        val file = parts.getValue("file")
        assertTrue(file.headers!!["Content-Disposition"]!!.contains("filename=\"recording.wav\""))
        assertEquals("audio/wav", file.body.contentType().toString())
        val wav = content("file")
        assertEquals("RIFF", wav.readUtf8(4))
        assertEquals(36 + pcm.size, wav.readIntLe())
        assertEquals("WAVEfmt ", wav.readUtf8(8))
        assertEquals(16, wav.readIntLe())
        assertEquals(1, wav.readShortLe().toInt())
        assertEquals(1, wav.readShortLe().toInt())
        assertEquals(16000, wav.readIntLe())
        assertEquals(32000, wav.readIntLe())
        assertEquals(2, wav.readShortLe().toInt())
        assertEquals(16, wav.readShortLe().toInt())
        assertEquals("data", wav.readUtf8(4))
        assertEquals(pcm.size, wav.readIntLe())
        assertEquals(pcm, wav.readByteString())
    }

    @Test
    fun `proxies preserve prefixes and queries and self hosted servers may omit authorization`() {
        val urls = mapOf(
            "http://localhost:9000/" to "http://localhost:9000/v1/audio/transcriptions",
            "https://relay.invalid/openai/v1///" to "https://relay.invalid/openai/v1/audio/transcriptions",
            "https://relay.invalid/custom" to "https://relay.invalid/custom/audio/transcriptions",
            "https://relay.invalid/v1/audio/transcriptions/?version=1" to "https://relay.invalid/v1/audio/transcriptions?version=1",
        )
        for ((base, url) in urls) {
            val request = WhisperTranscription(setting.copy(baseUrl = base, apiKey = " ", language = " AUTO ")).request(pcm)
            assertEquals(url, request.url.toString())
            assertNull(request.header("Authorization"))
            val body = request.body as MultipartBody
            assertEquals(3, body.parts.size)
            assertEquals("whisper-1", Buffer().also { body.parts.first().body.writeTo(it) }.readUtf8())
        }
    }

    @Test
    fun `rejects invalid settings and empty or misaligned audio before sending`() {
        for (invalid in listOf(
            setting.copy(apiKey = " "), setting.copy(apiKey = "key\nother"), setting.copy(model = ""),
            setting.copy(baseUrl = "wss://relay.invalid"), setting.copy(baseUrl = "https://u:p@relay.invalid/v1"),
            setting.copy(baseUrl = "http://api.openai.com/v1"),
        )) {
            assertTrue(runCatching { WhisperTranscription(invalid) }.isFailure)
        }
        for (invalid in listOf(ByteString.EMPTY, byteArrayOf(1, 2, 3).toByteString())) {
            assertTrue(runCatching { WhisperTranscription(setting).request(invalid) }.isFailure)
        }
    }

    @Test
    fun `decodes standard and proxy results and rejects errors even with HTTP 200`() = runBlocking {
        suspend fun decode(text: String, code: Int = 200, type: String = "application/json"): String {
            val factory = FakeCalls { it.reply(text, code, type) }
            return WhisperTranscription(setting).transcribe(factory, pcm)
        }
        assertEquals("你好", decode("""{"text":" 你好 ","usage":{}}"""))
        assertEquals("hello", decode("""{"data":{"text":"hello"}}"""))
        assertEquals("plain text", decode("plain text", type = "text/plain"))
        for (raw in listOf("", "{bad", "{}", """{"text":" "}""", """{"text":42}""", """{"error":"failure","text":"wrong"}""")) {
            assertTrue(runCatching { decode(raw) }.exceptionOrNull() is IOException)
        }
        val failure = runCatching { decode("""{"error":{"message":"Invalid test-key"}}""", 401) }.exceptionOrNull()!!
        assertTrue(failure.message!!.contains("401"))
        assertTrue(failure.message!!.contains("Invalid"))
        assertFalse(failure.message!!.contains(setting.apiKey))
    }

    @Test
    fun `network errors are actionable without echoing the API key`() = runBlocking {
        val result = runCatching {
            WhisperTranscription(setting).transcribe(FakeCalls { it.fail("timeout: test-key") }, pcm)
        }
        val failure = result.exceptionOrNull()!!
        assertTrue(failure is IOException)
        assertTrue(failure.message!!.contains("timeout"))
        assertFalse(failure.message!!.contains(setting.apiKey))
    }

    @Test
    fun `retry waits for cancelled microphone release even across another cancel`() = runBlocking {
        val entered = Channel<Unit>(Channel.UNLIMITED)
        val release = CompletableDeferred<Unit>()
        val controller = OpenAIWhisperASRController(
            FakeCalls { error("unexpected upload") }, setting,
            WhisperCapture { _, _ ->
                entered.send(Unit)
                try { awaitCancellation() } finally { withContext(NonCancellable) { release.await() } }
            }, Dispatchers.Unconfined, {},
        )
        try {
            withTimeout(5_000) {
                controller.start {}
                entered.receive()
                repeat(2) {
                    controller.cancel()
                    controller.start {}
                }
                assertTrue(entered.tryReceive().isFailure)
                release.complete(Unit)
                entered.receive()
            }
        } finally {
            release.complete(Unit)
            controller.dispose()
        }
    }

    @Test
    fun `cancelling an undispatched retry still waits for the first capture`() = runBlocking {
        val entered = Channel<Unit>(Channel.UNLIMITED)
        val release = CompletableDeferred<Unit>()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
            val controller = OpenAIWhisperASRController(
                FakeCalls { error("unexpected upload") }, setting,
                WhisperCapture { _, _ ->
                    entered.send(Unit)
                    try { awaitCancellation() } finally { withContext(NonCancellable) { release.await() } }
                }, dispatcher, {},
            )
            try {
                withTimeout(5_000) {
                    controller.start {}
                    entered.receive()
                    // Keep the dispatcher occupied until both retries have been submitted.
                    withContext(dispatcher) { repeat(2) { controller.cancel(); controller.start {} } }
                    assertNull(withTimeoutOrNull(250) { entered.receive() })
                    release.complete(Unit)
                    entered.receive()
                }
            } finally {
                release.complete(Unit)
                controller.dispose()
            }
        }
    }

    @Test
    fun `stop uploads once and failure stays visible after another stop`() = runBlocking {
        val pending = Channel<PendingCall>(Channel.UNLIMITED)
        val release = CompletableDeferred<Unit>()
        val delivered = CompletableDeferred<String>()
        val controller = OpenAIWhisperASRController(
            FakeCalls { pending.trySend(it) }, setting,
            WhisperCapture { listening, amplitude ->
                amplitude(0.5f)
                release.await()
                check(!listening())
                pcm
            },
            Dispatchers.Unconfined, {},
        )
        try {
            withTimeout(5_000) {
                controller.start { delivered.complete(it) }
                controller.state.first { it.amplitudes.isNotEmpty() }
                assertTrue(pending.tryReceive().isFailure)
                controller.stop()
                controller.stop()
                release.complete(Unit)
                val first = pending.receive()
                assertEquals(ASRStatus.Stopping, controller.state.value.status)
                first.reply("""{"error":{"message":"busy"}}""", 503)
                val failed = controller.state.first { it.status == ASRStatus.Error }
                assertTrue(failed.errorMessage!!.contains("busy"))
                assertFalse(delivered.isCompleted)
                controller.stop()
                assertEquals(failed, controller.state.value)
                assertTrue(pending.tryReceive().isFailure)
            }
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun `cancel and disposal cancel HTTP and late responses cannot overwrite a retry`() = runBlocking {
        val pending = Channel<PendingCall>(Channel.UNLIMITED)
        val delivered = CompletableDeferred<String>()
        val controller = OpenAIWhisperASRController(
            FakeCalls { pending.trySend(it) }, setting,
            WhisperCapture { _, _ -> pcm }, Dispatchers.Unconfined, {},
        )
        try {
            withTimeout(5_000) {
                controller.start { delivered.complete(it) }
                val first = pending.receive()
                controller.cancel()
                assertTrue(first.isCanceled())
                assertEquals(ASRStatus.Idle, controller.state.value.status)
                controller.start { delivered.complete(it) }
                val second = pending.receive()
                first.reply("""{"text":"old"}""")
                second.reply("""{"text":"current"}""")
                assertEquals("current", delivered.await())
                assertEquals(TranscriptStatus.Final, controller.state.value.transcriptStatus)
                assertEquals("current", controller.state.value.transcript)
                controller.start { error("disposed") }
                val third = pending.receive()
                controller.dispose()
                assertTrue(third.isCanceled())
                third.reply("""{"text":"late"}""")
                assertEquals(ASRStatus.Idle, controller.state.value.status)
            }
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun `disposing while capturing releases the recorder without uploading`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val released = CompletableDeferred<Unit>()
        val controller = OpenAIWhisperASRController(
            FakeCalls { error("unexpected upload") }, setting,
            WhisperCapture { _, _ ->
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    released.complete(Unit)
                }
            },
            Dispatchers.Unconfined, {},
        )
        controller.start { error("unexpected transcript") }
        withTimeout(5_000) { started.await() }
        controller.dispose()
        withTimeout(5_000) { released.await() }
        assertEquals(ASRStatus.Idle, controller.state.value.status)
    }

    // Delegate bookkeeping to OkHttp, but hold the callback instead of scheduling network I/O.
    private class FakeCalls(private val onEnqueue: (PendingCall) -> Unit) : Call.Factory {
        private val client = OkHttpClient()
        override fun newCall(request: Request) = PendingCall(client.newCall(request), onEnqueue)
    }

    private class PendingCall(delegate: Call, private val onEnqueue: (PendingCall) -> Unit) : Call by delegate {
        private lateinit var callback: Callback

        override fun enqueue(responseCallback: Callback) {
            callback = responseCallback
            onEnqueue(this)
        }

        fun fail(message: String) = callback.onFailure(this, IOException(message))

        fun reply(body: String, code: Int = 200, type: String = "application/json") {
            val source = body.byteInputStream().source().buffer()
            val response = Response.Builder().request(request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("test").body(source.asResponseBody(type.toMediaType())).build()
            callback.onResponse(this, response)
            assertFalse(source.isOpen)
        }
    }
}

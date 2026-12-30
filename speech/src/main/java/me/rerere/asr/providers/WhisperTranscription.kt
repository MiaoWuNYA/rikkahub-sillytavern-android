package me.rerere.asr.providers

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.asr.ASRProviderSetting
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import okio.ByteString
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal const val WHISPER_SAMPLE_RATE = 16_000
internal const val WHISPER_MAX_PCM_BYTES = 24_000_000 // 12:30, leaving room below the 25 MB file limit.

internal class WhisperTranscription(private val provider: ASRProviderSetting.OpenAIWhisper) {
    private val key = provider.apiKey.trim()
    private val endpoint = run {
        val url = requireNotNull(provider.baseUrl.trim().toHttpUrlOrNull()) { "Invalid Whisper HTTP(S) URL" }
        require(url.username.isEmpty() && url.password.isEmpty()) { "Remove credentials from the Whisper URL" }
        if (url.host.trimEnd('.') == "api.openai.com") {
            require(url.isHttps) { "OpenAI requires HTTPS" }
            require(key.isNotBlank()) { "OpenAI API key is required" }
        }
        require(key.all { it in '!'..'~' }) { "Invalid Whisper API key" }
        require(provider.model.isNotBlank()) { "Whisper model is required" }
        val base = url.encodedPath.trimEnd('/')
        val path = when {
            base.isEmpty() -> "/v1/audio/transcriptions"
            base.endsWith("/audio/transcriptions") -> base
            base.endsWith("/audio") -> "$base/transcriptions"
            else -> "$base/audio/transcriptions"
        }
        url.newBuilder().encodedPath(path).fragment(null).build()
    }

    internal fun request(pcm: ByteString): Request {
        require(pcm.size in 2..WHISPER_MAX_PCM_BYTES && pcm.size % 2 == 0) { "Invalid Whisper PCM recording" }
        // Okio shares the recording's segments between snapshots, including the WAV payload.
        val wav = Buffer()
            .writeUtf8("RIFF").writeIntLe(36 + pcm.size).writeUtf8("WAVEfmt ")
            .writeIntLe(16).writeShortLe(1).writeShortLe(1)
            .writeIntLe(WHISPER_SAMPLE_RATE).writeIntLe(WHISPER_SAMPLE_RATE * 2)
            .writeShortLe(2).writeShortLe(16)
            .writeUtf8("data").writeIntLe(pcm.size).write(pcm).snapshot()
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", provider.model.trim())
            .addFormDataPart("response_format", "json")
            .apply {
                val language = provider.language.trim()
                if (language.isNotEmpty() && !language.equals("auto", ignoreCase = true)) {
                    addFormDataPart("language", language)
                }
                if (provider.prompt.isNotBlank()) addFormDataPart("prompt", provider.prompt.trim())
            }
            .addFormDataPart("file", "recording.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .build()
        return Request.Builder().url(endpoint)
            .apply { if (key.isNotEmpty()) header("Authorization", "Bearer $key") }
            .post(body).build()
    }

    suspend fun transcribe(client: Call.Factory, pcm: ByteString): String = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request(pcm))
        val timeout = call.timeout()
        if (timeout.timeoutNanos() == 0L || timeout.timeoutNanos() > TimeUnit.SECONDS.toNanos(120)) {
            timeout.timeout(120, TimeUnit.SECONDS)
        }
        // Keep cancellation attached until the body has been consumed, even after headers arrive.
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(IOException("Whisper: ${redact(e.message) ?: "network error"}", e))
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching { response.use { decode(it) } })
            }
        })
    }

    private fun decode(response: Response): String {
        val limit = if (response.isSuccessful) 1_048_576L else 8_192L
        val body = response.peekBody(limit + 1)
        if (body.contentLength() > limit) throw IOException("Whisper HTTP ${response.code}: response too large")
        val raw = body.string().trim()
        val json = runCatching { Json.parseToJsonElement(raw) }.getOrNull()
        val obj = json as? JsonObject
        val error = obj?.get("error")?.takeUnless { it is JsonNull }
        if (!response.isSuccessful || error != null) {
            val message = (error as? JsonObject)?.string("message") ?: (error as? JsonPrimitive)?.content
                ?: obj?.string("message") ?: obj?.string("detail")
            throw IOException("Whisper HTTP ${response.code}: ${redact(message) ?: "transcription failed"}")
        }
        val text = when {
            obj != null -> obj.string("text") ?: (obj["data"] as? JsonObject)?.string("text")
            json is JsonPrimitive && json.isString -> json.content
            response.body.contentType()?.let { it.type == "text" && it.subtype == "plain" } == true &&
                !raw.startsWith('{') && !raw.startsWith('[') && !raw.startsWith('<') -> raw
            else -> null
        } ?: throw IOException("Whisper response is missing transcript text")
        return text.trim().ifEmpty { throw IOException("Whisper returned an empty transcript") }
    }

    private fun JsonObject.string(field: String) = (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun redact(message: String?) = message?.let { if (key.isEmpty()) it else it.replace(key, "[redacted]") }
        ?.lineSequence()?.firstOrNull()?.take(240)
}

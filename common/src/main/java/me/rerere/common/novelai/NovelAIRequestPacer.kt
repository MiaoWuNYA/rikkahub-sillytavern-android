package me.rerere.common.novelai

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.common.http.await
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.random.Random

class NovelAIApiException(
    val statusCode: Int,
    override val message: String,
    val retryable: Boolean,
) : IOException("NovelAI API error ($statusCode): $message")

data class NovelAIHttpResult(
    val statusCode: Int,
    val bodyBytes: ByteArray,
    val contentType: String?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NovelAIHttpResult) return false
        return statusCode == other.statusCode &&
            bodyBytes.contentEquals(other.bodyBytes) &&
            contentType == other.contentType
    }

    override fun hashCode(): Int {
        var result = statusCode
        result = 31 * result + bodyBytes.contentHashCode()
        result = 31 * result + (contentType?.hashCode() ?: 0)
        return result
    }
}

open class NovelAIPacer(
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wallClockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val jitterMs: () -> Long = { Random.nextLong(MIN_COOLDOWN_MS, MAX_COOLDOWN_MS + 1L) },
) {
    private val mutex = Mutex()

    @Volatile
    private var nextAllowedAtMs: Long = Long.MIN_VALUE

    suspend fun executeWithPacingAndRetry(
        client: OkHttpClient,
        maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
        requestBuilder: () -> Request,
    ): NovelAIHttpResult {
        require(maxAttempts >= 1) { "maxAttempts must be >= 1" }
        return mutex.withLock {
            var lastError: NovelAIApiException? = null
            try {
                for (attempt in 1..maxAttempts) {
                    val waitBeforeSend = if (nextAllowedAtMs == Long.MIN_VALUE) {
                        0L
                    } else {
                        nextAllowedAtMs - clockMs()
                    }
                    if (waitBeforeSend > 0L) {
                        delayFn(waitBeforeSend)
                    }

                    val response = try {
                        client.newCall(requestBuilder()).await()
                    } catch (e: IOException) {
                        // Do NOT blindly retry on ambiguous post-send IO/timeout errors because
                        // NovelAI may have already accepted the request and charged Anlas.
                        throw e
                    }

                    var retryDelayMs: Long? = null
                    response.use { res ->
                        val code = res.code
                        val bodyBytes = res.body.bytes()
                        val contentType = res.body.contentType()?.toString()

                        if (code in 200..299) {
                            return@withLock NovelAIHttpResult(code, bodyBytes, contentType)
                        }

                        val errMsg = NovelAIResponseDecoder.extractErrorMessage(bodyBytes)
                        if (code in FAST_FAIL_STATUS_CODES || code !in RETRYABLE_STATUS_CODES) {
                            throw NovelAIApiException(
                                statusCode = code,
                                message = formatStatusError(code, errMsg),
                                retryable = false,
                            )
                        }

                        lastError = NovelAIApiException(
                            statusCode = code,
                            message = formatStatusError(code, errMsg),
                            retryable = true,
                        )

                        if (attempt < maxAttempts) {
                            val backoffMs = computeExponentialBackoffMs(attempt)
                            retryDelayMs = if (code == 429) {
                                val retryAfterHeader = res.header("Retry-After")
                                val parsedRetryAfter = parseRetryAfterMs(retryAfterHeader, wallClockEpochMs())
                                val baseDelay = parsedRetryAfter ?: DEFAULT_RATE_LIMIT_FALLBACK_MS
                                maxOf(baseDelay, backoffMs, jitterMs())
                            } else {
                                maxOf(backoffMs, jitterMs())
                            }
                        }
                    }

                    retryDelayMs?.let { delay ->
                        nextAllowedAtMs = clockMs() + delay
                    }
                }
                throw lastError ?: NovelAIApiException(500, "NovelAI request failed after $maxAttempts attempts", true)
            } finally {
                val cooldownUntil = clockMs() + jitterMs()
                nextAllowedAtMs = if (nextAllowedAtMs == Long.MIN_VALUE) {
                    cooldownUntil
                } else {
                    maxOf(nextAllowedAtMs, cooldownUntil)
                }
            }
        }
    }

    internal fun parseRetryAfterMs(headerValue: String?, nowEpochMs: Long = wallClockEpochMs()): Long? {
        val trimmed = headerValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val numericSeconds = trimmed.toDoubleOrNull()
        if (numericSeconds != null) {
            if (!numericSeconds.isFinite()) return DEFAULT_RATE_LIMIT_FALLBACK_MS
            return maxOf(0L, ceil(numericSeconds * 1000.0).toLong())
        }
        return runCatching {
            val zoned = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME)
            val diffMs = zoned.toInstant().toEpochMilli() - nowEpochMs
            maxOf(0L, diffMs)
        }.getOrDefault(DEFAULT_RATE_LIMIT_FALLBACK_MS)
    }

    private fun computeExponentialBackoffMs(attempt: Int): Long {
        val factor = 1L shl (attempt - 1).coerceAtMost(5)
        return jitterMs() * factor
    }

    private fun formatStatusError(code: Int, rawMessage: String): String = when (code) {
        401 -> "Unauthorized (invalid or expired NovelAI API token): $rawMessage"
        402 -> "Payment Required (insufficient Anlas or non-Opus account): $rawMessage"
        403 -> "Forbidden (access denied by NovelAI): $rawMessage"
        400 -> "Bad Request (invalid generation parameters): $rawMessage"
        else -> rawMessage
    }

    companion object {
        const val MIN_COOLDOWN_MS = 1500L
        const val MAX_COOLDOWN_MS = 3000L
        const val DEFAULT_RATE_LIMIT_FALLBACK_MS = 60_000L
        const val DEFAULT_MAX_ATTEMPTS = 3

        private val FAST_FAIL_STATUS_CODES = setOf(400, 401, 402, 403)
        private val RETRYABLE_STATUS_CODES = setOf(429, 500, 502, 503, 504)
    }
}

object NovelAIRequestPacer : NovelAIPacer()

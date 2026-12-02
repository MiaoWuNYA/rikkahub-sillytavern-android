package me.rerere.common.novelai

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class NovelAIRequestPacerTest {

    private fun fakeClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain -> handler(chain.request()) }
            .build()

    private fun response(request: Request, code: Int, body: String, retryAfter: String? = null): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .apply {
                if (retryAfter != null) header("Retry-After", retryAfter)
            }
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    @Test
    fun mutexSerializesConcurrentRequestsAndEnforcesCooldown() = runBlocking {
        var virtualClockMs = 10_000L
        val recordedDelays = mutableListOf<Long>()
        val inFlight = AtomicInteger(0)
        var maxConcurrent = 0

        val pacer = NovelAIPacer(
            clockMs = { virtualClockMs },
            wallClockEpochMs = { 1_700_000_000_000L },
            delayFn = { ms ->
                recordedDelays += ms
                virtualClockMs += ms
            },
            jitterMs = { 2000L },
        )

        val client = fakeClient { req ->
            val current = inFlight.incrementAndGet()
            maxConcurrent = maxOf(maxConcurrent, current)
            try {
                virtualClockMs += 100L
                response(req, 200, """{"ok":true}""")
            } finally {
                inFlight.decrementAndGet()
            }
        }

        val results = listOf(
            async {
                pacer.executeWithPacingAndRetry(client) {
                    Request.Builder().url("https://image.novelai.net/ai/generate-image").build()
                }
            },
            async {
                pacer.executeWithPacingAndRetry(client) {
                    Request.Builder().url("https://image.novelai.net/ai/generate-image").build()
                }
            },
        ).awaitAll()

        assertEquals(2, results.size)
        assertEquals(1, maxConcurrent)
        assertTrue(recordedDelays.any { it >= 1500L })
    }

    @Test
    fun retries429WithRetryAfterAndRetries500UpToMaxAttempts() = runBlocking {
        var virtualClockMs = 0L
        val delays = mutableListOf<Long>()
        val pacer = NovelAIPacer(
            clockMs = { virtualClockMs },
            wallClockEpochMs = { 1_700_000_000_000L },
            delayFn = { ms ->
                delays += ms
                virtualClockMs += ms
            },
            jitterMs = { 1500L },
        )

        val attempt429 = AtomicInteger(0)
        val client429 = fakeClient { req ->
            val count = attempt429.incrementAndGet()
            if (count == 1) {
                response(req, 429, """{"message":"Rate limited"}""", retryAfter = "5")
            } else {
                response(req, 200, """{"ok":true}""")
            }
        }

        val res = pacer.executeWithPacingAndRetry(client429) {
            Request.Builder().url("https://image.novelai.net/ai/generate-image").build()
        }
        assertEquals(200, res.statusCode)
        assertEquals(2, attempt429.get())
        assertTrue(delays.any { it >= 5000L })

        // 500 retries up to maxAttempts=3
        val attempt500 = AtomicInteger(0)
        val client500 = fakeClient { req ->
            val count = attempt500.incrementAndGet()
            if (count < 3) {
                response(req, 503, """{"message":"Upstream busy"}""")
            } else {
                response(req, 200, """{"ok":true}""")
            }
        }
        val res500 = pacer.executeWithPacingAndRetry(client500, maxAttempts = 3) {
            Request.Builder().url("https://image.novelai.net/ai/generate-image").build()
        }
        assertEquals(200, res500.statusCode)
        assertEquals(3, attempt500.get())
    }

    @Test
    fun parsesRetryAfterNumericAndHttpDate() {
        val pacer = NovelAIPacer(wallClockEpochMs = { 1_700_000_000_000L })
        assertEquals(2500L, pacer.parseRetryAfterMs("2.5"))
        assertEquals(60_000L, pacer.parseRetryAfterMs("not-a-date"))
        assertEquals(null, pacer.parseRetryAfterMs(null))
        // Tue, 14 Nov 2023 22:13:20 GMT = 1700000000 seconds; +10s = 22:13:30 GMT
        assertEquals(10_000L, pacer.parseRetryAfterMs("Tue, 14 Nov 2023 22:13:30 GMT"))
    }

    @Test
    fun failsFastOn400401402403AndDoesNotRetryPostSendIoException() = runBlocking {
        var virtualClockMs = 0L
        val pacer = NovelAIPacer(
            clockMs = { virtualClockMs },
            delayFn = { virtualClockMs += it },
            jitterMs = { 1500L },
        )

        for (code in listOf(400, 401, 402, 403)) {
            val attempts = AtomicInteger(0)
            val client = fakeClient { req ->
                attempts.incrementAndGet()
                response(req, code, """{"message":"Fatal $code"}""")
            }
            var thrown: NovelAIApiException? = null
            try {
                pacer.executeWithPacingAndRetry(client, maxAttempts = 3) {
                    Request.Builder().url("https://image.novelai.net/ai/generate-image").build()
                }
            } catch (e: NovelAIApiException) {
                thrown = e
            }
            assertEquals(1, attempts.get())
            assertEquals(code, thrown?.statusCode)
            assertFalse(thrown!!.retryable)
        }

        // IOException timeout must NOT blind-retry
        val ioAttempts = AtomicInteger(0)
        val timeoutClient = fakeClient {
            ioAttempts.incrementAndGet()
            throw IOException("timeout after send")
        }
        var ioCaught: IOException? = null
        try {
            pacer.executeWithPacingAndRetry(timeoutClient, maxAttempts = 3) {
                Request.Builder().url("https://image.novelai.net/ai/generate-image").build()
            }
        } catch (e: IOException) {
            ioCaught = e
        }
        assertEquals(1, ioAttempts.get())
        assertTrue(ioCaught is IOException)
    }
}

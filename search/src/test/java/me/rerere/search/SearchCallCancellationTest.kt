package me.rerere.search

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okio.source
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchCallCancellationTest {
    @Test
    fun `cancellation stops the pending call and closes a late response`() = runBlocking {
        val request = Request.Builder().url("https://example.invalid/search").build()
        val pending = OkHttpClient().newCall(request)
        // Hold the callback until cancellation, without scheduling any network I/O.
        val call = object : Call by pending {
            lateinit var callback: Callback

            override fun enqueue(responseCallback: Callback) {
                callback = responseCallback
            }
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { call.await().close() }
        assertFalse(pending.isCanceled())
        job.cancelAndJoin()
        assertTrue(pending.isCanceled())

        val source = "late".byteInputStream().source().buffer()
        val response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(source.asResponseBody())
            .build()
        call.callback.onResponse(call, response)
        assertFalse(source.isOpen)
    }
}

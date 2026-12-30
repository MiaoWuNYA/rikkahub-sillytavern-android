package me.rerere.tts.controller

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.rerere.tts.model.AudioFormat
import me.rerere.tts.model.TTSResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SynthesisWindowTest {
    private val window = SynthesisWindow()
    private fun chunk(index: Int) = TtsChunk(index = index, text = "chunk $index")

    @Test fun `100 audio buffers leave at most two prefetched jobs and none at natural end`() = runBlocking {
        val queue = ArrayDeque(List(100, ::chunk))
        var synthesized = 0
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val response = window.take(current, queue) { next ->
                synthesized++
                val bytes = ByteArray(1024 * 1024)
                bytes[0] = next.index.toByte()
                CompletableDeferred(TTSResponse(bytes, AudioFormat.PCM))
            }
            assertEquals(current.index, response.audioData[0].toInt())
            assertEquals(minOf(2, queue.size), window.size)
        }
        assertEquals(100, synthesized)
        assertEquals(0, window.size)
    }

    @Test fun `skip cancels pending work and evicts completed audio without interrupting current chunk`() = runBlocking {
        val chunks = List(3, ::chunk)
        val current = CompletableDeferred<TTSResponse>()
        val pending = CompletableDeferred<TTSResponse>()
        val response = TTSResponse(byteArrayOf(1), AudioFormat.MP3)
        val jobs = listOf(current, pending, CompletableDeferred(response))
        val worker = launch(start = CoroutineStart.UNDISPATCHED) {
            assertEquals(response, window.take(chunks.first(), chunks.drop(1)) { jobs[it.index] })
        }
        assertEquals(3, window.size)
        window.skip(chunks[1])
        window.skip(chunks[2])
        assertTrue(pending.isCancelled)
        assertEquals(1, window.size)
        current.complete(response)
        worker.join()
        assertEquals(0, window.size)
    }

    @Test fun `failed synthesis is removed and reset cancels outstanding prefetch`() = runBlocking {
        val failed = CompletableDeferred<TTSResponse>().apply { completeExceptionally(IllegalStateException()) }
        val pending = CompletableDeferred<TTSResponse>()
        val result = runCatching {
            window.take(chunk(0), listOf(chunk(1))) { if (it.index == 0) failed else pending }
        }
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertEquals(1, window.size)
        window.clear()
        assertTrue(pending.isCancelled)
        assertEquals(0, window.size)
    }
}

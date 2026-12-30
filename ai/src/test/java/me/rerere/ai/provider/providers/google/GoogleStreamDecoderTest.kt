package me.rerere.ai.provider.providers.google

import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.util.HttpException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleStreamDecoderTest {
    @Test
    fun `SSE error takes precedence over prompt feedback and prevents normal finish`() {
        val decoder = GoogleStreamDecoder("response", "gemini")
        val error = assertThrows(HttpException::class.java) {
            decoder.accept(SseEvent(
                event = null,
                data = """{"error":{"code":429,"message":"Quota exceeded"},"promptFeedback":{"blockReason":"OTHER"}}""",
            ))
        }
        assertEquals("Quota exceeded", error.message)
        assertTrue(decoder.onClosed().isEmpty())
        assertTrue(decoder.accept(SseEvent(event = null, data = "[DONE]")).chunks.isEmpty())
    }

    @Test
    fun `null error allows normal content and finish`() {
        val decoder = GoogleStreamDecoder("response", "gemini")
        val chunks = decoder.accept(SseEvent(
            event = null,
            data = """{"error":null,"candidates":[{"content":{"parts":[{"text":"ok"}]}}]}""",
        )).chunks
        assertTrue(chunks.any { it is StreamChunk.TextDelta })
        assertTrue(decoder.onClosed().last() is StreamChunk.Finish)
    }
}

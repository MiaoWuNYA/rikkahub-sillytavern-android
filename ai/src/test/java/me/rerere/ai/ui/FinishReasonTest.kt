package me.rerere.ai.ui

import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.providers.openai.ChatCompletionsStreamDecoder
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.util.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FinishReasonTest {
    private val history = UIMessage.assistant("old").copy(finishReason = "SAFETY", generationInterrupted = true)

    @Test
    fun `stream clears stale reason before preview and preserves finish across usage and persistence`() {
        val handler = StreamChunkHandler()
        val preview = handler.handle(listOf(history), StreamChunk.TextDelta("id", "new"))
        assertNull(preview.single().finishReason)
        val finished = handler.handle(preview, StreamChunk.Finish("MAX_TOKENS"))
        val reply = handler.handle(finished, StreamChunk.Usage(TokenUsage())).single()
        val restored = json.decodeFromString<UIMessage>(json.encodeToString(reply))
        assertEquals("MAX_TOKENS", restored.finishReason)
        assertTrue(restored.generationInterrupted)
        assertEquals("SAFETY", history.finishReason)
        assertNull(StreamChunkHandler().handle(listOf(history), StreamChunk.Finish()).single().finishReason)
    }

    @Test
    fun `a trailing success cannot overwrite an abnormal finish in the same response`() {
        val handler = StreamChunkHandler()
        val partial = handler.handle(listOf(history), StreamChunk.Finish("MAX_TOKENS"))
        val finished = handler.handle(partial, StreamChunk.Finish("stop"))
        assertEquals("MAX_TOKENS", finished.single().finishReason)
        val result = TextGenerationResult("id", "model", history, finishReason = "completed")
        assertEquals("SAFETY", listOf(UIMessage.user("question")).handleTextGenerationResult(result).last().finishReason)
    }

    @Test
    fun `finish alone creates an empty assistant warning that survives trailing annotations`() {
        val handler = StreamChunkHandler()
        val question = UIMessage.user("question")
        val finished = handler.handle(listOf(question), StreamChunk.Finish("SAFETY"))
        val messages = handler.handle(finished, StreamChunk.Annotations(emptyList()))
        assertEquals(2, messages.size)
        assertEquals(question, messages.first())
        val reply = messages.last()
        assertEquals(MessageRole.ASSISTANT, reply.role)
        assertTrue(reply.parts.isEmpty())
        assertEquals("SAFETY", reply.finishReason)
        assertEquals(FinishWarning.FILTERED, reply.finishReason.finishWarning())
    }

    @Test
    fun `non streaming reason belongs only to this result including null on continuation`() {
        val result = TextGenerationResult("id", "model", UIMessage.assistant("partial"), finishReason = "length")
        val replies = listOf(history, UIMessage.user("question")).handleTextGenerationResult(result)
        assertEquals(history, replies.first())
        assertEquals("length", replies.last().finishReason)
        val merged = listOf(history).handleTextGenerationResult(result.copy(finishReason = null)).single()
        assertNull(merged.finishReason)
        assertTrue(merged.generationInterrupted)
        assertEquals("oldpartial", merged.toText())
    }

    @Test
    fun `proxy fix promotes a completed answer but preserves filtered or truncated reasoning`() {
        val response = UIMessage.assistant("").copy(parts = listOf(UIMessagePart.Reasoning("response: answer")))
        fun reply(reason: String) = listOf(UIMessage.user("question")).handleTextGenerationResult(
            TextGenerationResult("id", "model", response, finishReason = reason)
        ).fixProxyPromotedReply().last()
        assertEquals("answer", reply("stop").toText())
        assertEquals("stop", reply("stop").finishReason)
        for (reason in listOf("SAFETY", "MAX_TOKENS", "length")) {
            val partial = reply(reason)
            assertEquals(reason, partial.finishReason)
            assertTrue(partial.parts.single() is UIMessagePart.Reasoning)
        }
    }

    @Test
    fun `clean text EOF without a terminator has no warning`() {
        val decoder = ChatCompletionsStreamDecoder()
        decoder.accept(SseEvent(data = """{"choices":[{"delta":{"content":"partial"}}]}"""))
        val finish = decoder.onClosed().filterIsInstance<StreamChunk.Finish>().single()
        assertNull(finish.finishReason.finishWarning())
    }

    @Test
    fun `only known abnormal outcomes have notices`() {
        for (reason in listOf("length", " MAX_TOKENS ", "incomplete:max_output_tokens", "MAX_COMPLETION_TOKENS:limit")) {
            assertEquals(FinishWarning.OUTPUT_LIMIT, reason.finishWarning())
        }
        assertEquals(FinishWarning.CONTEXT_LIMIT, "context_length_exceeded".finishWarning())
        for (reason in listOf("SAFETY", "content_filter", "incomplete:content_filter", "RECITATION")) {
            assertEquals(FinishWarning.FILTERED, reason.finishWarning())
        }
        for (reason in listOf("incomplete:tool_stream_eof", "failed:timeout", "error", "in_progress", "MALFORMED_FUNCTION_CALL")) {
            assertEquals(FinishWarning.INCOMPLETE, reason.finishWarning())
        }
        for (reason in listOf(null, "", "STOP", "end_turn", "completed", "tool_calls", "tool_use", "requires_action", "unknown")) {
            assertNull(reason.finishWarning())
        }
    }
}

package me.rerere.ai.provider.providers.claude

import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.util.HttpException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ClaudeStreamCompatTest {
    @Test
    fun `only bare EOF inside an open tool block signals interruption`() {
        fun started() = ClaudeStreamDecoder().apply {
            accept(SseEvent(data = """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"t","name":"search","input":{}}}"""))
        }
        val interrupted = started()
        val eof = interrupted.onClosed()
        assertEquals("incomplete:tool_stream_eof", (eof.single() as StreamChunk.Finish).finishReason)
        assertTrue(interrupted.onClosed().isEmpty())

        val closed = started()
        closed.accept(SseEvent(data = """{"type":"content_block_stop","index":0}"""))
        assertEquals(null, (closed.onClosed().single() as StreamChunk.Finish).finishReason)

        val compatible = started()
        compatible.accept(SseEvent(data = """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}"""))
        assertEquals(listOf(StreamChunk.ToolCallEnd("t"), StreamChunk.Finish("tool_use")), compatible.onClosed())
        assertEquals(
            listOf(StreamChunk.ToolCallEnd("t"), StreamChunk.Finish()),
            started().accept(SseEvent(data = "[DONE]")).chunks,
        )
    }

    @Test
    fun `data only SSE preserves tool arguments and completion`() {
        val decoder = ClaudeStreamDecoder()
        val chunks = listOf(
            """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"t","name":"search"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{}"}}""",
            """{"type":"content_block_stop","index":0}""",
        ).flatMap { decoder.accept(SseEvent(data = it)).chunks }
        assertEquals("search", chunks.filterIsInstance<StreamChunk.ToolCallStart>().single().toolName)
        assertEquals("{}", chunks.filterIsInstance<StreamChunk.ToolCallDelta>().single().inputDelta)
        assertEquals("t", chunks.filterIsInstance<StreamChunk.ToolCallEnd>().single().id)
        assertTrue(decoder.accept(SseEvent(data = """{"type":"message_stop"}""")).completed)
    }

    @Test(expected = HttpException::class)
    fun `data only SSE propagates errors`() {
        ClaudeStreamDecoder().accept(SseEvent(data = """{"type":"error","error":{"message":"bad"}}"""))
    }

    @Test
    fun `HTTP failures retain status and transport failures retain identity`() {
        for (body in listOf(null, "", "<html>bad gateway</html>")) {
            assertEquals("HTTP 502", claudeStreamFailure(null, 502, body).message)
        }
        val body = """{"error":{"message":"busy"}}"""
        assertEquals("HTTP 429: busy", claudeStreamFailure(null, 429, body).message)
        val cause = IOException("disconnected")
        assertSame(cause, claudeStreamFailure(cause, 200, null))
    }
}

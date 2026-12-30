package me.rerere.ai.provider.providers.google

import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.GoogleThoughtMetadata
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.handleTextGenerationResult
import me.rerere.ai.ui.metadataAs
import me.rerere.ai.ui.toMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class GoogleConsecutiveSignatureTest {
    private fun signed(value: String) = GoogleThoughtMetadata(value).toMetadata()

    private fun assemble(chunks: List<StreamChunk>): List<UIMessagePart> {
        val handler = StreamChunkHandler()
        return chunks.fold(listOf(UIMessage.user("hi")), handler::handle).last().parts
    }

    @Test
    fun `signed parts get distinct stream ids within and across events`() {
        val decoder = GoogleStreamDecoder("response", "gemini")
        fun event(parts: String) = decoder.accept(SseEvent(
            data = """{"candidates":[{"content":{"parts":[$parts]}}]}""",
        )).chunks

        val chunks = event("""{"text":"a","thought":true,"thoughtSignature":"1"}""") +
            event("""{"text":"b","thought":true,"thoughtSignature":"2"}""") +
            event("""{"text":"c","thoughtSignature":"3"},{"text":"d","thoughtSignature":"4"}""") +
            event("""{"thoughtSignature":"5"},{"text":"e"},{"text":"f"},{"thoughtSignature":"6"}""") +
            decoder.onClosed()

        assertEquals(2, chunks.filterIsInstance<StreamChunk.ReasoningStart>().map { it.id }.distinct().size)
        assertEquals(4, chunks.filterIsInstance<StreamChunk.TextStart>().map { it.id }.distinct().size)
        val parts = assemble(chunks)
        assertEquals(listOf("a", "b"), parts.filterIsInstance<UIMessagePart.Reasoning>().map { it.reasoning })
        assertEquals(listOf("c", "d", "", "ef"), parts.filterIsInstance<UIMessagePart.Text>().map { it.text })
        assertEquals((1..6).map { it.toString() }, parts.map { it.metadataAs<GoogleThoughtMetadata>()?.thoughtSignature })
    }

    @Test
    fun `reused ids split on changed signatures and close previous reasoning`() {
        val parts = assemble(listOf(
            StreamChunk.ReasoningStart("r", signed("1")),
            StreamChunk.ReasoningDelta("r", "a", signed("1")),
            StreamChunk.ReasoningDelta("r", "b", signed("2")),
            StreamChunk.ReasoningEnd("r"),
            StreamChunk.TextDelta("t", "c", signed("3")),
            StreamChunk.TextDelta("t", "d", signed("4")),
            StreamChunk.TextDelta("t", "e"),
        ))
        val reasoning = parts.filterIsInstance<UIMessagePart.Reasoning>()
        assertEquals(listOf("a", "b"), reasoning.map { it.reasoning })
        reasoning.forEach { assertNotNull(it.finishedAt) }
        assertEquals(listOf("c", "de"), parts.filterIsInstance<UIMessagePart.Text>().map { it.text })
        assertEquals((1..4).map { it.toString() }, parts.map { it.metadataAs<GoogleThoughtMetadata>()?.thoughtSignature })
    }

    @Test
    fun `non streaming continuation preserves signed text including empty parts`() {
        val incoming = listOf(
            UIMessagePart.Text("a", signed("1")),
            UIMessagePart.Text("b", signed("2")),
            UIMessagePart.Text("", signed("3")),
            UIMessagePart.Text("tail"),
        )
        val result = TextGenerationResult(
            id = "response",
            model = "gemini",
            message = UIMessage.assistant("").copy(parts = incoming),
        )
        val previous = UIMessage.assistant("prefix")
        assertEquals(previous.parts + incoming, listOf(previous).handleTextGenerationResult(result).last().parts)
    }
}

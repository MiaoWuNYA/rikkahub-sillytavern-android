package me.rerere.rikkahub.data.ai.transformers

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Instant

class ThinkTagTransformerTest {
    private val now = Instant.parse("2026-08-20T00:00:00Z")

    @Test
    fun `think tag at start should be converted to reasoning`() {
        val result = transform("<think>reason</think>answer")

        assertEquals("reason", result.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
        assertEquals("answer", result.parts.filterIsInstance<UIMessagePart.Text>().single().text)
        assertEquals(now, result.parts.filterIsInstance<UIMessagePart.Reasoning>().single().finishedAt)
    }

    @Test
    fun `think tag in visible answer should be preserved`() {
        val text = "The literal `<think>` tag should stay visible."

        assertEquals(listOf(UIMessagePart.Text(text)), transform(text).parts)
    }

    @Test
    fun `native reasoning leaves unmatched mentions in prose alone`() {
        val nativeReasoning = UIMessagePart.Reasoning("native reasoning")
        val text = UIMessagePart.Text("answer mentions <think> without a closing tag")
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(nativeReasoning, text),
        )

        val result = listOf(message).transformThinkTags(now, generationFinished = true).single()

        assertEquals(listOf(nativeReasoning, text), result.parts)
    }

    @Test
    fun `signed native reasoning coexists with ordered tagged blocks and tools`() {
        val signature = buildJsonObject { put("thoughtSignature", JsonPrimitive("signed")) }
        val native = UIMessagePart.Reasoning("native", finishedAt = null, metadata = signature)
        val tool = UIMessagePart.Tool(toolCallId = "id", toolName = "lookup", input = "{}")
        val message = UIMessage.assistant("").copy(parts = listOf(
            native, UIMessagePart.Text("A<think>one</think>B<THINKING>two</thinking>C", signature),
            tool, UIMessagePart.Text("<thought>three</thought>D"),
        ))
        val result = listOf(message).transformThinkTags(now, generationFinished = true).single()
        assertEquals(native.copy(finishedAt = now), result.parts.first())
        assertEquals(listOf("native", "one", "two", "three"), result.parts.filterIsInstance<UIMessagePart.Reasoning>().map { it.reasoning })
        assertEquals(listOf("A", "B", "C", "D"), result.parts.filterIsInstance<UIMessagePart.Text>().map { it.text })
        assertEquals(tool, result.parts[6])
        assertEquals(listOf(signature, signature), result.parts.mapNotNull { it.metadata })
        assertEquals(result, listOf(result).transformThinkTags(now, true).single())
    }

    @Test
    fun `markdown examples and escaped tags stay visible around real reasoning`() {
        val code = "`<think>x</think>`\n```xml\n<thought>y</thought>\n```\n~~~\n<thinking>z</thinking>\n~~~\n\\<think>escaped</think>"
        val result = transform("$code<think>real `</think>`</think>answer")
        assertEquals(listOf(code, "answer"), result.parts.filterIsInstance<UIMessagePart.Text>().map { it.text })
        assertEquals("real `</think>`", result.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
    }

    @Test
    fun `streaming after a closed thought hides a partial closing delimiter`() {
        val result = listOf(UIMessage.assistant("<think>a</think>正文<thought>b</thou")).transformThinkTags(now, false)
        val reasoning = result.single().parts.filterIsInstance<UIMessagePart.Reasoning>()
        assertEquals(listOf("a", "b"), reasoning.map { it.reasoning })
        assertEquals(listOf(now, null), reasoning.map { it.finishedAt })
        assertEquals("正文", result.single().parts.filterIsInstance<UIMessagePart.Text>().single().text)
    }

    @Test
    fun `later think tags should remain visible`() {
        val result = transform("<think>reason</think>answer <think>literal")

        assertEquals("reason", result.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
        assertEquals("answer <think>literal", result.parts.filterIsInstance<UIMessagePart.Text>().single().text)
    }

    @Test
    fun `think tag in a later text part should be preserved`() {
        val parts = listOf(
            UIMessagePart.Text("visible answer"),
            UIMessagePart.Text("<think>literal"),
        )
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = parts)

        val result = listOf(message).transformThinkTags(now, generationFinished = true).single()

        assertEquals(parts, result.parts)
    }

    @Test
    fun `unclosed prefix tag should remain unfinished while streaming`() {
        val message = UIMessage.assistant("<think>reason in progress")

        val result = listOf(message).transformThinkTags(now, generationFinished = false).single()

        assertEquals("reason in progress", result.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
        assertNull(result.parts.filterIsInstance<UIMessagePart.Reasoning>().single().finishedAt)
    }

    @Test
    fun `generation finish should close reasoning created by visual transform`() {
        val message = UIMessage.assistant("<think>reason in progress")
        val visualResult = listOf(message).transformThinkTags(now, generationFinished = false)

        val finishedResult = visualResult.transformThinkTags(now, generationFinished = true).single()

        assertEquals(now, finishedResult.parts.filterIsInstance<UIMessagePart.Reasoning>().single().finishedAt)
    }

    private fun transform(text: String): UIMessage {
        val message = UIMessage.assistant(text)
        return listOf(message).transformThinkTags(now, generationFinished = true).single()
    }
}

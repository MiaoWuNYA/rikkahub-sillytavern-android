package me.rerere.ai.provider.providers.openai

import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatCompletionsToolNameTest {
    @Test
    fun `missing ids stay stable within a call and distinct across steps`() {
        var messages = listOf(UIMessage.user("test"))
        repeat(2) {
            val decoder = ChatCompletionsStreamDecoder()
            val handler = StreamChunkHandler()
            val chunks = listOf(
                """{"choices":[{"delta":{"tool_calls":[{"function":{"name":"test","arguments":"{"}}]}}]}""",
                """{"choices":[{"delta":{"tool_calls":[{"function":{"arguments":"}"}}]}}]}""",
            ).flatMap { decoder.accept(SseEvent(data = it)).chunks } + decoder.onClosed()
            messages = chunks.fold(messages, handler::handle)
        }
        val tools = messages.last().getTools()
        assertEquals(2, tools.map { it.toolCallId }.distinct().size)
        assertEquals(listOf("{}", "{}"), tools.map { it.input })
    }

    @Test
    fun `repeated names preserve repeated arguments and independent calls`() {
        val tools = decode(
            setOf("database_query"),
            """{"index":0,"id":"a","function":{"name":"database_query","arguments":"{\"q\":\""}}""",
            """{"index":1,"id":"b","function":{"name":"database_"}}""",
            """{"index":0,"id":"","function":{"name":"database_query","arguments":"x"}}""",
            """{"index":1,"function":{"name":"query","arguments":"{}"}}""",
            """{"index":0,"function":{"name":"database_query","arguments":"x"}}""",
            """{"index":0,"function":{"arguments":"\"}"}}""",
        )
        assertEquals(listOf("a", "b"), tools.map { it.toolCallId })
        assertEquals(listOf("database_query", "database_query"), tools.map { it.toolName })
        assertEquals(listOf("""{"q":"xx"}""", "{}"), tools.map { it.input })
    }

    @Test
    fun `registered repeated names and repeated segments remain intact`() {
        val tools = decode(
            setOf("foo", "foofoo", "foofoo_bar"),
            """{"index":0,"function":{"name":"foo"}}""",
            """{"index":0,"function":{"name":"foo"}}""",
            """{"index":0,"function":{"name":"_bar"}}""",
            """{"index":1,"function":{"name":"foofoo"}}""",
        )
        assertEquals(listOf("foofoo_bar", "foofoo"), tools.map { it.toolName })
    }

    @Test
    fun `cumulative tool name prefixes only emit missing suffixes`() {
        val tools = decode(
            setOf("database_query"),
            """{"function":{"name":"database_"}}""",
            """{"function":{"name":"database_q"}}""",
            """{"function":{"name":"database_query"}}""",
        )
        assertEquals("database_query", tools.single().toolName)
    }

    @Test
    fun `full name after partial name only emits missing suffix`() {
        val tools = decode(
            setOf("database_query"),
            """{"function":{"name":"database_"}}""",
            """{"function":{"name":"database_query"}}""",
            """{"function":{"name":"database_query"}}""",
        )
        assertEquals("database_query", tools.single().toolName)
    }

    @Test
    fun `repeated unregistered full tool name is deduplicated`() {
        val tools = decode(
            emptySet(),
            """{"index":0,"id":"call_dup_1","function":{"name":"database_query","arguments":""}}""",
            """{"index":0,"id":"call_dup_1","function":{"name":"database_query","arguments":"{\"query\":"}}""",
            """{"index":0,"id":"call_dup_1","function":{"name":"database_query","arguments":"\"alpha\"}"}}""",
        )
        assertEquals("database_query", tools.single().toolName)
        assertEquals("""{"query":"alpha"}""", tools.single().input)
    }

    private fun decode(names: Set<String>, vararg calls: String): List<UIMessagePart.Tool> {
        val decoder = ChatCompletionsStreamDecoder(toolNames = names)
        val handler = StreamChunkHandler()
        val chunks = calls.flatMap { call ->
            val data = """{"choices":[{"delta":{"tool_calls":[$call]}}]}"""
            decoder.accept(SseEvent(data = data)).chunks
        } + decoder.onClosed()
        return chunks.fold(listOf(UIMessage.user("test")), handler::handle).last().getTools()
    }
}

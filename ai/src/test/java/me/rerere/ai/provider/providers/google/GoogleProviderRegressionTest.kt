package me.rerere.ai.provider.providers.google

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleProviderRegressionTest {
    @Test
    fun `safety candidate without content survives both parsers`() {
        val candidate = json.parseToJsonElement("""{"finishReason":"SAFETY"}""").jsonObject
        val parse = GoogleProvider::class.java.getDeclaredMethod("parseMessage", candidate.javaClass)
            .apply { isAccessible = true }
        val message = parse.invoke(GoogleProvider(OkHttpClient()), candidate) as UIMessage
        assertEquals(emptyList<UIMessagePart>(), message.parts)

        val decoder = GoogleStreamDecoder("response", "gemini")
        val frame = decoder.accept(SseEvent(data = """{"candidates":[$candidate]}"""))
        val handler = StreamChunkHandler()
        val reply = (frame.chunks + decoder.onClosed()).fold(listOf(UIMessage.user("question")), handler::handle).last()
        assertEquals("SAFETY", reply.finishReason)
        assertEquals(message.parts, reply.parts)
    }

    @Test
    fun `Keenable annotations are removed without deleting parameters or literal data`() {
        val schema = json.parseToJsonElement("""{
            "type":"object", "deprecated":false, "properties":{
                "url":{"type":"string","deprecated":true},
                "live":{"type":"boolean","deprecated":true},
                "deprecated":{"type":"array","items":{"anyOf":[{"type":"string","deprecated":true}]}},
                "format":{"type":"object","default":{"deprecated":true},"additionalProperties":false}
            }, "required":["deprecated"]
        }""")
        assertEquals(json.parseToJsonElement("""{
            "type":"object", "properties":{
                "url":{"type":"string"}, "live":{"type":"boolean"},
                "deprecated":{"type":"array","items":{"anyOf":[{"type":"string"}]}},
                "format":{"type":"object","default":{"deprecated":true}}
            }, "required":["deprecated"]
        }"""), schema.googleToolSchema())
    }

    private val search = """{"toolCall":{"id":"s","toolType":"GOOGLE_SEARCH_WEB"},"thoughtSignature":"search"}"""
    private val result = """{"toolResponse":{"id":"s","toolType":"GOOGLE_SEARCH_WEB","response":{}},"thoughtSignature":"result"}"""
    private fun call(id: Int) = """{"functionCall":{"id":"c$id","name":"lookup","args":{}},"thoughtSignature":"sig$id"}"""

    @Test
    fun `search followed by four MCP calls defers the later search result`() {
        checkReplay(listOf(search) + (1..4).map(::call), 4)
    }

    @Test
    fun `two MCP calls followed by search keep one model turn`() {
        checkReplay(listOf(call(1), call(2), search), 2)
    }

    @Test
    fun `search already completed before function call stays in place`() {
        checkReplay(listOf(search, result, call(1)), 1, emptyList())
    }

    @Test
    fun `separate frames with reset indices do not imply parallel calls`() {
        checkReplay(listOf(search), 1, listOf(result, call(1)))
    }

    private fun checkReplay(first: List<String>, count: Int, later: List<String> = listOf(result)) {
        val decoder = GoogleStreamDecoder("response", "gemini")
        val handler = StreamChunkHandler(Model(modelId = "gemini"))
        var messages = listOf(UIMessage.user("search"))
        fun frame(parts: List<String>) {
            val event = SseEvent(data = """{"candidates":[{"content":{"parts":[${parts.joinToString()}]}}]}""")
            decoder.accept(event).chunks.markGoogleParallelCalls().forEach { messages = handler.handle(messages, it) }
        }
        frame(first)
        later.forEach { frame(listOf(it)) }
        decoder.onClosed().forEach { messages = handler.handle(messages, it) }
        val assistant = messages.last().copy(parts = messages.last().parts.map {
            if (it is UIMessagePart.Tool) it.copy(output = listOf(UIMessagePart.Text("ok"))) else it
        })
        val method = GoogleProvider::class.java.getDeclaredMethod(
            "buildContents", List::class.java, Boolean::class.java, Boolean::class.java,
        ).apply { isAccessible = true }
        val contents = method.invoke(GoogleProvider(OkHttpClient()), listOf(messages.first(), assistant), false, false) as JsonArray
        assertEquals(listOf("user", "model", "user"), contents.map { it.jsonObject.getValue("role").jsonPrimitive.content })
        val expected = first + later
        assertEquals(expected.map { json.parseToJsonElement(it) }, contents[1].jsonObject.getValue("parts").jsonArray)
        assertEquals((1..count).map { "c$it" }, contents[2].jsonObject.getValue("parts").jsonArray.map {
            it.jsonObject.getValue("functionResponse").jsonObject.getValue("id").jsonPrimitive.content
        })
    }
}

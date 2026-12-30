package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.jsonObject
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponseApiRefusalTest {
    private val refusal = """{"type":"refusal","refusal":"Cannot help."}"""
    private val item = """{"type":"message","id":"msg","content":[$refusal]}"""
    private val id = "msg:text:0"

    @Test
    fun `non streaming refusal is assistant text in content order`() {
        val response = json.parseToJsonElement(
            """{"output":[{"type":"message","content":[{"type":"output_text","text":"Sorry. "},$refusal]}]}"""
        ).jsonObject
        val result = ResponseAPI(OkHttpClient()).parseResponseOutput(response)
        assertEquals(listOf(UIMessagePart.Text("Sorry. "), UIMessagePart.Text("Cannot help.")), result.message.parts)
    }

    @Test
    fun `refusal streams immediately and repeated snapshots emit only the missing suffix`() {
        val decoder = ResponseApiStreamDecoder()
        fun decode(data: String) = decoder.accept(SseEvent(data = data)).chunks
        assertEquals(
            listOf(StreamChunk.TextStart(id)),
            decode("""{"type":"response.content_part.added","item_id":"msg","part":{"type":"refusal","refusal":""}}"""),
        )
        assertEquals(
            listOf(StreamChunk.TextDelta(id, "Cannot")),
            decode("""{"type":"response.refusal.delta","item_id":"msg","delta":"Cannot"}"""),
        )
        assertEquals(
            listOf(StreamChunk.TextDelta(id, " help")),
            decode("""{"type":"response.refusal.delta","item_id":"msg","delta":" help"}"""),
        )
        assertEquals(
            listOf(StreamChunk.TextDelta(id, "."), StreamChunk.TextEnd(id)),
            decode("""{"type":"response.refusal.done","item_id":"msg","refusal":"Cannot help."}"""),
        )
        assertTrue(decode("""{"type":"response.content_part.done","item_id":"msg","part":$refusal}""").isEmpty())
        assertTrue(decode("""{"type":"response.output_item.done","item":$item}""").isEmpty())
        assertEquals(
            listOf(StreamChunk.Finish("completed")),
            decode("""{"type":"response.completed","response":{"output":[$item]}}"""),
        )
    }

    @Test
    fun `output index links snapshots when either message id is absent`() {
        val decoder = ResponseApiStreamDecoder()
        val anonymous = """{"type":"message","content":[$refusal]}"""
        val chunks = listOf(
            """{"type":"response.refusal.delta","output_index":0,"item_id":"a","delta":"Cannot help."}""",
            """{"type":"response.refusal.delta","output_index":1,"delta":"Cannot help."}""",
            """{"type":"response.completed","response":{"output":[$anonymous,$item]}}""",
        ).flatMap { decoder.accept(SseEvent(data = it)).chunks }
        assertEquals(
            listOf(StreamChunk.TextDelta("a:text:0", "Cannot help."), StreamChunk.TextDelta("output:1:text:0", "Cannot help.")),
            chunks.filterIsInstance<StreamChunk.TextDelta>(),
        )
    }

    @Test
    fun `each done event can supply the only copy of the refusal`() {
        for (event in listOf(
            """{"type":"response.refusal.done","item_id":"msg","refusal":"Cannot help."}""",
            """{"type":"response.content_part.done","item_id":"msg","part":$refusal}""",
            """{"type":"response.output_item.done","item":$item}""",
        )) {
            assertEquals(
                event,
                listOf(StreamChunk.TextStart(id), StreamChunk.TextDelta(id, "Cannot help."), StreamChunk.TextEnd(id)),
                ResponseApiStreamDecoder().accept(SseEvent(data = event)).chunks,
            )
        }
    }

    @Test
    fun `incomplete response fills missing refusal parts without replaying streamed content`() {
        val decoder = ResponseApiStreamDecoder()
        val mixed = """{"type":"message","id":"msg","content":[{"type":"output_text","text":"Hi"},$refusal,$refusal]}"""
        val chunks = listOf(
            """{"type":"response.output_text.delta","item_id":"msg","delta":"Hi"}""",
            """{"type":"response.refusal.delta","item_id":"msg","content_index":1,"delta":"Cannot help."}""",
            """{"type":"response.incomplete","response":{"output":[$mixed],"incomplete_details":{"reason":"content_filter"}}}""",
        ).flatMap { decoder.accept(SseEvent(data = it)).chunks }
        assertEquals(
            listOf(
                StreamChunk.TextDelta(id, "Hi"),
                StreamChunk.TextDelta("msg:text:1", "Cannot help."),
                StreamChunk.TextDelta("msg:text:2", "Cannot help."),
            ),
            chunks.filterIsInstance<StreamChunk.TextDelta>(),
        )
        assertEquals(StreamChunk.Finish("incomplete:content_filter"), chunks.last())
    }
}

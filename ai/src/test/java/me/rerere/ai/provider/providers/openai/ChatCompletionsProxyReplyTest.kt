package me.rerere.ai.provider.providers.openai

import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.fixProxyPromotedReply
import me.rerere.ai.ui.handleTextGenerationResult
import me.rerere.ai.util.KeyRoulette
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCompletionsProxyReplyTest {
    private suspend fun reply(reason: String, tool: Boolean = false, previous: UIMessage = UIMessage.user("hello")): UIMessage {
        val calls = if (tool) """[{"id":"a","type":"function","function":{"name":"search","arguments":"{}"}}]""" else "[]"
        val body = """{"choices":[{"finish_reason":"$reason","message":{
            "role":"assistant","content":"Response:","reasoning_content":"answer","tool_calls":$calls
        }}]}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val result = ChatCompletionsAPI(client, KeyRoulette.default()).generateText(
            ProviderSetting.OpenAI(apiKey = "test"),
            listOf(UIMessage.user("hello")),
            TextGenerationParams(model = Model(modelId = "test"), enableProxyFix = true),
        )
        return listOf(previous).handleTextGenerationResult(result).fixProxyPromotedReply().last()
    }

    @Test
    fun `non streaming promotion waits for finish reason and merged tool history`() = runBlocking {
        val previous = UIMessage.assistant("").copy(parts = listOf(
            UIMessagePart.ServerTool("s", "search", status = ServerToolStatus.COMPLETED),
        ))
        val toolReply = reply("tool_calls", tool = true)
        assertEquals("a", toolReply.getTools().single().toolCallId)
        for (message in listOf(reply("length"), reply("content_filter"), toolReply, reply("stop", previous = previous))) {
            assertEquals("answer", message.parts.filterIsInstance<UIMessagePart.Reasoning>().single().reasoning)
            assertTrue(message.parts.filterIsInstance<UIMessagePart.Text>().none { it.text.contains("answer") })
        }
        assertEquals("answer", reply("stop").toText())
    }
}

package me.rerere.ai.ui

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ProxyReplyFixTest {
    @Test
    fun stripsOnlyTheLeadingPrefixWithoutReasoning() {
        val reply = UIMessage.assistant("ReSpOnSe: \n正文 Response: 保留")
        assertEquals("正文 Response: 保留", listOf(reply).fixProxyPromotedReply().single().toText())
    }

    @Test
    fun preservesReasoningAndMetadataAcrossSplitPrefix() {
        val reasoning = UIMessagePart.Reasoning("thought")
        val image = UIMessagePart.Image("image.png")
        val body = UIMessagePart.Text("ponse: answer", buildJsonObject { put("id", 1) })
        val reply = UIMessage.assistant("").copy(
            parts = listOf(reasoning, UIMessagePart.Text("Res"), image, body),
        )
        val fixed = listOf(reply).fixProxyPromotedReply().single()
        assertEquals(listOf(reasoning, image, body.copy(text = "answer")), fixed.parts)
    }

    @Test
    fun preservesSimilarWordsAndAlreadyDecodedStreamText() {
        val ordinary = listOf(UIMessage.assistant("Responses: answer"))
        assertSame(ordinary, ordinary.fixProxyPromotedReply())
        val streamed = listOf(UIMessage.assistant("Response: answer"))
        assertSame(streamed, streamed.fixProxyPromotedReply(stripBodyPrefix = false))
    }
}

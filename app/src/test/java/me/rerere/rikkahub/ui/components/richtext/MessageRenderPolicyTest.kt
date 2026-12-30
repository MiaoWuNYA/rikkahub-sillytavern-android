package me.rerere.rikkahub.ui.components.richtext

import me.rerere.rikkahub.data.model.FrontendCardMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageRenderPolicyTest {
    private val diagram = "```mermaid\ngraph LR\nA --> B\n```"
    private val card = "```html\n<html><body><script>run()</script></body></html>\n```"

    @Test
    fun mixedMarkdownBodyRetainsClosedMermaidPreview() {
        val policy = MessageRenderPolicy()
        val pieces = policy.splitCards("$card\n\n$diagram")
        assertTrue(pieces.first() is MixedContentPiece.HtmlPanel)
        val body = pieces.filterIsInstance<MixedContentPiece.MarkdownBody>().single()
        assertTrue(body.text.contains(diagram))
        assertTrue(policy.allowCodePreview(body.text))
        assertFalse(policy.allowCodePreview(diagram.removeSuffix("```")))
    }

    @Test
    fun auxiliaryNativeAndStreamingContentCannotMountCardsOrDiagrams() {
        for (policy in listOf(
            MessageRenderPolicy(renderCards = false),
            MessageRenderPolicy.forMessage(false, true, FrontendCardMode.NATIVE),
            MessageRenderPolicy.forMessage(true, true, FrontendCardMode.COMPAT),
        )) {
            assertTrue(policy.splitCards(card).isEmpty())
            assertFalse(policy.allowCodePreview(diagram))
        }
    }

    @Test
    fun incompleteHtmlCannotBecomeAnAutomaticPreview() {
        val policy = MessageRenderPolicy()
        for (source in listOf(card.removeSuffix("```"), card.replace("</html>", ""))) {
            assertTrue(policy.splitCards(source).none { it is MixedContentPiece.HtmlPanel })
            assertFalse(hasCompleteCardSource(source))
        }
    }

    @Test
    fun multiStepMessageRemainsStreamingUntilLoadingEnds() {
        val active = MessageRenderPolicy.forMessage(true, true, FrontendCardMode.COMPAT)
        assertTrue(active.isStreaming)
        assertFalse(active.allowWebView)
        assertTrue(MessageRenderPolicy.forMessage(false, true, FrontendCardMode.COMPAT).allowWebView)
    }

    @Test
    fun nativeModeAndExplicitOptOutBothDisablePreviewsAndCards() {
        for (loading in listOf(true, false)) {
            val native = MessageRenderPolicy.forMessage(loading, true, FrontendCardMode.NATIVE)
            assertFalse(native.renderCards)
            assertFalse(native.allowWebView)
            assertFalse(MessageRenderPolicy.forMessage(loading, false, FrontendCardMode.COMPAT).allowWebView)
        }
    }
}

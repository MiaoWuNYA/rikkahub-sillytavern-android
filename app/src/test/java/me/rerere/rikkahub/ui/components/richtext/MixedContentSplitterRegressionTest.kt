package me.rerere.rikkahub.ui.components.richtext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MixedContentSplitterRegressionTest {
    @Test
    fun bareWrapperDoesNotOverlapAnAlreadyRecognizedFencedCard() {
        val panel = "<div class=\"card\"><style>.card{color:red}</style><p>Card</p></div>"
        val text = "<details>\n<summary>Intro</summary>\n\n```html\n$panel\n```\n\n</details>\n\nOutro"
        val parts = splitMixedMessagePieces(text)

        assertEquals(listOf(panel), parts.filterIsInstance<MixedContentPiece.HtmlPanel>().map { it.html })
        assertEquals(parts.indices.toList(), parts.map { it.subIndex })
        assertTrue(parts.filterIsInstance<MixedContentPiece.MarkdownBody>().last().text.contains("Outro"))
    }

    @Test
    fun unquotedAttributeEndingInSlashKeepsItsContainingCard() {
        val panel = "<div id=card data-url=https://example.com/><style>#card{color:red}</style><p>Hello</p></div>"
        val parts = splitMixedMessagePieces("Intro\n\n$panel\n\nOutro")

        assertEquals(listOf(panel), parts.filterIsInstance<MixedContentPiece.HtmlPanel>().map { it.html })
    }
}

package me.rerere.rikkahub.ui.components.richtext

import org.jsoup.parser.CardParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardSourceBoundaryTest {
    private val document = "<html><body><script>run()</script></body></html>"
    private val fence = "```html\n$document\n```"

    @Test
    fun eofSurvivesThousandsOfEarlierWarnings() {
        val prefix = "1 < 2 ".repeat(10_000) + "<section>正文</section>"
        assertTrue(hasClosedCardMarkup("$prefix<img alt='ok'>"))
        val truncated = "$prefix<img alt='unfinished"
        val parser = CardParser(truncated.length)
        parser.parseInput(truncated, "")
        assertEquals(truncated.length, parser.errors.single().position)
        assertFalse(hasClosedCardMarkup(truncated))
        assertFalse(hasClosedCardMarkup("$prefix<!-- unfinished"))
    }

    @Test
    fun unclosedDocumentShellSuppressesNestedFence() {
        for (shell in listOf("<html lang='zh'>", "<!DOCTYPE html><body>")) {
            val source = "$shell<!-- </html> -->\n$fence"
            assertNull(findFencedHtmlDocument(source))
            assertEquals(listOf(MixedContentPiece.MarkdownBody(source, 0)), splitMixedMessagePieces(source))
        }
    }

    @Test
    fun ordinaryProsePreservesIndependentDocument() {
        for (prose in listOf("<ooc>旁白", "条件 a<b", "<!-- <html> -->旁白")) {
            val source = "$prose\n$fence"
            assertEquals(prose to document, findFencedHtmlDocument(source))
            val panel = splitMixedMessagePieces(source).filterIsInstance<MixedContentPiece.HtmlPanel>().single()
            assertEquals(document, panel.html)
        }
    }
}

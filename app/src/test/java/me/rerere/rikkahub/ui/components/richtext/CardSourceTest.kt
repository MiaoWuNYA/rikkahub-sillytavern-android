package me.rerere.rikkahub.ui.components.richtext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardSourceTest {
    private val script = "<script>console.log('complete child')</script>"
    private val document = "<!DOCTYPE html><html><body>$script</body></html>"

    private fun assertTextOnly(source: String) {
        assertNull(findFencedHtmlDocument(source))
        assertFalse(source, hasCompleteCardSource(source))
        assertEquals(listOf(MixedContentPiece.MarkdownBody(source.trim(), 0)), splitMixedMessagePieces(source))
    }

    @Test
    fun incompleteOuterMarkupNeverPromotesACompleteChild() {
        for (source in listOf(
            document.removeSuffix("</html>"),
            "<!DOCTYPE html><body>$script</body>",
            "<div class='outer'><div>$script</div>",
            "<html><body><script>const fake = '</html>'",
            "<section>$script</section><script src='partial'",
        )) {
            assertTextOnly(source)
            assertTextOnly("```html\n$source\n```")
        }
    }

    @Test
    fun truncatedMarkupIsRejectedEvenAfterManyEarlierParseErrors() {
        for (prefix in listOf("", "1 < 2 ".repeat(80))) {
            val complete = "$prefix<section>$script</section>"
            for (tail in listOf("<scr", "</div", "<img src='a>b", "<!-- unfinished >")) {
                assertTextOnly(complete + tail)
                assertTextOnly("```html\n$complete$tail\n```")
            }
            val closed = "$complete<img src='a>b'><!-- done -->"
            assertTrue(hasCompleteCardSource(closed))
            assertTrue(hasCompleteCardSource("```html\n$closed\n```"))
        }
    }

    @Test
    fun fragmentPreservesDocumentMarkersInsideRawText() {
        for (literal in listOf("<!DOCTYPE html>", "</html>", "<!DOCTYPE html><html></html>")) {
            val fragment = "<div class='card'>状态<script>const template = '$literal';</script></div>"
            val fenced = "```html\n$fragment\n```"
            assertTrue(hasCompleteCardSource(fragment))
            assertFalse(isFullHtmlDocument(fragment))
            assertNull(findFencedHtmlDocument(fenced))
            assertEquals(fragment, parseCardDocument(fragment).bodyHtml)
            assertEquals(fragment, (splitMixedMessagePieces(fenced).single() as MixedContentPiece.HtmlPanel).html)
        }
        val styled = "<style>.card::before{content:'<!DOCTYPE html>'}</style><div>状态</div>"
        assertTrue(hasCompleteCardSource(styled))
        assertFalse(isFullHtmlDocument(styled))
    }

    @Test
    fun onlyExplicitRootCloseCompletesAndEndsDocument() {
        val partial = "<!DOCTYPE html><body><script>const end = '</html>';</script>" +
            "<style>.card::after{content:'</html>'}</style></body>"
        assertTextOnly(partial)
        assertTextOnly("```html\n$partial\n```")
        val complete = "$partial</html>"
        assertEquals(complete, findFencedHtmlDocument("```html\n$complete<!-- </html> -->\n```")?.second)
    }

    @Test
    fun optionalEndTagsAreAllowedInsideCompleteDocumentsAndFragments() {
        val fragment = "<div class='card'><p>状态<ul><li>甲<li>乙</ul><dl><dt>等级<dd>一</dl>" +
            "<select><optgroup label='选项'><option>A<option>B</select>" +
            "<table><thead><tr><th>名称<tbody><tr><td>值<td>二</table></div>"
        val doc = "<html><head><title>卡片</title><body>$fragment$script</html>"
        for (html in listOf(fragment, doc)) {
            assertTrue(hasCompleteCardSource(html))
            val panel = splitMixedMessagePieces("```html\n$html\n```").single() as MixedContentPiece.HtmlPanel
            assertEquals(html, panel.html)
        }
        assertEquals(doc, findFencedHtmlDocument("```html\n$doc\n```")?.second)
        assertTextOnly("<div><p>状态$script")
        assertTextOnly("<html><body><p>状态<script>unfinished</html>")
    }

    @Test
    fun decorativeTildesDoNotConsumeRealFences() {
        val html = "<html><body>\n~~~ 状态 ~~~\n$script</body></html>"
        for (prefix in listOf("~~~", "~~~\n前言\n~~~", "前言\n~~~\n说明")) {
            val source = "$prefix\n```html\n$html\n```\n~~~"
            assertEquals(prefix to html, findFencedHtmlDocument(source))
            assertEquals(html, splitMixedMessagePieces(source).filterIsInstance<MixedContentPiece.HtmlPanel>().single().html)
        }
        assertTextOnly("~~~\n$document")
        assertTextOnly("~~~\n```html\n$document")
        assertTextOnly("```html\n<html><body>\n~~~yaml\nx: 1\n</body></html>\n```")
        assertTextOnly("<script>\n```html\n$document\n```")
    }

    @Test
    fun fenceMustMatchOriginalDelimiterAndLength() {
        assertTextOnly("```html\n$document")
        assertTextOnly("````html\n$document\n```")
        assertTextOnly("~~~html\n$document\n```")
        assertTextOnly("```\n$document\n``` trailing text")
        assertTextOnly("```html\n<div>$script</div>")
    }

    @Test
    fun nestedYamlDoesNotCloseOuterFenceAndTrailingProseSurvives() {
        val html = "<html><body>\n```yaml\nx: 1\n```\n$script</body></html>"
        val open = "前文\n```html\n$html"
        assertTextOnly(open)
        val pieces = splitMixedMessagePieces("$open\n```\n后文")
        assertEquals(3, pieces.size)
        assertEquals(html, (pieces[1] as MixedContentPiece.HtmlPanel).html)
        assertEquals(MixedContentPiece.MarkdownBody("后文", 2), pieces.last())
    }

    @Test
    fun closedCardStillRendersButCodeSampleDoesNot() {
        assertTrue(hasCompleteCardSource(document))
        assertTrue(splitMixedMessagePieces(document).single() is MixedContentPiece.HtmlPanel)
        assertTrue(splitMixedMessagePieces("~~~html\n$document\n~~~").single() is MixedContentPiece.HtmlPanel)
        assertTrue(splitMixedMessagePieces("```kotlin\n$document\n```").single() is MixedContentPiece.MarkdownBody)
    }
}

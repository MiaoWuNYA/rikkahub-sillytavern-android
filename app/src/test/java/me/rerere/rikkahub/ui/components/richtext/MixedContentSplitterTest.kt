package me.rerere.rikkahub.ui.components.richtext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MixedContentSplitterTest {
    @Test
    fun plainMarkdown_isSingleBodyPiece() {
        val pieces = splitMixedMessagePieces("这是一段普通文字。\n\n- 列表项一\n- 列表项二")
        assertEquals(1, pieces.size)
        val body = pieces[0] as MixedContentPiece.MarkdownBody
        assertEquals(0, body.subIndex)
        assertTrue(body.text.contains("列表项一"))
    }

    @Test
    fun singlePanel_isOneHtmlPieceWithTitle() {
        val html = "<div class=\"status-card\"><style>.x{color:#fff}</style><h3>角色面板</h3><div>内容</div></div>"
        val pieces = splitMixedMessagePieces(html)
        assertEquals(1, pieces.size)
        val panel = pieces[0] as MixedContentPiece.HtmlPanel
        assertEquals("角色面板", panel.panelTitle)
        assertEquals(html, panel.html)
    }

    @Test
    fun mixedContent_splitsProseAndPanelInOrder() {
        val panel = "<div class=\"p\"><style>.p{color:#fff}</style><div>面板内容</div></div>"
        val pieces = splitMixedMessagePieces("正文一。\n\n" + panel + "\n\n正文二。")
        assertEquals(3, pieces.size)
        assertEquals("正文一。", (pieces[0] as MixedContentPiece.MarkdownBody).text)
        val html = pieces[1] as MixedContentPiece.HtmlPanel
        assertEquals(panel, html.html)
        assertEquals("预设渲染面板 #1", html.panelTitle)
        assertEquals("正文二。", (pieces[2] as MixedContentPiece.MarkdownBody).text)
        assertEquals(listOf(0, 1, 2), pieces.map { it.subIndex })
    }

    @Test
    fun panelTitle_derivationBranches() {
        assertEquals("天气面板", extractPanelDisplayName("<!-- panel: 天气面板 --><div>x</div>"))
        assertEquals("状态", extractPanelDisplayName("<div><title>状态</title></div>"))
        assertEquals("角色状态栏", extractPanelDisplayName("<div>stat_data</div>"))
        assertEquals("预设渲染面板 #3", extractPanelDisplayName("<div>x</div>", 2))
    }

    @Test
    fun nonInteractiveHtml_staysMarkdown() {
        val text = "参数占位 <div>短</div> 不是面板。"
        val pieces = splitMixedMessagePieces(text)
        assertEquals(1, pieces.size)
        assertEquals(text, (pieces[0] as MixedContentPiece.MarkdownBody).text)
        assertFalse(shouldSplitAsPanel("<div>短</div>"))
        assertFalse(looksLikeInteractiveHtml("<div>短</div>"))
    }

    @Test
    fun fencedCodeBlock_htmlInside_isNotSplit() {
        val text = "示例代码：\n\n```kotlin\nval s = \"<div>hi</div>\"\n```"
        val pieces = splitMixedMessagePieces(text)
        assertEquals(1, pieces.size)
        assertTrue((pieces[0] as MixedContentPiece.MarkdownBody).text.contains("kotlin"))
        assertFalse(shouldSplitAsPanel("val s = \"<div>hi</div>\""))
    }

    @Test
    fun fencedHtmlDocument_becomesPanelAfterProse() {
        val fence = "```"
        val text = "开场白正文\n\n" + fence + "html\n" +
            "<!DOCTYPE html>\n<html><body><div class=\"panel\"><h3>控制台</h3></div></body></html>\n" + fence
        val pieces = splitMixedMessagePieces(text)
        assertEquals(2, pieces.size)
        assertEquals("开场白正文", (pieces[0] as MixedContentPiece.MarkdownBody).text)
        val panel = pieces[1] as MixedContentPiece.HtmlPanel
        assertEquals("控制台", panel.panelTitle)
        assertTrue(panel.html.startsWith("<!DOCTYPE html>"))
        assertEquals(1, panel.subIndex)
    }

    @Test
    fun interactiveDetection_thresholdsBehave() {
        assertFalse(looksLikeInteractiveHtml("<div>x</div>"))
        assertTrue(looksLikeInteractiveHtml("<script>console.log('hi')</script>"))
        assertTrue(shouldRenderAsHtmlPanel("<div style=\"display:flex\"><span>a</span></div>"))
        assertFalse(looksLikeHtmlFragment("<div>hi</div>"))
    }

    @Test
    fun balancedTagEnd_handlesNestedSameTag() {
        val text = "<div><div>x</div></div>尾巴"
        val end = findBalancedTagEnd(text, 0, "div")
        assertEquals("<div><div>x</div></div>", text.substring(0, end))
    }

    @Test
    fun voidTagBeforeFencedPanel_doesNotCrashOrSwallowProse() {
        val fence = "```"
        val panel = "<div class=\"status-card\"><style>.x{color:#fff}</style><h3>状态栏</h3></div>"
        val text = "正文第一行。<br>\n正文第二行。<hr>\n<img src=\"https://example.com/a.png\">\n\n" +
            fence + "html\n" + panel + "\n" + fence + "\n\n尾巴。"

        val pieces = splitMixedMessagePieces(text)
        assertEquals(3, pieces.size)
        val body = pieces[0] as MixedContentPiece.MarkdownBody
        assertTrue(body.text.contains("正文第一行"))
        assertTrue(body.text.contains("正文第二行"))
        val html = pieces[1] as MixedContentPiece.HtmlPanel
        assertEquals(panel, html.html)
        assertEquals("状态栏", html.panelTitle)
        assertEquals("尾巴。", (pieces[2] as MixedContentPiece.MarkdownBody).text)
        assertEquals(listOf(0, 1, 2), pieces.map { it.subIndex })
    }

    @Test
    fun unclosedTagBeforeFencedPanel_doesNotOverlapOrCrash() {
        val fence = "```"
        val panel = "<div class=\"p\"><style>.p{color:#fff}</style><div>面板</div></div>"
        val text = "<p>这是一段没有闭合标签的正文。\n\n" + fence + "html\n" + panel + "\n" + fence

        val pieces = splitMixedMessagePieces(text)
        assertEquals(2, pieces.size)
        assertEquals("<p>这是一段没有闭合标签的正文。", (pieces[0] as MixedContentPiece.MarkdownBody).text)
        assertEquals(panel, (pieces[1] as MixedContentPiece.HtmlPanel).html)
    }

    @Test
    fun strayClosingTagBeforeFencedPanel_doesNotBorrowLaterTagName() {
        val fence = "```"
        val panel = "<div class=\"p\"><style>.p{color:#fff}</style><div>面板</div></div>"
        val text = "  </think>\n正文内容。\n\n" + fence + "html\n" + panel + "\n" + fence

        val pieces = splitMixedMessagePieces(text)
        assertEquals(2, pieces.size)
        assertTrue((pieces[0] as MixedContentPiece.MarkdownBody).text.contains("正文内容"))
        assertEquals(panel, (pieces[1] as MixedContentPiece.HtmlPanel).html)
    }

    @Test
    fun outerTagWrappingFencedPanel_doesNotProduceOverlappingSpans() {
        val fence = "```"
        val panel = "<div class=\"p\"><style>.p{color:#fff}</style><div>面板</div></div>"
        val text = "<details>\n<summary>折叠</summary>\n\n" +
            fence + "html\n" + panel + "\n" + fence + "\n\n</details>"

        val pieces = splitMixedMessagePieces(text)
        assertTrue(pieces.any { it is MixedContentPiece.HtmlPanel && it.html == panel })
        assertEquals(pieces.indices.toList(), pieces.map { it.subIndex })
    }

    @Test
    fun voidTagBeforeBareHtmlPanel_keepsProseSeparateFromPanel() {
        val panel = "<div class=\"status-card\"><style>.x{color:#fff}</style><h3>状态栏</h3></div>"
        val text = "第一行<br>第二行\n\n" + panel + "\n\n结尾。"

        val pieces = splitMixedMessagePieces(text)
        assertEquals(3, pieces.size)
        assertEquals("第一行<br>第二行", (pieces[0] as MixedContentPiece.MarkdownBody).text)
        assertEquals(panel, (pieces[1] as MixedContentPiece.HtmlPanel).html)
        assertEquals("结尾。", (pieces[2] as MixedContentPiece.MarkdownBody).text)
    }

    @Test
    fun balancedTagEnd_doesNotMatchPrefixSimilarCloseTagAndHandlesSelfClosing() {
        assertEquals(-1, findBalancedTagEnd("<p>hello</pre>", 0, "p"))
        assertEquals(6, findBalancedTagEnd("<div/>tail", 0, "div"))
        assertEquals(18, findBalancedTagEnd("<div><div/>x</div>tail", 0, "div"))
    }

    @Test
    fun customTagWrappingNonHtmlFence_staysSinglePanel() {
        val fence = "```"
        val statusBlock = "<normal_status>\n" + fence + "yaml\n时间: 23:00\n" + fence + "\n</normal_status>"
        val text = "开场白。\n\n" + statusBlock + "\n\n后续正文。"

        val pieces = splitMixedMessagePieces(text)
        assertEquals(3, pieces.size)
        assertEquals("开场白。", (pieces[0] as MixedContentPiece.MarkdownBody).text)
        assertEquals(statusBlock, (pieces[1] as MixedContentPiece.HtmlPanel).html)
        assertEquals("后续正文。", (pieces[2] as MixedContentPiece.MarkdownBody).text)
    }

    @Test
    fun bareDoctypeDocumentBetweenProse_isSplitCleanly() {
        val doc = "<!DOCTYPE html>\n<html><head><style>.a{color:#fff}</style></head><body><div>hi</div></body></html>"
        val text = "前言。\n\n" + doc + "\n\n后记。"

        val pieces = splitMixedMessagePieces(text)
        assertEquals(3, pieces.size)
        assertEquals("前言。", (pieces[0] as MixedContentPiece.MarkdownBody).text)
        assertEquals(doc, (pieces[1] as MixedContentPiece.HtmlPanel).html)
        assertEquals("后记。", (pieces[2] as MixedContentPiece.MarkdownBody).text)
    }

    @Test
    fun unclosedTagBeforeCodeFence_doesNotSwallowCodeBlockAsPanel() {
        val fence = "```"
        val panel = "<div class=\"card\"><style>.a{color:#fff}</style><div>面板</div></div>"
        val text = "<p>示例说明：\n\n" + fence + "kotlin\nval x = 1\n" + fence + "\n\n" + panel

        val pieces = splitMixedMessagePieces(text)
        assertEquals(2, pieces.size)
        val body = pieces[0] as MixedContentPiece.MarkdownBody
        assertTrue(body.text.contains("val x = 1"))
        assertEquals(panel, (pieces[1] as MixedContentPiece.HtmlPanel).html)
    }
}

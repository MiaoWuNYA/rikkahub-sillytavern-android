package me.rerere.rikkahub.ui.components.richtext

import org.jsoup.parser.CardParser

internal data class CardFence(val range: IntRange, val html: String?)

private val fenceLine = Regex("""(?m)^[ \t]*(`{3,}|~{3,})([^\n\r]*)""")
private val markupStart = Regex("""<[a-zA-Z!]""")

/** null 表示存在未闭合围栏。只读原文，不能使用为 Markdown 排版补出的结束符。 */
internal fun scanCardFences(text: String): List<CardFence>? {
    if ("```" !in text && "~~~" !in text) return emptyList()
    val fences = mutableListOf<CardFence>()
    val markers = ArrayDeque<String>()
    var start = 0
    var body = 0
    var html = false
    val lines = fenceLine.findAll(text).toList()
    for ((index, line) in lines.withIndex()) {
        val marker = line.groupValues[1]
        val info = line.groupValues[2].trim()
        if (marker.first() == '~' && info.endsWith("~~~")) continue
        if (markers.isEmpty()) {
            // 酒馆正文也用单独一行 ~~~ 作分隔线。若下一段没有标签且不是配对
            // 围栏，不让分隔线吞掉后面的显式围栏。裸 ~~~ 后有 HTML 仍须闭合。
            if (marker.first() == '~' && info.isEmpty()) {
                val next = lines.getOrNull(index + 1)
                val paired = next != null && next.groupValues[1].startsWith(marker) && next.groupValues[2].isBlank()
                val until = next?.range?.first ?: text.length
                if (!paired && !markupStart.containsMatchIn(text.subSequence(line.range.last + 1, until))) continue
            }
            start = line.range.first
            body = line.range.last + 1
            html = info.isEmpty() || info.equals("html", true) || info.equals("htm", true)
            markers.addLast(marker)
        } else if (info.isEmpty() && marker.startsWith(markers.last())) {
            markers.removeLast()
            if (markers.isEmpty()) {
                val content = if (html) text.substring(body, line.range.first).trimCardEdges() else null
                fences += CardFence(start..line.range.last, content)
            }
        } else if (html && info.isNotEmpty()) {
            // 完整文档中可嵌套 ```yaml 状态栏，其结束符不能闭合外层 HTML 围栏。
            markers.addLast(marker)
        }
    }
    return fences.takeIf { markers.isEmpty() }
}

internal fun outsideCardFences(text: String, fences: List<CardFence>): String =
    if (fences.isEmpty()) text else buildString {
        var cursor = 0
        for (fence in fences) {
            append(text, cursor, fence.range.first)
            cursor = fence.range.last + 1
        }
        append(text, cursor, text.length)
    }

// 文档级 </html> 仍作为生成完成的标记；内部允许 HTML 的可选结束标签。
private val optionalEndTags = setOf(
    "head", "body", "li", "dt", "dd", "p", "rt", "rp", "optgroup", "option",
    "colgroup", "thead", "tbody", "tfoot", "tr", "td", "th",
)

private val rawTextStart = Regex("""<(?:script|style|iframe|textarea|title|xmp|noembed|noframes)\b""", RegexOption.IGNORE_CASE)

internal fun hasUnclosedRawText(source: String): Boolean =
    rawTextStart.containsMatchIn(source) && CardMarkup(source).hasUnclosedRawText()

/** 只认解析树上的文档外壳，忽略脚本、样式、注释和属性里的同名文本。 */
internal class CardMarkup(private val source: String) {
    private val parser = CardParser(source.length).setTrackPosition(true)
    private val parsed = parser.parseInput(source, "")
    private val root = parsed.child(0)
    private val doctype = parsed.documentType()?.sourceRange()
    private val open = root.sourceRange().takeIf { it.isTracked && !it.isImplicit }
    private val close = root.endSourceRange().takeIf { it.isTracked && !it.isImplicit }
    val isDocument = doctype != null || open != null
    val documentEnd = close?.endPos()

    // 普通正文中的 <ooc>、a<b 不构成文档壳，不能因此丢弃独立围栏。
    fun blocksNestedFences(): Boolean = (isDocument && close == null) || hasUnclosedRawText()

    fun hasUnclosedRawText(): Boolean = rawTextStart.containsMatchIn(source) &&
        parsed.select("script,style,iframe,textarea,title,xmp,noembed,noframes").any { it.endSourceRange().isImplicit }

    fun withoutDocumentShell(): String = buildString {
        append(source)
        for (range in listOfNotNull(close, open, doctype)) {
            delete(range.startPos(), range.endPos())
        }
    }

    fun isClosed(): Boolean {
        if (isDocument && close == null) return false
        // 截断在属性或标签名中时，解析器会直接丢弃最后一个标签，DOM 中没有对应节点。
        if (parser.errors.isNotEmpty()) return false
        return parsed.getAllElements().none { element ->
            val start = element.sourceRange()
            start.isTracked && !start.isImplicit && element.endSourceRange().isImplicit &&
                element.normalName() !in optionalEndTags
        }
    }
}

internal fun hasClosedCardMarkup(source: String): Boolean = '<' !in source || CardMarkup(source).isClosed()

internal fun hasCompleteCardSource(source: String): Boolean {
    val fences = scanCardFences(source) ?: return false
    // 围栏标记会让 Jsoup 提前生成隐式 html，导致真正的文档声明被忽略。
    return fences.all { it.html?.let(::hasClosedCardMarkup) != false } &&
        hasClosedCardMarkup(outsideCardFences(source, fences))
}

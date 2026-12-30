package org.jsoup.parser

// jsoup 1.23.2 的 ParseErrorList 构造器仅包内可见。只让末尾截断错误占用唯一的名额，
// 否则前面的普通警告会耗尽限额，分词器就不再报告 EOF。
private class CardEofErrors(private val end: Int) : ParseErrorList(1, 1) {
    override fun add(element: ParseError): Boolean =
        isEmpty() && element.position == end && "EOF" in element.errorMessage && super.add(element)
}

internal class CardParser(end: Int) : Parser(HtmlTreeBuilder()) {
    private val eofErrors = CardEofErrors(end)

    override fun getErrors(): ParseErrorList = eofErrors
    override fun isTrackErrors(): Boolean = true
}

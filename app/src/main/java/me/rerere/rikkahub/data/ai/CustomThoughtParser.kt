package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.CustomThoughtSettings

data class CustomThoughtMatch(
    val start: Int,
    val endExclusive: Int,
    val content: String,
    val closed: Boolean = true,
) {
    fun removeFrom(text: String): String = text.removeRange(start, endExclusive)
}

fun findCustomThought(text: String, settings: CustomThoughtSettings): CustomThoughtMatch? =
    findCustomThoughts(text, settings).firstOrNull()

/** 自定义标签为区分大小写的字面量。仅在流式显示时接受未闭合的尾段。 */
fun findCustomThoughts(
    text: String,
    settings: CustomThoughtSettings,
    isStreaming: Boolean = false,
): List<CustomThoughtMatch> {
    if (!settings.enabled) return emptyList()
    val tags = settings.rules
        .filter { it.enabled && it.startTag.isNotBlank() && it.endTag.isNotBlank() }
        .map { it.startTag to it.endTag }
    return findThoughtBlocks(text, tags, allowUnclosed = isStreaming, ignoreCase = false, allowEmpty = false)
}

internal fun findThoughtBlocks(
    text: String,
    tags: List<Pair<String, String>>,
    allowUnclosed: Boolean,
    ignoreCase: Boolean,
    allowEmpty: Boolean,
): List<CustomThoughtMatch> {
    if (tags.none { text.contains(it.first, ignoreCase) }) return emptyList()
    val code = THOUGHT_CODE_SPANS.findAll(text).map { it.range }.toList()
    val matches = mutableListOf<CustomThoughtMatch>()
    for ((open, close) in tags) {
        var span = 0
        fun next(tag: String, from: Int): Int {
            var pos = text.indexOf(tag, from, ignoreCase)
            while (pos >= 0) {
                while (span < code.size && code[span].last < pos) span++
                pos = when {
                    span < code.size && pos in code[span] -> text.indexOf(tag, code[span].last + 1, ignoreCase)
                    text.getOrNull(pos - 1) == '\\' -> text.indexOf(tag, pos + 1, ignoreCase)
                    else -> return pos
                }
            }
            return -1
        }
        var offset = 0
        while (offset < text.length) {
            val start = next(open, offset)
            if (start < 0) break
            val contentStart = start + open.length
            val end = next(close, contentStart)
            if (end < 0 && !allowUnclosed) break
            offset = if (end < 0) text.length else end + close.length
            var contentEnd = if (end < 0) text.length else end
            if (end < 0) {
                // 闭合标签可能被拆到下一帧。
                for (size in minOf(close.length - 1, contentEnd - contentStart) downTo 1) {
                    if (text.regionMatches(contentEnd - size, close, 0, size, ignoreCase)) {
                        contentEnd -= size
                        break
                    }
                }
            }
            val content = text.substring(contentStart, contentEnd)
            if (content.isNotBlank() || end < 0 || allowEmpty) {
                matches.add(CustomThoughtMatch(start, offset, content, closed = end >= 0))
            }
        }
    }
    // 共用开标签时，完整匹配优先于流式尾段；重叠区间只消费一次。
    val lastClosedStart = matches.maxOfOrNull { if (it.closed) it.start else -1 } ?: -1
    return buildList {
        var cursor = 0
        for (match in matches.sortedBy { it.start }) {
            if (match.start < cursor) continue
            // 未配对的示例开标签不能遮住随后完整的思考段。
            if (!match.closed && match.start <= lastClosedStart) continue
            add(match)
            cursor = match.endExclusive
        }
    }
}

/** 防止 Markdown 把配置标签当 HTML 吞掉；代码围栏及行内代码保持原样。 */
fun visibleThoughtTags(text: String, settings: CustomThoughtSettings): String {
    val customTags = settings.rules
        .filter { settings.enabled && it.enabled && it.startTag.isNotBlank() && it.endTag.isNotBlank() }
        .flatMap { listOf(it.startTag, it.endTag) }
    val tags = (customTags +
        listOf("<think>", "</think>", "<thinking>", "</thinking>", "<thought>", "</thought>"))
        .filter { it.contains('<') || it.contains('>') }.distinct().sortedByDescending { it.length }
    val tagPattern = Regex("(?<!\\\\)(?:" + tags.joinToString("|") { Regex.escape(it) } + ")")
    fun escape(segment: String): String {
        if (tags.isEmpty()) return segment
        return tagPattern.replace(segment) { it.value.replace("<", "\\<").replace(">", "\\>") }
    }
    return buildString {
        var cursor = 0
        THOUGHT_CODE_SPANS.findAll(text).forEach { match ->
            append(escape(text.substring(cursor, match.range.first)))
            append(match.value)
            cursor = match.range.last + 1
        }
        append(escape(text.substring(cursor)))
    }
}

private val THOUGHT_CODE_SPANS = Regex(
    """(?m)^[ \t]*+(`{3,}|~{3,})[^\n]*\n[\s\S]*?(?:^[ \t]*\1[`~]*[ \t]*$|\z)|(?<!`)(`++)[\s\S]*?\2(?!`)""",
)

package me.rerere.rikkahub.utils

/** 把未配对的 UTF-16 代理字符换成 U+FFFD：SQLite 转 UTF-8 时会把它和下一个字符拼成一个字符，把 `"` 或 `\` 吞掉。 */
fun String.replaceLoneSurrogates(): String {
    var builder: StringBuilder? = null
    var i = 0
    while (i < length) {
        val c = this[i]
        if (c.isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) {
            builder?.append(c)?.append(this[i + 1])
            i += 2
            continue
        }
        if (c.isSurrogate()) {
            if (builder == null) builder = StringBuilder(length).append(this, 0, i)
            builder.append('\uFFFD')
        } else {
            builder?.append(c)
        }
        i++
    }
    return builder?.toString() ?: this
}

/** 拆回被 SQLite 吞掉的 `"` 或 `\`，只在 JSON 解析失败后调用。 */
fun String.splitSqliteMergedSurrogates(): String {
    var builder: StringBuilder? = null
    var i = 0
    while (i < length) {
        val c = this[i]
        if (c.isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) {
            val swallowed = (this[i + 1].code and 0x3FF).toChar()
            if (swallowed == '"' || swallowed == '\\') {
                if (builder == null) builder = StringBuilder(length).append(this, 0, i)
                builder.append('\uFFFD').append(swallowed)
            } else {
                builder?.append(c)?.append(this[i + 1])
            }
            i += 2
            continue
        }
        builder?.append(c)
        i++
    }
    return builder?.toString() ?: this
}

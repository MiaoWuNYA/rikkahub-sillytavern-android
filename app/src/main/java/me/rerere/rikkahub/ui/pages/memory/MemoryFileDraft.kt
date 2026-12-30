package me.rerere.rikkahub.ui.pages.memory

import me.rerere.rikkahub.data.model.MemoryFile

internal fun memoryPathHint(path: String): String = when {
    path.isNotBlank() && !path.trimEnd().endsWith(".md") -> "文件名必须以小写 .md 结尾，例如 /topics/food.md"
    path.isNotEmpty() && MemoryFile.normalizePath(path) == null -> "路径无效，请检查目录、文件名和路径长度，例如 /topics/food.md"
    else -> "路径须以 .md 结尾，用 / 分隔目录，例如 /topics/food.md"
}

// 用输入框原值判断是否需要确认，避免漏掉无效路径、待添加的别名或保存时会被折叠的空白。
internal data class MemoryFileDraft(
    val path: String = "",
    val title: String = "",
    val description: String = "",
    val aliases: List<String> = emptyList(),
    val aliasInput: String = "",
    val body: String = "",
) {
    companion object {
        fun initial(file: MemoryFile?) = if (file == null) MemoryFileDraft() else MemoryFileDraft(
            title = file.title,
            description = file.description,
            aliases = file.aliases,
            body = file.editableBody,
        )
    }
}

internal class MemoryFileSize(content: String, body: String) {
    val bytes = content.encodeToByteArray().size
    val characters = body.codePointCount(0, body.length)
    val overLimit = bytes > MemoryFile.MAX_BYTES

    // 与仓库一致：允许分次缩减已超限的旧文件。
    fun allowsWrite(previousBytes: Int) = !overLimit || bytes <= previousBytes
}

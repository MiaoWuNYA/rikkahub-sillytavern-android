package me.rerere.rikkahub.ui.pages.chat

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.ui.components.message.tools.toolDisplayName
import me.rerere.rikkahub.ui.components.richtext.MixedContentPiece
import me.rerere.rikkahub.ui.components.richtext.TrackWebViewPresence
import me.rerere.rikkahub.ui.components.richtext.decodeEscapedCardHtml
import me.rerere.rikkahub.ui.components.richtext.hasCompleteCardSource
import me.rerere.rikkahub.ui.components.richtext.hasUnclosedRawText
import me.rerere.rikkahub.ui.components.richtext.parseCardDocument
import me.rerere.rikkahub.ui.components.richtext.splitCardSegments
import me.rerere.rikkahub.ui.components.richtext.splitMixedMessagePieces
import me.rerere.rikkahub.ui.components.richtext.trimCardEdges
import me.rerere.rikkahub.utils.computeAIIconByName
import me.rerere.rikkahub.utils.toMessageTimeString
import java.security.MessageDigest
import kotlin.uuid.Uuid
import android.graphics.Color as AndroidColor

internal fun androidx.compose.ui.graphics.Color.toCssHex(): String =
    String.format("#%06X", toArgb() and 0xFFFFFF)

internal class RikkaNativeBridge {
    // 回填结果用；由 AndroidView 工厂注入
    @Volatile var webView: WebView? = null

    @Volatile var pageApi: String = "rikka"

    @Volatile var onSend: ((String) -> Unit)? = null

    @Volatile var onStop: (() -> Unit)? = null

    @Volatile var onRegenerate: (() -> Unit)? = null

    @Volatile var onOpenLink: ((String) -> Unit)? = null

    @Volatile var onSlash: ((String) -> Unit)? = null

    @Volatile var onRequestMenu: ((String) -> Unit)? = null

    @Volatile var onInsertSymbol: ((String) -> Unit)? = null

    @Volatile var onMessageAction: ((String) -> Unit)? = null

    @Volatile var onOpenImage: ((String) -> Unit)? = null

    @Volatile var onClipboard: ((String) -> Unit)? = null

    // 同步读取类请求：返回 null 表示自己没有实现，交给异步分支
    @Volatile var onSyncRequest: ((method: String, payload: String) -> String?)? = null

    // 需要落盘/改状态类请求：处理完自行调用 [resolve]
    @Volatile var onAsyncRequest: ((method: String, requestId: String, payload: String) -> Unit)? = null

    // 页面统一入口：rikkaNative.request(method, reque
    @JavascriptInterface
    fun request(method: String, requestId: String, payload: String) {
        val sync = onSyncRequest?.invoke(method, payload)
        if (sync != null) {
            resolve(requestId, sync)
        } else if (onAsyncRequest != null) {
            onAsyncRequest?.invoke(method, requestId, payload)
        } else {
            resolve(requestId, "null")
        }
    }

    // 同步读取入口：JS 直接拿返回值（用于酒馆助手里本身是同步的设计，如 getWorldbookNames）
    @JavascriptInterface
    fun syncCall(method: String, payload: String): String =
        onSyncRequest?.invoke(method, payload) ?: "null"

    // 把结果回填给页面的 Promise（转义后包成 JS 字符串字面量）
    fun resolve(requestId: String, result: String) {
        if (requestId.isBlank()) return
        val escaped = result
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
            .replace("\r", "")
        val view = webView ?: return
        val api = pageApi
        view.post {
            view.evaluateJavascript("window.$api.resolve('$requestId', '$escaped');", null)
        }
    }

    @JavascriptInterface
    fun send(text: String) {
        if (text.isNotBlank()) onSend?.invoke(text)
    }

    @JavascriptInterface
    fun stop() {
        onStop?.invoke()
    }

    @JavascriptInterface
    fun regenerate() {
        onRegenerate?.invoke()
    }

    @JavascriptInterface
    fun openLink(url: String) {
        if (url.isNotBlank()) onOpenLink?.invoke(url)
    }

    // 消息里的图片：交给原生全屏预览器，页面自己不做放大
    @JavascriptInterface
    fun openImage(url: String) {
        if (url.isNotBlank()) onOpenImage?.invoke(url)
    }

    // WebView 工具条点击：请求原生打开对应菜单
    @JavascriptInterface
    fun requestMenu(name: String) {
        if (name.isNotBlank()) onRequestMenu?.invoke(name)
    }

    // WebView 符号按钮：把符号插进原生输入框
    @JavascriptInterface
    fun insertSymbol(text: String) {
        onInsertSymbol?.invoke(text)
    }

    // 卡片写剪贴板：Android WebView 的 navigator.clipb
    @JavascriptInterface
    fun clipboard(text: String) {
        onClipboard?.invoke(text)
    }

    // 卡片里的 triggerSlash：/send 之类的斜杠命令回传原生处理
    @JavascriptInterface
    fun slash(command: String) {
        if (command.isNotBlank()) onSlash?.invoke(command)
    }

    @JavascriptInterface
    fun ready() = Unit
}

// 页面不引资源表，原生侧把需要比较/显示的字面量一起下发
internal data class WebLabels(
    val translating: String = "",
    val translation: String = "",
)

// 索引所有分支；重复 ID 沿用原先 nodes.find 的首个匹配。
internal fun indexWebMessageNodes(nodes: List<MessageNode>): Map<Uuid, MessageNode> = buildMap {
    for (node in nodes) {
        for (message in node.messages) getOrPut(message.id) { node }
    }
}

internal fun buildState(
    messages: List<UIMessage>,
    assistant: Assistant,
    settings: Settings,
    macroJson: String,
    themeJson: String,
    placeholder: String,
    cardStyle: String,
    nodes: List<MessageNode> = emptyList(),
    nodeOf: Map<Uuid, MessageNode> = indexWebMessageNodes(nodes),
    iconText: (String) -> String? = { null },
    labels: WebLabels = WebLabels(),
    // 生成中与否由原生权威下发：页面据此开关流式指示，不再靠消息内容自己猜
    generating: Boolean = false,
): JsonObject = buildJsonObject {
    put(
        "messages",
        buildJsonArray {
            messages.forEach { message ->
                val node = nodeOf[message.id]
                add(
                    buildMessage(
                        message = message,
                        assistant = assistant,
                        settings = settings,
                        swipeCount = node?.messages?.size ?: 1,
                        swipeIndex = node?.selectIndex ?: 0,
                        nodeId = node?.id?.toString().orEmpty(),
                        favorited = node?.isFavorite ?: false,
                        iconText = iconText,
                        labels = labels,
                    ),
                )
            }
        },
    )
    put("placeholder", placeholder)
    put("generating", JsonPrimitive(generating))
    put(
        "labels",
        buildJsonObject {
            put("translating", labels.translating)
            put("translation", labels.translation)
        },
    )
    // 角色卡自带的 <style> 作为卡片主题下发：这类卡片（如 <mainbody
    put("cardStyle", cardStyle)
    put("macros", kotlinx.serialization.json.Json.parseToJsonElement(macroJson))
    put("theme", kotlinx.serialization.json.Json.parseToJsonElement(themeJson))
}

// 单条消息：按段落切成文本块与前端卡块，页面据此决定气泡还是 iframe
private val MESSAGE_STYLE_BLOCK = Regex("<style\\b[^>]*>([\\s\\S]*?)</style\\s*>", RegexOption.IGNORE_CASE)

internal fun buildMessage(
    message: UIMessage,
    assistant: Assistant,
    settings: Settings,
    swipeCount: Int = 1,
    swipeIndex: Int = 0,
    nodeId: String = "",
    favorited: Boolean = false,
    iconText: (String) -> String? = { null },
    labels: WebLabels = WebLabels(),
): JsonObject {
    val isUser = message.role == MessageRole.USER
    val textParts = message.parts.filterIsInstance<UIMessagePart.Text>()
    val reasoningParts = message.parts.filterIsInstance<UIMessagePart.Reasoning>()
    val reasoning = reasoningParts.joinToString("\n") { it.reasoning }
    // 对齐原生 ChatMessageReasoningStep 的「思考了 X 秒」：未结束用当前时刻估算
    val reasoningSeconds = reasoningParts.sumOf {
        ((it.finishedAt ?: kotlin.time.Clock.System.now()) - it.createdAt).inWholeMilliseconds
    } / 1000.0
    val tools = message.parts.filterIsInstance<UIMessagePart.Tool>()
    // 附件类 part 也要进页面：图片、音视频、文档
    val attachments = message.parts.filter {
        it is UIMessagePart.Image || it is UIMessagePart.Video ||
            it is UIMessagePart.Audio || it is UIMessagePart.Document
    }

    val messageStyle = MESSAGE_STYLE_BLOCK.findAll(textParts.joinToString("\n") { it.text })
        .map { it.groupValues[1].trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString("\n")

    val blocks = buildJsonArray {
        tools.forEach { tool ->
            add(
                buildJsonObject {
                    put("type", "tool")
                    // 页面不引资源表：中文名与参数、结果都由原生给全，页面只管画
                    put("text", toolDisplayName(tool.toolName))
                    put("name", tool.toolName)
                    put("running", !tool.isExecuted)
                    val input = tool.input.trim()
                    if (input.isNotEmpty()) put("input", input.take(4000))
                    val output = tool.output.filterIsInstance<UIMessagePart.Text>()
                        .joinToString("\n") { it.text }
                    if (output.isNotBlank()) put("output", output.take(8000))
                }
            )
        }

        attachments.forEach { part ->
            when (part) {
                is UIMessagePart.Image -> add(
                    buildJsonObject {
                        put("type", "image")
                        put("url", part.url.toWebImageUrl())
                    },
                )

                is UIMessagePart.Video -> add(
                    buildJsonObject {
                        put("type", "video")
                        put("url", part.url.toWebImageUrl())
                    },
                )

                is UIMessagePart.Audio -> add(
                    buildJsonObject {
                        put("type", "audio")
                        put("url", part.url.toWebImageUrl())
                    },
                )

                is UIMessagePart.Document -> add(
                    buildJsonObject {
                        put("type", "document")
                        put("name", part.fileName)
                        put("url", part.url.toWebImageUrl())
                    },
                )

                else -> Unit
            }
        }
        textParts.forEach { part -> addAll(webCardBlocks(part.text, messageStyle)) }
    }

    val model = message.modelSnapshot
    val useAssistantAvatar =
        !isUser && (settings.displaySetting.useAssistantAvatar || assistant.useAssistantAvatar)
    val name = message.name?.takeIf { it.isNotBlank() } ?: when {
        isUser -> settings.personas.find { it.id == settings.activePersonaId }?.name?.takeIf { it.isNotBlank() }
            ?: settings.displaySetting.userNickname.ifBlank { "You" }
        useAssistantAvatar || model == null -> assistant.name.ifBlank { "Assistant" }
        else -> model.displayName
    }
    val avatar = when {
        isUser -> avatarOf(settings.displaySetting.userAvatar, name)
        useAssistantAvatar -> avatarOf(assistant.avatar, name)
        model != null -> modelAvatarOf(model.modelId, iconText)
        else -> buildJsonObject { put("kind", "none") }
    }

    return buildJsonObject {
        // 备选回复（swipe）：页面据此显示切换入口
        put("swipeCount", JsonPrimitive(swipeCount))
        put("swipeIndex", JsonPrimitive(swipeIndex))
        put("nodeId", JsonPrimitive(nodeId))
        put("id", message.id.toString())
        put("role", if (isUser) "user" else "assistant")
        put("name", name)
        put("avatar", avatar)
        put("time", message.createdAt.toJavaLocalDateTime().toMessageTimeString())
        if (reasoning.isNotBlank()) put("reasoning", reasoning)
        if (reasoning.isNotBlank()) put("reasoningSeconds", reasoningSeconds)
        put("blocks", blocks)
        put("text", textParts.joinToString("\n") { it.text })
        // 消息操作排与元信息行需要的附带数据
        put("favorited", JsonPrimitive(favorited))
        message.modelSnapshot?.displayName?.takeIf { it.isNotBlank() }?.let { put("model", JsonPrimitive(it)) }
        message.translation?.takeIf { it.isNotBlank() }?.let {
            put("translation", JsonPrimitive(it))
            put("translating", JsonPrimitive(labels.translating.isNotBlank() && it == labels.translating))
        }
        message.usage?.let { usage ->
            put(
                "usage",
                buildJsonObject {
                    put("prompt", JsonPrimitive(usage.promptTokens))
                    put("completion", JsonPrimitive(usage.completionTokens))
                    put("cached", JsonPrimitive(usage.cachedTokens))
                    put("total", JsonPrimitive(usage.totalTokens))
                },
            )
        }
        // 技术统计行（tok/s、耗时）要按真实时刻算，页面拿到的是毫秒时间戳
        put("createdAt", JsonPrimitive(message.createdAt.toEpochMillis()))
        message.finishedAt?.let { put("finishedAt", JsonPrimitive(it.toEpochMillis())) }
        // 页面用它判断内容是否真的变了，避免每次重组都重建 iframe
        put("signature", (message.parts.toString() + reasoning).hashCode().toString())
    }
}

// 静态宏上下文：与酒馆同名宏对齐，够前端卡直接引用
internal fun buildMacros(
    messages: List<UIMessage>,
    assistant: Assistant,
    settings: Settings,
    modelName: String,
): JsonObject {
    val persona = settings.personas.find { it.id == settings.activePersonaId }
    val lastMessage = messages.lastOrNull { it.role == MessageRole.ASSISTANT }
        ?.parts?.filterIsInstance<UIMessagePart.Text>()?.joinToString("\n") { it.text }
        .orEmpty()
    // 角色卡字段优先取结构化的酒馆数据，缺失时退回系统提示词，宏名与酒馆保持一致
    val card = assistant.tavernData
    return buildJsonObject {
        put("char", assistant.name)
        put("user", persona?.name?.takeIf { it.isNotBlank() } ?: settings.displaySetting.userNickname.ifBlank { "You" })
        put("persona", persona?.description.orEmpty())
        put("description", card?.description?.takeIf { it.isNotBlank() } ?: assistant.systemPrompt)
        put("personality", card?.personality.orEmpty())
        put("scenario", card?.scenario.orEmpty())
        put("mesExamples", card?.mesExample.orEmpty())
        put("charPrompt", card?.systemPrompt.orEmpty())
        put("model", modelName)
        put("lastMessage", lastMessage)
    }
}

private fun avatarOf(avatar: Avatar, name: String): JsonObject = buildJsonObject {
    when (avatar) {
        is Avatar.Image -> {
            put("kind", "image")
            put("value", avatar.url)
        }

        is Avatar.Emoji -> {
            put("kind", "emoji")
            put("value", avatar.content)
        }

        Avatar.Dummy -> {
            // 原生 ProceduralAvatar：SHA-1(名字) 定色相的线性渐变
            put("kind", "dummy")
            val hue = MessageDigest.getInstance("SHA-1").digest(name.toByteArray())
                .sumOf { it.toInt() and 0xFF } % 360
            put("from", hslHex(hue.toFloat(), .65f, .55f))
            put("to", hslHex((hue + 120) % 360f, .65f, .55f))
        }
    }
}

private fun modelAvatarOf(modelId: String, iconText: (String) -> String?): JsonObject {
    val path = computeAIIconByName(modelId)
    val svg = path?.let(iconText)
    // 单色图标靠 currentColor 跟随主题，彩色图标自带 fill 不受影响
    return if (svg == null) {
        buildJsonObject {
            put("kind", "initials")
            put("value", modelId)
        }
    } else {
        buildJsonObject {
            put("kind", "svg")
            put("value", svg)
        }
    }
}

private fun hslHex(h: Float, s: Float, l: Float): String {
    val c = (1f - kotlin.math.abs(2f * l - 1f)) * s
    val hp = h / 60f
    val x = c * (1f - kotlin.math.abs(hp % 2f - 1f))
    val (r, g, b) = when {
        hp < 1f -> Triple(c, x, 0f)
        hp < 2f -> Triple(x, c, 0f)
        hp < 3f -> Triple(0f, c, x)
        hp < 4f -> Triple(0f, x, c)
        hp < 5f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val m = l - c / 2f
    return String.format(
        "#%02X%02X%02X",
        ((r + m) * 255).toInt().coerceIn(0, 255),
        ((g + m) * 255).toInt().coerceIn(0, 255),
        ((b + m) * 255).toInt().coerceIn(0, 255),
    )
}

// 抽角色卡自带的样式块：前端卡的排版与配色通常写在这里。
//
// 备选开场白自身不带 <style>（实测：整张卡只有 first_mes 里有 style），它们的外观
// 完全依赖这份助手级 CSS，所以这里必须抽全——每个来源里所有 style 块都要，重复的
// 只留一份，且不做长度截断（旧实现 take(20_000) 正好把一张 20200 字符的卡削掉尾巴）。
internal fun extractCardStyle(assistant: Assistant): String {
    val sources = buildList {
        add(assistant.systemPrompt)
        assistant.presetMessages.forEach { message ->
            message.parts.filterIsInstance<UIMessagePart.Text>().forEach { add(it.text) }
        }
        // 开场白是自定义标签（<phone>/<wechat>/<人名>）样式的真正来源
        assistant.tavernData?.firstMessage?.let { add(it) }
        assistant.tavernData?.alternateGreetings?.forEach { add(it) }
        assistant.tavernData?.mesExample?.let { add(it) }
        assistant.tavernData?.systemPrompt?.let { add(it) }
        assistant.tavernData?.description?.let { add(it) }
        assistant.tavernData?.scenario?.let { add(it) }
    }
    val styleRegex = Regex("<style\\b[^>]*>([\\s\\S]*?)</style\\s*>", RegexOption.IGNORE_CASE)
    return sources
        .flatMap { source -> styleRegex.findAll(source).map { it.groupValues[1].trim() } }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString("\n")
}

private fun webCardSegments(source: String): List<Pair<Boolean, String>> {
    // 围栏由混排解析器按原始边界处理，避免把代码示例或未闭合围栏里的脚本单独提取出来。
    if ("```" !in source && "~~~" !in source) {
        if (!hasCompleteCardSource(source)) return listOf(false to source)
        // 保留裸卡原有的样式、正文和脚本组合。同名嵌套标签可能让旧切分提前结束。
        val segments = splitCardSegments(source)
        if (segments.all { (card, html) -> !card || html == source || hasCompleteCardSource(html) }) {
            return segments
        }
    }
    return splitMixedMessagePieces(source).map { piece ->
        when (piece) {
            is MixedContentPiece.MarkdownBody -> false to piece.text
            is MixedContentPiece.HtmlPanel -> true to piece.html
        }
    }
}

internal fun webCardBlocks(text: String, messageStyle: String = ""): JsonArray = buildJsonArray {
    var cardIndex = 0
    val source = decodeEscapedCardHtml(text).trimCardEdges()
    for ((isCard, segment) in webCardSegments(source)) {
        if (segment.isBlank()) continue
        val document = if (isCard) parseCardDocument(segment) else null
        // 拆文档时脚本字符串中的 </body> 也可能导致输出被截断，检查实际下发的片段。
        if (document == null ||
            (document.bodyHtml != segment && hasUnclosedRawText(document.bodyHtml)) ||
            (document.headHtml.isNotBlank() && hasUnclosedRawText(document.headHtml))
        ) {
            add(buildJsonObject {
                put("type", "text")
                put("text", segment)
            })
            continue
        }
        if (document.bodyHtml.isBlank()) continue
        add(buildJsonObject {
            put("type", "card")
            put("index", cardIndex++)
            put("html", document.bodyHtml)
            if (document.headHtml.isNotBlank()) put("head", document.headHtml)
            val own = document.styleCss.ifBlank { messageStyle }
            if (own.isNotBlank()) put("style", own)
        })
    }
}

// 页面算 tok/s 与耗时用的是毫秒时间戳，时区取本机，与原生 Duration 计算一致
private fun kotlinx.datetime.LocalDateTime.toEpochMillis(): Long =
    toJavaLocalDateTime().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

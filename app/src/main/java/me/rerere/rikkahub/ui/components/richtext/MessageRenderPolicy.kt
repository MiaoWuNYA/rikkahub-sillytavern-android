package me.rerere.rikkahub.ui.components.richtext

import androidx.compose.runtime.compositionLocalOf
import me.rerere.rikkahub.data.model.FrontendCardMode

// 工具详情、思考链和译文与正文共享消息级状态，不能根据单步完成时间提前挂载面板。
internal data class MessageRenderPolicy(
    val isStreaming: Boolean = false,
    val renderCards: Boolean = true,
) {
    val allowWebView: Boolean get() = renderCards && !isStreaming

    fun splitCards(source: String): List<MixedContentPiece> =
        if (allowWebView) splitMixedMessagePieces(source) else emptyList()

    fun allowCodePreview(source: String): Boolean = allowWebView && scanCardFences(source) != null

    companion object {
        fun forMessage(loading: Boolean, renderCards: Boolean, mode: FrontendCardMode?) =
            MessageRenderPolicy(loading, renderCards && mode != FrontendCardMode.NATIVE)
    }
}

internal val LocalMessageRenderPolicy = compositionLocalOf { MessageRenderPolicy() }

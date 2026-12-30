package me.rerere.ai.ui

import me.rerere.ai.provider.TextGenerationResult
import java.io.EOFException

enum class FinishWarning { OUTPUT_LIMIT, CONTEXT_LIMIT, FILTERED, INCOMPLETE }

/** Only surface known abnormal outcomes. Provider-specific success and tool statuses stay silent. */
fun String?.finishWarning(): FinishWarning? {
    val reason = this?.trim()?.lowercase() ?: return null
    // Some providers append details after a colon, including on failures other than incomplete.
    return when (reason.removePrefix("incomplete:").substringBefore(':').trim()) {
        "length", "max_tokens", "max_output_tokens", "max_completion_tokens" -> FinishWarning.OUTPUT_LIMIT
        "model_context_window_exceeded", "context_length_exceeded" -> FinishWarning.CONTEXT_LIMIT
        "safety", "content_filter", "recitation", "blocklist", "prohibited_content", "spii", "refusal",
        "image_safety", "image_prohibited_content", "image_recitation", "blocked" -> FinishWarning.FILTERED
        "failed", "error", "truncated", "cancelled", "canceled", "malformed_function_call", "unexpected_tool_call",
        "too_many_tool_calls", "missing_thought_signature", "no_image", "image_other", "language", "other",
        "in_progress", "queued", "expired", "pause_turn", "finish_reason_unspecified" -> FinishWarning.INCOMPLETE
        else -> if (reason.substringBefore(':').trim() == "incomplete") FinishWarning.INCOMPLETE else null
    }
}

// A trailing success or empty terminator must not erase an interruption in the same response.
internal fun String?.withFinishReason(next: String?): String? = when {
    this.finishWarning() != null -> this
    next.isNullOrBlank() -> this
    else -> next
}

val TextGenerationResult.effectiveFinishReason: String?
    get() = message.finishReason.withFinishReason(finishReason)

/** Only unexecuted calls from this step need a complete response. Approval does not imply completion. */
fun UIMessage.checkToolCompletion(
    from: Int = 0,
    reason: String? = finishReason,
    openTools: Set<String> = emptySet(),
) {
    val pending = parts.asSequence().drop(from).filterIsInstance<UIMessagePart.Tool>().filterNot { it.isExecuted }
    if (pending.none()) return
    if (reason?.trim().equals("incomplete:tool_stream_eof", ignoreCase = true) ||
        (reason.isNullOrBlank() && pending.any { it.toolCallId in openTools })
    ) {
        throw EOFException("Stream ended before tool call completed")
    }
    check(reason.finishWarning() == null) { "Tool call interrupted: $reason" }
}

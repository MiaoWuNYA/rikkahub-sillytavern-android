package me.rerere.rikkahub.service

import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.web.ConflictException
import kotlin.uuid.Uuid

/** An index is meaningful only in the version of the node that the client saw. */
internal fun requireExpectedBranch(messages: List<UIMessage>?, index: Int, expectedMessageId: Uuid) {
    if (messages?.getOrNull(index)?.id != expectedMessageId) {
        throw ConflictException("Message branch changed; refresh the conversation and try again")
    }
}

package me.rerere.asr

/** One listening period. Only providers without endpoint events use local silence detection. */
class ASRAutoSendDetector {
    private var lastText = ""
    private var stableSince = 0L
    private var quietSince: Long? = null

    fun sample(state: ASRState, pendingText: String, nowMs: Long): Boolean {
        if (state.status != ASRStatus.Listening || state.transcriptStatus != TranscriptStatus.Local) {
            reset()
            return state.status == ASRStatus.Listening &&
                state.transcriptStatus == TranscriptStatus.Final && pendingText.isNotBlank()
        }

        if (pendingText != lastText) {
            lastText = pendingText
            stableSince = nowMs
        }
        val recent = state.amplitudes.takeLast(3)
        if (recent.isEmpty() || !recent.all { it <= 0.05f }) {
            quietSince = null
            return false
        }
        val quietStart = quietSince ?: nowMs.also { quietSince = it }
        return pendingText.trim().length >= 2 && nowMs - stableSince >= 800 && nowMs - quietStart >= 2_000
    }

    fun reset() {
        lastText = ""
        quietSince = null
    }
}

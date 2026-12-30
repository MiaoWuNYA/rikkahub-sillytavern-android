package me.rerere.asr.providers

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import me.rerere.asr.ASRState
import me.rerere.asr.TranscriptStatus

/** Owned by one WebSocket listener. Item completions can arrive out of speech order. */
internal class RealtimeTranscript(
    private val state: MutableStateFlow<ASRState>,
    private val onChange: (String) -> Unit,
) {
    private class Item(var text: String = "", var speaking: Boolean = false, var completed: Boolean = false)

    private val ordered = mutableListOf<Item>()
    private val byId = mutableMapOf<String, Item>()

    // Some compatible servers omit item_id and reuse the default key for every utterance.
    private fun item(id: String, newUtterance: Boolean = false): Item {
        val key = id.ifBlank { "default" }
        val previous = byId[key]
        if (newUtterance && key == "default" && previous?.completed == true && !previous.speaking) {
            byId.remove(key)
        }
        return byId.getOrPut(key) { Item().also(ordered::add) }
    }

    fun started(id: String) {
        item(id, newUtterance = true).speaking = true
        state.update { it.copy(voiceTurn = it.voiceTurn.started(id), transcriptStatus = TranscriptStatus.Pending) }
    }

    fun stopped(id: String) {
        item(id).speaking = false
        state.update { it.copy(voiceTurn = it.voiceTurn.stopped(id), transcriptStatus = status()) }
    }

    fun committed(id: String) {
        item(id, newUtterance = true)
        state.update { it.copy(transcriptStatus = status()) }
    }

    fun preview(id: String, text: String, append: Boolean) {
        val current = item(id, newUtterance = true)
        if (current.completed) return
        current.text = if (append) current.text + text else text
        publish()
    }

    fun completed(id: String, text: String) {
        val current = item(id, newUtterance = true)
        current.text = text
        current.completed = true
        publish(id, text)
    }

    fun failed(id: String) {
        byId.remove(id.ifBlank { "default" })?.let { ordered.remove(it) }
        publish()
    }

    private fun status() = if (ordered.all { it.completed && !it.speaking }) {
        TranscriptStatus.Final
    } else {
        TranscriptStatus.Pending
    }

    private fun publish(completedId: String? = null, text: String = "") {
        val transcript = ordered.asSequence().map { it.text }.filter { it.isNotBlank() }.joinToString(" ")
        // Never expose a final marker with the previous preview, even for a single StateFlow emission.
        state.update {
            it.copy(
                transcript = transcript,
                transcriptStatus = status(),
                voiceTurn = if (completedId == null) it.voiceTurn else it.voiceTurn.completed(completedId, text),
                errorMessage = null,
            )
        }
        onChange(transcript)
    }
}

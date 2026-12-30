package me.rerere.tts.controller

import kotlinx.coroutines.Deferred
import me.rerere.tts.model.TTSResponse
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Only queued lookahead and the item currently being awaited may own synthesis jobs. */
internal class SynthesisWindow(private val prefetchCount: Int = 2) {
    private val jobs = ConcurrentHashMap<UUID, Deferred<TTSResponse>>()
    val size: Int get() = jobs.size

    suspend fun take(
        current: TtsChunk,
        remaining: Iterable<TtsChunk>,
        start: (TtsChunk) -> Deferred<TTSResponse>,
    ): TTSResponse {
        val job = jobs.computeIfAbsent(current.id) { start(current) }
        try {
            remaining.asSequence().take(prefetchCount).forEach { chunk ->
                jobs.computeIfAbsent(chunk.id) { start(chunk) }
            }
            return job.await()
        } finally {
            // A completed Deferred retains the entire audio buffer. Playback now owns it.
            if (jobs.remove(current.id, job)) job.cancel()
        }
    }

    fun skip(chunk: TtsChunk) {
        jobs.remove(chunk.id)?.cancel()
    }

    fun clear() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
    }
}

package me.rerere.asr.providers

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.asr.ASRController
import me.rerere.asr.ASRProviderSetting
import me.rerere.asr.ASRState
import me.rerere.asr.ASRStatus
import me.rerere.asr.TranscriptStatus
import me.rerere.asr.appendAmplitude
import me.rerere.asr.calculateRmsAmplitude
import okhttp3.Call
import okio.Buffer
import okio.ByteString

internal fun interface WhisperCapture {
    suspend fun record(listening: () -> Boolean, onAmplitude: (Float) -> Unit): ByteString
}

/** One dictation, one HTTP request. All lifecycle methods and transcript callbacks run on main. */
class OpenAIWhisperASRController internal constructor(
    private val client: Call.Factory,
    private val provider: ASRProviderSetting.OpenAIWhisper,
    private val capture: WhisperCapture,
    dispatcher: CoroutineDispatcher,
    private val onCaptureFinished: () -> Unit,
) : ASRController {
    constructor(
        context: Context,
        client: Call.Factory,
        provider: ASRProviderSetting.OpenAIWhisper,
        onCaptureFinished: () -> Unit = {},
    ) : this(
        client, provider, WhisperCapture { listening, amplitude -> recordPcm(context, listening, amplitude) },
        Dispatchers.Main.immediate, onCaptureFinished,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val current = MutableStateFlow(ASRState(isAvailable = true))
    override val state = current.asStateFlow()
    private var session: Job? = null

    override fun start(onTranscriptChange: (String) -> Unit) {
        if (!scope.isActive || current.value.isRecording) return
        val previous = session
        current.value = ASRState(status = ASRStatus.Listening, isAvailable = true)
        // Enter the release barrier before returning. A queued retry can otherwise be
        // cancelled before its body runs, breaking the chain back to the live recorder.
        session = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (previous != null) withContext(NonCancellable) { previous.cancelAndJoin() }
                ensureActive()
                val api: WhisperTranscription
                val pcm: ByteString
                try {
                    api = WhisperTranscription(provider)
                    pcm = withContext(Dispatchers.IO) {
                        capture.record({ isActive && current.value.status == ASRStatus.Listening }) { level ->
                            current.update { if (isActive) it.copy(amplitudes = it.amplitudes.appendAmplitude(level)) else it }
                        }
                    }
                } finally {
                    if (isActive) onCaptureFinished()
                }
                ensureActive()
                check(pcm.size > 0) { "No audio recorded" }
                current.update { it.copy(status = ASRStatus.Stopping, transcriptStatus = TranscriptStatus.Pending) }
                val text = withContext(Dispatchers.IO) { api.transcribe(client, pcm) }
                ensureActive()
                current.value = ASRState(isAvailable = true, transcript = text, transcriptStatus = TranscriptStatus.Final)
                onTranscriptChange(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                current.value = ASRState(
                    status = ASRStatus.Error,
                    isAvailable = true,
                    errorMessage = e.message ?: "Whisper transcription failed",
                )
            }
        }
    }

    override fun stop() {
        // Let the capture coroutine finish its last read and release the microphone before upload.
        current.update { if (it.status == ASRStatus.Listening) it.copy(status = ASRStatus.Stopping) else it }
    }

    fun cancel() {
        session?.cancel()
        current.value = ASRState(isAvailable = true)
    }

    override fun dispose() {
        scope.cancel()
        cancel()
    }
}

private suspend fun recordPcm(context: Context, listening: () -> Boolean, onAmplitude: (Float) -> Unit): ByteString {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        error("Microphone permission is required")
    }
    if (!listening()) return ByteString.EMPTY
    val channel = AudioFormat.CHANNEL_IN_MONO
    val encoding = AudioFormat.ENCODING_PCM_16BIT
    val minimum = AudioRecord.getMinBufferSize(WHISPER_SAMPLE_RATE, channel, encoding)
    check(minimum > 0) { "Microphone does not support 16 kHz PCM" }
    val chunk = ByteArray(WHISPER_SAMPLE_RATE * 2 / 10) // 100 ms reads bound stop latency.
    val recorder = AudioRecord(
        MediaRecorder.AudioSource.VOICE_RECOGNITION, WHISPER_SAMPLE_RATE, channel, encoding,
        maxOf(minimum, chunk.size) * 2,
    )
    try {
        check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Microphone initialization failed" }
        currentCoroutineContext().ensureActive()
        recorder.startRecording()
        check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone failed to start" }
        val pcm = Buffer()
        while (listening() && pcm.size < WHISPER_MAX_PCM_BYTES) {
            val read = recorder.read(chunk, 0, minOf(chunk.size, WHISPER_MAX_PCM_BYTES - pcm.size.toInt()))
            if (read == 0) continue
            check(read > 0) { "Microphone read failed ($read)" }
            pcm.write(chunk, 0, read)
            onAmplitude(calculateRmsAmplitude(chunk, read))
        }
        return pcm.snapshot()
    } finally {
        runCatching { recorder.stop() }
        recorder.release()
    }
}

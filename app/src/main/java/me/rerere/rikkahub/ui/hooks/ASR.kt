package me.rerere.rikkahub.ui.hooks

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import me.rerere.asr.ASRController
import me.rerere.asr.ASRProviderSetting
import me.rerere.asr.ASRState
import me.rerere.asr.providers.DashScopeASRController
import me.rerere.asr.providers.MiMoASRController
import me.rerere.asr.providers.OpenAIRealtimeASRController
import me.rerere.asr.providers.OpenAIWhisperASRController
import me.rerere.asr.providers.StepASRController
import me.rerere.asr.providers.VolcengineASRController
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getSelectedASRProvider
import okhttp3.OkHttpClient
import org.koin.compose.koinInject

@Composable
fun rememberCustomAsrState(): CustomAsrState {
    val context = LocalContext.current
    val settingsStore = koinInject<SettingsStore>()
    val httpClient = koinInject<OkHttpClient>()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()

    // Change the CompositionLocal value with its StateFlow, including when switching from no provider.
    val provider = settings.getSelectedASRProvider()
    val asrState = remember(context, httpClient, provider) {
        CustomAsrStateImpl(context.applicationContext, httpClient, provider)
    }

    DisposableEffect(asrState) {
        onDispose {
            asrState.cleanup()
        }
    }

    return asrState
}

interface CustomAsrState {
    val state: StateFlow<ASRState>
    val isBatchDictation: Boolean get() = false
    fun start(onTranscriptChange: (String) -> Unit)
    fun stop()
    fun cancelDictation() {}
    fun cleanup()
}

/**
 * 非 Compose 环境的前台服务用工厂：按当前设置构建 ASR 状态并应用所选 provider。
 */
fun createCustomAsrState(
    context: Context,
    httpClient: OkHttpClient,
    settingsStore: SettingsStore,
): CustomAsrState {
    val provider = settingsStore.settingsFlow.value.getSelectedASRProvider()
    check(provider?.supportsVoiceCalls != false) { context.getString(R.string.whisper_call_unsupported) }
    return CustomAsrStateImpl(context.applicationContext, httpClient, provider)
}

private class CustomAsrStateImpl(
    private val context: Context,
    private val httpClient: OkHttpClient,
    provider: ASRProviderSetting?,
) : CustomAsrState {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setAcceptsDelayedFocusGain(false)
        .build()

    private val controller = provider?.let { createController(it) }
    override val state: StateFlow<ASRState> = controller?.state ?: MutableStateFlow(ASRState())
    override val isBatchDictation = controller is OpenAIWhisperASRController

    override fun start(onTranscriptChange: (String) -> Unit) {
        val result = audioManager.requestAudioFocus(audioFocusRequest)
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            controller?.start(onTranscriptChange)
        }
    }

    override fun stop() {
        controller?.stop()
        if (!isBatchDictation) audioManager.abandonAudioFocusRequest(audioFocusRequest)
    }

    override fun cancelDictation() {
        if (controller !is OpenAIWhisperASRController) return
        controller.cancel()
        audioManager.abandonAudioFocusRequest(audioFocusRequest)
    }

    override fun cleanup() {
        controller?.dispose()
        audioManager.abandonAudioFocusRequest(audioFocusRequest)
    }

    private fun createController(provider: ASRProviderSetting): ASRController? {
        return when (provider) {
            is ASRProviderSetting.OpenAIWhisper -> OpenAIWhisperASRController(context, httpClient, provider) {
                audioManager.abandonAudioFocusRequest(audioFocusRequest)
            }

            is ASRProviderSetting.OpenAIRealtime -> {
                if (provider.apiKey.isBlank()) return null
                OpenAIRealtimeASRController(context, httpClient, provider)
            }

            is ASRProviderSetting.DashScope -> {
                if (provider.apiKey.isBlank()) return null
                DashScopeASRController(context, httpClient, provider)
            }

            is ASRProviderSetting.Volcengine -> {
                if (provider.apiKey.isBlank()) return null
                VolcengineASRController(context, httpClient, provider)
            }

            is ASRProviderSetting.MiMo -> {
                if (provider.apiKey.isBlank()) return null
                MiMoASRController(context, httpClient, provider)
            }

            is ASRProviderSetting.Step -> {
                if (provider.apiKey.isBlank()) return null
                StepASRController(context, httpClient, provider)
            }
        }
    }
}

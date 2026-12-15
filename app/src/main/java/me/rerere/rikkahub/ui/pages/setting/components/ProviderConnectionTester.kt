package me.rerere.rikkahub.ui.pages.setting.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderQuota
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import kotlin.math.roundToInt
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.common.novelai.NovelAIProtocol
import me.rerere.rikkahub.R
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.ui.components.ai.ModelSelector
import me.rerere.rikkahub.ui.theme.extendColors
import me.rerere.rikkahub.utils.UiState
import org.koin.compose.koinInject

// 只有 dialog 本身，开关由调用方持有：入口按钮所在的悬浮工具栏会在键盘弹出时移出 composition，
// 如果 dialog 挂在按钮下面，点模型搜索框弹出键盘就会把 dialog 连同 sheet 一起销毁
@Composable
fun ProviderConnectionTestDialog(
    internalProvider: ProviderSetting,
    onDismissRequest: () -> Unit,
) {
    val providerManager = koinInject<ProviderManager>()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val hasChatModel = remember(internalProvider) {
        internalProvider.models.any { it.type == ModelType.CHAT }
    }
    var model by remember(internalProvider) {
        mutableStateOf(internalProvider.models.firstOrNull { it.type == ModelType.CHAT })
    }
    var nonStreamingState: UiState<String> by remember { mutableStateOf(UiState.Idle) }
    var streamingState: UiState<String> by remember { mutableStateOf(UiState.Idle) }
    var toolsState: UiState<String> by remember { mutableStateOf(UiState.Idle) }
    var streamingText by remember { mutableStateOf("") }
    var quotaState: UiState<String> by remember { mutableStateOf(UiState.Idle) }
    var imageModelsState: UiState<String> by remember { mutableStateOf(UiState.Idle) }

    fun resetStates() {
        nonStreamingState = UiState.Idle
        streamingState = UiState.Idle
        toolsState = UiState.Idle
        streamingText = ""
        quotaState = UiState.Idle
        imageModelsState = UiState.Idle
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(stringResource(R.string.setting_provider_page_test_connection))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (hasChatModel) {
                    ModelSelector(
                        modelId = model?.id,
                        providers = listOf(internalProvider),
                        type = ModelType.CHAT,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        model = it
                    }

                    TestResultItem(
                        label = stringResource(R.string.setting_provider_page_test_non_streaming),
                        state = nonStreamingState,
                        resultText = (nonStreamingState as? UiState.Success)?.data ?: ""
                    )

                    TestResultItem(
                        label = stringResource(R.string.setting_provider_page_test_streaming),
                        state = streamingState,
                        resultText = streamingText
                    )

                    TestResultItem(
                        label = stringResource(R.string.setting_provider_page_test_tool_call),
                        state = toolsState,
                        resultText = (toolsState as? UiState.Success)?.data ?: ""
                    )

                    if (internalProvider is ProviderSetting.NovelAI) {
                        TestResultItem(
                            label = stringResource(R.string.setting_provider_page_test_quota),
                            state = quotaState,
                            resultText = (quotaState as? UiState.Success)?.data ?: ""
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.setting_provider_page_test_image_only_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    TestResultItem(
                        label = stringResource(R.string.setting_provider_page_test_quota),
                        state = quotaState,
                        resultText = (quotaState as? UiState.Success)?.data ?: ""
                    )

                    TestResultItem(
                        label = stringResource(R.string.setting_provider_page_test_image_models),
                        state = imageModelsState,
                        resultText = (imageModelsState as? UiState.Success)?.data ?: ""
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!hasChatModel) {
                        val provider = providerManager.getProviderByType(internalProvider)
                        resetStates()
                        scope.launch {
                            runCatching {
                                quotaState = UiState.Loading
                                val quota = provider.getQuota(internalProvider)
                                    ?: error(
                                        context.getString(
                                            R.string.setting_provider_page_test_quota_unavailable
                                        )
                                    )
                                val summary = when (quota) {
                                    is ProviderQuota.Balance -> quota.value
                                    is ProviderQuota.UsageLimits -> quota.windows.joinToString(" · ") {
                                        "${it.usedPercent.roundToInt()}%"
                                    }
                                }
                                quotaState = UiState.Success(summary)
                            }.onFailure { quotaState = UiState.Error(it) }

                            runCatching {
                                imageModelsState = UiState.Loading
                                val models = provider.listModels(internalProvider)
                                imageModelsState = UiState.Success(
                                    context.getString(
                                        R.string.setting_provider_page_test_image_models_count,
                                        models.size,
                                    )
                                )
                            }.onFailure { imageModelsState = UiState.Error(it) }
                        }
                        return@TextButton
                    }

                    val testModel = model ?: return@TextButton
                    // 和聊天一致：模型设置了提供商重写时用重写后的配置（API Key、Base URL 等）发请求
                    val providerSetting = testModel.findProvider(listOf(internalProvider)) ?: internalProvider
                    val provider = providerManager.getProviderByType(providerSetting)
                    val isNovelAICompat = providerSetting is ProviderSetting.NovelAI ||
                        (providerSetting as? ProviderSetting.ApiKey)
                            ?.baseUrl
                            ?.toHttpUrlOrNull()
                            ?.host
                            ?.let { NovelAIProtocol.isNovelAIOfficialHost(it) } == true
                    resetStates()

                    suspend fun runNonStreamingTest() {
                        runCatching {
                            nonStreamingState = UiState.Loading
                            val result = provider.generateText(
                                providerSetting = providerSetting,
                                messages = listOf(
                                    UIMessage.system("You are a helpful assistant"),
                                    UIMessage.user("hello"),
                                ),
                                params = TextGenerationParams(
                                    model = testModel,
                                    customHeaders = testModel.customHeaders,
                                    customBody = testModel.customBodies,
                                    reasoningLevel = ReasoningLevel.AUTO
                                )
                            )
                            val text = result.message.parts
                                .filterIsInstance<UIMessagePart.Text>()
                                .joinToString("") { it.text }
                            nonStreamingState = UiState.Success(text)
                        }.onFailure { nonStreamingState = UiState.Error(it) }
                    }

                    suspend fun runStreamingTest() {
                        runCatching {
                            streamingState = UiState.Loading
                            val flow = provider.streamText(
                                providerSetting = providerSetting,
                                messages = listOf(
                                    UIMessage.system("You are a helpful assistant"),
                                    UIMessage.user("hello"),
                                ),
                                params = TextGenerationParams(
                                    model = testModel,
                                    customHeaders = testModel.customHeaders,
                                    customBody = testModel.customBodies,
                                    reasoningLevel = ReasoningLevel.AUTO
                                )
                            )
                            flow.collect { chunk ->
                                if (chunk is StreamChunk.TextDelta) {
                                    streamingText += chunk.text
                                }
                            }
                            streamingState = UiState.Success("")
                        }.onFailure { streamingState = UiState.Error(it) }
                    }

                    suspend fun runQuotaTest() {
                        if (internalProvider !is ProviderSetting.NovelAI) return
                        runCatching {
                            quotaState = UiState.Loading
                            val quota = provider.getQuota(internalProvider)
                                ?: error(
                                    context.getString(
                                        R.string.setting_provider_page_test_quota_unavailable
                                    )
                                )
                            val summary = when (quota) {
                                is ProviderQuota.Balance -> quota.value
                                is ProviderQuota.UsageLimits -> quota.windows.joinToString(" · ") {
                                    "${it.usedPercent.roundToInt()}%"
                                }
                            }
                            quotaState = UiState.Success(summary)
                        }.onFailure { quotaState = UiState.Error(it) }
                    }

                    if (isNovelAICompat) {
                        // NovelAI enforces strict single-concurrency limits; run all tests sequentially
                        toolsState = UiState.Success(
                            context.getString(
                                R.string.setting_provider_page_test_tool_call_unsupported
                            )
                        )
                        scope.launch {
                            runQuotaTest()
                            runNonStreamingTest()
                            delay(1500)
                            runStreamingTest()
                        }
                    } else {
                        scope.launch {
                            launch { runNonStreamingTest() }
                            launch { runStreamingTest() }
                            launch {
                                runCatching {
                                    toolsState = UiState.Loading
                                    val testTool = Tool(
                                        name = "get_current_time",
                                        description = "Get the current date and time.",
                                        execute = { emptyList() }
                                    )
                                    val result = provider.generateText(
                                        providerSetting = providerSetting,
                                        messages = listOf(
                                            UIMessage.system("You are a helpful assistant"),
                                            UIMessage.user("Use the get_current_time tool."),
                                        ),
                                        params = TextGenerationParams(
                                            model = testModel,
                                            tools = listOf(testTool),
                                            customHeaders = testModel.customHeaders,
                                            customBody = testModel.customBodies,
                                            reasoningLevel = ReasoningLevel.AUTO
                                        )
                                    )
                                    val message = result.message
                                    val toolCall = message.parts
                                        .filterIsInstance<UIMessagePart.Tool>()
                                        .firstOrNull()
                                    val resultText = if (toolCall != null) {
                                        context.getString(
                                            R.string.setting_provider_page_test_tool_called,
                                            toolCall.toolName,
                                            toolCall.input
                                        )
                                    } else {
                                        val text = message.parts
                                            .filterIsInstance<UIMessagePart.Text>()
                                            .joinToString("") { it.text }
                                        context.getString(
                                            R.string.setting_provider_page_test_tool_not_called,
                                            text
                                        )
                                    }
                                    toolsState = UiState.Success(resultText)
                                }.onFailure { toolsState = UiState.Error(it) }
                            }
                        }
                    }
                }
            ) {
                Text(stringResource(R.string.setting_provider_page_test))
            }
        }
    )
}

@Composable
private fun TestResultItem(
    label: String,
    state: UiState<String>,
    resultText: String
) {
    var showErrorSheet by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(120.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        when (state) {
            is UiState.Idle -> Text(
                text = "—",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            is UiState.Loading -> LinearWavyProgressIndicator(modifier = Modifier.weight(1f))
            is UiState.Success -> Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "✓",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.extendColors.green6
                )
                if (resultText.isNotBlank()) {
                    Text(
                        text = resultText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            is UiState.Error -> Text(
                text = state.error.message ?: "Error",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.extendColors.red6,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clickable { showErrorSheet = true }
            )
        }
    }

    if (showErrorSheet && state is UiState.Error) {
        val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
        val stackTrace = remember(state.error) {
            state.error.stackTraceToString()
        }
        ModalBottomSheet(
            onDismissRequest = { showErrorSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.8f)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = state.error.message ?: "Error",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.extendColors.red6
                )
                Text(
                    text = stackTrace,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

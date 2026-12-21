package me.rerere.rikkahub

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.setSingletonImageLoaderFactory
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import me.rerere.ui.toast.Toaster
import me.rerere.ui.toast.rememberToasterState
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker
import me.rerere.rikkahub.data.db.MigrationState
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.repository.MediaCreationRepository
import me.rerere.rikkahub.service.MediaCreationForegroundService
import me.rerere.rikkahub.ui.activity.SafeModeActivity
import me.rerere.rikkahub.ui.components.ui.BACKUP_REMINDER_LAUNCH_INTERVAL
import me.rerere.rikkahub.ui.components.ui.BackupLaunchReminderDialog
import me.rerere.rikkahub.ui.components.ui.TTSController
import me.rerere.rikkahub.ui.context.LocalASRState
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalSharedTransitionScope
import me.rerere.rikkahub.ui.context.LocalTTSState
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.hooks.readBooleanPreference
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.ui.hooks.rememberCustomAsrState
import me.rerere.rikkahub.ui.hooks.rememberCustomTtsState
import me.rerere.rikkahub.ui.pages.assistant.AssistantPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantBasicPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantDetailPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantExtensionsPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantLocalToolPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantMcpPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantMemoryPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantPromptPage
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantRequestPage
import me.rerere.rikkahub.ui.pages.backup.BackupPage
import me.rerere.rikkahub.ui.pages.chat.ChatPage
import me.rerere.rikkahub.ui.pages.rescue.DataRescuePage
import me.rerere.rikkahub.ui.pages.couple.CoupleAnniversaryBookPage
import me.rerere.rikkahub.ui.pages.couple.CoupleDiaryPage
import me.rerere.rikkahub.ui.pages.couple.CoupleMomentsPage
import me.rerere.rikkahub.ui.pages.couple.CoupleSpacePage
import me.rerere.rikkahub.ui.pages.life.LifeHubPage
import me.rerere.rikkahub.ui.pages.voice.VideoCallPage
import me.rerere.rikkahub.ui.pages.voice.VoiceCallPage
import me.rerere.rikkahub.ui.pages.chat.GroupChatListPage
import me.rerere.rikkahub.ui.pages.chat.GroupChatPage
import me.rerere.rikkahub.ui.pages.setting.PersonaPage
import me.rerere.rikkahub.ui.pages.setting.AuthorsNotePage
import me.rerere.rikkahub.ui.pages.debug.DebugPage
import me.rerere.rikkahub.ui.pages.extensions.ExtensionsPage
import me.rerere.rikkahub.ui.pages.extensions.PromptPage
import me.rerere.rikkahub.ui.pages.extensions.QuickMessagesPage
// 本地 Skills 页仍位于 extensions 包（未随上游迁移到 .skills 子包），故此处保持本地路径
import me.rerere.rikkahub.ui.pages.extensions.SkillDetailPage
import me.rerere.rikkahub.ui.pages.extensions.SkillsPage
import me.rerere.rikkahub.ui.pages.memory.MemoryFilePage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspacePage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceDetailPage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceFileEditorPage
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceTerminalPage
import me.rerere.rikkahub.plugin.ui.PluginDetailPage
import me.rerere.rikkahub.plugin.ui.PluginFolderPage
import me.rerere.rikkahub.plugin.ui.PluginManagePage
import me.rerere.rikkahub.ui.pages.favorite.FavoritePage
import me.rerere.rikkahub.ui.pages.history.HistoryPage
import me.rerere.rikkahub.ui.pages.log.LogPage
import me.rerere.rikkahub.ui.pages.mediacreation.MediaCreationPage
import me.rerere.rikkahub.ui.pages.mediacreation.MediaCreationSessionsPage
import me.rerere.rikkahub.ui.pages.search.SearchPage
import me.rerere.rikkahub.ui.pages.setting.SettingAboutPage
import me.rerere.rikkahub.ui.pages.setting.SettingCrashLogPage
import me.rerere.rikkahub.ui.pages.setting.SettingBrowserPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesThemePage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesNotificationPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesGeneralPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesNetworkPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreferencesUIPage
import me.rerere.rikkahub.ui.pages.setting.SettingThemePage
import me.rerere.rikkahub.ui.pages.setting.SettingDisplayColorPage
import me.rerere.rikkahub.ui.pages.setting.SettingDonatePage
import me.rerere.rikkahub.ui.pages.setting.SettingFilesPage
import me.rerere.rikkahub.ui.pages.setting.SettingMcpDetailPage
import me.rerere.rikkahub.ui.pages.setting.SettingMcpPage
import me.rerere.rikkahub.ui.pages.setting.SettingModelPage
import me.rerere.rikkahub.ui.pages.setting.SettingPage
import me.rerere.rikkahub.ui.pages.setting.SettingPreRequestHookPage
import me.rerere.rikkahub.ui.pages.setting.SettingProactiveMessagePage
import me.rerere.rikkahub.ui.pages.setting.SettingProviderDetailPage
import me.rerere.rikkahub.ui.pages.setting.SettingProviderPage
import me.rerere.rikkahub.ui.pages.setting.SettingSearchDetailPage
import me.rerere.rikkahub.ui.pages.setting.SettingSearchPage
import me.rerere.rikkahub.ui.pages.setting.SettingQqBotPage
import me.rerere.rikkahub.ui.pages.setting.SettingMediaPage
import me.rerere.rikkahub.ui.pages.setting.SettingSpeechPage
import me.rerere.rikkahub.ui.pages.setting.SettingTtsPlaybackPage
import me.rerere.rikkahub.ui.pages.setting.SettingWebPage
import me.rerere.rikkahub.ui.pages.setting.SettingWeixinBotPage
import me.rerere.rikkahub.ui.pages.setting.SettingHuaDengCompatPage
import me.rerere.rikkahub.ui.pages.setting.SettingHuaDengPage
import me.rerere.rikkahub.ui.pages.setting.SettingTavernPage
import me.rerere.rikkahub.ui.pages.setting.TavernRegexPage
import me.rerere.rikkahub.ui.pages.setting.SettingJevPage
import me.rerere.rikkahub.ui.pages.setting.SettingSecurityPage
import me.rerere.rikkahub.ui.pages.share.handler.ShareHandlerPage
import me.rerere.rikkahub.ui.pages.stats.StatsPage
import me.rerere.rikkahub.ui.pages.translator.TranslatorPage
import me.rerere.rikkahub.ui.pages.webview.WebViewPage
import me.rerere.rikkahub.ui.theme.LocalSettingsBackdropActive
import me.rerere.rikkahub.ui.theme.RikkahubTheme
import me.rerere.rikkahub.utils.CrashHandler
import me.rerere.rikkahub.utils.openUsageAccessSettings
import me.rerere.workspace.WorkspaceStorageArea
import okhttp3.OkHttpClient
import org.koin.android.ext.android.inject
import org.koin.compose.koinInject
import kotlin.uuid.Uuid
import me.rerere.rikkahub.ui.pages.onboarding.OnboardingPage
import me.rerere.rikkahub.ui.pages.onboarding.OnboardingState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.first
import androidx.compose.ui.platform.LocalContext
import me.rerere.rikkahub.utils.l10n

private const val TAG = "RouteActivity"
private const val ACTION_TRANSLATE = "me.rerere.rikkahub.action.TRANSLATE"
private const val ACTION_MEDIA_CREATION = "me.rerere.rikkahub.action.MEDIA_CREATION"
private const val ACTION_DATA_RESCUE = "me.rerere.rikkahub.action.DATA_RESCUE"
internal const val ACTION_MINI_APP = "me.rerere.rikkahub.action.MINI_APP"
internal const val EXTRA_MINI_APP_PLUGIN_ID = "miniAppPluginId"
internal const val EXTRA_MINI_APP_ID = "miniAppId"

class RouteActivity : ComponentActivity() {
    private val okHttpClient by inject<OkHttpClient>()
    private val settingsStore by inject<SettingsStore>()
    private val mediaCreationRepository by inject<MediaCreationRepository>()
    private var navStack: MutableList<NavKey>? = null
    private val pendingIntents = ArrayDeque<Intent>()

    // Volume key listener registry — last registered handler wins
    internal val volumeKeyListeners = mutableListOf<(isVolumeUp: Boolean) -> Boolean>()

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val isVolumeUp = when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> true
                KeyEvent.KEYCODE_VOLUME_DOWN -> false
                else -> return super.dispatchKeyEvent(event)
            }
            if (volumeKeyListeners.lastOrNull()?.invoke(isVolumeUp) == true) return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (BuildConfig.DEBUG) {
            // Temporary diagnostics. Never log dynamic keys, values or exception messages.
            runCatching { logSavedStateSizes(outState) }.onFailure {
                android.util.Log.d("SavedStateSize", "measurement unavailable")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun logSavedStateSizes(state: Bundle) {
        val parcel = android.os.Parcel.obtain()
        try {
            fun measure(value: Any?): Int {
                parcel.setDataSize(0)
                parcel.setDataPosition(0)
                if (value is Bundle) parcel.writeBundle(value) else parcel.writeValue(value)
                return parcel.dataSize()
            }

            fun report(bundle: Bundle, path: String, depth: Int) {
                bundle.keySet().forEachIndexed { index, key ->
                    val value = bundle.get(key)
                    val bytes = measure(value)
                    if (bytes < 1024) return@forEachIndexed
                    val kind = when {
                        key == "androidx.lifecycle.BundlableSavedStateRegistry.key" -> "registry"
                        key.startsWith("SaveableStateRegistry:Dialog:") -> "dialog"
                        key.startsWith("SaveableStateRegistry:") -> "compose"
                        else -> "field"
                    }
                    val label = "$path/$kind#$index"
                    android.util.Log.d("SavedStateSize", "$label bytes=$bytes")
                    if (value is Bundle && depth < 4) report(value, label, depth + 1)
                }
            }

            android.util.Log.d("SavedStateSize", "activity bytes=${measure(state)}")
            report(state, "activity", 0)
        } finally {
            parcel.recycle()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        disableNavigationBarContrast()
        super.onCreate(savedInstanceState)
        if (CrashHandler.hasCrashed(this)) {
            startActivity(Intent(this, SafeModeActivity::class.java))
            finish()
            return
        }
        // Android 13+ 请求通知权限（后台生成需要）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        if (savedInstanceState == null) {
            handleIntent(intent)
        }
        setContent {
            RikkahubTheme {
                setSingletonImageLoaderFactory { context ->
                    ImageLoader.Builder(context)
                        .crossfade(true)
                        .components {
                            add(
                                OkHttpNetworkFetcherFactory(
                                    callFactory = { okHttpClient },
                                    cacheStrategy = { CacheControlCacheStrategy() },
                                )
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                add(AnimatedImageDecoder.Factory())
                            } else {
                                add(GifDecoder.Factory())
                            }
                            add(SvgDecoder.Factory(scaleToDensity = true))
                        }
                        .build()
                }
                AppRoutes()
            }
        }
    }

    private fun disableNavigationBarContrast() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val backStack = navStack ?: run {
            // Compose 尚未创建导航栈，待就绪后处理。
            pendingIntents.addLast(intent)
            return
        }
        val destination = when (intent.action) {
            ACTION_TRANSLATE -> Screen.Translator
            ACTION_MEDIA_CREATION -> {
                openNewMediaCreation(backStack)
                null
            }
            ACTION_DATA_RESCUE -> Screen.DataRescue
            ACTION_MINI_APP -> Screen.PluginMiniApp(
                pluginId = intent.getStringExtra(EXTRA_MINI_APP_PLUGIN_ID).orEmpty(),
                miniAppId = intent.getStringExtra(EXTRA_MINI_APP_ID).orEmpty(),
            )
            Intent.ACTION_SEND -> Screen.ShareHandler(
                text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(),
                streamUri = intent.getStringExtra(Intent.EXTRA_STREAM),
            )
            Intent.ACTION_PROCESS_TEXT -> Screen.ShareHandler(
                text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty(),
            )
            else -> mediaCreationDestination(intent)
                ?: intent.getStringExtra("conversationId")?.let { Screen.Chat(it) }
        }
        if (destination != null && backStack.lastOrNull() != destination) {
            backStack.add(destination)
        }
    }

    // 快捷方式没有指定会话，打开一个空会话
    private fun openNewMediaCreation(backStack: MutableList<NavKey>) {
        lifecycleScope.launch {
            val destination = Screen.MediaCreation(mediaCreationRepository.newSession().id.toString())
            if (backStack.lastOrNull() != destination) backStack.add(destination)
        }
    }

    // 媒体创作的通知带着会话 ID，点击后直接打开那个会话
    private fun mediaCreationDestination(intent: Intent): Screen? {
        val sessionId = intent.getStringExtra(MediaCreationForegroundService.EXTRA_MEDIA_SESSION_ID) ?: return null
        return runCatching { Uuid.parse(sessionId) }.getOrNull()?.let { Screen.MediaCreation(it.toString()) }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun AppRoutes() {
        val toastState = rememberToasterState()
        val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
        val tts = rememberCustomTtsState()
        val asr = rememberCustomAsrState()
        val eventBus = koinInject<AppEventBus>()
        LaunchedEffect(tts) {
            eventBus.events.collect { event ->
                when (event) {
                    is AppEvent.Speak -> tts.speak(event.text)
                    is AppEvent.OpenUsageAccessSettings -> this@RouteActivity.openUsageAccessSettings()
                    is AppEvent.ChatGenerationUpdate -> Unit // 由 ChatNotificationManager 消费
                    is AppEvent.ChatGenerationEnded -> Unit // 由 ChatNotificationManager 消费
                }
            }
        }
        val migrationState by DatabaseMigrationTracker.state.collectAsStateWithLifecycle()

        // 首次启动先走引导。
        //
        // 判定放在这里而不是更早的 Activity 生命周期里，是因为它需要
        // 一个 Context 读偏好，而这里刚好有；同时它又必须早于任何
        // 对话数据的加载——用户连模型都还没配，给他一个空对话列表
        // 只会让人以为 App 坏了。
        //
        // **已经有模型就不弹。** 这一条比「看过没有」更准确：
        //   · 从旧版本升级上来的用户，本地早有配好的模型，
        //     给他看一遍「请选择提供商」纯属打扰
        //   · 用户自己已经配过，说明他不需要引导
        // 判断依据是「真的有可用的 provider + 至少一个模型」，
        // 而不是某个标记位——标记位只记录「引导走过没有」，
        // 表达不了「他已经能用了」。
        //
        // ⚠️ 必须等设置真正加载完再判。
        //
        // settingsFlow 的初值是 Settings.dummy()（providers 为空），
        // DataStore 读完才换成真实值。若在首帧就下结论，hasUsableModel
        // 会算出 false —— 刚导入完备份的用户重启后会被再弹一次引导，
        // 而他明明什么都配好了。
        //
        // 而 startScreen 只算一次（rememberNavBackStack 持有它），
        // 算错就定死了。所以这里先等一次「已加载」信号。
        var settingsLoaded by remember { mutableStateOf(settings.init) }
        LaunchedEffect(Unit) {
            // 用 settingsFlowRaw 等第一次真实数据到达。
            // settingsFlow 是 StateFlow，它会立刻给出初值，等不到加载完成。
            settingsStore.settingsFlowRaw.first()
            settingsLoaded = true
        }

        if (!settingsLoaded) {
            // 加载中：先什么都不决定。这一屏通常只闪一下。
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            return
        }

        val hasUsableModel = settings.providers.any { provider ->
            provider.enabled && provider.models.isNotEmpty()
        }
        val needsOnboarding = !OnboardingState.isCompleted(this) && !hasUsableModel

        val startScreen: Screen = if (needsOnboarding) {
            Screen.Onboarding
        } else {
            Screen.Chat(
                id = if (readBooleanPreference("create_new_conversation_on_start", true)) {
                    Uuid.random().toString()
                } else {
                    readStringPreference(
                        "lastConversationId",
                        Uuid.random().toString()
                    ) ?: Uuid.random().toString()
                }
            )
        }

        val backStack = rememberNavBackStack(startScreen)
        SideEffect {
            navStack = backStack
            while (pendingIntents.isNotEmpty()) {
                handleIntent(pendingIntents.removeFirst())
            }
        }

        SharedTransitionLayout {
            CompositionLocalProvider(
                LocalNavController provides Navigator(backStack),
                LocalSharedTransitionScope provides this,
                LocalSettings provides settings,
                LocalToaster provides toastState,
                LocalTTSState provides tts,
                LocalASRState provides asr,
            ) {
                TTSController()
                val settingBackdropPath = settings.displaySetting.settingBackgroundImagePath
                val showSettingBackdrop = settingBackdropPath.isNotBlank() &&
                    (backStack.lastOrNull() as? Screen)?.isSettingScreen() == true
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { testTagsAsResourceId = true }
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    if (showSettingBackdrop) {
                        AsyncImage(
                            model = settingBackdropPath,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize(),
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.85f)),
                        )
                    }
                    CompositionLocalProvider(LocalSettingsBackdropActive provides showSettingBackdrop) {
                        MaterialTheme(
                            colorScheme = if (showSettingBackdrop) {
                                MaterialTheme.colorScheme.copy(background = Color.Transparent)
                            } else {
                                MaterialTheme.colorScheme
                            },
                        ) {
                    NavDisplay(
                        backStack = backStack,
                        entryDecorators = listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            rememberViewModelStoreNavEntryDecorator(),
                        ),
                        modifier = Modifier.fillMaxSize(),
                        // 同一帧内连续两次返回时 NavDisplay 的返回状态还没更新，会多回调一次，不加判断会把栈弹空
                        onBack = { if (backStack.size > 1) backStack.removeLastOrNull() },
                        transitionSpec = {
                            if (targetState.key is Screen.Chat || initialState.key is Screen.Chat) {
                                fadeIn(tween(300)) togetherWith fadeOut(tween(300))
                            } else if (backStack.size == 1) fadeIn() togetherWith fadeOut()
                            else {
                                slideInHorizontally { it } togetherWith
                                    slideOutHorizontally { -it / 2 } + scaleOut(targetScale = 0.7f) + fadeOut()
                            }
                        },
                        popTransitionSpec = {
                            if (targetState.key is Screen.Chat || initialState.key is Screen.Chat) {
                                fadeIn(tween(300)) togetherWith fadeOut(tween(300))
                            } else {
                                slideInHorizontally { -it / 2 } + scaleIn(initialScale = 0.7f) + fadeIn() togetherWith
                                    slideOutHorizontally { it }
                            }
                        },
                        predictivePopTransitionSpec = {
                            if (targetState.key is Screen.Chat || initialState.key is Screen.Chat) {
                                fadeIn(tween(300)) togetherWith fadeOut(tween(300))
                            } else {
                                slideInHorizontally { -it / 2 } + scaleIn(initialScale = 0.7f) + fadeIn() togetherWith
                                    slideOutHorizontally { it }
                            }
                        },
                        entryProvider = entryProvider {
                            entry<Screen.Chat>(
                                metadata = NavDisplay.transitionSpec { fadeIn() togetherWith fadeOut() }
                                        + NavDisplay.popTransitionSpec { fadeIn() togetherWith fadeOut() }
                            ) { key ->
                                ChatPage(
                                    id = Uuid.parse(key.id),
                                    text = key.text,
                                    files = key.files.map { it.toUri() },
                                    nodeId = key.nodeId?.let { Uuid.parse(it) }
                                )
                            }

                            entry<Screen.ShareHandler> { key ->
                                ShareHandlerPage(
                                    text = key.text,
                                    image = key.streamUri
                                )
                            }

                            entry<Screen.History> {
                                HistoryPage()
                            }

                            entry<Screen.Favorite> {
                                FavoritePage()
                            }

                            entry<Screen.Assistant> {
                                AssistantPage()
                            }

                            entry<Screen.AssistantDetail> { key ->
                                AssistantDetailPage(key.id)
                            }

                            entry<Screen.AssistantBasic> { key ->
                                AssistantBasicPage(key.id)
                            }

                            entry<Screen.AssistantPrompt> { key ->
                                AssistantPromptPage(key.id)
                            }

                            entry<Screen.AssistantMemory> { key ->
                                AssistantMemoryPage(key.id)
                            }

                            entry<Screen.MemoryFile> { key ->
                                MemoryFilePage(memoryId = key.memoryId, path = key.path)
                            }

                            entry<Screen.AssistantRequest> { key ->
                                AssistantRequestPage(key.id)
                            }

                            entry<Screen.AssistantMcp> { key ->
                                AssistantMcpPage(key.id)
                            }

                            entry<Screen.AssistantLocalTool> { key ->
                                AssistantLocalToolPage(key.id)
                            }

                            entry<Screen.AssistantInjections> { key ->
                                AssistantExtensionsPage(key.id)
                            }

                            entry<Screen.Translator> {
                                TranslatorPage()
                            }

                            entry<Screen.Onboarding> {
                                OnboardingPage(
                                    // 可选项那几项要能跳进对应页面，
                                    // 用户不用自己去找入口。
                                    onNavigate = { destination -> backStack.add(destination) },
                                    onFinish = {
                                        // 先把引导从回退栈里摘掉，再进主界面。
                                        // 顺序反过来的话，用户按返回键会退回引导，
                                        // 而他明明已经配好了。
                                        backStack.removeLastOrNull()
                                        backStack.add(Screen.Chat(Uuid.random().toString()))
                                    },
                                )
                            }

                            entry<Screen.Setting> {
                                SettingPage()
                            }

                            entry<Screen.Backup> {
                                BackupPage()
                            }

                            entry<Screen.DataRescue> {
                                DataRescuePage()
                            }

                            

                            entry<Screen.MediaCreationSessions> {
                                MediaCreationSessionsPage()
                            }

                            // 从会话列表展开（容器变换），页面本身只做淡入淡出，避免和平移打架
                            entry<Screen.MediaCreation>(
                                metadata = NavDisplay.transitionSpec { fadeIn() togetherWith fadeOut() }
                                    + NavDisplay.popTransitionSpec { fadeIn() togetherWith fadeOut() }
                                    + NavDisplay.predictivePopTransitionSpec { fadeIn() togetherWith fadeOut() }
                            ) { key ->
                                MediaCreationPage(key.id)
                            }

                            entry<Screen.WebView> { key ->
                                WebViewPage(key.url, key.contentId)
                            }

                            entry<Screen.SettingTheme> {
                                SettingThemePage()
                            }

                            entry<Screen.SettingDisplayColor> {
                                SettingDisplayColorPage()
                            }

                            entry<Screen.SettingPreferences> {
                                SettingPreferencesPage()
                            }

                            entry<Screen.SettingPreferencesTheme> {
                                SettingPreferencesThemePage()
                            }

                            entry<Screen.SettingPreferencesNotification> {
                                SettingPreferencesNotificationPage()
                            }

                            entry<Screen.SettingPreferencesGeneral> {
                                SettingPreferencesGeneralPage()
                            }

                            entry<Screen.SettingPreferencesUI> {
                                SettingPreferencesUIPage()
                            }

                            entry<Screen.SettingPreferencesNetwork> {
                                SettingPreferencesNetworkPage()
                            }

                            entry<Screen.SettingProvider> {
                                SettingProviderPage()
                            }

                            entry<Screen.SettingProviderDetail> { key ->
                                val id = Uuid.parse(key.providerId)
                                SettingProviderDetailPage(id = id)
                            }

                            entry<Screen.SettingModels> {
                                SettingModelPage()
                            }

                            entry<Screen.SettingAbout> {
                                SettingAboutPage()
                            }

                            entry<Screen.SettingCrashLog> {
                                SettingCrashLogPage(onBack = { if (backStack.size > 1) backStack.removeLastOrNull() })
                            }

                            entry<Screen.SettingSearch> {
                                SettingSearchPage()
                            }

                            entry<Screen.SettingSearchDetail> { key ->
                                val id = Uuid.parse(key.serviceId)
                                SettingSearchDetailPage(id)
                            }

                            entry<Screen.SettingSpeech> {
                                SettingSpeechPage()
                            }

                            entry<Screen.SettingTtsPlayback> {
                                SettingTtsPlaybackPage()
                            }

                            entry<Screen.SettingMedia> {
                                SettingMediaPage()
                            }

                            entry<Screen.SettingMcp> {
                                SettingMcpPage()
                            }

                            entry<Screen.SettingMcpDetail> { key ->
                                SettingMcpDetailPage(id = Uuid.parse(key.serverId))
                            }

                            entry<Screen.SettingDonate> {
                                SettingDonatePage()
                            }

                            entry<Screen.SettingFiles> {
                                SettingFilesPage()
                            }

                            entry<Screen.SettingWeb> {
                                SettingWebPage()
                            }

                            entry<Screen.SettingTavern> {
                                SettingTavernPage()
                            }

                            entry<Screen.SettingTavernRegex> {
                                TavernRegexPage()
                            }

                            entry<Screen.SettingHuaDeng> {
                                SettingHuaDengPage()
                            }

                            entry<Screen.SettingHuaDengCompat> {
                                SettingHuaDengCompatPage()
                            }

                            entry<Screen.SettingJev> {
                                SettingJevPage()
                            }

                            entry<Screen.SettingSecurity> {
                                SettingSecurityPage()
                            }

                            entry<Screen.SettingBrowser> {
                                SettingBrowserPage()
                            }

                            entry<Screen.SettingWeixinBot> {
                                SettingWeixinBotPage()
                            }

                            entry<Screen.SettingQqBot> {
                                SettingQqBotPage()
                            }

                            entry<Screen.SettingProactiveMessage> {
                                SettingProactiveMessagePage()
                            }

                            entry<Screen.SettingPreRequestHook> {
                                SettingPreRequestHookPage()
                            }

                            entry<Screen.Debug> {
                                DebugPage()
                            }

                            entry<Screen.Log> {
                                LogPage()
                            }

                            entry<Screen.Extensions> {
                                ExtensionsPage()
                            }

                            entry<Screen.QuickMessages> {
                                QuickMessagesPage()
                            }

                            entry<Screen.Prompts> {
                                PromptPage()
                            }

                            entry<Screen.Skills> {
                                SkillsPage()
                            }

                            entry<Screen.SkillDetail> { key ->
                                SkillDetailPage(skillName = key.skillName)
                            }

                            entry<Screen.Plugins> {
                                PluginManagePage(
                                    onNavigateToFolder = { folderId ->
                                        backStack.add(Screen.PluginFolder(folderId))
                                    },
                                    onNavigateToDetail = { pluginId ->
                                        backStack.add(Screen.PluginDetail(pluginId))
                                    },
                                )
                            }

                            entry<Screen.PluginFolder> { key ->
                                PluginFolderPage(
                                    folderId = key.folderId,
                                    onNavigateBack = { backStack.removeLastOrNull() },
                                    onNavigateToDetail = { pluginId ->
                                        backStack.add(Screen.PluginDetail(pluginId))
                                    },
                                )
                            }

                            entry<Screen.PluginMiniApp> { key ->
                                me.rerere.rikkahub.plugin.ui.PluginMiniAppPage(
                                    pluginId = key.pluginId,
                                    miniAppId = key.miniAppId,
                                    onNavigateBack = { backStack.removeLastOrNull() },
                                )
                            }

                            entry<Screen.PluginDetail> { key ->
                                PluginDetailPage(
                                    pluginId = key.pluginId,
                                    onNavigateBack = { backStack.removeLastOrNull() },
                                )
                            }

                            entry<Screen.WorkspaceFileEditor> { key ->
                                WorkspaceFileEditorPage(
                                    id = key.id,
                                    area = WorkspaceStorageArea.valueOf(key.area),
                                    path = key.path,
                                )
                            }

                            entry<Screen.Workspaces> {
                                WorkspacePage()
                            }

                            entry<Screen.WorkspaceDetail> { key ->
                                WorkspaceDetailPage(key.id)
                            }

                            entry<Screen.WorkspaceTerminal> { key ->
                                WorkspaceTerminalPage(key.id)
                            }

                            entry<Screen.MessageSearch> {
                                SearchPage()
                            }

                            entry<Screen.Stats> {
                                StatsPage()
                            }

                            entry<Screen.Persona> {
                                PersonaPage()
                            }

                            entry<Screen.AuthorsNote> {
                                AuthorsNotePage()
                            }

                            entry<Screen.GroupChatList> {
                                GroupChatListPage()
                            }

                            entry<Screen.GroupChat> { key ->
                                GroupChatPage(groupId = key.id)
                            }

                            entry<Screen.CoupleSpace> {
                                CoupleSpacePage()
                            }

                            entry<Screen.CoupleMoments> {
                                CoupleMomentsPage()
                            }

                            entry<Screen.CoupleDiary> {
                                CoupleDiaryPage()
                            }

                            entry<Screen.CoupleAnniversaries> {
                                CoupleAnniversaryBookPage()
                            }

                            entry<Screen.LifeHub> {
                                LifeHubPage()
                            }

                            entry<Screen.VoiceCall> { key ->
                                VoiceCallPage(conversationId = Uuid.parse(key.conversationId), onBack = { backStack.removeLastOrNull() })
                            }

                            entry<Screen.VideoCall> { key ->
                                VideoCallPage(conversationId = Uuid.parse(key.conversationId), onBack = { backStack.removeLastOrNull() })
                            }

                        }
                    )
                        }
                    }
                    if (BuildConfig.DEBUG) {
                        Text(
                            text = l10n("[开发模式]", "[Developer mode]"),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
                        )
                    }
                    AnimatedVisibility(
                        visible = migrationState is MigrationState.Migrating,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        val state = migrationState as? MigrationState.Migrating
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = stringResource(R.string.db_migrating),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                if (state != null) {
                                    Text(
                                        text = "v${state.from} → v${state.to}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    Toaster(
                        state = toastState,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )

                    BackupLaunchReminderHost(
                        onNavigateToBackup = { backStack.add(Screen.Backup) },
                    )
                }
            }
        }
    }
}

/**
 * 启动次数触发的备份提醒宿主。
 *
 * 只在「第 N 次启动」这种整数倍节点上弹一次：第 1 次启动不弹，
 * 第 15、30、45… 次才弹；勾过「不再提醒」后永久关闭。
 * 同一次进程里弹过就不再弹，避免读盘后 launchCount 变化导致重复弹出。
 */
@Composable
private fun BackupLaunchReminderHost(onNavigateToBackup: () -> Unit) {
    val settingsStore = koinInject<SettingsStore>()
    val scope = rememberCoroutineScope()
    val launchCount by settingsStore.launchCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    val disabled by settingsStore.backupLaunchReminderDisabledFlow
        .collectAsStateWithLifecycle(initialValue = false)
    var shown by rememberSaveable { mutableStateOf(false) }

    val due = !disabled && !shown &&
        launchCount >= BACKUP_REMINDER_LAUNCH_INTERVAL &&
        launchCount % BACKUP_REMINDER_LAUNCH_INTERVAL == 0
    if (!due) return

    val rememberChoice: (Boolean) -> Unit = { dontRemindAgain ->
        shown = true
        if (dontRemindAgain) scope.launch { settingsStore.setBackupLaunchReminderDisabled(true) }
    }

    BackupLaunchReminderDialog(
        launchCount = launchCount,
        onDismiss = rememberChoice,
        onBackupNow = { dontRemindAgain ->
            rememberChoice(dontRemindAgain)
            onNavigateToBackup()
        },
    )
}

// 设置页背景图只作用于设置相关路由，避免透到聊天等页面
private fun Screen.isSettingScreen(): Boolean = when (this) {
    Screen.Setting, Screen.Backup,
    Screen.SettingTheme, Screen.SettingDisplayColor,
    Screen.SettingPreferences, Screen.SettingPreferencesTheme,
    Screen.SettingPreferencesNotification, Screen.SettingPreferencesGeneral,
    Screen.SettingPreferencesUI, Screen.SettingPreferencesNetwork,
    Screen.SettingProvider, Screen.SettingModels, Screen.SettingAbout,
    Screen.SettingCrashLog,
    Screen.SettingSearch, Screen.SettingSpeech, Screen.SettingTtsPlayback,
    Screen.SettingMedia, Screen.SettingMcp, Screen.SettingDonate,
    Screen.SettingFiles, Screen.SettingWeb, Screen.SettingTavern,
    Screen.SettingTavernRegex, Screen.SettingHuaDeng, Screen.SettingHuaDengCompat,
    Screen.SettingJev, Screen.SettingSecurity, Screen.SettingBrowser,
    Screen.SettingWeixinBot, Screen.SettingQqBot, Screen.SettingProactiveMessage,
    Screen.SettingPreRequestHook,
    Screen.Persona, Screen.AuthorsNote, Screen.Extensions, Screen.QuickMessages,
    Screen.Prompts, Screen.Skills, Screen.Plugins, Screen.Workspaces,
    Screen.Stats -> true

    is Screen.SettingProviderDetail, is Screen.SettingSearchDetail,
    is Screen.SettingMcpDetail, is Screen.SkillDetail,
    is Screen.PluginFolder, is Screen.PluginDetail,
    is Screen.WorkspaceDetail, is Screen.WorkspaceTerminal,
    is Screen.WorkspaceFileEditor -> true

    else -> false
}

sealed interface Screen : NavKey {
    @Serializable
    data class Chat(
        val id: String,
        val text: String? = null,
        val files: List<String> = emptyList(),
        val nodeId: String? = null
    ) : Screen

    @Serializable
    data class ShareHandler(val text: String, val streamUri: String? = null) : Screen

    @Serializable
    data object History : Screen

    @Serializable
    data object Favorite : Screen

    @Serializable
    data object Assistant : Screen

    @Serializable
    data class AssistantDetail(val id: String) : Screen

    @Serializable
    data class AssistantBasic(val id: String) : Screen

    @Serializable
    data class AssistantPrompt(val id: String) : Screen

    @Serializable
    data class AssistantMemory(val id: String) : Screen

    /** 记忆库 [memoryId] 里的一个文件，[path] 为 null 时新建 */
    @Serializable
    data class MemoryFile(val memoryId: String, val path: String? = null) : Screen

    @Serializable
    data class AssistantRequest(val id: String) : Screen

    @Serializable
    data class AssistantMcp(val id: String) : Screen

    @Serializable
    data class AssistantLocalTool(val id: String) : Screen

    @Serializable
    data class AssistantInjections(val id: String) : Screen

    @Serializable
    data object Translator : Screen

    /**
     * 首次引导。
     *
     * 它是一个真正的路由页而不是弹层：引导要占满整屏，而且要能排到
     * 数据加载之前——用户连 Key 都还没配，谈什么对话列表。
     */
    @Serializable
    data object Onboarding : Screen

    @Serializable
    data object Setting : Screen

    @Serializable
    data object Backup : Screen

    /** 数据救助：桌面长按图标可直达，出问题时它是唯一还能进的页 */
    @Serializable
    data object DataRescue : Screen

    @Serializable
    data object MediaCreationSessions : Screen

    @Serializable
    data class MediaCreation(val id: String) : Screen

    @Serializable
    data class WebView(val url: String = "", val contentId: String = "") : Screen

    @Serializable
    data object SettingTheme : Screen

    @Serializable
    data object SettingDisplayColor : Screen

    @Serializable
    data object SettingPreferences : Screen

    @Serializable
    data object SettingPreferencesTheme : Screen

    @Serializable
    data object SettingPreferencesNotification : Screen

    @Serializable
    data object SettingPreferencesGeneral : Screen

    @Serializable
    data object SettingPreferencesUI : Screen

    @Serializable
    data object SettingPreferencesNetwork : Screen

    @Serializable
    data object SettingProvider : Screen

    @Serializable
    data class SettingProviderDetail(val providerId: String) : Screen

    @Serializable
    data object SettingModels : Screen

    @Serializable
    data object SettingAbout : Screen

    @Serializable
    data object SettingCrashLog : Screen

    @Serializable
    data object SettingSearch : Screen

    @Serializable
    data class SettingSearchDetail(val serviceId: String) : Screen

    @Serializable
    data object SettingSpeech : Screen

    @Serializable
    data object SettingTtsPlayback : Screen

    @Serializable
    data object SettingMedia : Screen

    @Serializable
    data object SettingMcp : Screen

    @Serializable
    data class SettingMcpDetail(val serverId: String) : Screen

    @Serializable
    data object SettingDonate : Screen

    @Serializable
    data object SettingFiles : Screen

    @Serializable
    data object SettingWeb : Screen

    @Serializable
    data object SettingTavern : Screen

    @Serializable
    data object SettingTavernRegex : Screen

    @Serializable
    data object SettingHuaDeng : Screen

    @Serializable
    data object SettingHuaDengCompat : Screen

    @Serializable
    data object SettingJev : Screen

    @Serializable
    data object SettingSecurity : Screen

    @Serializable
    data object SettingBrowser : Screen

    @Serializable
    data object SettingWeixinBot : Screen

    @Serializable
    data object SettingQqBot : Screen

    @Serializable
    data object SettingProactiveMessage : Screen

    @Serializable
    data object SettingPreRequestHook : Screen

    @Serializable
    data object Debug : Screen

    @Serializable
    data object Log : Screen

    @Serializable
    data object Extensions : Screen

    @Serializable
    data object QuickMessages : Screen

    @Serializable
    data object Prompts : Screen

    @Serializable
    data object Skills : Screen

    @Serializable
    data class SkillDetail(val skillName: String) : Screen

    @Serializable
    data object Plugins : Screen

    @Serializable
    data class PluginFolder(val folderId: String) : Screen

    @Serializable
    data class PluginDetail(val pluginId: String) : Screen

    @Serializable
    data class PluginMiniApp(val pluginId: String, val miniAppId: String) : Screen

    @Serializable
    data class WorkspaceFileEditor(val id: String, val area: String, val path: String) : Screen

    @Serializable
    data object Workspaces : Screen

    @Serializable
    data class WorkspaceDetail(val id: String) : Screen

    @Serializable
    data class WorkspaceTerminal(val id: String) : Screen

    @Serializable
    data object MessageSearch : Screen

    @Serializable
    data object Stats : Screen

    @Serializable
    data object Persona : Screen

    @Serializable
    data object AuthorsNote : Screen

    @Serializable
    data class GroupChat(val id: String) : Screen

    @Serializable
    data object GroupChatList : Screen

    @Serializable
    data object CoupleSpace : Screen

    @Serializable
    data object CoupleMoments : Screen

    @Serializable
    data object CoupleDiary : Screen

    @Serializable
    data object CoupleAnniversaries : Screen

    @Serializable
    data object LifeHub : Screen

    @Serializable
    data class VoiceCall(val conversationId: String) : Screen

    @Serializable
    data class VideoCall(val conversationId: String) : Screen
}
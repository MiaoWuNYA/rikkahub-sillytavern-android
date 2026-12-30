package me.rerere.rikkahub.plugin.ui

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.plugin.data.PluginDataStore
import me.rerere.rikkahub.plugin.manager.PluginManager
import me.rerere.rikkahub.ui.context.LocalSettings
import org.koin.compose.koinInject
import java.io.File
import kotlin.uuid.Uuid

// 抽屉携带会话助手；桌面快捷方式和旧路由没有助手 ID，按当前选择重新校验。
internal fun Settings.miniAppOwner(routeAssistantId: Uuid?): Uuid? =
    if (init) null else getAssistantById(routeAssistantId ?: assistantId)?.id

/** 插件小程序：纯前端页面，通过 rikkaData 桥读写插件自己的数据 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PluginMiniAppPage(
    pluginId: String,
    miniAppId: String,
    onNavigateBack: () -> Unit,
    assistantId: Uuid? = null,
) {
    val pluginManager: PluginManager = koinInject()
    val plugins by pluginManager.plugins.collectAsStateWithLifecycle()
    val owner = LocalSettings.current.miniAppOwner(assistantId)
    val installed = plugins.find { it.manifest.id == pluginId }
    val plugin = installed?.takeIf { it.isActiveFor(owner) }
    val miniApp = plugin?.manifest?.miniApps?.find { it.id == miniAppId }

    Scaffold(
        containerColor = me.rerere.rikkahub.ui.theme.CustomColors.topBarColors.containerColor,
        topBar = {
            TopAppBar(
                colors = me.rerere.rikkahub.ui.theme.CustomColors.topBarColors,
                title = { Text(miniApp?.name ?: plugin?.manifest?.name ?: "") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(HugeIcons.ArrowLeft01, contentDescription = stringResource(R.string.plugin_action_back))
                    }
                },
            )
        }
    ) { padding ->
        if (plugin == null || miniApp == null) {
            val message = if (installed != null && plugin == null) R.string.plugin_scope_unavailable else R.string.plugin_detail_not_found
            Text(text = stringResource(message), modifier = Modifier.padding(padding))
            return@Scaffold
        }
        val baseDir = plugin.directory.canonicalFile
        val entryFile = File(baseDir, miniApp.entry).canonicalFile
        val insidePlugin = entryFile.path.startsWith(baseDir.path + File.separator)
        if (!insidePlugin || !entryFile.isFile) {
            Text(text = "缺少页面文件: ${miniApp.entry}", modifier = Modifier.padding(padding))
            return@Scaffold
        }
        me.rerere.rikkahub.ui.components.richtext.TrackWebViewPresence()
        val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
        val bridge = androidx.compose.runtime.remember(pluginId) {
            PluginMiniAppBridge(PluginDataStore(appContext, pluginId))
        }
        val pluginDirPrefix = androidx.compose.runtime.remember(plugin.directory) {
            plugin.directory.canonicalFile.path.trimEnd(java.io.File.separatorChar) + java.io.File.separator
        }
        key(pluginId, miniAppId, owner, entryFile.path, plugin.fileRevision) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = true
                        // 禁止 file:// 跨域读取应用私有目录（防击穿单插件隔离）
                        @Suppress("DEPRECATION")
                        settings.allowFileAccessFromFileURLs = false
                        @Suppress("DEPRECATION")
                        settings.allowUniversalAccessFromFileURLs = false
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: android.webkit.WebResourceRequest,
                            ): Boolean {
                                val uri = request.url
                                if (uri.scheme.equals("file", ignoreCase = true)) {
                                    val target = runCatching { File(uri.path.orEmpty()).canonicalPath }.getOrNull()
                                    if (target != null && target.startsWith(pluginDirPrefix)) {
                                        return false
                                    }
                                }
                                // 阻止在注入了 rikkaData 桥的 WebView 内直接跳往外部来源
                                return true
                            }
                        }
                        addJavascriptInterface(bridge, "rikkaData")
                        loadUrl(entryFile.toURI().toString())
                    }
                },
                onRelease = { webView ->
                    runCatching {
                        webView.stopLoading()
                        webView.removeJavascriptInterface("rikkaData")
                        webView.destroy()
                    }
                },
            )
        }
    }
}

/** 暴露给小程序页面的数据桥：与插件 index.js 共用同一份 dataStore */
class PluginMiniAppBridge(private val store: PluginDataStore) {
    @JavascriptInterface
    fun get(key: String): String? = store.getData(key)

    @JavascriptInterface
    fun set(key: String, value: String) {
        store.setData(key, value)
    }

    @JavascriptInterface
    fun remove(key: String) {
        store.deleteData(key)
    }

    @JavascriptInterface
    fun keys(): String = org.json.JSONArray(store.listData()).toString()

    @JavascriptInterface
    fun all(): String {
        val obj = org.json.JSONObject()
        store.listData().forEach { key -> obj.put(key, store.getData(key) ?: "") }
        return obj.toString()
    }
}

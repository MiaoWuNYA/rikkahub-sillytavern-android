package me.rerere.rikkahub.plugin.manager

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import me.rerere.rikkahub.plugin.loader.PluginLoader
import me.rerere.rikkahub.plugin.model.PluginFolder
import me.rerere.rikkahub.plugin.model.PluginFrontendPayload
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.plugin.model.PluginManifest
import me.rerere.rikkahub.plugin.model.PluginScope
import me.rerere.rikkahub.plugin.model.isLocalFrontendEntry
import me.rerere.rikkahub.plugin.provider.PluginProviderRegistry
import me.rerere.rikkahub.plugin.repository.PluginRepository
import me.rerere.rikkahub.plugin.runtime.PluginRegexRegistry
import me.rerere.rikkahub.plugin.scanner.PluginScanner
import me.rerere.rikkahub.plugin.settings.settingsPlugins
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.uuid.Uuid

private fun safeResolve(dir: File, relativePath: String): File {
    val base = dir.canonicalFile
    val target = File(base, relativePath).canonicalFile
    require(target.path == base.path || target.path.startsWith(base.path + File.separator)) {
        "路径越出插件目录: $relativePath"
    }
    return target
}

internal object PluginFrontendScripts {
    fun build(plugins: List<PluginInfo>, assistantId: Uuid): String {
        val json = Json
        val payload = plugins.filter { it.isActiveFor(assistantId) }.flatMap { info ->
            val frontend = info.manifest.frontend ?: return@flatMap emptyList()
            fun readEntry(entry: String): String? = runCatching {
                require(isLocalFrontendEntry(entry))
                val file = safeResolve(info.directory, entry)
                require(file.isFile && file.length() <= PluginManager.MAX_FRONTEND_SCRIPT_BYTES)
                file.readText()
            }.getOrNull()

            // 沿用前端脚本协议，CSS 只作为字符串写入 style，不拼接到 HTML。
            val styles = frontend.styles.mapNotNull { style ->
                val css = readEntry(style.entry) ?: return@mapNotNull null
                val key = info.manifest.id + "::style::" + style.id.ifBlank { style.entry }
                PluginFrontendPayload(
                    id = key,
                    pluginId = info.manifest.id,
                    pluginName = info.manifest.name,
                    name = style.name.ifBlank { style.entry },
                    source = """
                        (() => {
                          const id = ${json.encodeToString("rikka-style-$key")};
                          const node = document.getElementById(id) || document.createElement('style');
                          if (node.tagName !== 'STYLE') return;
                          node.id = id;
                          node.textContent = ${json.encodeToString(css)};
                          if (!node.parentNode) (document.head || document.documentElement).appendChild(node);
                        })();
                    """.trimIndent().replace("<", "\\u003c"),
                )
            }
            styles + frontend.scripts
                .filter { it.enabled && it.entry.isNotBlank() && it.scriptKey() !in info.disabledFrontendScripts }
                .mapNotNull { script ->
                    val source = readEntry(script.entry) ?: return@mapNotNull null
                    PluginFrontendPayload(
                        id = info.manifest.id + "::" + script.scriptKey(),
                        pluginId = info.manifest.id,
                        pluginName = info.manifest.name,
                        name = script.name.ifBlank { File(script.entry).nameWithoutExtension },
                        info = script.info,
                        source = source,
                        buttons = script.buttons,
                    )
                }
        }
        return json.encodeToString(payload)
    }
}

/**
 * 插件管理器
 * 统一管理插件的生命周期
 */
class PluginManager(
    private val context: Context,
    private val scanner: PluginScanner,
    private val loader: PluginLoader,
    private val repository: PluginRepository,
    private val providerRegistry: PluginProviderRegistry? = null,
    private val settingsService: me.rerere.rikkahub.plugin.settings.PluginSettingsService? = null,
) {
    companion object {
        /** 单个前端脚本体积上限：整包扩展动辄数 MB，注入 WebView 会卡死页面。 */
        const val MAX_FRONTEND_SCRIPT_BYTES = 1024 * 1024

        private const val MAX_READ_BYTES = 512 * 1024
    }

    /** 调用插件导出的函数（详情页数据卡片用）。 */
    suspend fun callExport(pluginId: String, functionName: String): Result<JsonElement> =
        loader.callExport(pluginId, functionName, kotlinx.serialization.json.JsonObject(emptyMap()))

    /** 汇总启用插件的前端脚本，供前端卡 WebView 注入。 */
    suspend fun buildFrontendScriptsJson(assistantId: Uuid): String = withContext(Dispatchers.IO) {
        awaitInitialization()
        PluginFrontendScripts.build(_plugins.value, assistantId)
    }

    private val _plugins = MutableStateFlow<List<PluginInfo>>(emptyList())
    val plugins: StateFlow<List<PluginInfo>> = _plugins.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _folders = MutableStateFlow<List<PluginFolder>>(emptyList())
    val folders: StateFlow<List<PluginFolder>> = _folders.asStateFlow()

    /**
     * 用于跟踪首次初始化是否完成
     * 解决竞态条件：ChatService 在插件还没加载完时就调用 getTools()
     */
    private val initializationDeferred = CompletableDeferred<Unit>()

    private val lifecycleMutex = Mutex()
    private var startupReconcileDone = false

    init {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                refreshFolders()
                refreshPlugins()
            } finally {
                initializationDeferred.complete(Unit)
            }
        }
    }

    /**
     * 等待插件初始化完成
     * 在需要确保插件已加载的场景调用（如 ChatService 发送消息前）
     */
    suspend fun awaitInitialization() {
        initializationDeferred.await()
    }

    private suspend fun <T> serialized(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock { block() }
    }

    /** 返回本次刷新结果；目录扫描失败时返回 null，并保留上次发布的状态。 */
    suspend fun refreshPlugins(forceAll: Boolean = true): List<PluginInfo>? =
        serialized { refreshLocked(forceAll = forceAll) }

    private var revision = 0L

    private suspend fun refreshLocked(forceAll: Boolean = false, changedId: String? = null): List<PluginInfo>? {
        _isLoading.value = true
        try {
            val scannedPlugins = scanner.scanPluginsOrNull() ?: return null
            val previous = _plugins.value.associateBy { it.manifest.id }
            val nextRevision = ++revision
            val assignments = repository.getFolderAssignments()
            val pluginsWithConfig = scannedPlugins.map { plugin ->
                val savedConfig = repository.getPluginConfig(plugin.manifest.id)
                val isEnabled = repository.isPluginEnabled(plugin.manifest.id)
                val folderId = assignments[plugin.manifest.id]
                val disabledScripts = repository.getDisabledFrontendScripts(plugin.manifest.id)
                plugin.copy(
                    config = savedConfig,
                    isEnabled = isEnabled,
                    scope = repository.getPluginScope(plugin.manifest.id),
                    folderId = folderId,
                    disabledFrontendScripts = disabledScripts,
                    fileRevision = plugin.refreshRevision(previous[plugin.manifest.id], nextRevision, forceAll, changedId),
                )
            }
            val active = pluginsWithConfig.filter { it.isEnabled && it.loadError == null }
            val activeIds = active.mapTo(mutableSetOf()) { it.manifest.id }
            loader.getAllLoadedPlugins().filter { it.id !in activeIds }.forEach { loader.unloadPlugin(it.id) }
            // 沙箱加载完成后一次发布，避免前端在加载失败前短暂注入新脚本。
            val refreshed = pluginsWithConfig.map { plugin ->
                if (!plugin.isEnabled || plugin.loadError != null) return@map plugin
                // loadPlugin 在 QuickJS 线程内先销毁旧沙箱。持锁期间不能再调用公开刷新方法。
                val loaded = loader.getLoadedPlugin(plugin.manifest.id)?.info
                if (loaded == null || loaded.fileRevision != plugin.fileRevision) {
                    loadPlugin(plugin)
                } else {
                    if (loaded.scope != plugin.scope) loader.updateScope(plugin.manifest.id, plugin.scope)
                    plugin
                }
            }
            PluginRegexRegistry.update(refreshed)
            _plugins.value = refreshed
            providerRegistry?.sync(refreshed)
            settingsService?.let { service ->
                service.reconcile(settingsPlugins(_plugins.value), startup = !startupReconcileDone)
                startupReconcileDone = true
            }
            return refreshed
        } finally {
            _isLoading.value = false
        }
    }

    private suspend fun refreshFolders() {
        _folders.value = repository.getFolders().sortedBy { it.sortOrder }
    }

    private suspend fun loadPlugin(plugin: PluginInfo): PluginInfo {
        // 失败时保留启用状态，下一次刷新继续尝试。
        val error = loader.loadPlugin(plugin).exceptionOrNull()
        return plugin.copy(loadError = error?.let { it.message ?: it.javaClass.simpleName })
    }

    /**
     * 预览插件（不解压到插件目录，仅解析 manifest）
     */
    suspend fun previewPlugin(uri: Uri): Result<Pair<PluginManifest, File>> {
        return try {
            scanner.previewFromZip(uri)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 确认导入插件（在 previewPlugin 后调用）
     */
    suspend fun confirmImport(manifest: PluginManifest, tempDir: File): Result<PluginInfo> {
        return serialized {
            try {
                val result = scanner.completeImport(manifest, tempDir)
                result.fold(
                    onSuccess = { pluginInfo ->
                        repository.savePlugin(pluginInfo)
                        refreshLocked(changedId = pluginInfo.manifest.id)
                        Result.success(pluginInfo)
                    },
                    onFailure = { error -> Result.failure(error) }
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun importPlugin(uri: Uri, folderId: String? = null): Result<PluginInfo> {
        return serialized {
            try {
                val result = scanner.previewFromZip(uri).fold(
                    onSuccess = { (manifest, tempDir) ->
                        scanner.completeImport(manifest, tempDir)
                    },
                    onFailure = { error -> Result.failure(error) }
                )
                result.fold(
                    onSuccess = { pluginInfo ->
                        repository.savePlugin(pluginInfo)
                        if (folderId != null) {
                            repository.setPluginFolder(pluginInfo.manifest.id, folderId)
                        }
                        refreshLocked(changedId = pluginInfo.manifest.id)
                        Result.success(pluginInfo)
                    },
                    onFailure = { error -> Result.failure(error) }
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun deletePlugin(pluginId: String): Boolean {
        return serialized {
            try {
                loader.unloadPlugin(pluginId)
                val deleted = scanner.deletePlugin(pluginId)
                repository.removePlugin(pluginId)
                repository.setPluginFolder(pluginId, null)
                refreshLocked()
                deleted
            } catch (e: Exception) {
                false
            }
        }
    }

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
        isLenient = true
    }

    private fun sanitizePluginId(raw: String): String {
        val id = raw.trim().lowercase().replace(Regex("[^a-z0-9._-]"), "-").trim('-', '.')
        require(id.isNotBlank()) { "插件 id 不能为空" }
        return id
    }

    private fun requirePluginDir(pluginId: String): File {
        val info = _plugins.value.find { it.manifest.id == pluginId }
        val dir = info?.directory ?: File(scanner.pluginsDir, pluginId)
        require(dir.isDirectory) { "插件不存在: $pluginId" }
        return dir
    }

    /** 新建插件目录与 manifest.json，返回扫描后的插件信息 */
    suspend fun createPlugin(
        id: String,
        name: String,
        description: String,
        icon: String = "🧩",
        author: String = "user",
        entry: String = "index.js",
    ): Result<PluginInfo> = serialized {
        runCatching {
            val safeId = sanitizePluginId(id)
            val dir = File(scanner.pluginsDir, safeId)
            require(!dir.exists()) { "插件已存在: $safeId" }
            require(dir.mkdirs()) { "无法创建插件目录: ${dir.absolutePath}" }
            val manifest = PluginManifest(
                id = safeId,
                name = name.ifBlank { safeId },
                description = description,
                version = "1.0.0",
                author = author.ifBlank { "user" },
                icon = icon.ifBlank { "🧩" },
                entry = entry,
            )
            File(dir, PluginScanner.MANIFEST_FILE).writeText(prettyJson.encodeToString(manifest))
            refreshLocked()
            _plugins.value.find { it.manifest.id == safeId } ?: error("插件创建后未能扫描到: $safeId")
        }
    }

    /** 任意资源都可能被小程序引用；写入后只强制重载目标插件。 */
    suspend fun writePluginFile(pluginId: String, relativePath: String, content: String): Result<File> =
        serialized {
            runCatching {
                val dir = requirePluginDir(pluginId)
                val target = safeResolve(dir, relativePath)
                target.parentFile?.mkdirs()
                target.writeText(content)
                refreshLocked(changedId = pluginId)
                target
            }
        }

    suspend fun readPluginFile(pluginId: String, relativePath: String = PluginScanner.MANIFEST_FILE): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = requirePluginDir(pluginId)
                val target = safeResolve(dir, relativePath)
                require(target.isFile) { "文件不存在: $relativePath" }
                require(target.length() <= MAX_READ_BYTES) { "文件过大: ${target.length()} bytes" }
                target.readText()
            }
        }

    suspend fun listPluginFiles(pluginId: String): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = requirePluginDir(pluginId)
            dir.walkTopDown()
                .filter { it.isFile }
                .map { it.relativeTo(dir).invariantSeparatorsPath + " (${it.length()}B)" }
                .sorted()
                .toList()
        }
    }

    /** 打包插件目录为 zip，返回缓存里的文件路径，供分享或再次导入 */
    suspend fun exportPlugin(pluginId: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val info = _plugins.value.find { it.manifest.id == pluginId } ?: error("插件不存在: $pluginId")
            val dir = info.directory
            require(dir.isDirectory) { "插件目录不存在: ${dir.absolutePath}" }
            val outDir = File(context.cacheDir, "plugin_exports").apply { mkdirs() }
            val name = "${sanitizePluginId(pluginId)}-${info.manifest.version.ifBlank { "1.0.0" }}.zip"
            val zipFile = File(outDir, name)
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                dir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val entryName = file.relativeTo(dir).invariantSeparatorsPath
                    zos.putNextEntry(ZipEntry(entryName))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            zipFile
        }
    }

    /** 从本地 zip 路径导入插件（供 AI 与文件管理器共用） */
    suspend fun importPluginFromPath(path: String): Result<PluginInfo> {
        val file = File(path)
        if (!file.isFile) return Result.failure(IllegalArgumentException("文件不存在: $path"))
        return importPlugin(Uri.fromFile(file))
    }

    suspend fun togglePlugin(pluginId: String, enabled: Boolean) {
        serialized<Unit> {
            if (_plugins.value.none { it.manifest.id == pluginId }) return@serialized
            repository.setPluginEnabled(pluginId, enabled)
            // 即使目录暂时无法扫描，关闭总开关也应撤下已发布的聊天入口和正则。
            if (!enabled) {
                updatePluginState(pluginId) { it.copy(isEnabled = false) }
                PluginRegexRegistry.update(_plugins.value)
            }
            loader.unloadPlugin(pluginId)
            refreshLocked()
        }
    }

    /** 改变聊天范围不重启沙箱，也不重新应用全局设置补丁和供应商。 */
    suspend fun setPluginScope(pluginId: String, scope: PluginScope) {
        serialized {
            val plugin = getPlugin(pluginId) ?: return@serialized
            if (plugin.scope == scope) return@serialized
            repository.setPluginScope(pluginId, scope)
            loader.updateScope(pluginId, scope)
            updatePluginState(pluginId) { it.copy(scope = scope) }
            PluginRegexRegistry.update(_plugins.value)
        }
    }

    suspend fun updatePluginConfig(pluginId: String, config: Map<String, JsonElement>) {
        serialized {
            repository.savePluginConfig(pluginId, config)
            updatePluginState(pluginId) { it.copy(config = config) }
            val plugin = _plugins.value.find { it.manifest.id == pluginId }
            if (plugin?.isEnabled == true) {
                loader.unloadPlugin(pluginId)
                val loaded = loadPlugin(plugin)
                updatePluginState(pluginId) { it.copy(loadError = loaded.loadError) }
                PluginRegexRegistry.update(_plugins.value)
            }
            // 声明里的 ${config.x} 可能正是代理、密钥，配置一改供应商就得跟着刷新
            providerRegistry?.sync(_plugins.value)
            settingsService?.reconcile(settingsPlugins(_plugins.value), startup = false)
        }
    }

    /** 单独启用/停用某个前端脚本（不重新加载插件，只在下次下发时生效）。 */
    suspend fun setFrontendScriptEnabled(pluginId: String, scriptKey: String, enabled: Boolean) {
        serialized {
            repository.setFrontendScriptEnabled(pluginId, scriptKey, enabled)
            updatePluginState(pluginId) { info ->
                val next = info.disabledFrontendScripts.toMutableSet()
                if (enabled) next.remove(scriptKey) else next.add(scriptKey)
                info.copy(disabledFrontendScripts = next)
            }
        }
    }

    suspend fun getPluginConfig(pluginId: String): Map<String, JsonElement> {
        return repository.getPluginConfig(pluginId)
    }

    fun getPluginsDirectory(): File = scanner.pluginsDir

    fun getPlugin(pluginId: String): PluginInfo? = _plugins.value.find { it.manifest.id == pluginId }

    suspend fun reloadAllPlugins() = refreshPlugins()

    internal suspend fun pendingRestarts(): Set<String> = serialized {
        settingsService?.pendingRestarts(_plugins.value).orEmpty()
    }

    /**
     * 调用插件工具函数（代理到 PluginLoader）
     */
    suspend fun callTool(pluginId: String, toolName: String, params: JsonElement, assistantId: Uuid): Result<JsonElement> {
        return loader.callTool(pluginId, toolName, params, assistantId)
    }

    suspend fun createFolder(name: String): PluginFolder {
        val folder = repository.addFolder(name)
        refreshFolders()
        return folder
    }

    suspend fun renameFolder(folderId: String, newName: String) {
        repository.renameFolder(folderId, newName)
        refreshFolders()
    }

    suspend fun deleteFolder(folderId: String) {
        repository.deleteFolder(folderId)
        refreshFolders()
        refreshPlugins()
    }

    suspend fun movePluginToFolder(pluginId: String, folderId: String?) {
        repository.setPluginFolder(pluginId, folderId)
        updatePluginState(pluginId) { it.copy(folderId = folderId) }
    }

    fun getPluginsByFolder(folderId: String?): List<PluginInfo> {
        return _plugins.value.filter { it.folderId == folderId }
    }

    private fun updatePluginState(pluginId: String, transform: (PluginInfo) -> PluginInfo) {
        _plugins.update { plugins ->
            plugins.map { plugin -> if (plugin.manifest.id == pluginId) transform(plugin) else plugin }
        }
    }
}

internal fun PluginInfo.refreshRevision(previous: PluginInfo?, next: Long, forceAll: Boolean, changedId: String?): Long =
    if (forceAll || changedId == manifest.id || previous == null ||
        previous.manifest != manifest || previous.directory != directory
    ) next else previous.fileRevision

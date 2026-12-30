package me.rerere.rikkahub.plugin.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import me.rerere.rikkahub.data.datastore.SettingsPatcher
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.plugin.model.PluginManifest
import me.rerere.rikkahub.plugin.model.PluginSettingPatch
import me.rerere.rikkahub.plugin.repository.PluginRepository
import me.rerere.rikkahub.plugin.scanner.PluginScanner
import me.rerere.rikkahub.utils.JsonInstant
import java.io.File

/**
 * 插件设置补丁：把插件声明的设置写进应用设置，并记录基线用于回滚。
 *
 * 基线存在插件仓库（DataStore）而不是插件目录：用户删掉插件目录就能救砖，
 * 下次启动时 [reconcile] 会把改动回滚到基线。
 */
class PluginSettingsService(
    private val settingsStore: SettingsStore,
    private val repository: PluginRepository,
    private val scanner: PluginScanner,
) {
    companion object {
        const val SYSTEM_TWEAKS_ID = "system-tweaks"
        private const val BASELINE_PREFIX = "plugin_settings_baseline_"
        private const val APPLIED_PREFIX = "plugin_settings_applied_"
        private const val INDEX_KEY = "plugin_settings_index"
        private const val APPEARANCE_KEY = "plugin_settings_appearance_v1"
    }

    private val mutex = Mutex()
    private val manuallyRestored = mutableSetOf<String>()

    suspend fun reconcile(plugins: List<PluginInfo>, startup: Boolean = false) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val enabled = settingsPlugins(plugins).associateBy { it.manifest.id }
            manuallyRestored.retainAll(enabled.keys)
            val active = enabled - manuallyRestored
            val requests = active.mapValues { appearanceValues(it.value) }.filterValues { it.isNotEmpty() }
            val previous = appearanceState()
            if (previous.requests != requests) updateAppearance(previous, requests)

            // 非外观补丁（包括已卸载插件的旧基线）只在启动时处理。
            if (startup) {
                val cold = active.mapValues { (_, plugin) ->
                    plugin.copy(manifest = plugin.manifest.copy(
                        settings = plugin.manifest.settings.filterNot { isAppearancePath(it.path) },
                    ))
                }.filterValues { it.manifest.settings.isNotEmpty() }
                for (id in indexedPluginIds() - cold.keys) restoreCold(id)
                for (plugin in cold.values) applyCold(plugin)
            }
        }
    }

    // 比较实际已应用的记录，才能识别已删除插件和已移除补丁的待回滚状态。
    internal suspend fun pendingRestarts(plugins: List<PluginInfo>): Set<String> = mutex.withLock {
        val applied = indexedPluginIds().associateWith { repository.getMeta(APPLIED_PREFIX + it) }
        pendingColdRestarts(plugins, applied)
    }

    private suspend fun appearanceState(): AppearanceState {
        repository.getMeta(APPEARANCE_KEY)?.let { return JsonInstant.decodeFromString<AppearanceState>(it) }
        // 旧版只保存了基线和 version#path=value|...。无法确认旧写入值时保留用户当前值。
        val original = mutableMapOf<String, JsonElement>()
        val applied = mutableMapOf<String, JsonElement>()
        for (id in indexedPluginIds()) {
            val raw = repository.getMeta(BASELINE_PREFIX + id) ?: continue
            val baseline = JsonInstant.decodeFromString<JsonObject>(raw).filterKeys(::isAppearancePath)
            for ((path, value) in baseline) original.putIfAbsent(path, value)
            val fingerprint = repository.getMeta(APPLIED_PREFIX + id) ?: continue
            for (item in fingerprint.substringAfter('#', "").split('|')) {
                val path = item.substringBefore('=')
                if (path !in baseline) continue
                val value = runCatching { JsonInstant.parseToJsonElement(item.substringAfter('=')) }.getOrNull()
                if (value != null) applied[path] = value
            }
        }
        return AppearanceState(baseline = JsonObject(original), applied = JsonObject(applied))
    }

    private suspend fun updateAppearance(previous: AppearanceState, requests: Map<String, JsonObject>) {
        var state = previous
        settingsStore.update { current ->
            val tree = SettingsPatcher.encode(current)
            val (updated, next) = previous.transition(tree, requests)
            state = next
            if (updated === tree) current else SettingsPatcher.decode(updated)
        }
        repository.putMeta(APPEARANCE_KEY, JsonInstant.encodeToString(state))
    }

    private suspend fun applyCold(plugin: PluginInfo) {
        val patches = plugin.manifest.settings
        // 同一份补丁只应用一次：之后用户手改设置不会被插件拉回去
        val fingerprint = plugin.manifest.coldFingerprint() ?: return
        if (repository.getMeta(APPLIED_PREFIX + plugin.manifest.id) == fingerprint) return
        val baselineKey = BASELINE_PREFIX + plugin.manifest.id
        val baseline = repository.getMeta(baselineKey)
            ?.let { runCatching { JsonInstant.decodeFromString<JsonObject>(it) }.getOrNull() }
            ?: JsonObject(emptyMap())
        var nextBaseline = baseline
        settingsStore.update { current ->
            var tree: JsonObject = SettingsPatcher.encode(current)
            patches.forEach { patch ->
                if (!nextBaseline.containsKey(patch.path)) {
                    runCatching { SettingsPatcher.read(tree, patch.path) }
                        .getOrNull()
                        ?.let { nextBaseline = JsonObject(nextBaseline + (patch.path to it)) }
                }
                tree = runCatching { SettingsPatcher.write(tree, patch.path, patch.value) as JsonObject }
                    .getOrElse { error ->
                        android.util.Log.w("PluginSettings", "bad patch ${patch.path}: ${error.message}")
                        tree
                    }
            }
            SettingsPatcher.decode(tree)
        }
        repository.putMeta(baselineKey, JsonInstant.encodeToString(nextBaseline))
        repository.putMeta(APPLIED_PREFIX + plugin.manifest.id, fingerprint)
        val indexed = indexedPluginIds()
        if (plugin.manifest.id !in indexed) {
            repository.putMeta(INDEX_KEY, (indexed + plugin.manifest.id).joinToString("\n"))
        }
    }

    /** 回滚某个插件改过的设置 */
    suspend fun restorePlugin(pluginId: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val previous = appearanceState()
            val hasAppearance = pluginId in previous.requests
            if (hasAppearance) {
                updateAppearance(previous, previous.requests - pluginId)
                manuallyRestored.add(pluginId)
            }
            restoreCold(pluginId) || hasAppearance
        }
    }

    private suspend fun restoreCold(pluginId: String): Boolean {
        val baselineKey = BASELINE_PREFIX + pluginId
        val baseline = repository.getMeta(baselineKey)
            ?.let { JsonInstant.decodeFromString<JsonObject>(it) }
            ?.filterNot { isAppearancePath(it.key) }.orEmpty()
        if (baseline.isNotEmpty()) settingsStore.update { current ->
            var tree: JsonObject = SettingsPatcher.encode(current)
            baseline.forEach { (path, value) ->
                tree = runCatching { SettingsPatcher.write(tree, path, value) as JsonObject }.getOrElse { tree }
            }
            SettingsPatcher.decode(tree)
        }
        repository.removeMeta(baselineKey)
        repository.removeMeta(APPLIED_PREFIX + pluginId)
        val indexed = indexedPluginIds() - pluginId
        repository.putMeta(INDEX_KEY, indexed.joinToString("\n"))
        return baseline.isNotEmpty()
    }

    /**
     * 把一次设置改动记进 system-tweaks 插件，用户删掉这个插件目录即可回滚。
     * 返回插件是否可用（manifest 写入失败时不阻塞设置本身生效）。
     */
    suspend fun recordIntent(path: String, value: JsonElement): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(scanner.pluginsDir, SYSTEM_TWEAKS_ID)
            val created = !dir.isDirectory
            dir.mkdirs()
            val manifestFile = File(dir, PluginScanner.MANIFEST_FILE)
            val manifest = if (manifestFile.isFile) {
                runCatching { JsonInstant.decodeFromString<PluginManifest>(manifestFile.readText()) }.getOrNull()
            } else {
                null
            }
            val base = manifest ?: PluginManifest(
                id = SYSTEM_TWEAKS_ID,
                name = "系统调优",
                description = "由 AI 修改设置时自动生成的补丁包，删掉它并重启即可回滚",
                version = "1.0.0",
                author = "RikkaHub",
                icon = "🛠️",
            )
            // 只留最后一次改动：重复应用会把用户之后的手动修改覆盖回去
            val merged = listOf(PluginSettingPatch(path = path, value = value))
            val next = base.copy(settings = merged)
            manifestFile.writeText(JsonInstant.encodeToString(next))
            created
        }.getOrElse { false }
    }

    private suspend fun indexedPluginIds(): List<String> =
        repository.getMeta(INDEX_KEY)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
}

private fun PluginManifest.coldFingerprint(): String? {
    val cold = settings.filterNot { isAppearancePath(it.path) }
    if (cold.isEmpty()) return null
    return version + "#" + cold.joinToString("|") { "${it.path}=${it.value}" }
}

internal fun pendingColdRestarts(plugins: List<PluginInfo>, applied: Map<String, String?>): Set<String> {
    val desired = settingsPlugins(plugins).mapNotNull { plugin ->
        plugin.manifest.coldFingerprint()?.let { plugin.manifest.id to it }
    }.toMap()
    return (desired.keys + applied.keys).filterTo(mutableSetOf()) { desired[it] != applied[it] }
}

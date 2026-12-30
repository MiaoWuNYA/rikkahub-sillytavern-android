package me.rerere.rikkahub.data.st.runtime

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.rikkahub.data.st.macro.JsNumberNormalizer
import me.rerere.rikkahub.data.st.macro.MacroVarKeyOps

/**
 * 酒馆变量存储（ST / JS-Slash-Runner / MVU 语义）。
 *
 * 作用域对齐 SillyTavern：
 * - global → `extension_settings.variables.global`
 * - chat   → `chat_metadata.variables`（键为 conversationId）
 * - message 级（`chat[i].variables[swipe]`）由消息桥在 JS 侧按只读视图提供。
 *
 * 形态为 JSON 树（支持嵌套对象/数组，JSON Patch 可作用于任意路径），
 * 内存同步读写（宏引擎/输出变压器直接调用）+ 去抖异步落盘
 * （`filesDir/st_runtime/vars.json`）。
 */
object TavernVariableStore {
    private val json = Json { ignoreUnknownKeys = true }
    internal const val MAX_KEYS_PER_SCOPE = 5000
    private const val FLUSH_DEBOUNCE_MS = 800L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    @Volatile private var file: File? = null
    @Volatile private var loaded = false
    @Volatile private var dirty = false
    private var flushJob: Job? = null

    /** conversationId → 变量树 */
    private val chats = linkedMapOf<String, LinkedHashMap<String, JsonElement>>()
    private val global = linkedMapOf<String, JsonElement>()

    /** 记录已在运行时同步/初始化过的会话与全局标志，以及显式删除墓碑，防止从旧 Settings 快照复活已删除变量 */
    private val initializedChats = linkedSetOf<String>()
    @Volatile private var globalInitialized = false
    private val deletedChatKeys = linkedMapOf<String, LinkedHashSet<String>>()
    private val deletedGlobalKeys = linkedSetOf<String>()

    /** 变量变更原子递增版本号（供 StRegexTextCache 等显示层感知变量变化自动刷新缓存） */
    // -1 仅代表尚未加载。旧快照的合法版本 0 也必须使展示缓存失效。
    private val _mutationVersion = MutableStateFlow(-1L)
    val changes = _mutationVersion.asStateFlow()
    val mutationVersion: Long
        get() = _mutationVersion.value

    private val committedTurns = linkedMapOf<String, Set<String>>()
    private val legacyConflicts = linkedMapOf<String, JsonObject>()

    /** 扩展作用域变量树（`char:<id>` / `preset:<name>` / `script:<id>` 等独立隔离存储）。 */
    private val scoped = linkedMapOf<String, LinkedHashMap<String, JsonElement>>()

    /** conversationId → 消息级变量（`chat[i].variables[swipe]` 数组套数组，JSON 原样透传）。 */
    private val messageVars = linkedMapOf<String, JsonElement>()

    private fun varsFile(context: Context): File =
        File(context.filesDir, "st_runtime/vars.json")

    // ==================== 生命周期 ====================

    fun ensureInitialized(context: Context) {
        // The version is published last, after the snapshot and write guard are ready.
        if (mutationVersion >= 0L) return
        initialize(varsFile(context.applicationContext))
    }

    internal fun initialize(target: File) {
        synchronized(lock) {
            if (loaded) return
            // Never replace an unreadable snapshot with a fresh, empty store.
            val root = if (target.exists()) {
                val payload = target.readBytes().decodeToString(throwOnInvalidSequence = true)
                TavernVariableSnapshot.decode(payload)
            } else TavernVariableSnapshot(global = JsonObject(emptyMap()))
            restoreLocked(root)
            file = target
            loaded = true
            _mutationVersion.value = root.mutationVersion
        }
    }

    fun validateSnapshot(payload: String) {
        TavernVariableSnapshot.decode(payload)
    }

    private fun restoreLocked(root: TavernVariableSnapshot) {
        clearContainersLocked()
        global.putAll(root.global)
        root.chats.forEach { (id, vars) -> chats[id] = LinkedHashMap(vars) }
        root.scoped.forEach { (id, vars) -> scoped[id] = LinkedHashMap(vars) }
        messageVars.putAll(root.messageVars)
        globalInitialized = root.globalInitialized
        initializedChats.addAll(root.initializedChats)
        deletedGlobalKeys.addAll(root.deletedGlobalKeys)
        root.deletedChatKeys.forEach { (id, keys) -> deletedChatKeys[id] = LinkedHashSet(keys) }
        committedTurns.putAll(root.committedTurns)
        legacyConflicts.putAll(root.legacyConflicts)
    }

    /** Merge legacy strings only once. Keep both values for conflicts without logging either. */
    fun importLegacy(legacyGlobal: Map<String, String>, legacyChats: Map<String, Map<String, String>>): Int =
        synchronized(lock) {
            requireLoaded()
            var changed = false
            var conflicts = 0
            fun migrate(id: String?, values: Map<String, String>) {
                val target = if (id == null) global else chats.getOrPut(id) { linkedMapOf() }
                val copies = linkedMapOf<String, JsonElement>()
                values.forEach { (key, raw) ->
                    if (isDeleted(id, key)) return@forEach
                    val old = JsonPrimitive(raw)
                    val runtime = target[key]
                    if (runtime == null) target[key] = old
                    else if (runtime != old) {
                        copies[key] = JsonObject(mapOf("runtime" to runtime, "legacy" to old))
                        conflicts++
                    }
                }
                if (copies.isNotEmpty()) legacyConflicts[id ?: "global"] = JsonObject(copies)
                changed = true
            }
            if (!globalInitialized) {
                migrate(null, legacyGlobal)
                globalInitialized = true
            }
            legacyChats.forEach { (id, vars) -> if (initializedChats.add(id)) migrate(id, vars) }
            if (changed) markDirtyLocked()
            conflicts
        }

    // ==================== 读（返回副本，树只读语义） ====================

    fun getGlobal(): JsonObject = synchronized(lock) { JsonObject(global.toMap()) }

    fun getChat(chatKey: String): JsonObject = synchronized(lock) {
        JsonObject(chats[chatKey]?.toMap() ?: emptyMap())
    }

    /** 读取独立作用域变量（`char:<id>` / `preset:<name>` / `script:<id>`）。 */
    fun getScoped(scopeKey: String): JsonObject = synchronized(lock) {
        val normKey = scopeKey.trim()
        if (normKey.isEmpty()) return@synchronized JsonObject(emptyMap())
        JsonObject(scoped[normKey]?.toMap() ?: emptyMap())
    }

    /** 消息级变量（JSR `chat[i].variables[swipe]` 原样 JSON，数组套数组）。 */
    fun getMessageVars(chatKey: String): JsonElement = synchronized(lock) {
        messageVars[chatKey] ?: JsonArray(emptyList())
    }

    fun replaceMessageVars(chatKey: String, element: JsonElement) = synchronized(lock) {
        requireLoaded()
        messageVars[chatKey] = element
        markDirtyLocked()
    }

    internal fun replaceMessageVarsIfCurrent(chatKey: String, expected: JsonArray, rows: JsonArray): Boolean =
        synchronized(lock) {
            requireLoaded()
            if (getMessageVars(chatKey) != expected) return false
            if (rows != expected) replaceMessageVars(chatKey, rows)
            true
        }

    internal fun updateMessageVars(chatKey: String, edit: (JsonArray) -> JsonArray) = synchronized(lock) {
        requireLoaded()
        val current = getMessageVars(chatKey) as? JsonArray ?: JsonArray(emptyList())
        val next = edit(current)
        if (next != current) replaceMessageVars(chatKey, next)
    }

    /** 供提示词渲染等场景使用：树 → 字符串化视图（顶层键）。 */
    fun getChatAsStringMap(chatKey: String): Map<String, String> = synchronized(lock) {
        chats[chatKey]?.mapValues { (_, v) -> stringify(v) } ?: emptyMap()
    }

    fun isGlobalInitialized(): Boolean = synchronized(lock) { globalInitialized }

    fun isChatInitialized(chatKey: String): Boolean = synchronized(lock) { chatKey in initializedChats }

    fun isDeleted(chatKey: String?, name: String): Boolean = synchronized(lock) {
        if (chatKey == null) name in deletedGlobalKeys else deletedChatKeys[chatKey]?.contains(name) == true
    }

    fun clearForTest() = synchronized(lock) {
        flushJob?.cancel()
        flushJob = null
        file = null
        loaded = false
        dirty = false
        clearContainersLocked()
        _mutationVersion.value = -1L
    }

    private fun clearContainersLocked() {
        committedTurns.clear()
        legacyConflicts.clear()
        chats.clear()
        global.clear()
        scoped.clear()
        messageVars.clear()
        initializedChats.clear()
        globalInitialized = false
        deletedChatKeys.clear()
        deletedGlobalKeys.clear()
    }

    // ==================== 写 ====================

    private fun requireLoaded() = check(loaded) { "Tavern variables not loaded" }

    fun replaceGlobal(obj: JsonObject) = synchronized(lock) {
        requireLoaded()
        require(obj.size <= MAX_KEYS_PER_SCOPE) { "Too many Tavern variables" }
        globalInitialized = true
        deletedGlobalKeys.addAll(global.keys - obj.keys)
        global.clear()
        global.putAll(obj)
        deletedGlobalKeys.removeAll(obj.keys)
        markDirtyLocked()
    }

    fun replaceChat(chatKey: String, obj: JsonObject) = synchronized(lock) {
        requireLoaded()
        require(obj.size <= MAX_KEYS_PER_SCOPE) { "Too many Tavern variables" }
        initializedChats.add(chatKey)
        val map = LinkedHashMap(obj)
        val removed = chats[chatKey].orEmpty().keys - map.keys
        if (removed.isNotEmpty()) deletedChatKeys.getOrPut(chatKey) { linkedSetOf() }.addAll(removed)
        chats[chatKey] = map
        deletedChatKeys[chatKey]?.removeAll(map.keys)
        markDirtyLocked()
    }

    /** 替换独立作用域变量（`char:<id>` / `preset:<name>` / `script:<id>`）。 */
    fun replaceScoped(scopeKey: String, obj: JsonObject) = synchronized(lock) {
        requireLoaded()
        val normKey = scopeKey.trim()
        if (normKey.isEmpty()) return@synchronized
        require(obj.size <= MAX_KEYS_PER_SCOPE) { "Too many Tavern variables" }
        scoped[normKey] = LinkedHashMap(obj)
        markDirtyLocked()
    }

    // Read, merge and publish under the same lock used by native macro operations.
    internal fun mergeGlobal(base: JsonObject, edited: JsonObject) = synchronized(lock) {
        mergeEdit(base, edited, getGlobal(), ::replaceGlobal)
    }

    internal fun mergeChat(id: String, base: JsonObject, edited: JsonObject) = synchronized(lock) {
        mergeEdit(base, edited, getChat(id)) { replaceChat(id, it) }
    }

    internal fun mergeScoped(id: String, base: JsonObject, edited: JsonObject) = synchronized(lock) {
        mergeEdit(base, edited, getScoped(id)) { replaceScoped(id, it) }
    }

    private inline fun mergeEdit(
        base: JsonObject, edited: JsonObject, latest: JsonObject, publish: (JsonObject) -> Unit,
    ): JsonObject {
        requireLoaded()
        val merged = mergeRuntimeVariables(base, edited, latest)
        if (merged != latest) publish(merged)
        return merged
    }

    fun removeChat(chatKey: String) = synchronized(lock) {
        requireLoaded()
        initializedChats.add(chatKey)
        deletedChatKeys.remove(chatKey)
        chats.remove(chatKey)
        scoped.keys.removeAll { it.startsWith("webui:$chatKey:") }
        messageVars.remove(chatKey)
        committedTurns.remove(chatKey)
        legacyConflicts.remove(chatKey)
        markDirtyLocked()
    }

    // ==================== 宏适配（String 语义，对齐 ST variables.js） ====================

    fun macroGet(chatKey: String?, name: String): String? = synchronized(lock) {
        val element = if (chatKey == null) global[name] else chats[chatKey]?.get(name) ?: return null
        element?.takeUnless { it is JsonNull }?.let(::stringify)
    }

    fun macroHas(chatKey: String?, name: String): Boolean = synchronized(lock) {
        val map = if (chatKey == null) global else chats[chatKey] ?: return false
        map.containsKey(name)
    }

    fun macroSet(chatKey: String?, name: String, value: String) = synchronized(lock) {
        putLocked(chatKey, name, JsonPrimitive(value))
    }

    fun macroSetAtKey(chatKey: String?, name: String, key: String, value: String) = synchronized(lock) {
        requireLoaded()
        val current = macroGet(chatKey, name)
        val next = MacroVarKeyOps.setAtKey(current, key, value)
        if (current != next) putLocked(chatKey, name, json.parseToJsonElement(next))
    }

    private fun putLocked(chatKey: String?, name: String, value: JsonElement) {
        requireLoaded()
        val map = if (chatKey == null) global else chats.getOrPut(chatKey) { linkedMapOf() }
        require(name in map || map.size < MAX_KEYS_PER_SCOPE) { "Too many Tavern variables" }
        if (chatKey == null) {
            deletedGlobalKeys.remove(name)
        } else {
            deletedChatKeys[chatKey]?.remove(name)
        }
        map[name] = value
        markDirtyLocked()
    }

    fun macroDelete(chatKey: String?, name: String) = synchronized(lock) {
        requireLoaded()
        if (chatKey == null) {
            deletedGlobalKeys.add(name)
            global.remove(name)
        } else {
            deletedChatKeys.getOrPut(chatKey) { linkedSetOf() }.add(name)
            chats[chatKey]?.remove(name)
        }
        markDirtyLocked()
    }

    fun macroInc(chatKey: String?, name: String): String = macroAdd(chatKey, name, "1")

    fun macroDec(chatKey: String?, name: String): String = macroAdd(chatKey, name, "-1")

    /** 对齐 ST add（与 InMemoryMacroVariableStore.addImpl 完全一致）：数组 push；纯数字相加；否则字符串拼接。 */
    fun macroAdd(chatKey: String?, name: String, value: String): String = synchronized(lock) {
        val map = if (chatKey == null) global else chats[chatKey]
        val result = computeAdd(map?.get(name), value)
        putLocked(chatKey, name, result)
        stringify(result)
    }

    /** 与 InMemoryMacroVariableStore.addImpl 相同的计算逻辑（输入输出为树元素）。 */
    internal fun computeAdd(current: JsonElement?, value: String): JsonElement {
        if (current is JsonArray) return JsonArray(current + JsonPrimitive(value))
        val rawCurrent = when (current) {
            null, is JsonNull -> null
            is JsonPrimitive -> current.contentOrNull
            else -> current.toString()
        }
        // const currentValue = getLocalVariable(name) || 0;
        val currentValue: String = run {
            val normalized = rawCurrent?.let { JsNumberNormalizer.getNormalized(it) }
            if (normalized.isNullOrEmpty()) "0" else normalized
        }
        // try { const parsedValue = JSON.parse(currentValue); if (Array.isArray(...)) push }
        val parsedArray = runCatching {
            json.parseToJsonElement(currentValue) as? JsonArray
        }.getOrNull()
        if (parsedArray != null) return JsonArray(parsedArray + JsonPrimitive(value))
        val increment = JsNumberNormalizer.parse(value)
        if (increment == null || JsNumberNormalizer.parse(currentValue) == null) {
            // 字符串拼接分支：String(currentValue || '') + value
            return JsonPrimitive(falsyBase(currentValue) + value)
        }
        val newValue = JsNumberNormalizer.parse(currentValue)!! + increment
        val formatted = JsNumberNormalizer.format(newValue)
        return if (newValue.isFinite()) json.parseToJsonElement(formatted) else JsonPrimitive(formatted)
    }

    /** 模拟 JS `currentValue || ''` 的基值处理。 */
    private fun falsyBase(currentValue: String): String {
        if (currentValue.isEmpty()) return ""
        val n = JsNumberNormalizer.parse(currentValue)
        return when {
            n != null -> if (n == 0.0) "" else JsNumberNormalizer.format(n)
            else -> currentValue
        }
    }

    // ==================== 工具 ====================

    internal fun stringify(element: JsonElement): String = when (element) {
        is JsonNull -> ""
        is JsonPrimitive -> element.contentOrNull ?: element.toString()
        else -> element.toString()
    }

    // ==================== 持久化 ====================

    internal fun beginPrompt(chatId: String?, receipt: String?): PromptVariables = synchronized(lock) {
        if (receipt != null) requireLoaded()
        val token = receipt?.takeIf { chatId != null && it !in committedTurns[chatId].orEmpty() }
        PromptVariables(chatId, token, mutationVersion, getGlobal(), chatId?.let(::getChat) ?: JsonObject(emptyMap()))
    }

    /** The file and live tree change together. Disk errors leave the previous state and receipt intact. */
    internal suspend fun commitPrompt(vars: PromptVariables): Boolean {
        if (!vars.changed) return true
        return withContext(Dispatchers.IO) {
            synchronized(writeLock) commit@{
                val target = checkNotNull(file) { "Tavern variables not loaded" }
                val id = checkNotNull(vars.chatId)
                val base = synchronized(lock) {
                    if (mutationVersion != vars.revision) return@commit false
                    snapshotLocked()
                }
                val next = vars.stage(base)
                target.withPreparedSnapshot(next.encode()) { temp ->
                    synchronized(lock) publish@{
                        if (target != file || mutationVersion != vars.revision) return@publish false
                        target.publishSnapshot(temp)
                        global.clear()
                        global.putAll(next.global)
                        globalInitialized = next.globalInitialized
                        next.chats[id]?.let { chats[id] = LinkedHashMap(it) }
                        initializedChats.add(id)
                        deletedGlobalKeys.clear()
                        deletedGlobalKeys.addAll(next.deletedGlobalKeys)
                        deletedChatKeys[id] = LinkedHashSet(next.deletedChatKeys.getValue(id))
                        committedTurns[id] = next.committedTurns.getValue(id)
                        dirty = false
                        _mutationVersion.value = next.mutationVersion
                        true
                    }
                }
            }
        }
    }

    private val writeLock = Any()

    private fun markDirtyLocked() {
        _mutationVersion.value++
        dirty = true
        val target = file ?: return
        if (flushJob?.isActive == true) return
        flushJob = scope.launch {
            delay(FLUSH_DEBOUNCE_MS)
            synchronized(lock) { flushJob = null }
            runCatching { writeNow(target) }
        }
    }

    /** 立即落盘（生成结束等关键节点可主动调用）。 */
    fun flushNow() {
        val target = file ?: return
        scope.launch { runCatching { writeNow(target) } }
    }

    private fun snapshotLocked() = TavernVariableSnapshot(
        version = 2,
        global = JsonObject(global.toMap()),
        chats = chats.mapValues { JsonObject(it.value.toMap()) },
        scoped = scoped.mapValues { JsonObject(it.value.toMap()) },
        messageVars = messageVars.toMap(),
        globalInitialized = globalInitialized,
        initializedChats = initializedChats.toSet(),
        deletedGlobalKeys = deletedGlobalKeys.toSet(),
        deletedChatKeys = deletedChatKeys.mapValues { it.value.toSet() },
        mutationVersion = mutationVersion,
        committedTurns = committedTurns.toMap(),
        legacyConflicts = legacyConflicts.toMap(),
    )

    /** Capture a consistent point in time, including previously debounced mutations. */
    suspend fun flushForBackup(): String = withContext(Dispatchers.IO) {
        writeNow(checkNotNull(file) { "Tavern variables not loaded" }, force = true)
    }

    private fun writeNow(target: File, force: Boolean = false): String = synchronized(writeLock) {
        val root = synchronized(lock) {
            if (!force && (!dirty || target != file)) return ""
            snapshotLocked()
        }
        val payload = root.encode()
        target.withPreparedSnapshot(payload) { temp ->
            synchronized(lock) {
                check(file == target)
                target.publishSnapshot(temp)
                if (mutationVersion == root.mutationVersion) dirty = false
            }
        }
        payload
    }
}

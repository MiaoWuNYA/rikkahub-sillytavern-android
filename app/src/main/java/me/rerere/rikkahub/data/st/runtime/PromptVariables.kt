package me.rerere.rikkahub.data.st.runtime

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.ai.transformers.MacroVars

/** An isolated prompt evaluation. Re-evaluate on a concurrent write instead of merging stale sums. */
internal class PromptVariables(
    val chatId: String?,
    val receipt: String?,
    val revision: Long,
    global: JsonObject,
    chat: JsonObject,
) : MacroVars {
    val writable get() = receipt != null && chatId != null
    private val globals = Scope(global)
    private val locals = Scope(chat)
    val changed get() = globals.changed || locals.changed

    private class Scope(val base: JsonObject) {
        val writes = linkedMapOf<String, JsonElement?>()
        val changed get() = writes.isNotEmpty()
        operator fun get(key: String) = if (key in writes) writes[key] else base[key]
        fun values(): JsonObject {
            if (!changed) return base
            val map = base.toMutableMap()
            writes.forEach { (key, value) -> if (value == null) map.remove(key) else map[key] = value }
            require(map.size <= TavernVariableStore.MAX_KEYS_PER_SCOPE || map.size <= base.size) { "Too many Tavern variables" }
            return JsonObject(map)
        }
        fun tombstones(previous: Set<String>): Set<String> = if (!changed) previous else
            previous - writes.keys + writes.filterValues { it == null }.keys
    }

    private fun scope(key: String?): Scope {
        if (key == null) return globals
        require(key == chatId)
        return locals
    }

    override fun get(chatKey: String?, name: String): String? =
        scope(chatKey)[name]?.takeUnless { it is JsonNull }?.let(TavernVariableStore::stringify)

    override fun has(chatKey: String?, name: String) = scope(chatKey)[name] != null

    override fun set(chatKey: String?, name: String, value: String) {
        if (writable) scope(chatKey).writes[name] = JsonPrimitive(value)
    }

    override fun delete(chatKey: String?, name: String) {
        if (writable) scope(chatKey).writes[name] = null
    }

    override fun inc(chatKey: String?, name: String) = applyAdd(chatKey, name, "1")
    override fun dec(chatKey: String?, name: String) = applyAdd(chatKey, name, "-1")
    override fun add(chatKey: String?, name: String, value: String) {
        applyAdd(chatKey, name, value)
    }

    private fun applyAdd(chatKey: String?, name: String, value: String): String {
        if (!writable) return get(chatKey, name).orEmpty()
        val target = scope(chatKey)
        val next = TavernVariableStore.computeAdd(target[name], value)
        target.writes[name] = next
        return TavernVariableStore.stringify(next)
    }

    fun stage(base: TavernVariableSnapshot): TavernVariableSnapshot {
        val id = checkNotNull(chatId)
        val turns = base.committedTurns[id].orEmpty() + checkNotNull(receipt)
        return base.copy(
            global = globals.values(),
            chats = if (locals.changed) base.chats + (id to locals.values()) else base.chats,
            globalInitialized = base.globalInitialized || globals.changed,
            initializedChats = base.initializedChats + id,
            deletedGlobalKeys = globals.tombstones(base.deletedGlobalKeys),
            deletedChatKeys = base.deletedChatKeys + (id to locals.tombstones(base.deletedChatKeys[id].orEmpty())),
            committedTurns = base.committedTurns + (id to turns),
            mutationVersion = revision + 1,
        )
    }
}

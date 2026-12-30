package me.rerere.rikkahub.ui.components.ai

import android.content.Context
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.st.runtime.TavernVariableStore

/**
 * 变量斜杠命令操作（对齐酒馆官方 variables.js 的变量家族语义）。
 * 聊天页以 conversationId 为作用域；脚本的全局命令使用 null。
 */
enum class SlashVarOp {
    SET,
    GET,
    ADD,
    INC,
    DEC,
    FLUSH,
    LIST,
}

internal const val PICK_REROLL_SEED = "__pick_reroll_seed"

/** 输入框和脚本桥可能同时重掷，串行更新宏引擎读取的数字种子。 */
@Synchronized
internal fun rerollPick(context: Context?, chatKey: String, seedArg: String): String {
    context?.let { TavernVariableStore.ensureInitialized(it) }
    val next = seedArg.trim().toLongOrNull()
        ?: ((TavernVariableStore.macroGet(chatKey, PICK_REROLL_SEED)?.toLongOrNull() ?: 0L) + 1L)
    return next.toString().also { TavernVariableStore.macroSet(chatKey, PICK_REROLL_SEED, it) }
}

private fun Context?.slashString(id: Int, vararg args: Any): String = this?.getString(id, *args) ?: when (id) {
    R.string.slash_var_unset -> "（未设置）"
    R.string.slash_var_deleted -> "已删除 ${args.getOrNull(0) ?: ""}"
    R.string.slash_var_empty -> "（暂无变量）"
    R.string.slash_var_list_prefix -> "本对话: "
    R.string.slash_field_sep -> "、"
    else -> ""
}

/** 运行时直接使用宏的原子操作，避免将 JSON 变量树转成字符串快照再写回。 */
internal fun applyMacroVarSlash(
    context: Context?,
    op: SlashVarOp,
    name: String,
    value: String,
    chatKey: String?,
): String {
    context?.let { TavernVariableStore.ensureInitialized(it) }
    return when (op) {
        SlashVarOp.SET -> {
            TavernVariableStore.macroSet(chatKey, name, value)
            "$name = $value"
        }
        SlashVarOp.GET -> TavernVariableStore.macroGet(chatKey, name) ?: context.slashString(R.string.slash_var_unset)
        SlashVarOp.ADD -> TavernVariableStore.macroAdd(chatKey, name, value)
        SlashVarOp.INC -> TavernVariableStore.macroInc(chatKey, name)
        SlashVarOp.DEC -> TavernVariableStore.macroDec(chatKey, name)
        SlashVarOp.FLUSH -> {
            TavernVariableStore.macroDelete(chatKey, name)
            context.slashString(R.string.slash_var_deleted, name)
        }
        SlashVarOp.LIST -> {
            val vars = if (chatKey == null) TavernVariableStore.getGlobal() else TavernVariableStore.getChat(chatKey)
            if (vars.isEmpty()) return context.slashString(R.string.slash_var_empty)
            val prefix = if (chatKey == null) "全局: " else context.slashString(R.string.slash_var_list_prefix)
            prefix + vars.entries.joinToString(context.slashString(R.string.slash_field_sep)) { (key, element) ->
                "$key=${(element as? JsonPrimitive)?.content ?: element.toString()}"
            }
        }
    }
}

/** 兼容旧的纯函数调用；仅操作传入的快照，GET/LIST 返回原实例。 */
fun applyMacroVarSlash(
    context: Context?,
    settings: Settings,
    op: SlashVarOp,
    name: String,
    value: String,
    chatKey: String,
): Pair<Settings, String> {
    val chatVars = settings.macroChatVariables.toMutableMap()
    val chat = chatVars[chatKey]?.toMutableMap() ?: mutableMapOf()

    fun current(): String? = chat[name]

    fun store(): MutableMap<String, String> = chat

    val result = when (op) {
        SlashVarOp.SET -> {
            store()[name] = value
            "$name = $value"
        }

        SlashVarOp.GET -> current() ?: context.slashString(R.string.slash_var_unset)

        SlashVarOp.ADD -> {
            // 官方 Number() 语义：小数也按数值相加（10.5+1.5=12），结果整数时去掉 .0
            val left = current()?.toDoubleOrNull()
            val right = value.toDoubleOrNull()
            val next = when {
                left != null && right != null -> {
                    val sum = left + right
                    if (sum % 1.0 == 0.0) sum.toLong().toString() else sum.toString()
                }
                current() == null -> value
                else -> (current() ?: "") + value
            }
            store()[name] = next
            next
        }

        SlashVarOp.INC -> {
            val next = (current()?.toLongOrNull() ?: 0L) + 1L
            store()[name] = next.toString()
            next.toString()
        }

        SlashVarOp.DEC -> {
            val next = (current()?.toLongOrNull() ?: 0L) - 1L
            store()[name] = next.toString()
            next.toString()
        }

        SlashVarOp.FLUSH -> {
            store().remove(name)
            context.slashString(R.string.slash_var_deleted, name)
        }

        SlashVarOp.LIST -> {
            if (chat.isEmpty()) {
                context.slashString(R.string.slash_var_empty)
            } else {
                context.slashString(R.string.slash_var_list_prefix) + chat.entries.joinToString(context.slashString(R.string.slash_field_sep)) { "${it.key}=${it.value}" }
            }
        }
    }

    // GET/LIST 不写入，返回原 Settings 实例（调用方用引用相等判断是否需要持久化）
    val newSettings = when {
        op == SlashVarOp.LIST || op == SlashVarOp.GET -> settings
        else -> settings.copy(macroChatVariables = chatVars.apply { put(chatKey, chat) })
    }
    return newSettings to result
}

package me.rerere.rikkahub.plugin.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

/** 角色卡和普通助手共用 Assistant.id。范围由用户设置，不随插件包导入或导出。 */
@Serializable
data class PluginScope(val mode: Mode, val assistantIds: Set<Uuid>) {
    @Serializable
    enum class Mode { ALL, ONLY, EXCEPT }

    internal fun visibleCount(assistants: List<me.rerere.rikkahub.data.model.Assistant>): Int =
        assistants.count { it.id in assistantIds }

    // 无助手上下文（如导出全局正则）只能使用真正的全局插件。
    fun allows(assistantId: Uuid?): Boolean = when (mode) {
        Mode.ALL -> true
        Mode.ONLY -> assistantId != null && assistantId in assistantIds
        Mode.EXCEPT -> assistantId != null && assistantId !in assistantIds
    }

    companion object {
        val All = PluginScope(Mode.ALL, emptySet())

        /** 旧版没有范围字段；损坏或无法识别的限制不能默默扩大为全局启用。 */
        internal fun decode(raw: String?): PluginScope = when (raw) {
            null -> All
            else -> runCatching { Json.decodeFromString<PluginScope>(raw) }
                .getOrElse { PluginScope(Mode.ONLY, emptySet()) }
        }
    }
}

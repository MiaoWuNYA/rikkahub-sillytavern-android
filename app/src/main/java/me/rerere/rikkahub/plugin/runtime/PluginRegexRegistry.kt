package me.rerere.rikkahub.plugin.runtime

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.AssistantRegex
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.plugin.model.PluginScope
import kotlin.uuid.Uuid

/**
 * 保留每组正则的来源范围。只改插件开关时 Settings 不变，显示层也要收到更新。
 */
object PluginRegexRegistry {
    private data class Group(val scope: PluginScope, val rules: List<AssistantRegex>)
    private var current by mutableStateOf<List<Group>>(emptyList())

    fun regexesFor(assistantId: Uuid?): List<AssistantRegex> = current.flatMap {
        if (it.scope.allows(assistantId)) it.rules else emptyList()
    }

    fun update(plugins: List<PluginInfo>) {
        current = plugins.mapNotNull { info ->
            if (!info.isEnabled || info.loadError != null || info.manifest.regexes.isEmpty()) return@mapNotNull null
            val rules = info.manifest.regexes.map { regex ->
                AssistantRegex(
                    id = stableId(info.manifest.id, regex.name, regex.findRegex),
                    name = regex.name.ifBlank { info.manifest.name },
                    enabled = true,
                    findRegex = regex.findRegex,
                    replaceString = regex.replaceString,
                    affectingScope = setOf(AssistantAffectScope.USER, AssistantAffectScope.ASSISTANT),
                    visualOnly = regex.visualOnly,
                    promptOnly = regex.promptOnly,
                )
            }
            Group(info.scope, rules)
        }
    }

    private fun stableId(pluginId: String, name: String, findRegex: String): Uuid {
        val hash = (pluginId + "|" + name + "|" + findRegex).hashCode().toLong()
        return Uuid.fromLongs(hash, hash xor 0x5f5f5f5f)
    }
}

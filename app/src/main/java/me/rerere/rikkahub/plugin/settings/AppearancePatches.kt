package me.rerere.rikkahub.plugin.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.longOrNull
import me.rerere.rikkahub.data.datastore.SettingsPatcher
import me.rerere.rikkahub.plugin.model.PluginInfo

internal fun settingsPlugins(plugins: List<PluginInfo>) = plugins.filter {
    it.isEnabled && it.loadError == null && it.manifest.settings.isNotEmpty()
}

// displaySetting 也包含通知、提示词、文件路径等；只允许已知的外观叶子和有效值。
private val appearanceValidators = buildMap<String, (JsonPrimitive) -> Boolean> {
    val boolean: (JsonPrimitive) -> Boolean = { !it.isString && it.booleanOrNull != null }
    put("dynamicColor", boolean)
    put("themeId") { it.isString && it.content.isNotBlank() && it.content.length <= 128 }
    for (key in listOf(
        "showUserAvatar", "showAssistantBubble", "showModelIcon", "showModelName", "useAssistantAvatar",
        "enableBlurEffect", "glassPrism", "liquidGlassFollowWallpaper", "theaterPortraitAvatar",
        "enableTextColor", "enableQuoteHighlight", "bubbleImageOverlayEnabled",
    )) put("displaySetting.$key", boolean)
    for (key in listOf(
        "primaryColor", "globalTextColor", "userBubbleColor", "assistantBubbleColor", "thinkingBubbleColor",
        "chatBackgroundColor", "inputFieldColor", "bubbleBorderColor", "bubbleShadowColor",
    )) put("displaySetting.$key") { it == JsonNull || (!it.isString && it.longOrNull != null) }
    for (key in listOf("quoteColor", "italicsColor", "bracketColor")) {
        put("displaySetting.$key") { it.isString && it.content.matches(Regex("(#([A-Fa-f0-9]{6}|[A-Fa-f0-9]{8}))?")) }
    }
    fun range(key: String, min: Float, max: Float) {
        put("displaySetting.$key") { !it.isString && it.floatOrNull?.let { n -> n in min..max } == true }
    }
    for (key in listOf("bubbleOpacity", "glassFrost", "glassBend", "glassShine")) range(key, 0f, 1f)
    range("interfaceSurfaceOpacity", 0f, 95f)
    range("inputEffectAlpha", 0.1f, 1f)
    range("fontSizeRatio", 0.75f, 1.5f)
    range("bubbleCornerRadius", 0f, 64f)
    range("bubbleBorderWidth", 0f, 10f)
    range("bubbleShadowWidth", 0f, 32f)
    put("displaySetting.materialMode") { it.content in listOf("follow_theme", "flat", "translucent", "glass") }
    put("displaySetting.backgroundEffectType") { it.content in listOf("blur", "glass") }
    put("displaySetting.tavernLayoutStyle") { it.content in listOf("echo", "whisper", "ripple") }
}

internal fun isAppearancePath(path: String) = path in appearanceValidators

internal fun appearanceValues(plugin: PluginInfo): JsonObject = JsonObject(buildMap {
    for (patch in plugin.manifest.settings) {
        val value = patch.value as? JsonPrimitive ?: continue
        if (appearanceValidators[patch.path]?.invoke(value) == true) {
            // Settings 序列化 Float 会将 1 写成 1.0；比较时统一到实际存储格式。
            put(patch.path, if (value.floatOrNull != null && !value.isString && !patch.path.endsWith("Color")) {
                JsonPrimitive(value.floatOrNull!!)
            } else value)
        }
    }
})

/** 同一字段的多个插件共享一份原始基线，按稳定的插件 id 顺序叠加。 */
@Serializable
internal data class AppearanceState(
    val requests: Map<String, JsonObject> = emptyMap(),
    val baseline: JsonObject = JsonObject(emptyMap()),
    val applied: JsonObject = JsonObject(emptyMap()),
) {
    fun transition(current: JsonObject, next: Map<String, JsonObject>): Pair<JsonObject, AppearanceState> {
        val desired = next.toSortedMap().values.flatMap { it.entries }.associate { it.toPair() }
        val originals = baseline.toMutableMap()
        val written = mutableMapOf<String, JsonElement>()
        var tree = current
        for (path in applied.keys + desired.keys) {
            if (!isAppearancePath(path)) continue
            val actual = SettingsPatcher.read(tree, path)
            // 停用后仍记住基线；用户在启用期间或停用后手改，都不再抢回该字段。
            val expected = applied[path] ?: baseline[path] ?: actual
            if (actual != expected) continue
            val target = desired[path] ?: baseline[path] ?: continue
            if (path in desired) {
                originals.putIfAbsent(path, actual)
                written[path] = target
            }
            if (actual != target) tree = SettingsPatcher.write(tree, path, target) as JsonObject
        }
        return tree to AppearanceState(next, JsonObject(originals), JsonObject(written))
    }
}

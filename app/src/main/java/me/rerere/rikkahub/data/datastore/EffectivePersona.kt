package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.data.model.Persona
import kotlin.uuid.Uuid

/** 多个人设绑定同一卡时按保存顺序取首个启用项，切卡不改写全局选择。 */
fun Settings.resolveEffectivePersona(assistantId: Uuid?): Persona? {
    if (assistantId != null) {
        personas.firstOrNull { it.enabled && assistantId in it.lockedCharacterIds }?.let { return it }
    }
    // 当前卡的绑定已在上面匹配；绑定其他卡的人设不可作为全局回退。
    return personas.firstOrNull { it.id == activePersonaId && it.enabled && it.lockedCharacterIds.isEmpty() }
}

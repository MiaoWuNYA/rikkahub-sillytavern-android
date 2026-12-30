package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.MemoryToolNames
import me.rerere.rikkahub.data.ai.tools.buildMemoryTools
import me.rerere.rikkahub.data.ai.tools.memoryWritePath
import me.rerere.rikkahub.data.db.dao.MemoryDAO
import me.rerere.rikkahub.data.db.entity.MemoryFileEntity
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.repository.MemoryRepository

/** 每轮独占一份内容，读写复用前台工具的路径、版本、大小及敏感信息校验。 */
internal class ConsolidationMemoryTools(
    private val memoryId: String,
    initial: List<MemoryFile>,
    fullReview: Boolean,
) {
    private val staged = MemoryRepository(StagedMemoryDao(memoryId, initial))
    val tools: List<Tool> = buildMemoryTools(staged, memoryId)
        .filter { fullReview || it.name != MemoryToolNames.DELETE }
        .map { if (it.name in MemoryToolNames.WRITES) it.copy(needsApproval = { false }) else it }

    suspend fun completedFiles(finished: AgentEvent.Finished): List<MemoryFile>? {
        currentCoroutineContext().ensureActive()
        if (finished.reason != AgentFinishReason.Completed) return null
        // AgentLoop 会把工具异常转成 error 输出并继续生成，不能把这种结束当成完整合并。
        for (call in finished.message.getTools()) {
            if (!call.isExecuted) return null
            if (call.toolName in MemoryToolNames.WRITES) {
                if (call.memoryWritePath() == null) return null
                continue
            }
            val text = (call.output.singleOrNull() as? UIMessagePart.Text)?.text ?: continue
            val result = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            if (result?.containsKey("error") == true) return null
        }
        return staged.getFiles(memoryId)
    }
}

internal suspend fun consolidationMemoryTools(
    memoryId: String,
    files: List<MemoryFile>,
    fullReview: Boolean,
    snapshot: suspend () -> Unit,
): ConsolidationMemoryTools {
    if (files.isNotEmpty()) snapshot()
    currentCoroutineContext().ensureActive()
    return ConsolidationMemoryTools(memoryId, files, fullReview)
}

private class StagedMemoryDao(private val owner: String, initial: List<MemoryFile>) : MemoryDAO {
    private val rows = MutableStateFlow(initial.associate { file ->
        file.path to MemoryFileEntity(owner, file.path, file.content, file.updatedAt)
    })

    override fun getFilesOfAssistantFlow(assistantId: String) = rows.map { files ->
        require(assistantId == owner)
        files.values.sortedBy { it.path }
    }

    override suspend fun getFilesOfAssistant(assistantId: String): List<MemoryFileEntity> {
        require(assistantId == owner)
        return rows.value.values.sortedBy { it.path }
    }

    override suspend fun getFile(assistantId: String, path: String): MemoryFileEntity? {
        require(assistantId == owner)
        return rows.value[path]
    }

    override suspend fun upsertFile(file: MemoryFileEntity) = upsertFiles(listOf(file))

    override suspend fun upsertFiles(files: List<MemoryFileEntity>) {
        require(files.all { it.assistantId == owner })
        rows.value = rows.value + files.associateBy { it.path }
    }

    override suspend fun deleteFile(assistantId: String, path: String) {
        require(assistantId == owner)
        rows.value = rows.value - path
    }

    override suspend fun deleteFilesOfAssistant(assistantId: String) {
        require(assistantId == owner)
        rows.value = emptyMap()
    }
}

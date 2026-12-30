package me.rerere.rikkahub.data.ai

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.runAgent
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.ui.UIMessage
import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.ai.prompts.MemoryConsolidationConversation
import me.rerere.rikkahub.data.ai.prompts.buildMemoryConsolidationInput
import me.rerere.rikkahub.data.ai.prompts.buildMemoryConsolidationPrompt
import me.rerere.rikkahub.data.ai.tools.createMemoryConversationTools
import me.rerere.rikkahub.data.ai.tools.dialogueMessages
import me.rerere.rikkahub.data.ai.tools.memoryWritePath
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryProgressUpdate
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.sync.MemoryConsolidationSnapshots
import java.io.File
import kotlin.uuid.Uuid

private const val TAG = "MemoryConsolidator"

private const val MAX_STEPS = 32
private const val MAX_CONVERSATIONS_PER_RUN = 8

// 找待整理的对话时最多读这么多个候选：每个都要把消息读出来，刚开启记忆时候选可能有几百个
private const val MAX_SCANNED_CONVERSATIONS = 50
private const val MAX_TURNS_PER_CONVERSATION = 12
private const val MAX_TRANSCRIPT_LENGTH = 60_000
private const val RECENT_CONTEXT_MESSAGES = 6
private const val RECENT_CONTEXT_MESSAGE_LENGTH = 500
private const val USER_MESSAGE_LENGTH = 8000
private const val ASSISTANT_MESSAGE_LENGTH = 2000

// 更早的对话不再补整理：刚开启记忆或导入了一批旧对话时，不该把整段历史都交给模型
private const val PENDING_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

/**
 * 后台记忆整理：把各个对话里上次整理之后新增的轮次交给一个只带记忆工具和对话查询工具的 agent，
 * 由它决定哪些事实值得长期保存。
 *
 * 主对话默认不写记忆，只在用户明确要求时才写；日常的积累都靠这里。
 * 什么时候整理由 [MemoryConsolidationScheduler] 决定。
 */
class MemoryConsolidator(
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    private val memoryRepository: MemoryRepository,
    private val conversationRepo: ConversationRepository,
    private val database: AppDatabase,
    private val settingsStore: SettingsStore,
    private val privateStorage: File,
) : MemoryConsolidationWorker {
    private val consolidationDao = database.memoryConsolidationDao()

    override suspend fun pendingOf(conversation: Conversation): PendingMemoryConversation? =
        withContext(Dispatchers.IO) {
            val assistant = settingsStore.awaitLoaded().getAssistantById(conversation.assistantId)
                ?.takeIf { it.enableMemory } ?: return@withContext null
            val pending = loadPendingTurns(conversation)
            if (pending.turns.isEmpty()) {
                null
            } else {
                PendingMemoryConversation(
                    conversationId = conversation.id,
                    memoryId = assistant.memoryId,
                    turns = pending.totalTurns,
                    automatic = assistant.autoConsolidateMemory,
                )
            }
        }

    override suspend fun memoryIdsWithUpdates(): List<String> = withContext(Dispatchers.IO) {
        val assistants = settingsStore.awaitLoaded().assistants.filter { it.enableMemory }
        if (assistants.isEmpty()) return@withContext emptyList()
        val updated = consolidationDao.getAssistantIdsWithUpdatedConversations(
            assistantIds = assistants.map { it.id.toString() },
            since = System.currentTimeMillis() - PENDING_WINDOW_MS,
        ).toSet()
        assistants.filter { it.id.toString() in updated }.map { it.memoryId }.distinct()
    }

    override suspend fun findPending(memoryId: String): List<PendingMemoryConversation> =
        withContext(Dispatchers.IO) {
            val assistants = settingsStore.awaitLoaded().assistants
                .filter { it.enableMemory && it.memoryId == memoryId }
            // 开着和关了自动整理的助手分开找：混在一起截断的话，关了的助手的对话一直不整理、一直排在前面，
            // 会把要自动整理的对话挤掉
            assistants.partition { it.autoConsolidateMemory }.toList()
                .filter { it.isNotEmpty() }
                .flatMap { group -> findPendingOf(group.map { it.id.toString() }) }
        }

    private suspend fun findPendingOf(assistantIds: List<String>): List<PendingMemoryConversation> {
        val candidates = consolidationDao.getUpdatedConversationIds(
            assistantIds = assistantIds,
            since = System.currentTimeMillis() - PENDING_WINDOW_MS,
            limit = MAX_SCANNED_CONVERSATIONS,
        )
        return collectPending(candidates, limit = MAX_CONVERSATIONS_PER_RUN) { id ->
            conversationRepo.getConversationById(Uuid.parse(id))?.let { pendingOf(it) }
        }
    }

    override suspend fun markConsolidated(conversation: Conversation) {
        withContext(Dispatchers.IO) {
            val at = maxOf(System.currentTimeMillis(), conversation.updateAt.toEpochMilli())
            val id = conversation.id.toString()
            val previous = consolidationDao.getCursor(id)?.let { MemoryProgress.decode(it) }
            advance(id, MemoryProgress(maxOf(at, previous?.at ?: 0)), previous)
        }
    }

    override suspend fun consolidate(
        memoryId: String,
        conversationIds: Set<Uuid>,
        fullReview: Boolean,
    ): MemoryConsolidationRun? = withContext(Dispatchers.IO) {
        try {
            consolidateStore(memoryId, conversationIds, fullReview)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logging.log(TAG, "consolidate $memoryId: $e")
            throw e
        }
    }

    private suspend fun consolidateStore(
        memoryId: String,
        conversationIds: Set<Uuid>,
        fullReview: Boolean,
    ): MemoryConsolidationRun? {
        val settings = settingsStore.awaitLoaded()
        val assistants = settings.assistants.filter { it.enableMemory && it.memoryId == memoryId }
        if (assistants.isEmpty()) return null
        val assistantIds = assistants.map { it.id }.toSet()

        val batches = conversationIds
            .mapNotNull { conversationRepo.getConversationById(it) }
            .filter { it.assistantId in assistantIds }
            .sortedByDescending { it.updateAt }
            .mapNotNull { conversation ->
                val pending = loadPendingTurns(conversation, recordScanProgress = false)
                if (pending.turns.isEmpty()) null else Batch(conversation, pending)
            }
            .withinTranscriptBudget()
        if (batches.isEmpty() && !fullReview) return null
        val files = memoryRepository.getFiles(memoryId)
        if (batches.isEmpty() && files.isEmpty()) return null

        val (model, reasoningLevel) = settings.consolidationModel(
            batches.firstOrNull()?.conversation,
            assistants.first()
        )
            ?: error("No model available")
        val providerSetting = model.findProvider(settings.providers) ?: error("Provider not found")
        val staging = consolidationMemoryTools(memoryId, files, fullReview) {
            MemoryConsolidationSnapshots(privateStorage).save(memoryId, files)
        }
        val tools = staging.tools + createMemoryConversationTools(conversationRepo, assistantIds)
        val systemPrompt = buildMemoryConsolidationPrompt(fullReview)
        // 整次整理的每一步用同一个会话 ID，服务端才能命中前面几步的缓存
        val params = backgroundTextGenerationParams(model, Uuid.random(), reasoningLevel)
        val hooks = object : AgentHooks {
            override suspend fun prepareStep(messages: List<UIMessage>): StepRequest {
                val system = (listOf(systemPrompt) + tools.map { it.systemPrompt(model, messages) })
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
                return StepRequest(messages = listOf(UIMessage.system(system)) + messages, params = params)
            }
        }

        val finished = runAgent(
            request = AgentRequest(
                provider = usageRecorder.wrap(
                    providerManager.getProviderByType(providerSetting),
                    UsageTag(UsageSource.MEMORY),
                ),
                providerSetting = providerSetting,
                messages = listOf(
                    UIMessage.user(
                        buildMemoryConsolidationInput(
                            files = files,
                            conversations = batches.map { it.input },
                        )
                    )
                ),
                tools = tools,
                stream = false,
                maxSteps = MAX_STEPS,
                retry = settings.retryPolicy(),
            ),
            hooks = hooks,
        ).filterIsInstance<AgentEvent.Finished>().single()
        if (finished.reason == AgentFinishReason.StepLimitReached) {
            Logging.log(TAG, "consolidate $memoryId: stopped after $MAX_STEPS steps")
        }
        val staged = staging.completedFiles(finished) ?: return null
        val progress = batches.mapNotNull { batch ->
            batch.pending.consolidatedThrough?.let {
                MemoryProgressUpdate(batch.conversation.id.toString(), batch.pending.previous?.encode(), it.encode())
            }
        }
        val before = files.associateBy { it.path }
        val remaining = staged.associateBy { it.path }
        val changed = staged.filter { before[it.path] != it }
        val result = MemoryConsolidationRun(
            memoryId = memoryId,
            finishedAt = System.currentTimeMillis(),
            fullReview = fullReview,
            changedPaths = changed.map { it.path },
            deletedPaths = before.keys.filterNot { it in remaining },
            titles = changed.associate { it.path to it.title },
            advancedConversations = progress.map { Uuid.parse(it.conversationId) }.toSet(),
        )
        memoryRepository.commitConsolidation(database, memoryId, files, staged, progress)
        return result
    }

    private suspend fun loadPendingTurns(conversation: Conversation, recordScanProgress: Boolean = true): PendingMemoryTurns {
        val messages = conversation.dialogueMessages()
        val id = conversation.id.toString()
        val previous = consolidationDao.getCursor(id)?.let { MemoryProgress.decode(it) }
        val pending = pendingMemoryTurns(
            messages = messages,
            updatedAt = conversation.updateAt.toEpochMilli(),
            previous = previous,
            tailNodeId = conversation.messageNodes.lastOrNull()?.id,
        )
        if (recordScanProgress) {
            // 首次扫描就固定回看起点，等待模型期间追加的消息不能挤走原先待处理的轮次。
            val scan = if (pending.turns.isEmpty()) pending.consolidatedThrough else null
            val next = scan ?: pending.start.takeIf { previous == null }
            if (next != null) advance(id, next, previous)
        }
        return pending
    }

    private suspend fun advance(id: String, next: MemoryProgress, expected: MemoryProgress?) {
        try {
            database.withTransaction {
                if (consolidationDao.getCursor(id) == expected?.encode()) consolidationDao.putCursor(id, next.encode())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 对话在整理期间被删掉时外键约束会拒绝写入
            Logging.log(TAG, "advance $id: $e")
        }
    }
}

private class Batch(val conversation: Conversation, val pending: PendingMemoryTurns) {
    val input: MemoryConsolidationConversation by lazy {
        val messages = conversation.dialogueMessages().withIndex().filterNot { it.value.isContextCheckpoint }
        val firstPosition = pending.turns.first().position
        MemoryConsolidationConversation(
            id = conversation.id.toString(),
            title = conversation.title,
            recentContext = messages
                .filter { it.index < firstPosition }
                .takeLast(RECENT_CONTEXT_MESSAGES)
                .toMemoryTranscript(RECENT_CONTEXT_MESSAGE_LENGTH, RECENT_CONTEXT_MESSAGE_LENGTH),
            newTurns = pending.turns
                .flatMap { it.messages }
                .toMemoryTranscript(USER_MESSAGE_LENGTH, ASSISTANT_MESSAGE_LENGTH),
        )
    }
}

// 超出的对话留在待整理里，这次整理完后会接着处理；至少带上一个，否则永远轮不到
private fun List<Batch>.withinTranscriptBudget(): List<Batch> {
    var length = 0
    return take(MAX_CONVERSATIONS_PER_RUN).filterIndexed { index, batch ->
        length += batch.input.newTurns.length
        index == 0 || length <= MAX_TRANSCRIPT_LENGTH
    }
}

// 依次用记忆整理模型、快速模型，推理强度跟着用上的那个；整理要调用工具，都不支持时退回对话模型
private fun Settings.consolidationModel(
    conversation: Conversation?,
    assistant: Assistant,
): Pair<Model, ReasoningLevel>? {
    fun toolModel(id: Uuid?) = id?.let { findModelById(it) }?.takeIf { ModelAbility.TOOL in it.abilities }
    val (model, reasoningLevel) = toolModel(memoryModelId)?.let { it to memoryModelReasoningLevel }
        ?: toolModel(fastModelId)?.let { it to fastModelReasoningLevel }
        ?: (conversation?.let { getChatModelOf(it) } ?: findModelById(assistant.chatModelId ?: chatModelId))
            ?.let { it to fastModelReasoningLevel }
        ?: return null
    return model.copy(tools = emptySet()) to reasoningLevel
}

/**
 * 依次检查 [candidates]，收集前 [limit] 个确实有待整理轮次的。
 *
 * 数量上限要在确认之后才算：候选是按更新时间粗筛的，重新生成过回复、最后一轮没结束的对话都在里面，
 * 先截断再确认的话，排在它们后面真正有新轮次的对话会一直轮不到。
 */
internal suspend fun <T> collectPending(
    candidates: List<T>,
    limit: Int,
    check: suspend (T) -> PendingMemoryConversation?,
): List<PendingMemoryConversation> {
    val found = mutableListOf<PendingMemoryConversation>()
    for (candidate in candidates) {
        if (found.size >= limit) break
        check(candidate)?.let(found::add)
    }
    return found
}

/** 一轮对话：一条用户消息和它之后直到下一条用户消息之前的回复，消息带着在对话里的位置 */
internal class MemoryTurn(val messages: List<IndexedValue<UIMessage>>) {
    val position: Int get() = messages.first().index
    val userMessage: UIMessage get() = messages.first().value

    // 回复还没出来，或者停在等待工具审批上
    val isFinished: Boolean
        get() = messages.last().value.let { last ->
            last.role == MessageRole.ASSISTANT && last.getTools().all { it.isExecuted }
        }
}

internal class PendingMemoryTurns(
    /** 这次要整理的轮次，积压多时只是最早的一批 */
    val turns: List<MemoryTurn>,
    /** 还没整理的总轮数，不小于 [turns] 的数量 */
    val totalTurns: Int,
    val previous: MemoryProgress?,
    val start: MemoryProgress,
    /** 整理完 [turns] 后的进度，没有可推进的内容时为 null */
    val consolidatedThrough: MemoryProgress?,
)

/** 扫描时间用于粗筛，用户消息时间和同毫秒已处理的 ID 用于续批。旧的纯时间进度仍为闭区间。 */
internal data class MemoryProgress(
    val at: Long,
    val userAt: Long = at,
    val processed: Set<Uuid> = emptySet(),
    val tailNodeId: Uuid? = null,
) {
    fun encode(): String = if (processed.isEmpty()) at.toString() else {
        "$at:${tailNodeId ?: ""}:$userAt:${processed.joinToString(",")}"
    }

    companion object {
        fun decode(value: String): MemoryProgress {
            value.toLongOrNull()?.let { return MemoryProgress(it) }
            val (at, tail, userAt, ids) = value.split(':', limit = 4)
            return MemoryProgress(
                at = at.toLong(),
                userAt = userAt.toLong(),
                processed = ids.split(',').mapTo(linkedSetOf()) { Uuid.parse(it) },
                tailNodeId = tail.takeIf { it.isNotEmpty() }?.let { Uuid.parse(it) },
            )
        }
    }
}

// 按用户消息切成轮；压缩检查点是模型写的摘要，不是用户说的话
private fun memoryTurnsOf(messages: List<UIMessage>): List<MemoryTurn> {
    val indexed = messages.withIndex().filterNot { it.value.isContextCheckpoint }
    val starts = indexed.indices.filter { indexed[it].value.role == MessageRole.USER }
    return starts.mapIndexed { i, start ->
        MemoryTurn(indexed.subList(start, starts.getOrElse(i + 1) { indexed.size }))
    }
}

// 只发了图片之类没有文字的轮次没有可提取的内容
private val MemoryTurn.hasUserText: Boolean get() = userMessage.toText().isNotBlank()

/**
 * 第一次跟踪一个对话时的整理进度：只回看最近 [MAX_TURNS_PER_CONVERSATION] 轮。
 *
 * 助手后来才开启记忆，或者对话是导入的，都可能带着很长的历史，不该全部交给模型。
 * 只有这里会略过旧的轮次；进度定下来之后，它后面的内容都会被整理到。
 */
internal fun initialMemoryProgress(
    messages: List<UIMessage>,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
): MemoryProgress = memoryTurnsOf(messages).initialProgress(timeZone)

private fun List<MemoryTurn>.initialProgress(timeZone: TimeZone): MemoryProgress {
    val turns = filter { it.hasUserText }
    if (turns.isEmpty()) return MemoryProgress(0)
    val start = (turns.size - MAX_TURNS_PER_CONVERSATION).coerceAtLeast(0)
    val at = turns[start].userMessage.createdAt.toInstant(timeZone).toEpochMilliseconds()
    val skipped = turns.subList(0, start).filter {
        it.userMessage.createdAt.toInstant(timeZone).toEpochMilliseconds() == at
    }
    return if (skipped.isEmpty()) MemoryProgress(at - 1) else {
        MemoryProgress(at - 1, at, skipped.mapTo(linkedSetOf()) { it.userMessage.id })
    }
}

/**
 * 从当前分支里找出 [previous] 之后新增的轮次。同一毫秒按对话顺序取，按用户消息 ID 去重。
 *
 * 按用户消息的创建时间判断而不是按下标：重新生成不会改用户消息的时间，所以不会重复整理；
 * 编辑用户消息会产生一条新消息，会被当作新的一轮。
 */
internal fun pendingMemoryTurns(
    messages: List<UIMessage>,
    updatedAt: Long,
    previous: MemoryProgress?,
    tailNodeId: Uuid? = messages.lastOrNull()?.id,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
): PendingMemoryTurns {
    fun UIMessage.time() = createdAt.toInstant(timeZone).toEpochMilliseconds()

    val turns = memoryTurnsOf(messages)
    val start = previous ?: turns.initialProgress(timeZone)
    val last = turns.lastOrNull()
    // 编辑和导入可能打乱时间顺序；稳定排序让同毫秒的轮次仍按原顺序进入模型。
    val candidates = turns.filter { turn ->
        val time = turn.userMessage.time()
        (time > start.userAt ||
            (time == start.userAt && start.processed.isNotEmpty() && turn.userMessage.id !in start.processed)) &&
            turn.hasUserText
    }.sortedBy { it.userMessage.time() }
    val pending = candidates.takeWhile { it !== last || it.isFinished }
    val batch = pending.take(MAX_TURNS_PER_CONVERSATION)
    // 下一轮可能还在等回复。扫描时间留在它之前；若跨批同毫秒，保留前几批已经完成的 ID。
    val next = candidates.getOrNull(batch.size)?.userMessage?.time()
    val userAt = next ?: batch.lastOrNull()?.userMessage?.time() ?: start.userAt
    val processed = linkedSetOf<Uuid>()
    if (userAt == start.userAt) processed += start.processed
    batch.filter { it.userMessage.time() == userAt }.mapTo(processed) { it.userMessage.id }
    val at = if (next != null) next - 1 else {
        maxOf(start.at, updatedAt, last?.messages?.last()?.value?.time() ?: 0, userAt)
    }
    val through = if (processed.isEmpty()) MemoryProgress(at) else {
        MemoryProgress(at, userAt, processed, tailNodeId.takeIf { next == null })
    }

    return PendingMemoryTurns(
        turns = batch,
        totalTurns = pending.size,
        previous = previous,
        start = start,
        consolidatedThrough = through.takeIf { it != start },
    )
}

/**
 * 转成给整理器看的文本，每条消息带上位置编号，方便它用 conversation_read 读被截断的部分。
 *
 * 主对话里按用户要求改过记忆的地方单独标一行，整理器要以用户的明确修改为准。
 */
internal fun List<IndexedValue<UIMessage>>.toMemoryTranscript(userLength: Int, assistantLength: Int): String =
    flatMap { (position, message) ->
        val maxLength = if (message.role == MessageRole.USER) userLength else assistantLength
        val text = message.toText().trim().let { if (it.length > maxLength) it.take(maxLength) + "..." else it }
        val memoryWrites = message.getTools().mapNotNull { tool ->
            tool.memoryWritePath()?.let { "[assistant updated memory: ${tool.toolName} $it]" }
        }
        listOfNotNull("[${message.role.name} #$position]: $text".takeIf { text.isNotEmpty() }) + memoryWrites
    }.joinToString("\n\n")

package me.rerere.rikkahub.ui.pages.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.MemoryWriteResult

sealed interface MemoryFileState {
    data object Loading : MemoryFileState

    /** 文件不存在：路径不合法，或者已经被删掉 */
    data object Missing : MemoryFileState

    data class Loaded(val file: MemoryFile) : MemoryFileState
}

internal data class MemoryDraftSave(val draft: MemoryFileDraft, val result: MemoryWriteResult? = null)

/**
 * 单个记忆文件的查看与编辑。
 *
 * [memoryId] 是记忆库的 id（助手 id 或全局记忆库），[path] 为 null 表示新建。
 */
class MemoryFileVM(
    private val memoryId: String,
    path: String?,
    private val memoryRepository: MemoryRepository,
) : ViewModel() {
    // 工具调用里的路径是模型给的，可能没带开头的斜杠
    private val normalizedPath = path?.let(MemoryFile::normalizePath)

    val state: StateFlow<MemoryFileState> =
        if (normalizedPath == null) {
            flowOf(MemoryFileState.Missing)
        } else {
            memoryRepository.getFilesFlow(memoryId).map { files ->
                files.find { it.path == normalizedPath }?.let(MemoryFileState::Loaded) ?: MemoryFileState.Missing
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, MemoryFileState.Loading)

    // 页面重建后由新编辑器接收结果，避免已销毁页面的回调直接退出新草稿。
    private val pendingSave = MutableStateFlow<MemoryDraftSave?>(null)
    internal val draftSave = pendingSave.asStateFlow()

    internal fun saveDraft(draft: MemoryFileDraft, content: String, base: MemoryFile?) {
        val target = normalizedPath ?: MemoryFile.normalizePath(draft.path) ?: return
        if (normalizedPath != null && base?.path != target) return
        // 新建成功后还有输入：同一路径沿用刚写入的版本，改了路径仍须按新建校验。
        val version = base?.takeIf { it.path == target }?.version ?: MemoryRepository.NEW_FILE_VERSION
        val request = MemoryDraftSave(draft)
        if (!pendingSave.compareAndSet(null, request)) return
        write(target, content, version) { result -> pendingSave.value = request.copy(result = result) }
    }

    internal fun consumeSave(save: MemoryDraftSave): Boolean {
        return save.result != null && pendingSave.compareAndSet(save, null)
    }

    fun save(content: String, ifVersion: String, onResult: (MemoryWriteResult) -> Unit) {
        val path = normalizedPath ?: return
        write(path, content, ifVersion, onResult)
    }

    private fun write(path: String, content: String, ifVersion: String, onResult: (MemoryWriteResult) -> Unit) {
        viewModelScope.launch {
            val result = try {
                memoryRepository.writeFile(memoryId, path, content, ifVersion = ifVersion)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                MemoryWriteResult.Rejected("保存失败，草稿已保留。请重试。")
            }
            onResult(result)
        }
    }

    fun delete(ifVersion: String, onResult: (MemoryWriteResult) -> Unit) {
        val path = normalizedPath ?: return
        viewModelScope.launch {
            onResult(memoryRepository.deleteFile(memoryId, path, ifVersion = ifVersion))
        }
    }
}

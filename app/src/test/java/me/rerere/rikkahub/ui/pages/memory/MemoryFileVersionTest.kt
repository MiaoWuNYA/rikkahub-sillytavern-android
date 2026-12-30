package me.rerere.rikkahub.ui.pages.memory

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.rerere.rikkahub.data.repository.FakeMemoryDAO
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.MemoryWriteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryFileVersionTest {
    private val repository = MemoryRepository(FakeMemoryDAO())
    private val id = "assistant"
    private val path = "/profile.md"

    private fun withFile(block: suspend TestScope.(MemoryFileVM, String) -> Unit) = runTest {
        repository.writeFile(id, path, "original")
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val vm = MemoryFileVM(id, path.removePrefix("/"), repository)
            try {
                runCurrent()
                block(vm, (vm.state.value as MemoryFileState.Loaded).file.version)
            } finally {
                vm.viewModelScope.cancel()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun refreshedStateDoesNotAuthorizeStaleSaveOrDelete() = withFile { vm, version ->
        repository.writeFile(id, path, "external")
        runCurrent()
        val latest = (vm.state.value as MemoryFileState.Loaded).file
        assertEquals("external", latest.content)
        val results = mutableListOf<MemoryWriteResult>()
        vm.save("draft", version) { results.add(it) }
        vm.delete(version) { results.add(it) }
        runCurrent()
        assertEquals(List(2) { MemoryWriteResult.Conflict(latest) }, results)
        assertEquals(latest, repository.getFile(id, path))
    }

    @Test
    fun saveDoesNotRecreateDeletedFile() = withFile { vm, version ->
        repository.deleteFile(id, path)
        runCurrent()
        var result: MemoryWriteResult? = null
        vm.save("draft", version) { result = it }
        runCurrent()
        assertEquals(MemoryWriteResult.Conflict(null), result)
        assertNull(repository.getFile(id, path))
    }

    @Test
    fun matchingVersionsAllowSaveThenDelete() = withFile { vm, version ->
        var result: MemoryWriteResult? = null
        vm.save("draft", version) { result = it }
        runCurrent()
        val saved = (vm.state.value as MemoryFileState.Loaded).file
        assertEquals("draft", saved.content)
        assertEquals(MemoryWriteResult.Success(saved), result)
        vm.delete(saved.version) { result = it }
        runCurrent()
        assertEquals(MemoryWriteResult.Success(null), result)
        assertEquals(MemoryFileState.Missing, vm.state.value)
    }
}

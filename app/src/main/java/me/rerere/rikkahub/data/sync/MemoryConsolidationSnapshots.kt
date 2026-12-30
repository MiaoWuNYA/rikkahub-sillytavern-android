package me.rerere.rikkahub.data.sync

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.db.entity.MemoryFileEntity
import me.rerere.rikkahub.data.model.MemoryFile
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val MEMORY_SNAPSHOT_OPEN_FLAGS = SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS

/** 根目录由应用的 noBackupFilesDir 提供。每个库只保留最近五份整理前的记忆。 */
internal class MemoryConsolidationSnapshots(privateStorage: File) {
    private val root = privateStorage.resolve("memory-consolidation")

    private companion object {
        val lock = Mutex()
        val namespace = Regex("[A-Za-z0-9_-]{1,128}")
        val archive = Regex("[0-9]+\\.zip")
    }

    private fun archives(dir: File) = dir.listFiles().orEmpty().filter { it.isFile && archive.matches(it.name) }

    fun history(): List<File> = root.listFiles().orEmpty()
        .filter { it.isDirectory && namespace.matches(it.name) }
        .flatMap(::archives)
        .sortedByDescending { it.nameWithoutExtension.toLongOrNull() }

    suspend fun save(memoryId: String, files: List<MemoryFile>) {
        if (files.isEmpty()) return
        val expected = files.associate { it.path to MemoryFileEntity(memoryId, it.path, it.content, it.updatedAt) }
        suspend fun matches(work: File, zip: File): Boolean {
            val restored = zip.inputStream().use { readMemoryBackup(work, it) }
            return restored.skipped.isEmpty() && restored.keys == setOf(memoryId) &&
                restored.getValue(memoryId).associateBy { it.path } == expected
        }
        // 没发生写入的整理不应反复挤掉较早的可恢复版本。
        publish(memoryId, reusable = { work, last ->
            try {
                matches(work, last)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }) { work, target ->
            val database = work.resolve("memory.db")
            SQLiteDatabase.openDatabase(database.absolutePath, null, MEMORY_SNAPSHOT_OPEN_FLAGS).use { db ->
                db.disableWriteAheadLogging()
                db.execSQL("CREATE TABLE memory_file (assistant_id TEXT, path TEXT PRIMARY KEY, content TEXT, updated_at INTEGER)")
                db.beginTransaction()
                try {
                    db.compileStatement("INSERT INTO memory_file VALUES (?, ?, ?, ?)").use { insert ->
                        for (file in files) {
                            currentCoroutineContext().ensureActive()
                            insert.bindString(1, memoryId)
                            insert.bindString(2, file.path)
                            insert.bindString(3, file.content)
                            insert.bindLong(4, file.updatedAt)
                            insert.executeInsert()
                        }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            ZipOutputStream(target.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(DatabaseBackup.ARCHIVE_DATABASE))
                database.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            // 与用户恢复时完全相同的读取、大小限制、路径和 CRC 校验。
            check(matches(work, target)) { "记忆快照校验失败" }
        }
    }

    internal suspend fun publish(
        memoryId: String,
        reusable: suspend (File, File) -> Boolean = { _, _ -> false },
        writeVerified: suspend (File, File) -> Unit,
    ) = lock.withLock {
        require(namespace.matches(memoryId))
        val dir = root.resolve(memoryId)
        check(dir.mkdirs() || dir.isDirectory)
        val work = dir.resolve("staging")
        check(work.deleteRecursively() && work.mkdir())
        try {
            val previous = archives(dir).sortedByDescending { it.nameWithoutExtension.toLong() }
            if (previous.isNotEmpty() && reusable(work, previous.first())) {
                previous.drop(5).forEach { check(it.delete()) { "记忆快照轮转失败" } }
                return@withLock
            }
            val target = work.resolve("snapshot.zip")
            writeVerified(work, target)
            currentCoroutineContext().ensureActive()
            val last = previous.firstOrNull()?.nameWithoutExtension?.toLong() ?: 0L
            val next = dir.resolve("${maxOf(System.currentTimeMillis(), last + 1)}.zip")
            Files.move(target.toPath(), next.toPath(), StandardCopyOption.ATOMIC_MOVE)
            previous.drop(4).forEach { check(it.delete()) { "记忆快照轮转失败" } }
        } finally {
            work.cleanupMemoryTempDirectory()
        }
    }
}

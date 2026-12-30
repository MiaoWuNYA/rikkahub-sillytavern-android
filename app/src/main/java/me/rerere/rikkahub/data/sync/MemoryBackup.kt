package me.rerere.rikkahub.data.sync

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryFileEntity
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.repository.MemoryRepository
import java.io.File
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipFile

private const val MAX_FILES = 4096
private const val MAX_MEMORY_BYTES = 8 * 1024 * 1024
internal const val MEMORY_BACKUP_OPEN_FLAGS = SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS

internal fun Cursor.requiredMemoryBlob(column: Int): ByteArray {
    require(!isNull(column)) { "记忆备份第 ${column + 1} 列为 NULL" }
    return getBlob(column)
}

internal fun File.cleanupMemoryTempDirectory() {
    runCatching { check(deleteRecursively()) { "记忆临时文件清理失败" } }.onFailure { failure ->
        // Even a failing logger must not replace the original exception or cancellation.
        runCatching { Log.w("MemoryBackup", "记忆临时文件清理失败", failure) }
    }
}

private suspend fun InputStream.copyLimited(file: File, limit: Long): Long {
    val crc = CRC32()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    file.outputStream().use { output ->
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = read(buffer)
            if (count < 0) break
            total += count
            require(count > 0 && total <= limit) { "备份或数据库超过大小限制" }
            crc.update(buffer, 0, count)
            output.write(buffer, 0, count)
        }
    }
    return crc.value
}

// Never extract attachment paths or open the application's database as a fallback.
internal suspend fun <T> withMemorySnapshot(
    cache: File,
    input: InputStream,
    archiveLimit: Long = 512L * 1024 * 1024,
    databaseLimit: Long = 256L * 1024 * 1024,
    read: suspend (File) -> T,
): T {
    val dir = Files.createTempDirectory(cache.toPath(), "memory-import-").toFile()
    try {
        val archive = File(dir, "backup.zip")
        input.copyLimited(archive, archiveLimit)
        val snapshot = File(dir, "snapshot.db")
        ZipFile(archive).use { zip ->
            require(zip.size() <= 32_768) { "备份条目过多" }
            require(DatabaseBackup.WAL_NAMES.none { zip.getEntry(it) != null }) {
                "备份含独立 WAL，无法保证记忆完整，请使用新版快照备份"
            }
            val entries = zip.entries().asSequence().filter { it.name == DatabaseBackup.ARCHIVE_DATABASE }
            val entry = requireNotNull(entries.singleOrNull()) { "备份需包含唯一的 rikka_hub.db" }
            require(entry.size in 1..databaseLimit) { "数据库为空或超过大小限制" }
            val crc = zip.getInputStream(entry).use { it.copyLimited(snapshot, databaseLimit) }
            require(snapshot.length() == entry.size && crc == entry.crc) { "数据库校验失败" }
        }
        currentCoroutineContext().ensureActive()
        return read(snapshot)
    } finally {
        dir.cleanupMemoryTempDirectory()
    }
}

internal data class SkippedMemory(val assistantId: String?, val path: String?, val reason: String)

internal class MemoryBackupPreview(
    val groups: Map<String, List<MemoryFileEntity>>,
    val skipped: List<SkippedMemory>,
) : Map<String, List<MemoryFileEntity>> by groups

internal class MemoryBackupRows {
    private val files = mutableListOf<MemoryFileEntity>()
    private val skipped = mutableListOf<SkippedMemory>()
    private var bytes = 0

    private fun ByteArray?.decode(): String? = try {
        this?.decodeToString(throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        null
    }

    fun add(owner: ByteArray?, path: ByteArray?, content: ByteArray?, updatedAt: Long) {
        require(files.size + skipped.size < MAX_FILES) { "记忆超过 4096 个文件" }
        val id = owner.decode()?.takeIf { it.isNotBlank() && it.length <= 128 && it.none(Char::isISOControl) }
        val name = path.decode()?.takeIf { MemoryFile.normalizePath(it) == it }
        fun skip(reason: String) { skipped += SkippedMemory(id, name, reason) }
        if (id == null) return skip("助手 ID 无效")
        if (name == null) return skip("记忆路径无效")
        if (content == null) return skip("记忆内容缺失")
        if (content.size > MemoryFile.MAX_BYTES) return skip("单个文件超过 48 KiB")
        val text = content.decode() ?: return skip("记忆内容不是有效的 UTF-8")
        bytes += content.size
        require(bytes <= MAX_MEMORY_BYTES) { "可导入记忆总量超过 8 MiB" }
        files += MemoryFileEntity(id, name, text, updatedAt)
    }

    fun preview(): MemoryBackupPreview {
        require(files.isNotEmpty() || skipped.isNotEmpty()) { "备份中没有可导入的记忆" }
        return MemoryBackupPreview(files.groupBy { it.assistantId }, skipped.toList())
    }
}

private fun Cursor.memoryBlobOrNull(column: Int) = if (isNull(column)) null else requiredMemoryBlob(column)

internal suspend fun readMemoryBackup(cache: File, input: InputStream) = withMemorySnapshot(cache, input) { file ->
    SQLiteDatabase.openDatabase(file.absolutePath, null, MEMORY_BACKUP_OPEN_FLAGS).use { db ->
        val tables = db.rawQuery(
            "SELECT lower(name) FROM sqlite_master WHERE type='table' AND rootpage>0 " +
                "AND lower(name) IN ('memory_file','memoryentity')", null
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        val rows = MemoryBackupRows()
        for (table in tables) {
            val legacy = table == "memoryentity"
            val path = if (legacy) "'/legacy/' || id || '.md'" else "path"
            val updated = if (legacy) "0" else "updated_at"
            // Bound each blob before Android fills its CursorWindow. One extra byte signals overflow.
            val sql = "SELECT substr(CAST(assistant_id AS BLOB), 1, 513), substr(CAST($path AS BLOB), 1, 513), " +
                "CASE WHEN content IS NOT NULL THEN coalesce(substr(CAST(content AS BLOB), 1, " +
                "${MemoryFile.MAX_BYTES + 1}), X'') END, " +
                "CAST($updated AS INTEGER) FROM $table LIMIT ${MAX_FILES + 1}"
            db.rawQuery(sql, null).use { cursor ->
                while (cursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    rows.add(
                        cursor.memoryBlobOrNull(0), cursor.memoryBlobOrNull(1),
                        cursor.memoryBlobOrNull(2), cursor.getLong(3),
                    )
                }
            }
        }
        rows.preview()
    }
}

internal data class MemoryMerge(
    val additions: List<MemoryFileEntity>,
    val duplicates: Int,
    val renamed: Int,
)

internal fun planMemoryMerge(
    source: List<MemoryFileEntity>,
    target: String,
    existing: List<MemoryFileEntity>,
): MemoryMerge {
    require(source.isNotEmpty() && source.all { it.assistantId == source.first().assistantId })
    require(existing.all { it.assistantId == target })
    val contents = existing.mapTo(hashSetOf()) { it.content }
    val paths = existing.mapTo(hashSetOf()) { it.path }
    val reserved = source.mapTo(hashSetOf()) { it.path }
    val additions = mutableListOf<MemoryFileEntity>()
    var renamed = 0
    for (file in source) {
        if (!contents.add(file.content)) continue
        var path = file.path
        if (!paths.add(path)) {
            renamed++
            var index = 1
            do {
                val candidate = "${file.path.removeSuffix(".md")}-import-$index.md"
                path = MemoryFile.normalizePath(candidate) ?: "/imported/memory-$index.md"
                index++
            } while (path in reserved || !paths.add(path))
        }
        additions += file.copy(assistantId = target, path = path)
    }
    return MemoryMerge(additions, source.size - additions.size, renamed)
}

// Take the same lock as memory_write before opening Room's transaction: a foreground
// if_version=new must not be between its existence check and upsert when we insert.
internal suspend fun AppDatabase.mergeMemories(
    source: List<MemoryFileEntity>,
    target: String,
    preview: MemoryMerge,
) = MemoryRepository.writeLock.withLock {
    withTransaction {
        val latest = planMemoryMerge(source, target, memoryDao().getFilesOfAssistant(target))
        check(latest == preview) { "目标记忆已变化，请重新预览" }
        openHelper.writableDatabase.compileStatement(
            "INSERT INTO memory_file (assistant_id, path, content, updated_at) VALUES (?, ?, ?, ?)"
        ).use { insert ->
            for (file in latest.additions) {
                currentCoroutineContext().ensureActive()
                insert.bindString(1, target)
                insert.bindString(2, file.path)
                insert.bindString(3, file.content)
                insert.bindLong(4, file.updatedAt)
                insert.executeInsert()
            }
        }
    }
}

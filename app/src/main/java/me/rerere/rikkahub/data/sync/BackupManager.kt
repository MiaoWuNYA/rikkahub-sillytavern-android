package me.rerere.rikkahub.data.sync

import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.migration.SettingsJsonMigrator
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.files.MediaCreationFiles
import me.rerere.rikkahub.plugin.model.PluginScope
import me.rerere.rikkahub.plugin.repository.PluginScopes
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Shared archive format and restore lifecycle for local, WebDAV and S3 backups. */
class BackupManager(
    private val context: Context,
    private val database: AppDatabase,
    private val settingsStore: SettingsStore,
    private val json: Json,
) {
    private val restoreMutex = Mutex()

    /** [upstreamCompatible] 为 true 时导出上游 rikkahub 能直接导入的备份，本地独有数据会被丢弃。 */
    suspend fun createBackup(
        includeDatabase: Boolean,
        includeFiles: Boolean,
        upstreamCompatible: Boolean = false,
    ): File = withContext(Dispatchers.IO) {
        val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val archive = File.createTempFile("backup_${timestamp}_", ".zip", context.cacheDir)
        val staging = Files.createTempDirectory(context.cacheDir.toPath(), "backup-").toFile()
        try {
            val settings = settingsStore.awaitLoaded()
            ZipOutputStream(FileOutputStream(archive)).use { zip ->
                zip.putNextEntry(ZipEntry("settings.json"))
                val settingsJson = json.encodeSettings(
                    settings,
                    settingsStore.launchCountFlow.first(),
                    pluginScopes = if (upstreamCompatible) null else PluginScopes.snapshot(PluginScopes.read(context)),
                )
                val payload =
                    if (upstreamCompatible) UpstreamCompat.settingsJson(settingsJson, json) else settingsJson
                zip.write(payload.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                if (includeDatabase) {
                    val snapshot = File(staging, SQLiteConfiguration.DATABASE_NAME)
                    DatabaseBackup.createSnapshot(database.openHelper.writableDatabase, snapshot)
                    if (upstreamCompatible) UpstreamCompat.downgradeDatabase(context, snapshot, json)
                    addFile(zip, snapshot, DatabaseBackup.ARCHIVE_DATABASE)
                }
                if (includeFiles) {
                    for (folder in ATTACHMENT_FOLDERS) {
                        val directory = File(context.filesDir, folder)
                        val files = if (folder in NESTED_ATTACHMENT_FOLDERS) {
                            directory.walkTopDown().asSequence()
                        } else {
                            directory.listFiles().orEmpty().asSequence()
                        }
                        for (file in files.filter { it.isFile }) {
                            currentCoroutineContext().ensureActive()
                            // A media result still being downloaded is incomplete and gets renamed when it finishes.
                            if (folder == FileFolders.MEDIA_CREATION &&
                                file.name.endsWith(MediaCreationFiles.PARTIAL_SUFFIX)
                            ) {
                                continue
                            }
                            val relative = file.relativeTo(directory).invariantSeparatorsPath
                            PendingRestore.resolveInside(directory, relative)
                            addFile(zip, file, "$folder/$relative")
                        }
                    }
                }
            }
            archive
        } catch (e: Throwable) {
            archive.delete()
            throw e
        } finally {
            staging.deleteRecursively()
        }
    }

    suspend fun stageRestore(archive: File, includeDatabase: Boolean, includeFiles: Boolean) =
        withContext(Dispatchers.IO) {
            restoreMutex.withLock {
                val restore = pendingRestore(context)
                val staging = restore.createStagingDirectory()
                try {
                    val payload = File(staging, "payload")
                    val stagedDatabase = File(payload, "database/${SQLiteConfiguration.DATABASE_NAME}")
                    val stagedWal = File(stagedDatabase.path + "-wal")
                    val seen = mutableSetOf<String>()
                    var restoredEntries = 0
                    ZipFile(archive).use { zip ->
                        // 恢复资源预算（移植自 Rikkahub-Revised）：防御异常/恶意归档的 zip 炸弹
                        val budget = BackupRestoreBudget()
                        for (entry in zip.entries()) {
                            currentCoroutineContext().ensureActive()
                            if (entry.isDirectory) continue
                            budget.consume(entry)
                            val target = when (entry.name) {
                                "settings.json" -> File(staging, "settings.json")
                                DatabaseBackup.ARCHIVE_DATABASE -> if (includeDatabase) stagedDatabase else null
                                DatabaseBackup.WAL -> if (includeDatabase) stagedWal else null
                                DatabaseBackup.SHM -> null // Rebuilt by SQLite; never restore shared-memory state.
                                else -> if (includeFiles && isAttachment(entry.name)) {
                                    PendingRestore.resolveInside(File(payload, "files"), entry.name)
                                } else {
                                    null
                                }
                            } ?: continue
                            require(seen.add(entry.name)) { "Duplicate backup entry: ${entry.name}" }
                            check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs()) {
                                "Cannot create backup staging directory"
                            }
                            zip.getInputStream(entry).use { input ->
                                FileOutputStream(target).use { output ->
                                    input.copyTo(output)
                                    output.fd.sync()
                                }
                            }
                            restoredEntries++
                        }
                    }
                    require(restoredEntries > 0) { "No selected data found in the backup" }
                    require(!stagedWal.exists() || stagedDatabase.exists()) { "Backup WAL has no matching database" }
                    if (stagedDatabase.exists()) {
                        DatabaseBackup.normalize(context, stagedDatabase)
                        // 显式升级 + 结构对齐：恢复不再依赖 Room 的迁移容器，
                        // 任意旧版本备份（v1 起）都能升到当前结构
                        DatabaseBackup.upgradeToCurrent(context, stagedDatabase, json)
                        val room = openStagedDatabase(context, stagedDatabase)
                        try {
                            DatabaseBackup.checkpoint(room.openHelper.writableDatabase)
                        } finally {
                            room.close()
                        }
                        DatabaseBackup.removeSidecars(stagedDatabase)
                    }

                    val settingsFile = File(staging, "settings.json")
                    if (settingsFile.exists()) {
                        val original = settingsFile.readText()
                        val scopes = json.checkedSettingsObject(original).pluginScopes()
                        // 上游备份里的 TTS/ASR 提供商、消息部件可能本地没有对应类型，先丢掉读不懂
                        // 的条目，否则整份 settings.json 反序列化失败
                        val migrated = ForeignBackupCompat.sanitizeSettingsJson(
                            SettingsJsonMigrator.migrate(original),
                            json,
                        )
                        val settings = remapAvatarFiles(
                            json.decodeFromString<Settings>(migrated),
                            File(payload, "files"),
                        )
                        require(!settings.init) { "Backup contains uninitialized settings" }
                        // Persist the migrated value once, including generated IDs, for restart/retry consistency.
                        PendingRestore.writeDurably(
                            settingsFile,
                            json.encodeSettings(settings, json.launchCountOf(migrated), pluginScopes = scopes),
                        )
                    }
                    currentCoroutineContext().ensureActive()
                    restore.publish(staging)
                } finally {
                    staging.deleteRecursively()
                }
            }
        }

    /**
     * 打开暂存库并触发 Room 的 schema 校验。
     *
     * 正常情况下 Room 会拿当前 schema 校验对齐后的结构；上游合并遗留的结构漂移
     * （上游某个版本有、本地中间版本又没有的列）会让校验失败，这时退回「写回当前
     * identity hash」的宽松路径，让旧备份仍然能导入，问题只记在日志里。
     */
    private fun openStagedDatabase(context: Context, stagedDatabase: File): AppDatabase {
        return try {
            openRoomDatabase(context, stagedDatabase)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Staged database failed Room's schema validation, accepting the aligned schema", e)
            DatabaseBackup.acceptAlignedSchema(context, stagedDatabase)
            openRoomDatabase(context, stagedDatabase)
        }
    }

    /** Room 的迁移与 schema 校验都发生在第一次拿到数据库连接时。 */
    private fun openRoomDatabase(context: Context, stagedDatabase: File): AppDatabase {
        val room = AppDatabaseFactory.create(context, stagedDatabase.absolutePath)
        try {
            room.openHelper.writableDatabase
        } catch (e: Throwable) {
            runCatching { room.close() }
            throw e
        }
        return room
    }

    /**
     * 备份里的头像 url 记的是导出机器的绝对路径（旧包名），恢复后必然指不到文件。
     * 这里按文件名重新指向当前 filesDir，找不到就退回程序化头像。
     */
    private fun remapAvatarFiles(settings: Settings, stagedFiles: File): Settings {
        val stagedUpload = File(stagedFiles, FileFolders.UPLOAD)
        fun remap(avatar: Avatar): Avatar {
            if (avatar !is Avatar.Image) return avatar
            val name = avatar.url.substringAfterLast('/').substringBefore('?')
            if (name.isBlank()) return Avatar.Dummy
            if (!File(stagedUpload, name).isFile) return Avatar.Dummy
            return Avatar.Image(File(context.filesDir, "${FileFolders.UPLOAD}/$name").toUri().toString())
        }
        return settings.copy(
            assistants = settings.assistants.map { it.copy(avatar = remap(it.avatar)) },
            displaySetting = settings.displaySetting.copy(userAvatar = remap(settings.displaySetting.userAvatar)),
        )
    }

    private fun isAttachment(name: String): Boolean {
        val folder = name.substringBefore('/')
        if (folder !in ATTACHMENT_FOLDERS || '/' !in name) return false
        val relative = name.substringAfter('/')
        require(relative.isNotBlank()) { "Invalid backup attachment: $name" }
        require(folder in NESTED_ATTACHMENT_FOLDERS || '/' !in relative) { "Invalid backup attachment: $name" }
        return true
    }

    /**
     * 备份恢复资源预算（移植自 Rikkahub-Revised BackupRestoreBudget）：
     * 限制条目数、单条目大小与总解压大小，防止恶意或损坏的归档耗尽磁盘/内存。
     */
    private class BackupRestoreBudget(
        private val maxEntries: Int = 100_000,
        private val maxEntryBytes: Long = 8L * 1024 * 1024 * 1024,
        private val maxTotalBytes: Long = 24L * 1024 * 1024 * 1024,
    ) {
        private var entries = 0
        private var totalBytes = 0L

        fun consume(entry: ZipEntry) {
            entries += 1
            require(entries <= maxEntries) { "Backup archive has too many entries" }
            val size = entry.size
            if (size >= 0) {
                require(size <= maxEntryBytes) { "Backup entry too large: ${entry.name}" }
                totalBytes += size
                require(totalBytes <= maxTotalBytes) { "Backup archive too large to restore" }
            }
        }
    }

    private fun addFile(zip: ZipOutputStream, file: File, name: String) {
        zip.putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    companion object {
        private const val TAG = "BackupManager"

        private val ATTACHMENT_FOLDERS =
            listOf(FileFolders.UPLOAD, FileFolders.SKILLS, FileFolders.FONTS, FileFolders.MEDIA_CREATION)

        /** Backed up with their subdirectories; the other folders only contain top-level files. */
        private val NESTED_ATTACHMENT_FOLDERS = setOf(FileFolders.SKILLS, FileFolders.MEDIA_CREATION)

        // 启动次数不在 Settings 里，备份文件里仍放在 settings.json 的这个字段，和旧备份保持一致
        private const val LAUNCH_COUNT_KEY = "launchCount"
        private const val PLUGIN_SCOPES = "huadengPluginScopes"

        internal fun Json.checkedSettingsObject(settingsJson: String): JsonObject =
            parseToJsonElement(settingsJson).jsonObject

        internal fun JsonObject.pluginScopes(): Map<String, PluginScope>? = this[PLUGIN_SCOPES]?.let {
            // Strict decoding rejects damaged restrictions before publishing the restore.
            Json.decodeFromJsonElement<Map<String, PluginScope>>(it)
        }

        internal fun Json.encodeSettings(
            settings: Settings,
            launchCount: Int,
            pluginScopes: Map<String, PluginScope>? = null,
        ): String {
            val fields = encodeToJsonElement(settings).jsonObject.toMutableMap()
            fields[LAUNCH_COUNT_KEY] = JsonPrimitive(launchCount)
            if (!pluginScopes.isNullOrEmpty()) {
                fields[PLUGIN_SCOPES] = encodeToJsonElement(pluginScopes)
            }
            return encodeToString(JsonObject(fields))
        }

        // 更早的备份没有这个字段，按 0 恢复，和它还在 Settings 里时的默认值一致
        private fun Json.launchCountOf(settingsJson: String): Int =
            parseToJsonElement(settingsJson).jsonObject[LAUNCH_COUNT_KEY]?.jsonPrimitive?.intOrNull ?: 0

        private fun pendingRestore(context: Context) = PendingRestore(
            root = File(context.noBackupFilesDir, "backup-restore"),
            databaseFile = context.getDatabasePath(SQLiteConfiguration.DATABASE_NAME),
            filesDir = context.filesDir,
        )

        /** Must finish before Koin, Room, SettingsStore or any background consumers are initialized. */
        suspend fun applyPendingRestore(context: Context, json: Json): Boolean = withContext(Dispatchers.IO) {
            pendingRestore(context).apply { settingsJson ->
                SettingsStore.restoreBeforeInitialization(
                    context = context,
                    settings = json.decodeFromString<Settings>(settingsJson),
                    launchCount = json.launchCountOf(settingsJson),
                    pluginScopes = json.checkedSettingsObject(settingsJson).pluginScopes().orEmpty(),
                )
            }
        }
    }
}

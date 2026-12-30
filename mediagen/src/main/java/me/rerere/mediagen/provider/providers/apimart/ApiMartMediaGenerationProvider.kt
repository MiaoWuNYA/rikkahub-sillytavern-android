package me.rerere.mediagen.provider.providers.apimart

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import me.rerere.mediagen.model.MediaGenerationError
import me.rerere.mediagen.model.MediaGenerationModel
import me.rerere.mediagen.model.MediaGenerationOutput
import me.rerere.mediagen.model.MediaGenerationRequest
import me.rerere.mediagen.model.MediaGenerationStatus
import me.rerere.mediagen.model.MediaGenerationTask
import me.rerere.mediagen.model.MediaKind
import me.rerere.mediagen.provider.MediaGenerationProvider
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.mediagen.provider.providers.bearerRequest
import me.rerere.mediagen.provider.providers.executeJson
import me.rerere.mediagen.provider.providers.imageMimeType
import me.rerere.mediagen.provider.providers.long
import me.rerere.mediagen.provider.providers.obj
import me.rerere.mediagen.provider.providers.string
import me.rerere.mediagen.provider.providers.urlFileExtension
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * APIMart 聚合平台：图像和视频都是异步任务，各自提交后得到任务 ID，再统一用 `GET /tasks/{id}` 轮询。
 */
class ApiMartMediaGenerationProvider(
    private val client: OkHttpClient,
) : MediaGenerationProvider<MediaGenerationProviderSetting.ApiMart> {
    override val id: String = PROVIDER_ID

    private val image = ApiMartImageGeneration(client)
    private val video = ApiMartVideoGeneration(client)

    override suspend fun create(
        setting: MediaGenerationProviderSetting.ApiMart,
        model: MediaGenerationModel,
        request: MediaGenerationRequest,
    ): Result<MediaGenerationTask> = runCatching {
        when (model.kind) {
            MediaKind.IMAGE -> image.create(setting, model, request)
            MediaKind.VIDEO -> video.create(setting, model, request)
        }
    }

    override suspend fun query(
        setting: MediaGenerationProviderSetting.ApiMart,
        model: MediaGenerationModel,
        taskId: String,
    ): Result<MediaGenerationTask> = runCatching {
        suspend fun queryOne(remoteId: String): MediaGenerationTask {
            val url = setting.baseUrl.toHttpUrl().newBuilder().addPathSegment("tasks").addPathSegment(remoteId).build()
            val request = bearerRequest(url.toString(), setting.apiKey).get().build()
            return parseTask(client.executeJson(request, id), model.modelId)
        }
        if (!taskId.startsWith(BATCH_PREFIX)) return@runCatching queryOne(taskId)

        val ids = Json.decodeFromString<List<String>>(taskId.removePrefix(BATCH_PREFIX))
        require(ids.isNotEmpty() && ids.all(String::isNotBlank))
        val tasks = ids.map { remoteId ->
            try {
                Result.success(queryOne(remoteId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure<MediaGenerationTask>(e)
            }
        }
        mergeTasks(taskId, ids, model, tasks)
    }

    internal companion object {
        const val PROVIDER_ID = "apimart"
        private const val BATCH_PREFIX = "apimart:batch:v1:"

        // 提交响应的 data 是数组，每项带 task_id 和 submitted 状态
        fun parseSubmission(root: JsonObject, model: MediaGenerationModel): MediaGenerationTask {
            val items = when (val data = root["data"]) {
                is JsonArray -> data.filterIsInstance<JsonObject>()
                is JsonObject -> listOf(data)
                else -> error("APIMart response does not contain data")
            }
            val submissions = items.mapNotNull { item ->
                val taskId = (item["task_id"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
                taskId?.let { it to item }
            }.distinctBy { it.first }
            val ids = submissions.map { it.first }
            require(ids.isNotEmpty()) { "APIMart response does not contain task_id" }
            // n 也可能只是单个任务里的图片数。仅在实际返回多个 ID 时生成本地查询凭据。
            if (ids.size > 1) return MediaGenerationTask(
                id = BATCH_PREFIX + Json.encodeToString(ids),
                batchTaskIds = ids,
                provider = PROVIDER_ID,
                model = model.modelId,
                status = MediaGenerationStatus.QUEUED,
                metadata = root,
            )
            val item = submissions.single().second
            return MediaGenerationTask(
                id = ids.single(),
                provider = PROVIDER_ID,
                model = model.modelId,
                status = mapStatus((item["status"] as? JsonPrimitive)?.contentOrNull),
                metadata = item,
            )
        }

        private fun mergeTasks(
            id: String,
            ids: List<String>,
            model: MediaGenerationModel,
            results: List<Result<MediaGenerationTask>>,
        ): MediaGenerationTask {
            val tasks = results.mapNotNull { it.getOrNull() }
            val running = tasks.any { !it.isTerminal }
            val outputs = results.flatMapIndexed { taskIndex, result ->
                val task = result.getOrNull()
                if (task?.status != MediaGenerationStatus.SUCCEEDED) return@flatMapIndexed emptyList()
                // 预留低 16 位给任务内的图片序号。即使另一个任务重查后才拿到结果，文件也不会串位。
                task.outputs.mapIndexed { index, output ->
                    require(taskIndex <= 0x7fff && index <= 0xffff)
                    output.copy(batchOutputIndex = (taskIndex shl 16) + index)
                }
            }
            val queryError = results.firstNotNullOfOrNull { it.exceptionOrNull() }
            if (!running && outputs.isEmpty() && queryError != null) throw queryError
            val failed = tasks.firstOrNull { it.status != MediaGenerationStatus.SUCCEEDED || it.outputs.isEmpty() }
            val status = when {
                running -> MediaGenerationStatus.RUNNING
                failed != null || queryError != null -> MediaGenerationStatus.FAILED
                else -> MediaGenerationStatus.SUCCEEDED
            }
            return MediaGenerationTask(
                id = id,
                batchTaskIds = ids,
                provider = PROVIDER_ID,
                model = model.modelId,
                status = status,
                outputs = outputs,
                error = if (status == MediaGenerationStatus.FAILED) {
                    failed?.error ?: MediaGenerationError(message = queryError?.message ?: "APIMart task returned no output")
                } else null,
                metadata = buildJsonObject { put("data", JsonArray(tasks.map { it.metadata })) },
            )
        }

        // 查询响应的 data 是对象；结果在 result.images[].url[] 或 result.videos[].url
        fun parseTask(root: JsonObject, fallbackModel: String? = null): MediaGenerationTask {
            val data = root.obj("data") ?: error("APIMart response does not contain data")
            val result = data.obj("result")
            val outputs = result.urls("images").map { url ->
                MediaGenerationOutput(url = url, mimeType = imageMimeType(url.urlFileExtension(), "image/png"))
            } + result.urls("videos").map { url ->
                MediaGenerationOutput(url = url, mimeType = "video/mp4")
            }
            val errorObject = data.obj("error")
            return MediaGenerationTask(
                id = data.string("id") ?: error("APIMart task does not contain id"),
                provider = PROVIDER_ID,
                model = fallbackModel,
                status = mapStatus(data.string("status")),
                outputs = outputs,
                error = errorObject?.string("message")?.let {
                    MediaGenerationError(errorObject.string("code") ?: errorObject.string("type"), it)
                },
                createdAtEpochSeconds = data.long("created"),
                updatedAtEpochSeconds = data.long("completed"),
                // cost、credits_cost、progress、expires_at 等都留在这里
                metadata = data,
            )
        }

        // 文档里 url 是字符串数组，这里也接受单个字符串
        private fun JsonObject?.urls(name: String): List<String> =
            (this?.get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>().flatMap { item ->
                when (val url = item["url"]) {
                    is JsonArray -> url.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    is JsonPrimitive -> listOfNotNull(url.contentOrNull)
                    else -> emptyList()
                }
            }

        private fun mapStatus(status: String?): MediaGenerationStatus = when (status?.lowercase()) {
            "submitted", "pending" -> MediaGenerationStatus.QUEUED
            "processing" -> MediaGenerationStatus.RUNNING
            "completed" -> MediaGenerationStatus.SUCCEEDED
            "failed" -> MediaGenerationStatus.FAILED
            "cancelled", "canceled" -> MediaGenerationStatus.CANCELLED
            else -> MediaGenerationStatus.UNKNOWN
        }
    }
}

internal fun MediaGenerationProviderSetting.ApiMart.request(path: String): Request.Builder =
    bearerRequest("${baseUrl.trimEnd('/')}$path", apiKey)

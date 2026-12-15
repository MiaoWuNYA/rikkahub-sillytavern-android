package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.ImageGenerationParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.ImageGenerationItem
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.db.entity.GenMediaEntity
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.repository.GenMediaRepository
import org.koin.java.KoinJavaComponent.getKoin
import java.io.File

internal fun buildGenerateImageTool(
    settingsStore: SettingsStore,
    filesManager: FilesManager,
): Tool = Tool(
    name = "generate_image",
    description = "Generate an image using the configured image generation provider (such as NovelAI or OpenAI) " +
        "and display it directly in chat. For NovelAI models, multi-character prompts can use '|' to separate " +
        "base scene and character segments.",
    needsApproval = { false },
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("prompt", buildJsonObject {
                    put("type", "string")
                    put("description", "Detailed visual prompt for image generation.")
                })
                put("size", buildJsonObject {
                    put("type", "string")
                    put(
                        "description",
                        "Optional image dimensions in WxH format (e.g. 832x1216, 1216x832, 1024x1024)."
                    )
                })
                put("caption", buildJsonObject {
                    put("type", "string")
                    put("description", "Optional short caption shown alongside the generated image.")
                })
            },
            required = listOf("prompt"),
        )
    },
    execute = { args ->
        val prompt = args.jsonObject["prompt"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: error("prompt parameter is required")
        val requestedSize = args.jsonObject["size"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() }
        val caption = args.jsonObject["caption"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() }

        val settings = settingsStore.settingsFlow.first()
        val (model, provider) = resolveImageModelAndProvider(settings)
            ?: error("No enabled image generation model/provider configured")

        val params = ImageGenerationParams(
            model = model,
            prompt = prompt,
            numOfImages = 1,
            size = requestedSize ?: settings.imageGenerationSize,
            reasoningLevel = settings.imageGenerationReasoningLevel,
            customHeaders = model.customHeaders,
            customBody = model.customBodies,
        )

        val koin = getKoin()
        val providerManager = koin.get<ProviderManager>()
        val genMediaRepository = koin.get<GenMediaRepository>()

        var finalItem: ImageGenerationItem? = null
        providerManager.getProviderByType(provider)
            .generateImage(provider, params)
            .collect { item ->
                if (!item.partial) {
                    finalItem = item
                }
            }

        val generated = finalItem ?: error("Image generation produced no output")
        val ext = when {
            generated.mimeType.contains("webp", ignoreCase = true) -> "webp"
            generated.mimeType.contains("jpeg", ignoreCase = true) ||
                generated.mimeType.contains("jpg", ignoreCase = true) -> "jpg"
            else -> "png"
        }

        val timestamp = System.currentTimeMillis()
        val safeModelName = model.displayName.ifBlank { model.modelId }
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .take(48)
        val imageFile = File(filesManager.getImagesDir(), "tool_${timestamp}_$safeModelName.$ext")
        val createdFile = filesManager.createImageFileFromBase64(generated.data, imageFile.absolutePath)

        genMediaRepository.insertMedia(
            GenMediaEntity(
                path = "images/${createdFile.name}",
                modelId = model.displayName.ifBlank { model.modelId },
                prompt = prompt,
                createAt = timestamp,
                type = GenMediaEntity.TYPE_IMAGE_GENERATION,
                sourcePaths = null,
            )
        )

        val fileUri = createdFile.toURI().toString()
        val summary = buildJsonObject {
            put("status", "ok")
            put("model", model.modelId)
            put("mimeType", generated.mimeType)
            put("fileUri", fileUri)
            caption?.let { put("caption", it) }
        }
        listOf(
            UIMessagePart.Image(url = fileUri),
            UIMessagePart.Text(summary.toString()),
        )
    },
)

private fun resolveImageModelAndProvider(settings: Settings): Pair<Model, ProviderSetting>? {
    val configured = settings.findModelById(settings.imageGenerationModelId)
    if (configured != null) {
        val provider = configured.findProvider(settings.providers)
        if (provider != null && provider.enabled) {
            return configured to provider
        }
    }

    val enabledProviders = settings.providers.filter { it.enabled }
    val preferredNovelAI = enabledProviders
        .filterIsInstance<ProviderSetting.NovelAI>()
        .firstOrNull { it.apiKey.isNotBlank() && it.models.any { m -> m.type == ModelType.IMAGE } }
    if (preferredNovelAI != null) {
        val model = preferredNovelAI.models.first { it.type == ModelType.IMAGE }
        return model to preferredNovelAI
    }

    for (provider in enabledProviders) {
        val model = provider.models.firstOrNull { it.type == ModelType.IMAGE }
        if (model != null) return model to provider
    }
    return null
}

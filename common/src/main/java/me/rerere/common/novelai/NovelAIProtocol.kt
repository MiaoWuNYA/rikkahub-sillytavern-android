package me.rerere.common.novelai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.ceil
import kotlin.math.sqrt
import kotlin.random.Random

fun validateNovelAIExtraParametersJson(raw: String): Result<JsonObject> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
        return Result.success(JsonObject(emptyMap()))
    }
    return runCatching {
        val parsed = Json.parseToJsonElement(trimmed)
        if (parsed !is JsonObject) {
            throw IllegalArgumentException("extraParametersJson must be a JSON object (e.g. {\"cfg_rescale\": 0.2})")
        }
        parsed
    }.recoverCatching { throwable ->
        if (throwable is IllegalArgumentException) throw throwable
        throw IllegalArgumentException("Invalid JSON in extraParametersJson: ${throwable.message}", throwable)
    }
}

data class ParsedNovelAIPrompt(
    val baseCaption: String,
    val charCaptions: List<String>,
)

data class NovelAIGenerationConfig(
    val modelId: String,
    val prompt: String,
    val negativePrompt: String = "",
    val width: Int = 832,
    val height: Int = 1216,
    val steps: Int? = null,
    val scale: Float? = null,
    val sampler: String? = null,
    val noiseSchedule: String? = null,
    val seed: Long? = null,
    val nSamples: Int = 1,
    val cfgRescale: Double? = null,
    val ucPresetId: String = "heavy",
    val qualityPresetId: String = "standard",
    val varietyPlus: Boolean = false,
    val smea: Boolean = false,
    val smeaDyn: Boolean = false,
    val dynamicThresholding: Boolean = false,
    val action: String = "generate",
    val allowPaidGeneration: Boolean = false,
    val extraParametersJson: String = "",
    val extraParametersObject: JsonObject? = null,
    val img2ImgImageBase64: String? = null,
    val img2ImgStrength: Double = 0.7,
    val img2ImgNoise: Double = 0.0,
)

object NovelAIProtocol {
    const val DEFAULT_BASE_URL = "https://image.novelai.net"
    const val DEFAULT_TEXT_BASE_URL = "https://text.novelai.net/oa/v1"
    private const val GENERATE_IMAGE_PATH = "/ai/generate-image"
    private const val SUBSCRIPTION_PATH = "/user/subscription"
    private const val TEXT_MODELS_PATH = "/models"
    private const val TEXT_CHAT_COMPLETIONS_PATH = "/chat/completions"
    private const val MAX_SAFE_RANDOM_SEED = 4_294_967_295L - 7L

    private val OFFICIAL_HOSTS = setOf(
        "text.novelai.net",
        "api.novelai.net",
        "image.novelai.net",
        "novelai.net",
    )

    private val NOISE_SCHEDULE_EXCLUDED_SAMPLERS = setOf("ddim", "ddim_v3", "plms", "k_lms")

    fun isNovelAIOfficialHost(host: String): Boolean {
        val normalized = host.trim().lowercase()
        if (normalized in OFFICIAL_HOSTS) return true
        val parsedHost = runCatching { java.net.URI(host.trim()).host?.lowercase() }.getOrNull()
        return parsedHost != null && parsedHost in OFFICIAL_HOSTS
    }

    fun resolveTextBaseUrl(rawBaseUrl: String): String {
        val trimmed = rawBaseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return DEFAULT_TEXT_BASE_URL

        var base = trimmed
        for (suffix in listOf("/chat/completions", "/completions", "/models", "/responses")) {
            if (base.endsWith(suffix, ignoreCase = true)) {
                base = base.dropLast(suffix.length).trimEnd('/')
                break
            }
        }

        val host = runCatching { java.net.URI(base).host?.lowercase() }.getOrNull()
        if (host != null && host in OFFICIAL_HOSTS) {
            return DEFAULT_TEXT_BASE_URL
        }
        return base.ifEmpty { DEFAULT_TEXT_BASE_URL }
    }

    fun resolveTextModelsUrl(rawBaseUrl: String): String {
        return "${resolveTextBaseUrl(rawBaseUrl)}$TEXT_MODELS_PATH"
    }

    fun resolveTextChatCompletionsUrl(rawBaseUrl: String): String {
        return "${resolveTextBaseUrl(rawBaseUrl)}$TEXT_CHAT_COMPLETIONS_PATH"
    }

    fun normalizeToken(rawToken: String): String {
        val trimmed = rawToken.trim()
        return if (trimmed.startsWith("Bearer ", ignoreCase = true)) {
            trimmed.substring(7).trim()
        } else {
            trimmed
        }
    }

    fun resolveGenerateImageUrl(rawBaseUrl: String): String {
        val trimmed = rawBaseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return "$DEFAULT_BASE_URL$GENERATE_IMAGE_PATH"
        return if (trimmed.endsWith(GENERATE_IMAGE_PATH)) {
            trimmed
        } else {
            "$trimmed$GENERATE_IMAGE_PATH"
        }
    }

    fun resolveSubscriptionUrl(rawBaseUrl: String): String {
        val trimmed = rawBaseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return "$DEFAULT_BASE_URL$SUBSCRIPTION_PATH"
        val base = if (trimmed.endsWith(GENERATE_IMAGE_PATH)) {
            trimmed.removeSuffix(GENERATE_IMAGE_PATH).trimEnd('/')
        } else {
            trimmed
        }
        return if (base.endsWith(SUBSCRIPTION_PATH)) {
            base
        } else {
            "$base$SUBSCRIPTION_PATH"
        }
    }

    fun splitMultiCharacterPrompt(raw: String): ParsedNovelAIPrompt {
        val segments = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < raw.length) {
            if (raw[i] == '|') {
                if (i + 1 < raw.length && raw[i + 1] == '|') {
                    current.append('|')
                    i += 2
                } else {
                    segments += current.toString().trim()
                    current.clear()
                    i += 1
                }
            } else {
                current.append(raw[i])
                i += 1
            }
        }
        segments += current.toString().trim()

        val base = segments.firstOrNull().orEmpty()
        val chars = if (segments.size > 1) {
            segments.drop(1).filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        return ParsedNovelAIPrompt(baseCaption = base, charCaptions = chars)
    }

    fun splitNegativeSegmentsAligned(raw: String, charCount: Int): ParsedNovelAIPrompt {
        val segments = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < raw.length) {
            if (raw[i] == '|') {
                if (i + 1 < raw.length && raw[i + 1] == '|') {
                    current.append('|')
                    i += 2
                } else {
                    segments += current.toString().trim()
                    current.clear()
                    i += 1
                }
            } else {
                current.append(raw[i])
                i += 1
            }
        }
        segments += current.toString().trim()

        val base = segments.firstOrNull().orEmpty()
        val chars = List(charCount) { idx ->
            segments.getOrNull(idx + 1).orEmpty()
        }
        return ParsedNovelAIPrompt(baseCaption = base, charCaptions = chars)
    }

    fun resolveSeed(seed: Long?, random: Random = Random.Default): Long {
        return if (seed == null || seed < 0L) {
            random.nextLong(1L, MAX_SAFE_RANDOM_SEED + 1L)
        } else {
            seed.coerceIn(0L, 4_294_967_295L)
        }
    }

    fun deepMerge(base: JsonObject, override: JsonObject): JsonObject {
        val result = base.toMutableMap()
        for ((key, overrideValue) in override) {
            val baseValue = result[key]
            result[key] = if (baseValue is JsonObject && overrideValue is JsonObject) {
                deepMerge(baseValue, overrideValue)
            } else {
                overrideValue
            }
        }
        return JsonObject(result)
    }

    fun computeSkipCfgAboveSigma(width: Int, height: Int, baseSigma: Double): Double {
        val latentW = (width / 8).coerceAtLeast(1)
        val latentH = (height / 8).coerceAtLeast(1)
        val scaleFactor = sqrt((4.0 * latentW * latentH) / 63232.0)
        return ceil(baseSigma * scaleFactor)
    }

    fun buildGenerateImagePayload(
        config: NovelAIGenerationConfig,
        random: Random = Random.Default,
    ): JsonObject {
        val validatedExtra = validateNovelAIExtraParametersJson(config.extraParametersJson).getOrThrow()
        val profile = NovelAIModels.resolveProfile(config.modelId)

        val parsedPositive = splitMultiCharacterPrompt(config.prompt)
        val positiveChars = parsedPositive.charCaptions.take(profile.maxCharacters)

        val qualityPreset = config.qualityPresetId.lowercase().trim().ifBlank { "standard" }
        val qualitySuffix = NovelAIModels.qualitySuffix(profile.modelId, qualityPreset)
        val finalPositiveBase = if (parsedPositive.baseCaption.isNotEmpty() && qualitySuffix.isNotEmpty()) {
            "${parsedPositive.baseCaption}$qualitySuffix"
        } else {
            parsedPositive.baseCaption
        }

        val fullPositiveText = buildString {
            append(finalPositiveBase)
            positiveChars.forEach { append(' ').append(it) }
        }

        val effectiveUcPresetId = profile.pinnedUcPresetId ?: config.ucPresetId.lowercase().trim().ifBlank { "heavy" }
        val ucPrefix = NovelAIModels.ucPresetText(profile.modelId, effectiveUcPresetId, fullPositiveText)
        val parsedNegative = splitNegativeSegmentsAligned(config.negativePrompt, positiveChars.size)

        val finalNegativeBase = if (!profile.supportsCustomNegativePrompt) {
            ucPrefix
        } else {
            combineNegativePrompt(ucPrefix, parsedNegative.baseCaption)
        }
        val finalNegativeChars = if (!profile.supportsCustomNegativePrompt) {
            List(positiveChars.size) { "" }
        } else {
            parsedNegative.charCaptions
        }

        val effectiveSampler = profile.pinnedSampler
            ?: config.sampler?.trim()?.takeIf { it.isNotEmpty() }
            ?: profile.defaultSampler
        val effectiveSteps = profile.pinnedSteps ?: (config.steps ?: profile.defaultSteps).coerceAtLeast(1)
        val effectiveScale = (config.scale ?: profile.defaultScale).toDouble()
        val effectiveCfgRescale = profile.pinnedCfgRescale ?: (config.cfgRescale ?: profile.defaultCfgRescale)
        val effectiveSeed = resolveSeed(config.seed, random)
        val effectiveNoiseSchedule = resolveEffectiveNoiseSchedule(
            requested = config.noiseSchedule,
            sampler = effectiveSampler,
            profile = profile,
        )

        val (initialWidth, initialHeight) = if (!config.allowPaidGeneration) {
            NovelAIAnlasGuard.clampDimensionsToOneMegapixel(config.width, config.height)
        } else {
            config.width.coerceAtLeast(64) to config.height.coerceAtLeast(64)
        }

        val baseParams = buildJsonObject {
            put("params_version", profile.paramsVersion)
            put("width", initialWidth)
            put("height", initialHeight)
            put("scale", effectiveScale)
            put("sampler", effectiveSampler)
            put("steps", effectiveSteps)
            put("n_samples", config.nSamples.coerceAtLeast(1))
            put("seed", effectiveSeed)
            put("cfg_rescale", effectiveCfgRescale)
            put("negative_prompt", finalNegativeBase)

            if (effectiveNoiseSchedule != null) {
                put("noise_schedule", effectiveNoiseSchedule)
            }

            if (effectiveSampler == "k_euler_ancestral" && effectiveNoiseSchedule != "native") {
                put("deliberate_euler_ancestral_bug", false)
                put("prefer_brownian", true)
            }

            val ucIndex = NovelAIModels.ucPresetIndex(profile.modelId, effectiveUcPresetId)
            put("ucPreset", ucIndex)
            put("qualityToggle", qualityPreset != "none")
            if (profile.paramsVersion >= 4) {
                put("ucPresetId", effectiveUcPresetId)
                put("qualityPresetId", qualityPreset)
            }

            if (profile.supportsVarietyPlus && config.varietyPlus && profile.varietyBaseSigma != null) {
                put(
                    "skip_cfg_above_sigma",
                    computeSkipCfgAboveSigma(initialWidth, initialHeight, profile.varietyBaseSigma),
                )
            }

            if (profile.supportsSmea) {
                val smeaAllowed = config.smea && effectiveSampler != "ddim_v3" && config.action != "img2img"
                put("sm", smeaAllowed)
                put("sm_dyn", smeaAllowed && config.smeaDyn)
            }

            if (profile.supportsDynamicThresholding) {
                put("dynamic_thresholding", config.dynamicThresholding)
            }

            if (profile.usesV4Prompt) {
                put("v4_prompt", buildJsonObject {
                    put("caption", buildJsonObject {
                        put("base_caption", finalPositiveBase)
                        put("char_captions", buildJsonArray {
                            positiveChars.forEach { caption ->
                                add(buildJsonObject {
                                    put("char_caption", caption)
                                    put("centers", buildJsonArray {
                                        add(buildJsonObject {
                                            put("x", 0.5)
                                            put("y", 0.5)
                                        })
                                    })
                                })
                            }
                        })
                    })
                    put("use_coords", false)
                    put("use_order", true)
                })
                put("v4_negative_prompt", buildJsonObject {
                    put("caption", buildJsonObject {
                        put("base_caption", finalNegativeBase)
                        put("char_captions", buildJsonArray {
                            finalNegativeChars.forEach { caption ->
                                add(buildJsonObject {
                                    put("char_caption", caption)
                                    put("centers", buildJsonArray {
                                        add(buildJsonObject {
                                            put("x", 0.5)
                                            put("y", 0.5)
                                        })
                                    })
                                })
                            }
                        })
                    })
                    put("legacy_uc", profile.legacyUc)
                })
            }

            if (profile.isV5Family) {
                put("straight_alpha", true)
                put("tag_hint_qt", if (qualityPreset == "none") 0 else 1)
                put("tag_hint_uc_preset", 2)
            }

            if (config.action == "img2img" && !config.img2ImgImageBase64.isNullOrBlank()) {
                put("image", config.img2ImgImageBase64)
                put("strength", config.img2ImgStrength)
                put("noise", config.img2ImgNoise)
                put("extra_noise_seed", effectiveSeed)
            }
        }

        // Application order:
        // 1. Model preset & base parameters
        // 2. extraParametersJson & request extraParameters deep-merge
        var mergedParams = if (validatedExtra.isNotEmpty()) {
            deepMerge(baseParams, validatedExtra)
        } else {
            baseParams
        }
        if (config.extraParametersObject != null && config.extraParametersObject.isNotEmpty()) {
            mergedParams = deepMerge(mergedParams, config.extraParametersObject)
        }

        val initialPayload = buildJsonObject {
            put("input", finalPositiveBase)
            put("model", profile.modelId)
            put("action", config.action)
            put("parameters", mergedParams)
        }

        // 3. Anlas Guard hard clamp (unless allowPaidGeneration == true)
        return if (!config.allowPaidGeneration) {
            val guarded = NovelAIAnlasGuard.enforceOnPayload(
                payload = initialPayload,
                profile = profile,
                positivePromptForNsfwCheck = fullPositiveText,
            )
            recalculateVarietySigmaIfNeeded(guarded, profile, config.varietyPlus)
        } else {
            initialPayload
        }
    }

    private fun recalculateVarietySigmaIfNeeded(
        payload: JsonObject,
        profile: NovelAIModelProfile,
        varietyPlus: Boolean,
    ): JsonObject {
        if (!profile.supportsVarietyPlus || !varietyPlus || profile.varietyBaseSigma == null) {
            return payload
        }
        val params = payload["parameters"]?.jsonObject ?: return payload
        if ("skip_cfg_above_sigma" !in params) return payload
        val w = params["width"]?.jsonPrimitive?.intOrNull ?: return payload
        val h = params["height"]?.jsonPrimitive?.intOrNull ?: return payload
        val updated = params.toMutableMap()
        updated["skip_cfg_above_sigma"] = JsonPrimitive(
            computeSkipCfgAboveSigma(w, h, profile.varietyBaseSigma)
        )
        val root = payload.toMutableMap()
        root["parameters"] = JsonObject(updated)
        return JsonObject(root)
    }

    private fun resolveEffectiveNoiseSchedule(
        requested: String?,
        sampler: String,
        profile: NovelAIModelProfile,
    ): String? {
        if (sampler in NOISE_SCHEDULE_EXCLUDED_SAMPLERS) return null
        val candidate = requested?.lowercase()?.trim()?.takeIf { it.isNotEmpty() } ?: profile.defaultNoiseSchedule
        if (sampler == "k_dpm_2" && candidate !in setOf("exponential", "polyexponential")) {
            return "exponential"
        }
        if (candidate == "native" && profile.family != NovelAIModelFamily.V3) {
            return NovelAIModels.DEFAULT_NOISE_SCHEDULE
        }
        return candidate
    }

    private fun combineNegativePrompt(ucPrefix: String, customNegative: String): String {
        val prefix = ucPrefix.trim()
        val custom = customNegative.trim()
        return when {
            prefix.isNotEmpty() && custom.isNotEmpty() -> "$prefix, $custom"
            prefix.isNotEmpty() -> prefix
            else -> custom
        }
    }
}

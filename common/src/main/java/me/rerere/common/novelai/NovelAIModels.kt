package me.rerere.common.novelai

enum class NovelAIModelFamily {
    V3,
    V4_0,
    V4_5,
    V5,
    V5_MEDIUM,
    CUSTOM,
}

data class NovelAIModelProfile(
    val modelId: String,
    val displayName: String,
    val family: NovelAIModelFamily,
    val paramsVersion: Int,
    val defaultSteps: Int,
    val defaultScale: Float,
    val defaultSampler: String = NovelAIModels.DEFAULT_SAMPLER,
    val defaultNoiseSchedule: String = NovelAIModels.DEFAULT_NOISE_SCHEDULE,
    val defaultCfgRescale: Double = 0.0,
    val freeMaxSteps: Int,
    val maxCharacters: Int,
    val usesV4Prompt: Boolean,
    val legacyUc: Boolean,
    val supportsCustomNegativePrompt: Boolean = true,
    val supportsVarietyPlus: Boolean = false,
    val varietyBaseSigma: Double? = null,
    val supportsSmea: Boolean = false,
    val supportsDynamicThresholding: Boolean = false,
    val isV5Family: Boolean = false,
    val pinnedSteps: Int? = null,
    val pinnedSampler: String? = null,
    val pinnedCfgRescale: Double? = null,
    val pinnedUcPresetId: String? = null,
)

data class NovelAITextModelProfile(
    val modelId: String,
    val displayName: String,
    val contextLength: Int,
    val rolloverMaxContextLength: Int = contextLength,
    val supportsEnableThinking: Boolean = true,
    val supportsOpenAiChat: Boolean = true,
    val supportsTools: Boolean = false,
    val supportsVision: Boolean = false,
)

object NovelAIModels {
    const val DEFAULT_SAMPLER = "k_euler_ancestral"
    const val DEFAULT_NOISE_SCHEDULE = "karras"

    val TEXT_PRESETS: List<NovelAITextModelProfile> = listOf(
        NovelAITextModelProfile(
            modelId = "xialong-v1",
            displayName = "NovelAI Xialong V1",
            contextLength = 28_672,
            rolloverMaxContextLength = 36_864,
            supportsEnableThinking = true,
            supportsOpenAiChat = true,
            supportsTools = false,
            supportsVision = false,
        ),
        NovelAITextModelProfile(
            modelId = "glm-4-6",
            displayName = "NovelAI GLM-4.6",
            contextLength = 28_672,
            rolloverMaxContextLength = 36_864,
            supportsEnableThinking = true,
            supportsOpenAiChat = true,
            supportsTools = false,
            supportsVision = false,
        ),
    )

    val LEGACY_TEXT_ONLY_MODELS: Set<String> = setOf(
        "kayra-v1",
        "llama-3-erato-v1",
        "clio-v1",
        "krake-v2",
        "euterpe-v2",
    )

    val VALID_SAMPLERS = listOf(
        "k_euler_ancestral",
        "k_euler",
        "k_dpmpp_2m",
        "k_dpmpp_2m_sde",
        "k_dpmpp_2s_ancestral",
        "k_dpmpp_sde",
        "ddim_v3",
    )

    val VALID_NOISE_SCHEDULES = listOf(
        "karras",
        "exponential",
        "polyexponential",
    )

    val UC_PRESETS = listOf("heavy", "light", "furry", "human", "none")
    val QUALITY_PRESETS = listOf("standard", "light", "none")

    val PRESETS: List<NovelAIModelProfile> = listOf(
        NovelAIModelProfile(
            modelId = "nai-diffusion-5-full",
            displayName = "NovelAI Diffusion V5 Full",
            family = NovelAIModelFamily.V5,
            paramsVersion = 4,
            defaultSteps = 23,
            defaultScale = 7.0f,
            freeMaxSteps = 23,
            maxCharacters = 32,
            usesV4Prompt = true,
            legacyUc = false,
            isV5Family = true,
        ),
        NovelAIModelProfile(
            modelId = "nai-diffusion-5-full-medium",
            displayName = "NovelAI Diffusion V5 Full Medium",
            family = NovelAIModelFamily.V5_MEDIUM,
            paramsVersion = 4,
            defaultSteps = 14,
            defaultScale = 7.0f,
            freeMaxSteps = 14,
            maxCharacters = 32,
            usesV4Prompt = true,
            legacyUc = false,
            supportsCustomNegativePrompt = false,
            isV5Family = true,
            pinnedSteps = 14,
            pinnedSampler = "k_euler_ancestral",
            pinnedCfgRescale = 0.0,
            pinnedUcPresetId = "heavy",
        ),
        NovelAIModelProfile(
            modelId = "nai-diffusion-5-curated",
            displayName = "NovelAI Diffusion V5 Curated",
            family = NovelAIModelFamily.V5,
            paramsVersion = 4,
            defaultSteps = 23,
            defaultScale = 7.0f,
            freeMaxSteps = 23,
            maxCharacters = 32,
            usesV4Prompt = true,
            legacyUc = false,
            isV5Family = true,
        ),
        NovelAIModelProfile(
            modelId = "nai-diffusion-4-5-full",
            displayName = "NovelAI Diffusion V4.5 Full",
            family = NovelAIModelFamily.V4_5,
            paramsVersion = 4,
            defaultSteps = 28,
            defaultScale = 5.0f,
            freeMaxSteps = 28,
            maxCharacters = 6,
            usesV4Prompt = true,
            legacyUc = false,
            supportsVarietyPlus = true,
            varietyBaseSigma = 58.0,
        ),
        NovelAIModelProfile(
            modelId = "nai-diffusion-4-5-curated",
            displayName = "NovelAI Diffusion V4.5 Curated",
            family = NovelAIModelFamily.V4_5,
            paramsVersion = 4,
            defaultSteps = 28,
            defaultScale = 5.0f,
            freeMaxSteps = 28,
            maxCharacters = 6,
            usesV4Prompt = true,
            legacyUc = false,
            supportsVarietyPlus = true,
            varietyBaseSigma = 58.0,
        ),
        NovelAIModelProfile(
            modelId = "nai-diffusion-4-full",
            displayName = "NovelAI Diffusion V4 Full",
            family = NovelAIModelFamily.V4_0,
            paramsVersion = 4,
            defaultSteps = 23,
            defaultScale = 5.5f,
            freeMaxSteps = 28,
            maxCharacters = 6,
            usesV4Prompt = true,
            legacyUc = true,
            supportsVarietyPlus = true,
            varietyBaseSigma = 19.0,
        ),
        NovelAIModelProfile(
            modelId = "nai-diffusion-3",
            displayName = "NovelAI Diffusion V3",
            family = NovelAIModelFamily.V3,
            paramsVersion = 3,
            defaultSteps = 23,
            defaultScale = 5.0f,
            freeMaxSteps = 28,
            maxCharacters = 0,
            usesV4Prompt = false,
            legacyUc = false,
            supportsVarietyPlus = true,
            varietyBaseSigma = 19.0,
            supportsSmea = true,
            supportsDynamicThresholding = true,
        ),
    )

    private val PRESETS_BY_ID = PRESETS.associateBy { it.modelId }
    private val TEXT_PRESETS_BY_ID = TEXT_PRESETS.associateBy { it.modelId.lowercase() }

    fun isImageModel(modelId: String): Boolean {
        val lower = modelId.trim().lowercase()
        if (lower.isEmpty()) return false
        return PRESETS_BY_ID.containsKey(lower) ||
            lower.startsWith("nai-diffusion") ||
            lower.startsWith("safe-diffusion") ||
            lower.startsWith("furry-diffusion")
    }

    fun isLegacyCompletionOnlyTextModel(modelId: String): Boolean {
        val lower = modelId.trim().lowercase()
        return lower in LEGACY_TEXT_ONLY_MODELS
    }

    fun resolveTextProfile(modelId: String): NovelAITextModelProfile? {
        return TEXT_PRESETS_BY_ID[modelId.trim().lowercase()]
    }

    fun resolveProfile(modelId: String): NovelAIModelProfile {
        val normalized = modelId.trim()
        PRESETS_BY_ID[normalized]?.let { return it }

        val lower = normalized.lowercase()
        return when {
            lower.startsWith("nai-diffusion-5") && lower.contains("medium") ->
                PRESETS_BY_ID.getValue("nai-diffusion-5-full-medium").copy(
                    modelId = normalized,
                    displayName = normalized,
                )

            lower.startsWith("nai-diffusion-5") ->
                PRESETS_BY_ID.getValue("nai-diffusion-5-full").copy(
                    modelId = normalized,
                    displayName = normalized,
                    maxCharacters = if (lower.contains("inpainting")) 6 else 32,
                )

            lower.startsWith("nai-diffusion-4-5") ->
                PRESETS_BY_ID.getValue("nai-diffusion-4-5-full").copy(
                    modelId = normalized,
                    displayName = normalized,
                )

            lower.startsWith("nai-diffusion-4") ->
                PRESETS_BY_ID.getValue("nai-diffusion-4-full").copy(
                    modelId = normalized,
                    displayName = normalized,
                )

            lower.startsWith("nai-diffusion-3") || lower.startsWith("nai-diffusion-furry-3") ->
                PRESETS_BY_ID.getValue("nai-diffusion-3").copy(
                    modelId = normalized,
                    displayName = normalized,
                )

            else -> NovelAIModelProfile(
                modelId = normalized.ifBlank { "nai-diffusion-5-full" },
                displayName = normalized.ifBlank { "Custom NovelAI" },
                family = NovelAIModelFamily.CUSTOM,
                paramsVersion = 4,
                defaultSteps = 23,
                defaultScale = 5.5f,
                freeMaxSteps = 28,
                maxCharacters = 22,
                usesV4Prompt = true,
                legacyUc = false,
                supportsVarietyPlus = true,
                varietyBaseSigma = 58.0,
            )
        }
    }

    fun qualitySuffix(modelId: String, qualityPresetId: String): String {
        val preset = qualityPresetId.lowercase().trim()
        if (preset == "none" || preset.isBlank()) return ""

        val lower = modelId.lowercase().trim()
        val profile = resolveProfile(modelId)
        return when {
            profile.family == NovelAIModelFamily.V5 ||
                profile.family == NovelAIModelFamily.V5_MEDIUM ||
                profile.family == NovelAIModelFamily.CUSTOM -> when (preset) {
                "light" -> ", very aesthetic, amazing quality, no text"
                else -> ", very aesthetic, masterpiece, no text"
            }

            lower.contains("4-5-curated") -> ", location, masterpiece, no text, -0.8::feet::, rating:general"
            profile.family == NovelAIModelFamily.V4_5 -> ", location, very aesthetic, masterpiece, no text"
            lower.contains("4-curated") -> ", rating:general, amazing quality, very aesthetic, absurdres"
            profile.family == NovelAIModelFamily.V4_0 -> ", no text, best quality, very aesthetic, absurdres"
            lower.contains("furry-3") -> ", {best quality}, {amazing quality}"
            profile.family == NovelAIModelFamily.V3 -> ", best quality, amazing quality, very aesthetic, absurdres"
            else -> ", very aesthetic, masterpiece, no text"
        }
    }

    fun ucPresetIndex(modelId: String, ucPresetId: String): Int {
        val lower = modelId.lowercase().trim()
        val preset = ucPresetId.lowercase().trim()
        val profile = resolveProfile(modelId)
        return when {
            lower.contains("4-5-curated") || profile.family == NovelAIModelFamily.V3 -> when (preset) {
                "heavy" -> 0
                "light" -> 1
                "human" -> 2
                "none" -> 3
                else -> 0
            }

            profile.family == NovelAIModelFamily.V4_0 -> when (preset) {
                "heavy" -> 0
                "light" -> 1
                "none" -> 2
                else -> 0
            }

            else -> when (preset) {
                "heavy" -> 0
                "light" -> 1
                "furry" -> 2
                "human" -> 3
                "none" -> 4
                else -> 0
            }
        }
    }

    fun ucPresetText(
        modelId: String,
        ucPresetId: String,
        positivePrompt: String,
    ): String {
        val preset = ucPresetId.lowercase().trim()
        if (preset == "none") {
            return if (resolveProfile(modelId).family == NovelAIModelFamily.V3) "lowres" else ""
        }

        val lower = modelId.lowercase().trim()
        val profile = resolveProfile(modelId)
        val raw = when {
            profile.family == NovelAIModelFamily.V5 ||
                profile.family == NovelAIModelFamily.V5_MEDIUM ||
                profile.family == NovelAIModelFamily.CUSTOM -> when (preset) {
                "light" -> V5_LIGHT_UC
                "furry" -> FURRY_UC
                "human" -> V5_HUMAN_UC
                else -> V5_HEAVY_UC
            }

            lower.contains("4-5-curated") -> when (preset) {
                "light" -> V4_5_CURATED_LIGHT_UC
                "human" -> V4_5_CURATED_HUMAN_UC
                else -> V4_5_CURATED_HEAVY_UC
            }

            profile.family == NovelAIModelFamily.V4_5 -> when (preset) {
                "light" -> V4_5_FULL_LIGHT_UC
                "furry" -> FURRY_UC
                "human" -> V5_HUMAN_UC
                else -> V5_HEAVY_UC
            }

            profile.family == NovelAIModelFamily.V4_0 -> when (preset) {
                "light" -> V4_0_LIGHT_UC
                else -> V4_0_HEAVY_UC
            }

            profile.family == NovelAIModelFamily.V3 -> when (preset) {
                "light" -> V3_LIGHT_UC
                "human" -> V3_HUMAN_UC
                else -> V3_HEAVY_UC
            }

            else -> V5_HEAVY_UC
        }

        return if (positivePrompt.contains("nsfw", ignoreCase = true) && raw.startsWith("nsfw, ")) {
            raw.removePrefix("nsfw, ")
        } else {
            raw
        }
    }

    private const val V5_HEAVY_UC =
        "nsfw, lowres, artistic error, film grain, scan artifacts, worst quality, bad quality, " +
            "jpeg artifacts, very displeasing, chromatic aberration, dithering, halftone, screentone, " +
            "multiple views, logo, too many watermarks, negative space, blank page"

    private const val V5_LIGHT_UC =
        "nsfw, lowres, bad hands, bad anatomy, artistic error, sepia, white haze, worst quality, " +
            "very displeasing, jpeg artifacts, 0::ai-generated::"

    private const val FURRY_UC =
        "nsfw, {worst quality}, distracting watermark, unfinished, bad quality, {widescreen}, upscale, " +
            "{sequence}, {{grandfathered content}}, blurred foreground, chromatic aberration, sketch, " +
            "everyone, [sketch background], simple, [flat colors], ych (character), outline, " +
            "multiple scenes, [[horror (theme)]], comic"

    private const val V5_HUMAN_UC =
        "nsfw, lowres, artistic error, film grain, scan artifacts, worst quality, bad quality, " +
            "jpeg artifacts, very displeasing, chromatic aberration, dithering, halftone, screentone, " +
            "multiple views, logo, too many watermarks, negative space, blank page, " +
            "@_@, mismatched pupils, glowing eyes, bad anatomy"

    private const val V4_5_FULL_LIGHT_UC =
        "nsfw, lowres, artistic error, scan artifacts, worst quality, bad quality, jpeg artifacts, " +
            "multiple views, very displeasing, too many watermarks, negative space, blank page"

    private const val V4_5_CURATED_HEAVY_UC =
        "blurry, lowres, upscaled, artistic error, film grain, scan artifacts, worst quality, " +
            "bad quality, jpeg artifacts, very displeasing, chromatic aberration, halftone, " +
            "multiple views, logo, too many watermarks, negative space, blank page"

    private const val V4_5_CURATED_LIGHT_UC =
        "blurry, lowres, upscaled, artistic error, scan artifacts, jpeg artifacts, logo, " +
            "too many watermarks, negative space, blank page"

    private const val V4_5_CURATED_HUMAN_UC =
        "blurry, lowres, upscaled, artistic error, film grain, scan artifacts, bad anatomy, " +
            "bad hands, worst quality, bad quality, jpeg artifacts, very displeasing, " +
            "chromatic aberration, halftone, multiple views, logo, too many watermarks, " +
            "@_@, mismatched pupils, glowing eyes, negative space, blank page"

    private const val V4_0_HEAVY_UC =
        "nsfw, blurry, lowres, error, film grain, scan artifacts, worst quality, bad quality, " +
            "jpeg artifacts, very displeasing, chromatic aberration, multiple views, logo, " +
            "too many watermarks, white blank page, blank page"

    private const val V4_0_LIGHT_UC =
        "nsfw, blurry, lowres, error, worst quality, bad quality, jpeg artifacts, very displeasing, " +
            "white blank page, blank page"

    private const val V3_HEAVY_UC =
        "nsfw, lowres, {bad}, error, fewer, extra, missing, worst quality, jpeg artifacts, " +
            "bad quality, watermark, unfinished, displeasing, chromatic aberration, signature, " +
            "extra digits, artistic error, username, scan, [abstract]"

    private const val V3_LIGHT_UC =
        "nsfw, lowres, jpeg artifacts, worst quality, watermark, blurry, very displeasing"

    private const val V3_HUMAN_UC =
        "nsfw, lowres, {bad}, error, fewer, extra, missing, worst quality, jpeg artifacts, " +
            "bad quality, watermark, unfinished, displeasing, chromatic aberration, signature, " +
            "extra digits, artistic error, username, scan, [abstract], bad anatomy, bad hands, " +
            "@_@, mismatched pupils, heart-shaped pupils, glowing eyes"
}

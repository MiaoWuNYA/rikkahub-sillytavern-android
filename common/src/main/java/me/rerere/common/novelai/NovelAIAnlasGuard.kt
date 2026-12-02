package me.rerere.common.novelai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.floor
import kotlin.math.sqrt

class NovelAIAnlasGuardException(message: String) : IllegalStateException(message)

object NovelAIAnlasGuard {
    const val OPUS_TIER = 3
    const val ONE_MEGAPIXEL = 1_048_576
    const val MIN_DIMENSION = 64
    const val DIMENSION_STEP = 64

    private val PAID_PARAMETER_KEYS = setOf(
        "image",
        "mask",
        "strength",
        "noise",
        "extra_noise_seed",
        "add_original_image",
        "reference_image_multiple",
        "reference_image_multiple_cached",
        "reference_information_extracted_multiple",
        "reference_strength_multiple",
        "director_reference_images",
        "director_reference_images_cached",
    )

    fun clampDimensionsToOneMegapixel(width: Int, height: Int): Pair<Int, Int> {
        var w = maxOf(MIN_DIMENSION, (width / DIMENSION_STEP) * DIMENSION_STEP)
        var h = maxOf(MIN_DIMENSION, (height / DIMENSION_STEP) * DIMENSION_STEP)
        if (w * h > ONE_MEGAPIXEL) {
            val scale = sqrt(ONE_MEGAPIXEL.toDouble() / (w.toDouble() * h.toDouble()))
            w = maxOf(MIN_DIMENSION, floor(w * scale / DIMENSION_STEP).toInt() * DIMENSION_STEP)
            h = maxOf(MIN_DIMENSION, floor(h * scale / DIMENSION_STEP).toInt() * DIMENSION_STEP)
            while (w * h > ONE_MEGAPIXEL) {
                if (w >= h && w > MIN_DIMENSION) {
                    w = maxOf(MIN_DIMENSION, w - DIMENSION_STEP)
                } else if (h > MIN_DIMENSION) {
                    h = maxOf(MIN_DIMENSION, h - DIMENSION_STEP)
                } else {
                    break
                }
            }
        }
        return w to h
    }

    fun verifySubscriptionForFreeGeneration(
        subscription: NovelAISubscriptionResponse,
        modelId: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Result<Unit> {
        if (!subscription.active) {
            return Result.failure(
                NovelAIAnlasGuardException(
                    "Anlas Guard blocked request: NovelAI subscription is not active. " +
                        "Enable 'Allow Paid Generation' if you intend to spend Anlas."
                )
            )
        }
        if (subscription.tier != OPUS_TIER) {
            val tierName = NovelAISubscriptionParser.formatTierName(subscription.tier)
            return Result.failure(
                NovelAIAnlasGuardException(
                    "Anlas Guard blocked request: free generation requires Opus tier (current: $tierName). " +
                        "Enable 'Allow Paid Generation' to spend Anlas."
                )
            )
        }
        val expiresAtSec = subscription.expiresAt
        if (expiresAtSec != null && expiresAtSec * 1000L <= nowMillis) {
            return Result.failure(
                NovelAIAnlasGuardException(
                    "Anlas Guard blocked request: NovelAI Opus subscription has expired. " +
                        "Enable 'Allow Paid Generation' if you intend to spend Anlas."
                )
            )
        }
        val profile = NovelAIModels.resolveProfile(modelId)
        if (profile.isV5Family) {
            val usage = subscription.usage
            if (usage == null || !usage.hasFreeV5Quota) {
                return Result.failure(
                    NovelAIAnlasGuardException(
                        "Anlas Guard blocked V5 request: Opus V5 usage bar is depleted " +
                            "(percent=${usage?.percent}, isNegative=${usage?.isNegative}, " +
                            "purchasedPercent=${usage?.purchasedPercent}). " +
                            "Wait for V5 quota refill, switch to V4.5, or enable 'Allow Paid Generation'."
                    )
                )
            }
        }
        return Result.success(Unit)
    }

    fun enforceOnPayload(
        payload: JsonObject,
        profile: NovelAIModelProfile,
        positivePromptForNsfwCheck: String,
    ): JsonObject {
        val rawParams = payload["parameters"]?.jsonObject ?: JsonObject(emptyMap())
        val cleanedParams = rawParams
            .filterKeys { key -> key !in PAID_PARAMETER_KEYS && !key.startsWith("director_reference_") }
            .toMutableMap()

        val rawWidth = cleanedParams["width"]?.jsonPrimitive?.intOrNull ?: 832
        val rawHeight = cleanedParams["height"]?.jsonPrimitive?.intOrNull ?: 1216
        val (clampedW, clampedH) = clampDimensionsToOneMegapixel(rawWidth, rawHeight)
        cleanedParams["width"] = JsonPrimitive(clampedW)
        cleanedParams["height"] = JsonPrimitive(clampedH)
        cleanedParams["n_samples"] = JsonPrimitive(1)

        val rawSteps = cleanedParams["steps"]?.jsonPrimitive?.intOrNull ?: profile.defaultSteps
        val clampedSteps = if (profile.pinnedSteps != null) {
            profile.pinnedSteps
        } else {
            rawSteps.coerceIn(1, profile.freeMaxSteps)
        }
        cleanedParams["steps"] = JsonPrimitive(clampedSteps)

        if (profile.family == NovelAIModelFamily.V5_MEDIUM) {
            cleanedParams["steps"] = JsonPrimitive(14)
            cleanedParams["sampler"] = JsonPrimitive("k_euler_ancestral")
            cleanedParams["cfg_rescale"] = JsonPrimitive(0.0)
            cleanedParams["ucPresetId"] = JsonPrimitive("heavy")
            cleanedParams["ucPreset"] = JsonPrimitive(0)
            val heavyUc = NovelAIModels.ucPresetText(profile.modelId, "heavy", positivePromptForNsfwCheck)
            cleanedParams["negative_prompt"] = JsonPrimitive(heavyUc)
            val existingV4Neg = cleanedParams["v4_negative_prompt"] as? JsonObject
            if (existingV4Neg != null) {
                val existingCaption = existingV4Neg["caption"] as? JsonObject
                val existingChars = existingCaption?.get("char_captions") as? JsonArray
                cleanedParams["v4_negative_prompt"] = buildJsonObject {
                    put("caption", buildJsonObject {
                        put("base_caption", JsonPrimitive(heavyUc))
                        put("char_captions", buildJsonArray {
                            existingChars?.forEach { entry ->
                                val obj = entry as? JsonObject
                                add(buildJsonObject {
                                    put("char_caption", JsonPrimitive(""))
                                    obj?.get("centers")?.let { put("centers", it) }
                                })
                            }
                        })
                    })
                    put("legacy_uc", JsonPrimitive(false))
                }
            }
        }

        if (profile.isV5Family) {
            cleanedParams.remove("skip_cfg_above_sigma")
        }

        val root = payload.toMutableMap()
        root["action"] = JsonPrimitive("generate")
        root["parameters"] = JsonObject(cleanedParams)
        return JsonObject(root)
    }
}

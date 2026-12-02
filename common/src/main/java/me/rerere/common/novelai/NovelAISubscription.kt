package me.rerere.common.novelai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class NovelAISubscriptionResponse(
    val tier: Int = 0,
    val active: Boolean = false,
    val expiresAt: Long? = null,
    val perks: NovelAISubscriptionPerks? = null,
    val trainingStepsLeft: NovelAITrainingSteps? = null,
    val accountType: Int? = null,
    val usage: NovelAIV5Usage? = null,
) {
    val totalAnlas: Int
        get() = trainingStepsLeft?.totalAnlas ?: 0
}

@Serializable
data class NovelAISubscriptionPerks(
    val maxPriorityActions: Int? = null,
    val startPriority: Int? = null,
    val moduleTrainingSteps: Int? = null,
    val unlimitedMaxPriority: Boolean = false,
    val contextTokens: Int? = null,
    val voiceGeneration: Boolean = false,
    val imageGeneration: Boolean = false,
    val unlimitedImageGeneration: Boolean = false,
)

@Serializable
data class NovelAITrainingSteps(
    val fixedTrainingStepsLeft: Int = 0,
    val purchasedTrainingSteps: Int = 0,
) {
    val totalAnlas: Int
        get() = fixedTrainingStepsLeft + purchasedTrainingSteps
}

@Serializable
data class NovelAIV5Usage(
    val percent: Int = 0,
    val purchasedPercent: Int = 0,
    val isNegative: Boolean = false,
    val timeUntilNextPercent: Int? = null,
) {
    val hasFreeV5Quota: Boolean
        get() = (!isNegative && percent > 0) || purchasedPercent > 0
}

object NovelAISubscriptionParser {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun parse(rawJson: String): NovelAISubscriptionResponse {
        return json.decodeFromString(NovelAISubscriptionResponse.serializer(), rawJson)
    }

    fun formatTierName(tier: Int): String = when (tier) {
        0 -> "Paper"
        1 -> "Tablet"
        2 -> "Scroll"
        3 -> "Opus"
        else -> "Tier $tier"
    }

    fun formatQuotaSummary(subscription: NovelAISubscriptionResponse): String {
        val tierLabel = formatTierName(subscription.tier)
        val statusSuffix = if (!subscription.active) " (inactive)" else ""
        val usageSuffix = subscription.usage?.let { usage ->
            if (!usage.hasFreeV5Quota) {
                " · V5 depleted"
            } else if (usage.purchasedPercent > 0 && usage.isNegative) {
                " · V5 +${usage.purchasedPercent}%"
            } else {
                " · V5 ${usage.percent}%"
            }
        }.orEmpty()
        return "Anlas: ${subscription.totalAnlas} · $tierLabel$statusSuffix$usageSuffix"
    }
}

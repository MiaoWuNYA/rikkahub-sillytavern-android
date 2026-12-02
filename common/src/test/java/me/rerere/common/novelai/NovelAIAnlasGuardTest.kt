package me.rerere.common.novelai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NovelAIAnlasGuardTest {

    @Test
    fun clampDimensionsPreserves1MpSafeSizesAndClampsOversizedTo64Multiples() {
        assertEquals(832 to 1216, NovelAIAnlasGuard.clampDimensionsToOneMegapixel(832, 1216))
        assertEquals(1024 to 1024, NovelAIAnlasGuard.clampDimensionsToOneMegapixel(1024, 1024))
        assertEquals(1216 to 832, NovelAIAnlasGuard.clampDimensionsToOneMegapixel(1216, 832))

        val (w1, h1) = NovelAIAnlasGuard.clampDimensionsToOneMegapixel(1920, 1080)
        assertEquals(0, w1 % 64)
        assertEquals(0, h1 % 64)
        assertTrue(w1 * h1 <= NovelAIAnlasGuard.ONE_MEGAPIXEL)

        val (w2, h2) = NovelAIAnlasGuard.clampDimensionsToOneMegapixel(2048, 2048)
        assertEquals(1024 to 1024, w2 to h2)

        val (w3, h3) = NovelAIAnlasGuard.clampDimensionsToOneMegapixel(16, 30)
        assertEquals(64 to 64, w3 to h3)
    }

    @Test
    fun subscriptionPreflightValidatesOpusTierExpiryAndV5UsageBar() {
        val validOpusJson = """
            {
              "tier": 3,
              "active": true,
              "expiresAt": 2000000000,
              "trainingStepsLeft": { "fixedTrainingStepsLeft": 8825, "purchasedTrainingSteps": 100 },
              "usage": { "percent": 100, "purchasedPercent": 0, "isNegative": false, "timeUntilNextPercent": 1200 }
            }
        """.trimIndent()
        val validOpus = NovelAISubscriptionParser.parse(validOpusJson)
        assertEquals(8925, validOpus.totalAnlas)
        assertTrue(
            NovelAIAnlasGuard.verifySubscriptionForFreeGeneration(
                validOpus,
                "nai-diffusion-5-full",
                nowMillis = 1_700_000_000_000L,
            ).isSuccess
        )

        // Non-Opus (tier 2 = Scroll) blocked
        val scroll = validOpus.copy(tier = 2)
        assertTrue(
            NovelAIAnlasGuard.verifySubscriptionForFreeGeneration(
                scroll,
                "nai-diffusion-4-5-full",
                nowMillis = 1_700_000_000_000L,
            ).isFailure
        )

        // Expired Opus blocked
        val expired = validOpus.copy(expiresAt = 1_600_000_000L)
        assertTrue(
            NovelAIAnlasGuard.verifySubscriptionForFreeGeneration(
                expired,
                "nai-diffusion-4-5-full",
                nowMillis = 1_700_000_000_000L,
            ).isFailure
        )

        // V5 depleted (isNegative = true, purchasedPercent = 0) blocks V5, allows V4.5
        val depletedV5 = validOpus.copy(
            usage = NovelAIV5Usage(percent = 0, purchasedPercent = 0, isNegative = true)
        )
        assertTrue(
            NovelAIAnlasGuard.verifySubscriptionForFreeGeneration(
                depletedV5,
                "nai-diffusion-5-full",
                nowMillis = 1_700_000_000_000L,
            ).isFailure
        )
        assertTrue(
            NovelAIAnlasGuard.verifySubscriptionForFreeGeneration(
                depletedV5,
                "nai-diffusion-4-5-full",
                nowMillis = 1_700_000_000_000L,
            ).isSuccess
        )

        // V5 negative but purchasedPercent > 0 allowed
        val boostedV5 = validOpus.copy(
            usage = NovelAIV5Usage(percent = 0, purchasedPercent = 50, isNegative = true)
        )
        assertTrue(
            NovelAIAnlasGuard.verifySubscriptionForFreeGeneration(
                boostedV5,
                "nai-diffusion-5-full",
                nowMillis = 1_700_000_000_000L,
            ).isSuccess
        )
    }
}

package me.rerere.common.novelai

import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class NovelAIProtocolTest {

    @Test
    fun urlNormalizationHandlesHostsTrailingSlashesAndEndpoints() {
        assertEquals(
            "https://image.novelai.net/ai/generate-image",
            NovelAIProtocol.resolveGenerateImageUrl(""),
        )
        assertEquals(
            "https://image.novelai.net/ai/generate-image",
            NovelAIProtocol.resolveGenerateImageUrl("  https://image.novelai.net/// "),
        )
        assertEquals(
            "https://proxy.example.com/ai/generate-image",
            NovelAIProtocol.resolveGenerateImageUrl("https://proxy.example.com/ai/generate-image/"),
        )
        assertEquals(
            "https://proxy.example.com/v1/ai/generate-image",
            NovelAIProtocol.resolveGenerateImageUrl("https://proxy.example.com/v1/"),
        )

        assertEquals(
            "https://image.novelai.net/user/subscription",
            NovelAIProtocol.resolveSubscriptionUrl(""),
        )
        assertEquals(
            "https://proxy.example.com/user/subscription",
            NovelAIProtocol.resolveSubscriptionUrl("https://proxy.example.com/ai/generate-image"),
        )
        assertEquals(
            "https://proxy.example.com/v1/user/subscription",
            NovelAIProtocol.resolveSubscriptionUrl("https://proxy.example.com/v1/"),
        )
    }

    @Test
    fun tokenNormalizationStripsBearerPrefixAndWhitespace() {
        assertEquals("pst-abc123", NovelAIProtocol.normalizeToken("  pst-abc123  "))
        assertEquals("pst-abc123", NovelAIProtocol.normalizeToken("Bearer pst-abc123"))
        assertEquals("pst-abc123", NovelAIProtocol.normalizeToken("  bearer   pst-abc123 "))
    }

    @Test
    fun v5FullPayloadIncludesV4PromptV5ExtrasAndOmitsVarietyPlus() {
        val payload = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(
                modelId = "nai-diffusion-5-full",
                prompt = "1girl, solo",
                negativePrompt = "bad hands",
                seed = -1L,
                varietyPlus = true,
            ),
            random = Random(42),
        )

        assertEquals("1girl, solo, very aesthetic, masterpiece, no text", payload["input"]!!.jsonPrimitive.content)
        assertEquals("nai-diffusion-5-full", payload["model"]!!.jsonPrimitive.content)
        assertEquals("generate", payload["action"]!!.jsonPrimitive.content)

        val params = payload["parameters"]!!.jsonObject
        assertEquals(4, params["params_version"]!!.jsonPrimitive.int)
        assertEquals(23, params["steps"]!!.jsonPrimitive.int)
        assertEquals(7.0, params["scale"]!!.jsonPrimitive.double, 0.001)
        assertEquals("k_euler_ancestral", params["sampler"]!!.jsonPrimitive.content)
        assertEquals("karras", params["noise_schedule"]!!.jsonPrimitive.content)
        assertFalse(params["deliberate_euler_ancestral_bug"]!!.jsonPrimitive.boolean)
        assertTrue(params["prefer_brownian"]!!.jsonPrimitive.boolean)
        assertTrue(params["straight_alpha"]!!.jsonPrimitive.boolean)
        assertEquals(1, params["tag_hint_qt"]!!.jsonPrimitive.int)
        assertEquals(2, params["tag_hint_uc_preset"]!!.jsonPrimitive.int)
        assertNull(params["skip_cfg_above_sigma"])

        val seed = params["seed"]!!.jsonPrimitive.long
        assertTrue(seed in 1L..(4_294_967_295L - 7L))

        val v4Neg = params["v4_negative_prompt"]!!.jsonObject
        assertFalse(v4Neg["legacy_uc"]!!.jsonPrimitive.boolean)
        val negBase = v4Neg["caption"]!!.jsonObject["base_caption"]!!.jsonPrimitive.content
        assertTrue(negBase.startsWith("nsfw, lowres"))
        assertTrue(negBase.endsWith("bad hands"))
    }

    @Test
    fun v5MediumPinsStepsSamplerCfgRescaleAndIgnoresCustomNegativePrompts() {
        val payload = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(
                modelId = "nai-diffusion-5-full-medium",
                prompt = "1girl, nsfw, smile | 1girl, blue hair",
                negativePrompt = "custom bad tag | custom char negative",
                steps = 28,
                sampler = "k_dpmpp_2m",
                cfgRescale = 0.6,
                ucPresetId = "none",
                varietyPlus = true,
            ),
        )

        val params = payload["parameters"]!!.jsonObject
        assertEquals(14, params["steps"]!!.jsonPrimitive.int)
        assertEquals("k_euler_ancestral", params["sampler"]!!.jsonPrimitive.content)
        assertEquals(0.0, params["cfg_rescale"]!!.jsonPrimitive.double, 0.0001)
        assertEquals("heavy", params["ucPresetId"]!!.jsonPrimitive.content)
        assertEquals(0, params["ucPreset"]!!.jsonPrimitive.int)
        assertNull(params["skip_cfg_above_sigma"])

        // Since positive prompt contains "nsfw", leading "nsfw, " is stripped from Heavy UC
        val negBase = params["negative_prompt"]!!.jsonPrimitive.content
        assertFalse(negBase.contains("custom bad tag"))
        assertFalse(negBase.startsWith("nsfw"))
        assertTrue(negBase.startsWith("lowres, artistic error"))

        val v4NegChars = params["v4_negative_prompt"]!!.jsonObject["caption"]!!
            .jsonObject["char_captions"]!!.jsonArray
        assertEquals(1, v4NegChars.size)
        assertEquals("", v4NegChars[0].jsonObject["char_caption"]!!.jsonPrimitive.content)
    }

    @Test
    fun v5CuratedAndV45AndV40AndV3AndCustomProfilesMatchMatrix() {
        // V5 Curated
        val v5c = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(modelId = "nai-diffusion-5-curated", prompt = "cat")
        )["parameters"]!!.jsonObject
        assertEquals(23, v5c["steps"]!!.jsonPrimitive.int)
        assertTrue(v5c["straight_alpha"]!!.jsonPrimitive.boolean)
        assertFalse(v5c["v4_negative_prompt"]!!.jsonObject["legacy_uc"]!!.jsonPrimitive.boolean)

        // V4.5 Full with Variety+
        val v45 = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(
                modelId = "nai-diffusion-4-5-full",
                prompt = "cat",
                width = 832,
                height = 1216,
                varietyPlus = true,
            )
        )["parameters"]!!.jsonObject
        assertEquals(28, v45["steps"]!!.jsonPrimitive.int)
        assertEquals(5.0, v45["scale"]!!.jsonPrimitive.double, 0.001)
        assertEquals(58.0, v45["skip_cfg_above_sigma"]!!.jsonPrimitive.double, 0.001)
        assertFalse(v45["v4_negative_prompt"]!!.jsonObject["legacy_uc"]!!.jsonPrimitive.boolean)

        // V4.0 Full sets legacy_uc = true
        val v40 = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(modelId = "nai-diffusion-4-full", prompt = "cat", varietyPlus = true)
        )["parameters"]!!.jsonObject
        assertTrue(v40["v4_negative_prompt"]!!.jsonObject["legacy_uc"]!!.jsonPrimitive.boolean)
        assertEquals(19.0, v40["skip_cfg_above_sigma"]!!.jsonPrimitive.double, 0.001)

        // V3 omits v4_prompt & v4_negative_prompt, uses params_version=3
        val v3 = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(modelId = "nai-diffusion-3", prompt = "cat | 1girl", smea = true, smeaDyn = true)
        )["parameters"]!!.jsonObject
        assertEquals(3, v3["params_version"]!!.jsonPrimitive.int)
        assertNull(v3["v4_prompt"])
        assertNull(v3["v4_negative_prompt"])
        assertTrue(v3["sm"]!!.jsonPrimitive.boolean)
        assertTrue(v3["sm_dyn"]!!.jsonPrimitive.boolean)

        // Custom unknown model falls back to V4/V5 schema
        val custom = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(modelId = "custom-proxy-model-x", prompt = "cat | 1girl")
        )["parameters"]!!.jsonObject
        assertEquals(4, custom["params_version"]!!.jsonPrimitive.int)
        assertFalse(custom["v4_negative_prompt"]!!.jsonObject["legacy_uc"]!!.jsonPrimitive.boolean)
        assertEquals(
            1,
            custom["v4_prompt"]!!.jsonObject["caption"]!!.jsonObject["char_captions"]!!.jsonArray.size,
        )
    }

    @Test
    fun multiCharacterSplittingHandlesEscapedPipesAndAlignment() {
        val parsed = NovelAIProtocol.splitMultiCharacterPrompt(
            "forest background, a || b | 1girl, red dress | 1boy, blue coat || hat"
        )
        assertEquals("forest background, a | b", parsed.baseCaption)
        assertEquals(listOf("1girl, red dress", "1boy, blue coat | hat"), parsed.charCaptions)

        val payload = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(
                modelId = "nai-diffusion-4-5-full",
                prompt = "scene | char1 | char2 | char3",
                negativePrompt = "bad scene | bad char1",
                qualityPresetId = "none",
                ucPresetId = "none",
            )
        )
        val params = payload["parameters"]!!.jsonObject
        val posChars = params["v4_prompt"]!!.jsonObject["caption"]!!.jsonObject["char_captions"]!!.jsonArray
        val negChars = params["v4_negative_prompt"]!!.jsonObject["caption"]!!.jsonObject["char_captions"]!!.jsonArray
        assertEquals(3, posChars.size)
        assertEquals(3, negChars.size)
        assertEquals("bad char1", negChars[0].jsonObject["char_caption"]!!.jsonPrimitive.content)
        assertEquals("", negChars[1].jsonObject["char_caption"]!!.jsonPrimitive.content)
        assertEquals("", negChars[2].jsonObject["char_caption"]!!.jsonPrimitive.content)
    }

    @Test
    fun extraParametersValidationAndDeepMergeRespectAnlasGuardOrder() {
        assertTrue(validateNovelAIExtraParametersJson("   ").isSuccess)
        assertTrue(validateNovelAIExtraParametersJson("[1, 2, 3]").isFailure)
        assertTrue(validateNovelAIExtraParametersJson("\"string\"").isFailure)
        assertTrue(validateNovelAIExtraParametersJson("{invalid").isFailure)

        val extraJson = """
            {
              "cfg_rescale": 0.35,
              "n_samples": 4,
              "steps": 50,
              "width": 2048,
              "height": 2048,
              "image": "base64paid",
              "director_reference_images": ["abc"],
              "v4_prompt": {
                "use_coords": true
              }
            }
        """.trimIndent()

        // Guard ON: extraParametersJson merges nested keys like v4_prompt.use_coords & cfg_rescale,
        // but Anlas Guard still clamps n_samples, steps, width/height, and strips paid keys.
        val guarded = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(
                modelId = "nai-diffusion-5-full",
                prompt = "1girl",
                allowPaidGeneration = false,
                extraParametersJson = extraJson,
            )
        )
        val guardedParams = guarded["parameters"]!!.jsonObject
        assertEquals(0.35, guardedParams["cfg_rescale"]!!.jsonPrimitive.double, 0.001)
        assertEquals(1, guardedParams["n_samples"]!!.jsonPrimitive.int)
        assertEquals(23, guardedParams["steps"]!!.jsonPrimitive.int)
        assertTrue(
            guardedParams["width"]!!.jsonPrimitive.int * guardedParams["height"]!!.jsonPrimitive.int <= 1_048_576
        )
        assertNull(guardedParams["image"])
        assertNull(guardedParams["director_reference_images"])
        assertTrue(guardedParams["v4_prompt"]!!.jsonObject["use_coords"]!!.jsonPrimitive.boolean)
        // Sibling keys in v4_prompt preserved by recursive deepMerge
        assertTrue(guardedParams["v4_prompt"]!!.jsonObject["use_order"]!!.jsonPrimitive.boolean)

        // Guard OFF (allowPaidGeneration = true): overrides apply directly
        val unguarded = NovelAIProtocol.buildGenerateImagePayload(
            NovelAIGenerationConfig(
                modelId = "nai-diffusion-5-full",
                prompt = "1girl",
                allowPaidGeneration = true,
                extraParametersJson = extraJson,
            )
        )
        val unguardedParams = unguarded["parameters"]!!.jsonObject
        assertEquals(4, unguardedParams["n_samples"]!!.jsonPrimitive.int)
        assertEquals(50, unguardedParams["steps"]!!.jsonPrimitive.int)
        assertEquals(2048, unguardedParams["width"]!!.jsonPrimitive.int)
        assertEquals("base64paid", unguardedParams["image"]!!.jsonPrimitive.content)
    }

    @Test
    fun textUrlNormalizationAndModelBoundaryHelpersMatchOfficialSpec() {
        assertEquals(
            "https://text.novelai.net/oa/v1",
            NovelAIProtocol.resolveTextBaseUrl(""),
        )
        assertEquals(
            "https://text.novelai.net/oa/v1",
            NovelAIProtocol.resolveTextBaseUrl("https://text.novelai.net"),
        )
        assertEquals(
            "https://text.novelai.net/oa/v1",
            NovelAIProtocol.resolveTextBaseUrl("https://text.novelai.net/v1/"),
        )
        assertEquals(
            "https://text.novelai.net/oa/v1",
            NovelAIProtocol.resolveTextBaseUrl("https://image.novelai.net/"),
        )
        assertEquals(
            "https://text.novelai.net/oa/v1",
            NovelAIProtocol.resolveTextBaseUrl("https://text.novelai.net/oa/v1/chat/completions"),
        )
        assertEquals(
            "https://proxy.example.com/v1/chat/completions",
            NovelAIProtocol.resolveTextChatCompletionsUrl("https://proxy.example.com/v1/"),
        )
        assertEquals(
            "https://text.novelai.net/oa/v1/models",
            NovelAIProtocol.resolveTextModelsUrl("https://text.novelai.net/v1"),
        )
        assertEquals(
            "https://text.novelai.net/oa/v1/chat/completions",
            NovelAIProtocol.resolveTextChatCompletionsUrl("https://text.novelai.net/v1"),
        )

        assertTrue(NovelAIProtocol.isNovelAIOfficialHost("text.novelai.net"))
        assertTrue(NovelAIProtocol.isNovelAIOfficialHost("API.NOVELAI.NET"))
        assertFalse(NovelAIProtocol.isNovelAIOfficialHost("api.openai.com"))

        assertTrue(NovelAIModels.isImageModel("nai-diffusion-5-full"))
        assertFalse(NovelAIModels.isImageModel("xialong-v1"))
        assertTrue(NovelAIModels.isLegacyCompletionOnlyTextModel("kayra-v1"))
        assertTrue(NovelAIModels.isLegacyCompletionOnlyTextModel("llama-3-erato-v1"))
        assertFalse(NovelAIModels.isLegacyCompletionOnlyTextModel("xialong-v1"))
        assertEquals(28_672, NovelAIModels.resolveTextProfile("xialong-v1")?.contextLength)
        assertEquals(28_672, NovelAIModels.resolveTextProfile("glm-4-6")?.contextLength)
    }
}

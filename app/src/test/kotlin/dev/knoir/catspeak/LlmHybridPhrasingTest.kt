package dev.knoir.catspeak

import dev.knoir.catspeak.audio.DemoMeowGenerator
import dev.knoir.catspeak.ml.AudioAnalyzer
import dev.knoir.catspeak.ml.CatPersonality
import dev.knoir.catspeak.ml.DeviceRamInfo
import dev.knoir.catspeak.ml.LlmModelCatalog
import dev.knoir.catspeak.ml.LlmPhrasePromptBuilder
import dev.knoir.catspeak.ml.PhraseRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LlmHybridPhrasingTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun catalogHidesModelsTooLargeForDeviceRam() {
        val ram2Gb = DeviceRamInfo(totalRamMb = 2048L, availableRamMb = 900L, isLowRamDevice = true)
        assertTrue(LlmModelCatalog.visibleModels(ram2Gb).isEmpty())
        assertEquals(LlmModelCatalog.ALL_MODELS.size, LlmModelCatalog.hiddenModelCount(ram2Gb))

        val ram3Gb = DeviceRamInfo(totalRamMb = 3072L, availableRamMb = 1200L)
        val visible3Gb = LlmModelCatalog.visibleModels(ram3Gb).map { it.id }
        assertEquals(listOf("smollm2_360m"), visible3Gb)

        val ram4Gb = DeviceRamInfo(totalRamMb = 4096L, availableRamMb = 1800L)
        val visible4Gb = LlmModelCatalog.visibleModels(ram4Gb).map { it.id }
        assertEquals(listOf("smollm2_360m", "qwen3_0_6b_int4"), visible4Gb)

        val ram6Gb = DeviceRamInfo(totalRamMb = 6144L, availableRamMb = 2800L)
        val visible6Gb = LlmModelCatalog.visibleModels(ram6Gb).map { it.id }
        assertEquals(listOf("smollm2_360m", "qwen3_0_6b_int4", "qwen3_0_6b_int8"), visible6Gb)

        val ram8Gb = DeviceRamInfo(totalRamMb = 8192L, availableRamMb = 4000L)
        assertEquals(LlmModelCatalog.ALL_MODELS.size, LlmModelCatalog.visibleModels(ram8Gb).size)
        assertEquals(0, LlmModelCatalog.hiddenModelCount(ram8Gb))

        // Low-RAM flag caps even if totalRamMb is higher
        val lowRam4Gb = DeviceRamInfo(totalRamMb = 4096L, availableRamMb = 1500L, isLowRamDevice = true)
        assertEquals(listOf("smollm2_360m"), LlmModelCatalog.visibleModels(lowRam4Gb).map { it.id })

        // Already-installed models stay visible so the user can delete them
        val visibleWithInstalled = LlmModelCatalog.visibleModels(ram2Gb, installedModelIds = setOf("qwen3_0_6b_int4"))
        assertEquals(listOf("qwen3_0_6b_int4"), visibleWithInstalled.map { it.id })
    }

    @Test
    fun sanitizerCleansThinkTagsQuotesPrefixesAndRejectsMetaChatter() {
        assertEquals(
            "Open the pantry immediately, human.",
            LlmPhrasePromptBuilder.sanitizeOutput("<think>Thinking about cats...</think>\n\"Open the pantry immediately, human.\""),
        )
        assertEquals(
            "Excuse me, might I trouble you for a treat?",
            LlmPhrasePromptBuilder.sanitizeOutput("Translation: “Excuse me, might I trouble you for a treat?”\nSecond line ignored."),
        )
        assertNull(LlmPhrasePromptBuilder.sanitizeOutput("Here is a cute cat sentence: Feed me!"))
        assertNull(LlmPhrasePromptBuilder.sanitizeOutput("Sure, I can help with that."))
        assertNull(LlmPhrasePromptBuilder.sanitizeOutput("   "))
        assertNull(LlmPhrasePromptBuilder.sanitizeOutput("Meow"))
    }

    @Test
    fun promptBuilderIncludesIntentPersonalityAndAcoustics() {
        val f = DemoMeowGenerator.generatePresetWav(
            tempFolder.newFile("balcony.wav"),
            DemoMeowGenerator.DemoPreset.CURIOUS_TRILL,
            seed = 12,
        )
        val analysis = AudioAnalyzer.analyzeFile(f)
        val req = PhraseRequest(
            intent = "Balcony",
            analysis = analysis,
            personality = CatPersonality.GREMLIN,
            catName = "Mochi",
            hourOfDay = 23,
        )

        val sys = LlmPhrasePromptBuilder.buildSystemInstruction(CatPersonality.GREMLIN)
        val user = LlmPhrasePromptBuilder.buildUserPrompt(req)

        assertTrue(sys.contains("Gremlin"))
        assertTrue(user.contains("Mochi"))
        assertTrue(user.contains("Balcony"))
        assertTrue(user.contains("late night"))
        assertFalse(user.isBlank())
    }
}

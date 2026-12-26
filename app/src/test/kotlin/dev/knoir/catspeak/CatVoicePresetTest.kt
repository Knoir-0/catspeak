package dev.knoir.catspeak

import dev.knoir.catspeak.audio.CatVoicePreset
import dev.knoir.catspeak.data.CatProfile
import dev.knoir.catspeak.ml.CatPersonality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatVoicePresetTest {

    @Test
    fun allPresetsHaveValidPitchRateAndSampleLine() {
        CatVoicePreset.entries.forEach { preset ->
            assertTrue(
                "${preset.name} pitch out of bounds",
                preset.defaultPitch in CatVoicePreset.MIN_PITCH..CatVoicePreset.MAX_PITCH,
            )
            assertTrue("${preset.name} speech rate must be positive", preset.speechRate > 0f)
            assertTrue("${preset.name} sample line must be non-blank", preset.sampleLine.isNotBlank())
        }
    }

    @Test
    fun clampPitchRespectsMinAndMaxBounds() {
        assertEquals(CatVoicePreset.MIN_PITCH, CatVoicePreset.clampPitch(0.1f), 0.0001f)
        assertEquals(CatVoicePreset.MAX_PITCH, CatVoicePreset.clampPitch(5.0f), 0.0001f)
        assertEquals(1.25f, CatVoicePreset.clampPitch(1.25f), 0.0001f)
    }

    @Test
    fun defaultVoicePresetMatchesPersonality() {
        assertEquals(CatVoicePreset.DIVA, CatVoicePreset.defaultFor(CatPersonality.DRAMATIC))
        assertEquals(CatVoicePreset.ARISTOCRAT, CatVoicePreset.defaultFor(CatPersonality.POLITE))
        assertEquals(CatVoicePreset.GREMLIN, CatVoicePreset.defaultFor(CatPersonality.GREMLIN))
        assertEquals(CatVoicePreset.SCIENTIST, CatVoicePreset.defaultFor(CatPersonality.LITERAL))

        val gremlinCat = CatProfile(name = "Mochi", personality = CatPersonality.GREMLIN)
        assertEquals(CatVoicePreset.GREMLIN, gremlinCat.voicePreset)
        assertEquals(CatVoicePreset.GREMLIN.defaultPitch, gremlinCat.voicePitch, 0.0001f)
    }
}

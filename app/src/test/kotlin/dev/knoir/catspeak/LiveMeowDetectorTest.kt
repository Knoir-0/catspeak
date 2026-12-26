package dev.knoir.catspeak

import dev.knoir.catspeak.audio.ConversationSensitivity
import dev.knoir.catspeak.audio.DemoMeowGenerator
import dev.knoir.catspeak.audio.LiveMeowSegmenter
import dev.knoir.catspeak.audio.MeowAcousticGate
import dev.knoir.catspeak.audio.WavUtils
import dev.knoir.catspeak.ml.AudioAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class LiveMeowDetectorTest {

    private fun sineChunk(
        freqHz: Float,
        amplitude: Float,
        sampleCount: Int = 512,
        sampleRate: Int = WavUtils.SAMPLE_RATE,
        startPhase: Double = 0.0,
    ): Pair<ShortArray, Double> {
        val out = ShortArray(sampleCount)
        var phase = startPhase
        val step = 2.0 * PI * freqHz / sampleRate
        for (i in 0 until sampleCount) {
            out[i] = (sin(phase) * amplitude * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
            phase += step
        }
        return out to phase
    }

    private fun silenceChunk(sampleCount: Int = 512): ShortArray = ShortArray(sampleCount)

    @Test
    fun segmenterCapturesPreRollAndEmitsClipAfterHangTime() {
        val segmenter = LiveMeowSegmenter(
            sampleRate = WavUtils.SAMPLE_RATE,
            initialSensitivity = ConversationSensitivity.NORMAL,
            preRollMs = 200,
            hangMs = 300,
            minVoiceMs = 150,
            maxClipMs = 3000,
        )

        // Feed 400 ms of quiet room floor first to fill pre-roll
        repeat(12) {
            val step = segmenter.processChunk(silenceChunk())
            assertFalse(step.isCapturing)
            assertNull(step.completedClip)
        }

        // Feed ~450 ms of 520 Hz meow tone
        var phase = 0.0
        repeat(14) {
            val (chunk, nextPhase) = sineChunk(520f, 0.35f, startPhase = phase)
            phase = nextPhase
            val step = segmenter.processChunk(chunk)
            assertTrue("Expected segmenter to capture during meow", step.isCapturing)
            assertNull(step.completedClip)
        }

        // Feed silence until hang-time expires (~300 ms = 10 chunks of 32 ms)
        var emitted: ShortArray? = null
        repeat(12) {
            val step = segmenter.processChunk(silenceChunk())
            if (step.completedClip != null) {
                emitted = step.completedClip
            }
        }

        assertNotNull("Expected completed clip after hang time", emitted)
        // Should include pre-roll (~3200) + meow (~7168) + hang (~4800)
        assertTrue("Clip should include pre-roll + meow", emitted!!.size >= 10000)
    }

    @Test
    fun segmenterSuppressesAudioWhileGatedForTts() {
        val segmenter = LiveMeowSegmenter(postGateCooldownMs = 200)
        segmenter.setGated(true)

        var phase = 0.0
        repeat(15) {
            val (chunk, nextPhase) = sineChunk(550f, 0.5f, startPhase = phase)
            phase = nextPhase
            val step = segmenter.processChunk(chunk)
            assertTrue(step.isGated)
            assertFalse(step.isCapturing)
            assertNull(step.completedClip)
        }

        // Ungate: first few chunks should remain in cooldown
        segmenter.setGated(false)
        val firstAfterUngate = segmenter.processChunk(sineChunk(550f, 0.5f).first)
        assertTrue("Expected post-TTS cooldown to gate initial audio", firstAfterUngate.isGated)
        assertFalse(firstAfterUngate.isCapturing)
    }

    @Test
    fun segmenterIgnoresBriefTransientClick() {
        val segmenter = LiveMeowSegmenter(
            hangMs = 200,
            minVoiceMs = 160,
        )

        // Single 32 ms loud click
        val click = sineChunk(600f, 0.6f, sampleCount = 512).first
        segmenter.processChunk(click)

        // Followed by silence
        var emitted: ShortArray? = null
        repeat(10) {
            val step = segmenter.processChunk(silenceChunk())
            if (step.completedClip != null) emitted = step.completedClip
        }
        assertNull("Brief 32 ms click should not emit a clip", emitted)
    }

    @Test
    fun meowAcousticGateAcceptsAllSyntheticCatPresets() {
        val tmpDir = createTempDirectory(prefix = "catspeak_gate_test").toFile()
        try {
            DemoMeowGenerator.DemoPreset.entries.forEach { preset ->
                val wav = File(tmpDir, "${preset.name.lowercase()}.wav")
                DemoMeowGenerator.generatePresetWav(wav, preset, seed = 42)
                val analysis = AudioAnalyzer.analyzeFile(wav)
                val result = MeowAcousticGate.evaluate(analysis)
                assertTrue(
                    "Expected preset ${preset.name} to pass gate, but got: ${result.reason} " +
                        "(pitch=${analysis.meanPitchHz}, voiced=${analysis.voicedRatio}, dur=${analysis.activeDurationSec})",
                    result.passed,
                )
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun meowAcousticGateRejectsWhiteNoiseAndLowHum() {
        val sr = WavUtils.SAMPLE_RATE
        val rng = Random(123)

        // 0.8s broadband white noise
        val whiteNoise = FloatArray((sr * 0.8f).toInt()) { (rng.nextFloat() * 2f - 1f) * 0.25f }
        val noiseAnalysis = AudioAnalyzer.analyzeSamples(whiteNoise, sr)
        val noiseResult = MeowAcousticGate.evaluate(noiseAnalysis)
        assertFalse("Broadband white noise should be rejected", noiseResult.passed)

        // 0.8s low 110 Hz hum (typical low male speech / appliance hum)
        val lowHum = FloatArray((sr * 0.8f).toInt()) { i ->
            (sin(2.0 * PI * 110.0 * i / sr) * 0.3f).toFloat()
        }
        val humAnalysis = AudioAnalyzer.analyzeSamples(lowHum, sr)
        val humResult = MeowAcousticGate.evaluate(humAnalysis)
        assertFalse("Low 110 Hz hum should be rejected", humResult.passed)
    }

    @Test
    fun sensitivityCyclesCleanly() {
        assertEquals(ConversationSensitivity.NORMAL, ConversationSensitivity.QUIET.next())
        assertEquals(ConversationSensitivity.NOISY, ConversationSensitivity.NORMAL.next())
        assertEquals(ConversationSensitivity.QUIET, ConversationSensitivity.NOISY.next())
    }
}

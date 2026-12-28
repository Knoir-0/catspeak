package dev.knoir.catspeak

import dev.knoir.catspeak.audio.ConversationSensitivity
import dev.knoir.catspeak.audio.DemoMeowGenerator
import dev.knoir.catspeak.audio.FelineAudioPreprocessor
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
import kotlin.math.sqrt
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

    @Test
    fun bandPassAttenuatesLowRumbleAndPreservesFelineBand() {
        val sr = WavUtils.SAMPLE_RATE
        val n = sr / 2 // 0.5s
        val lowRumble = FloatArray(n) { i -> (sin(2.0 * PI * 80.0 * i / sr) * 0.4).toFloat() }
        val catTone = FloatArray(n) { i -> (sin(2.0 * PI * 650.0 * i / sr) * 0.4).toFloat() }

        val filteredRumble = FelineAudioPreprocessor.bandPass(lowRumble, sr)
        val filteredCat = FelineAudioPreprocessor.bandPass(catTone, sr)

        // Skip initial 40 ms filter settling transient
        val start = sr / 25
        val rumbleRms = rmsOf(filteredRumble, start)
        val catRms = rmsOf(filteredCat, start)

        assertTrue("Expected 80 Hz rumble to be heavily attenuated (got $rumbleRms)", rumbleRms < 0.04f)
        assertTrue("Expected 650 Hz cat tone to be preserved (got $catRms)", catRms > 0.24f)
    }

    @Test
    fun normalizeForAnalysisBoostsQuietMeowWithoutBoostingSilence() {
        val sr = WavUtils.SAMPLE_RATE
        val silence = FloatArray(sr / 2) { 0.0005f * sin(2.0 * PI * 500.0 * it / sr).toFloat() }
        val normSilence = FelineAudioPreprocessor.normalizeForAnalysis(silence, sr)
        assertEquals(1f, normSilence.appliedGain, 0.01f)

        val quietMeow = FloatArray(sr / 2) { i ->
            if (i in (sr / 5)..(sr / 5 + sr / 8)) {
                (sin(2.0 * PI * 580.0 * i / sr) * 0.016).toFloat()
            } else {
                0f
            }
        }
        val normQuiet = FelineAudioPreprocessor.normalizeForAnalysis(quietMeow, sr)
        assertTrue("Expected quiet meow to be boosted (gain=${normQuiet.appliedGain})", normQuiet.appliedGain > 3f)
        assertTrue("Expected normalized active RMS near target", normQuiet.normalizedActiveRms >= 0.08f)
    }

    @Test
    fun segmenterIgnoresLowFrequencyRoomRumble() {
        val segmenter = LiveMeowSegmenter(
            sampleRate = WavUtils.SAMPLE_RATE,
            initialSensitivity = ConversationSensitivity.QUIET,
        )
        var phase = 0.0
        var everCaptured = false
        repeat(40) {
            val (chunk, nextPhase) = sineChunk(85f, 0.30f, sampleCount = 256, startPhase = phase)
            phase = nextPhase
            val step = segmenter.processChunk(chunk)
            if (step.isCapturing || step.completedClip != null) everCaptured = true
        }
        assertFalse("85 Hz room rumble should not trigger capture", everCaptured)
    }

    @Test
    fun quickAndQuietMeowPassesEndToEndSegmenterAndGate() {
        val sr = WavUtils.SAMPLE_RATE
        val segmenter = LiveMeowSegmenter(
            sampleRate = sr,
            initialSensitivity = ConversationSensitivity.NORMAL,
            preRollMs = 200,
            hangMs = 240,
            minVoiceMs = 80,
        )

        // Warm up pre-roll with low-level room rumble (80 Hz @ 0.08 amplitude)
        var rumblePhase = 0.0
        repeat(15) {
            val (chunk, nextPhase) = sineChunk(80f, 0.08f, sampleCount = 256, startPhase = rumblePhase)
            rumblePhase = nextPhase
            segmenter.processChunk(chunk)
        }

        // Feed a quick (~112 ms = 7 chunks of 16 ms) and quiet (~0.020 amplitude) 640 Hz chirp
        // overlaid on top of the 80 Hz room rumble
        var meowPhase = 0.0
        val meowStep = 2.0 * PI * 640.0 / sr
        val rumbleStep = 2.0 * PI * 80.0 / sr
        repeat(7) {
            val chunk = ShortArray(256)
            for (i in 0 until 256) {
                val sample = sin(meowPhase) * 0.020 + sin(rumblePhase) * 0.08
                chunk[i] = (sample * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
                meowPhase += meowStep
                rumblePhase += rumbleStep
            }
            segmenter.processChunk(chunk)
        }

        // Feed room rumble until hang-time finishes
        var emitted: ShortArray? = null
        repeat(24) {
            val (chunk, nextPhase) = sineChunk(80f, 0.08f, sampleCount = 256, startPhase = rumblePhase)
            rumblePhase = nextPhase
            val step = segmenter.processChunk(chunk)
            if (step.completedClip != null) emitted = step.completedClip
        }

        val captured = requireNotNull(emitted) { "Expected quick, quiet meow to be captured by segmenter" }

        val floatSamples = FloatArray(captured.size) { i -> captured[i] / 32768f }
        val analysis = AudioAnalyzer.analyzeSamples(floatSamples, sr)
        val gate = MeowAcousticGate.evaluate(analysis)
        assertTrue(
            "Expected quick, quiet meow to pass acoustic gate, got: ${gate.reason} " +
                "(dur=${analysis.activeDurationSec}, rms=${analysis.rmsEnergy}, " +
                "pitch=${analysis.meanPitchHz}, voiced=${analysis.voicedRatio})",
            gate.passed,
        )
        assertTrue("Expected detected pitch near 640 Hz, got ${analysis.meanPitchHz}", analysis.meanPitchHz in 560f..720f)
    }

    @Test
    fun meowAcousticGateRejectsHarmonicHumanMaleAndFemaleSpeech() {
        val sr = WavUtils.SAMPLE_RATE
        val durationSamples = (sr * 0.7f).toInt()

        // Harmonic male voice at 125 Hz (has strong 250/375/500 Hz harmonics above the 210 Hz HPF)
        val maleVoice = FloatArray(durationSamples) { i ->
            val t = i.toDouble() / sr
            val sig = 0.45 * sin(2.0 * PI * 125.0 * t) +
                0.35 * sin(2.0 * PI * 250.0 * t) +
                0.25 * sin(2.0 * PI * 375.0 * t) +
                0.15 * sin(2.0 * PI * 500.0 * t)
            (sig * 0.35).toFloat()
        }
        val maleAnalysis = AudioAnalyzer.analyzeSamples(maleVoice, sr)
        val maleGate = MeowAcousticGate.evaluate(maleAnalysis)
        assertFalse(
            "Harmonic 125 Hz male voice should be rejected (detected pitch=${maleAnalysis.meanPitchHz} Hz)",
            maleGate.passed,
        )

        // Harmonic female voice at 195 Hz (has strong 390/585 Hz harmonics)
        val femaleVoice = FloatArray(durationSamples) { i ->
            val t = i.toDouble() / sr
            val sig = 0.50 * sin(2.0 * PI * 195.0 * t) +
                0.35 * sin(2.0 * PI * 390.0 * t) +
                0.20 * sin(2.0 * PI * 585.0 * t)
            (sig * 0.35).toFloat()
        }
        val femaleAnalysis = AudioAnalyzer.analyzeSamples(femaleVoice, sr)
        val femaleGate = MeowAcousticGate.evaluate(femaleAnalysis)
        assertFalse(
            "Harmonic 195 Hz female voice should be rejected (detected pitch=${femaleAnalysis.meanPitchHz} Hz)",
            femaleGate.passed,
        )
    }

    @Test
    fun meowAcousticGateAcceptsHighPitchedChirpAndGlidingMeow() {
        val sr = WavUtils.SAMPLE_RATE
        val rng = Random(77)

        // High-pitched 1750 Hz kitten/cat squeak chirp (0.25s)
        val highChirpSamples = (sr * 0.25f).toInt()
        val highChirp = FloatArray(highChirpSamples) { i ->
            val t = i.toDouble() / sr
            val sig = 0.70 * sin(2.0 * PI * 1750.0 * t) + 0.30 * sin(2.0 * PI * 3500.0 * t)
            (sig * 0.22).toFloat()
        }
        val highAnalysis = AudioAnalyzer.analyzeSamples(highChirp, sr)
        val highGate = MeowAcousticGate.evaluate(highAnalysis)
        assertTrue(
            "High-pitched 1750 Hz cat chirp should pass gate, got: ${highGate.reason} " +
                "(pitch=${highAnalysis.meanPitchHz}, voiced=${highAnalysis.voicedRatio})",
            highGate.passed,
        )
        assertTrue(
            "Expected high chirp pitch near 1750 Hz, got ${highAnalysis.meanPitchHz}",
            highAnalysis.meanPitchHz in 1600f..1900f,
        )

        // Rapidly gliding, slightly breathy cat meow (420 Hz -> 920 Hz -> 500 Hz over 0.65s)
        val glideSamples = (sr * 0.65f).toInt()
        val glideMeow = FloatArray(glideSamples)
        var phase = 0.0
        for (i in 0 until glideSamples) {
            val p = i.toFloat() / glideSamples
            val f0 = if (p < 0.45f) {
                420f + (500f * (p / 0.45f))
            } else {
                920f - (420f * ((p - 0.45f) / 0.55f))
            }
            phase += 2.0 * PI * f0 / sr
            val harmonic = 0.55 * sin(phase) + 0.30 * sin(2.0 * phase) + 0.15 * sin(3.0 * phase)
            val breath = (rng.nextDouble() * 2.0 - 1.0) * 0.08
            glideMeow[i] = ((harmonic + breath) * 0.18).toFloat()
        }
        val glideAnalysis = AudioAnalyzer.analyzeSamples(glideMeow, sr)
        val glideGate = MeowAcousticGate.evaluate(glideAnalysis)
        assertTrue(
            "Gliding breathy cat meow should pass gate, got: ${glideGate.reason} " +
                "(pitch=${glideAnalysis.meanPitchHz}, voiced=${glideAnalysis.voicedRatio})",
            glideGate.passed,
        )
    }

    private fun rmsOf(samples: FloatArray, startIdx: Int): Float {
        var sumSq = 0.0
        val count = samples.size - startIdx
        for (i in startIdx until samples.size) {
            val v = samples[i].toDouble()
            sumSq += v * v
        }
        return sqrt(sumSq / count).toFloat()
    }
}

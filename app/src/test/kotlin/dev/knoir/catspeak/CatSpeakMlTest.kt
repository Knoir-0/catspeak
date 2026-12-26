package dev.knoir.catspeak

import dev.knoir.catspeak.audio.DemoMeowGenerator
import dev.knoir.catspeak.ml.AudioAnalyzer
import dev.knoir.catspeak.ml.BaselineEngine
import dev.knoir.catspeak.ml.CatDetectionOutcome
import dev.knoir.catspeak.ml.CatPersonality
import dev.knoir.catspeak.ml.CatVoiceIdentifier
import dev.knoir.catspeak.ml.CatVoiceSample
import dev.knoir.catspeak.ml.LabeledSample
import dev.knoir.catspeak.ml.PersonalClassifier
import dev.knoir.catspeak.ml.PhrasingEngine
import dev.knoir.catspeak.ml.PredictionSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CatSpeakMlTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun audioAnalyzerExtractsFeaturesAndDistinguishesPresets() {
        val curiousFile = DemoMeowGenerator.generatePresetWav(
            tempFolder.newFile("curious.wav"),
            DemoMeowGenerator.DemoPreset.CURIOUS_TRILL,
            seed = 42,
        )
        val annoyedFile = DemoMeowGenerator.generatePresetWav(
            tempFolder.newFile("annoyed.wav"),
            DemoMeowGenerator.DemoPreset.ANNOYED_YOWL,
            seed = 42,
        )

        val curiousAnalysis = AudioAnalyzer.analyzeFile(curiousFile)
        val annoyedAnalysis = AudioAnalyzer.analyzeFile(annoyedFile)

        assertEquals(36, curiousAnalysis.featureVector.size)
        assertTrue("Curious trill should have higher pitch than annoyed yowl", curiousAnalysis.meanPitchHz > annoyedAnalysis.meanPitchHz)
        assertTrue("Curious trill should have rising pitch slope", curiousAnalysis.pitchSlopeHzPerSec > 0f)
        assertTrue("Annoyed yowl should have higher ZCR/roughness", annoyedAnalysis.zeroCrossingRate > curiousAnalysis.zeroCrossingRate)

        val basePred = BaselineEngine.predict(curiousAnalysis)
        assertEquals(PredictionSource.BASELINE, basePred.source)
        assertTrue(basePred.confidence in 0.05f..0.99f)
    }

    @Test
    fun personalClassifierTrainsAndSeparatesCatIntents() {
        val presets = listOf(
            DemoMeowGenerator.DemoPreset.HUNGRY_WAIL,
            DemoMeowGenerator.DemoPreset.CURIOUS_TRILL,
            DemoMeowGenerator.DemoPreset.ANNOYED_YOWL,
            DemoMeowGenerator.DemoPreset.PLAY_CHATTER,
        )

        val samples = mutableListOf<LabeledSample>()
        for (preset in presets) {
            repeat(4) { i ->
                val f = DemoMeowGenerator.generatePresetWav(
                    tempFolder.newFile("${preset.name}_$i.wav"),
                    preset,
                    seed = 100 + i * 17,
                )
                val analysis = AudioAnalyzer.analyzeFile(f)
                samples.add(LabeledSample("${preset.name}_$i", preset.suggestedIntent, analysis.featureVector))
            }
        }

        val classifier = PersonalClassifier()
        val metrics = classifier.train(samples)
        assertTrue(metrics.isActive)
        assertEquals(16, metrics.trainedClipCount)
        assertEquals(4, metrics.trainedIntentCount)
        assertNotNull(metrics.loocvAccuracy)
        assertTrue("Expected high LOOCV accuracy, got ${metrics.loocvAccuracy}", (metrics.loocvAccuracy ?: 0f) >= 0.85f)

        val testCurious = DemoMeowGenerator.generatePresetWav(
            tempFolder.newFile("test_curious.wav"),
            DemoMeowGenerator.DemoPreset.CURIOUS_TRILL,
            seed = 999,
        )
        val pred = classifier.predict(AudioAnalyzer.analyzeFile(testCurious).featureVector)
        assertNotNull(pred)
        assertEquals("Curious", pred!!.intent)
        assertEquals(PredictionSource.PERSONALIZED, pred.source)
    }

    @Test
    fun phrasingEngineProducesOfflineTranslationsForAllIntents() {
        val f = DemoMeowGenerator.generatePresetWav(
            tempFolder.newFile("sample.wav"),
            DemoMeowGenerator.DemoPreset.HUNGRY_WAIL,
            seed = 7,
        )
        val analysis = AudioAnalyzer.analyzeFile(f)
        for (intent in BaselineEngine.DEFAULT_INTENTS + "Treats") {
            for (personality in CatPersonality.entries) {
                val text = PhrasingEngine.translate(intent, analysis, personality, "Mochi")
                assertTrue("Empty translation for $intent/$personality", text.isNotBlank())
            }
        }
    }

    @Test
    fun catVoiceIdentifierDistinguishesCatsAndSuggestsSwitch() {
        val identifier = CatVoiceIdentifier()

        // Single cat should not activate voice ID
        val singleCatSamples = (0 until 3).map { i ->
            val f = DemoMeowGenerator.generatePresetWav(
                tempFolder.newFile("luna_only_$i.wav"),
                DemoMeowGenerator.DemoPreset.CURIOUS_TRILL,
                seed = 200 + i * 11,
            )
            CatVoiceSample("luna_$i", "cat_luna", AudioAnalyzer.analyzeFile(f).featureVector)
        }
        val singleMetrics = identifier.train(singleCatSamples)
        assertFalse(singleMetrics.isActive)
        assertNull(identifier.identify(singleCatSamples.first().features))

        // Add second cat with distinct vocalization signature
        val secondCatSamples = (0 until 3).map { i ->
            val f = DemoMeowGenerator.generatePresetWav(
                tempFolder.newFile("mochi_$i.wav"),
                DemoMeowGenerator.DemoPreset.ANNOYED_YOWL,
                seed = 300 + i * 13,
            )
            CatVoiceSample("mochi_$i", "cat_mochi", AudioAnalyzer.analyzeFile(f).featureVector)
        }

        val multiMetrics = identifier.train(singleCatSamples + secondCatSamples)
        assertTrue(multiMetrics.isActive)
        assertEquals(2, multiMetrics.trainedCatCount)
        assertEquals(6, multiMetrics.trainedClipCount)

        // New meow sounding like Mochi recorded while Luna is active -> should suggest Mochi
        val mochiTestFile = DemoMeowGenerator.generatePresetWav(
            tempFolder.newFile("mochi_test.wav"),
            DemoMeowGenerator.DemoPreset.ANNOYED_YOWL,
            seed = 777,
        )
        val mochiFeatures = AudioAnalyzer.analyzeFile(mochiTestFile).featureVector
        val suggestion = identifier.suggestAlternateCat(mochiFeatures, activeCatId = "cat_luna")
        assertNotNull("Expected alternate cat suggestion for Mochi", suggestion)
        assertEquals("cat_mochi", suggestion!!.catId)

        // Same meow when Mochi is already active -> should NOT suggest switching
        val noSuggestion = identifier.suggestAlternateCat(mochiFeatures, activeCatId = "cat_mochi")
        assertNull("Should not suggest switching when active cat matches", noSuggestion)
    }

    @Test
    fun catVoiceIdentifierAutoDetectsOrReportsNotEnoughDataAndUncertain() {
        val identifier = CatVoiceIdentifier()

        val lunaSamples = (0 until 2).map { i ->
            val f = DemoMeowGenerator.generatePresetWav(
                tempFolder.newFile("detect_luna_$i.wav"),
                DemoMeowGenerator.DemoPreset.CURIOUS_TRILL,
                seed = 400 + i * 7,
            )
            CatVoiceSample("dluna_$i", "cat_luna", AudioAnalyzer.analyzeFile(f).featureVector)
        }
        val mochiSamples = (0 until 2).map { i ->
            val f = DemoMeowGenerator.generatePresetWav(
                tempFolder.newFile("detect_mochi_$i.wav"),
                DemoMeowGenerator.DemoPreset.ANNOYED_YOWL,
                seed = 500 + i * 7,
            )
            CatVoiceSample("dmochi_$i", "cat_mochi", AudioAnalyzer.analyzeFile(f).featureVector)
        }

        val testMochiFile = DemoMeowGenerator.generatePresetWav(
            tempFolder.newFile("detect_mochi_query.wav"),
            DemoMeowGenerator.DemoPreset.ANNOYED_YOWL,
            seed = 888,
        )
        val testMochiFeatures = AudioAnalyzer.analyzeFile(testMochiFile).featureVector

        // Before training with >=2 cats -> NotEnoughData
        identifier.train(lunaSamples)
        assertEquals(CatDetectionOutcome.NotEnoughData, identifier.detectCat(testMochiFeatures))

        // After training with 2 cats (2 clips each) -> auto-detects Mochi
        identifier.train(lunaSamples + mochiSamples)
        val outcome = identifier.detectCat(testMochiFeatures)
        assertTrue("Expected Detected outcome, got $outcome", outcome is CatDetectionOutcome.Detected)
        assertEquals("cat_mochi", (outcome as CatDetectionOutcome.Detected).prediction.catId)

        // With an impossibly high threshold -> Uncertain with bestGuess still populated
        val uncertainOutcome = identifier.detectCat(testMochiFeatures, minConfidence = 0.999f)
        assertTrue("Expected Uncertain outcome, got $uncertainOutcome", uncertainOutcome is CatDetectionOutcome.Uncertain)
        assertEquals("cat_mochi", (uncertainOutcome as CatDetectionOutcome.Uncertain).bestGuess?.catId)
    }
}

package dev.knoir.catspeak.ml

data class CatVoiceSample(
    val id: String,
    val catId: String,
    val features: FloatArray,
)

data class CatVoiceMetrics(
    val trainedClipCount: Int = 0,
    val trainedCatCount: Int = 0,
    val loocvAccuracy: Float? = null,
    val isActive: Boolean = false,
)

data class CatVoicePrediction(
    val catId: String,
    val confidence: Float,
    val topCandidates: List<Pair<String, Float>>,
)

sealed class CatDetectionOutcome {
    data object NotEnoughData : CatDetectionOutcome()
    data class Detected(val prediction: CatVoicePrediction) : CatDetectionOutcome()
    data class Uncertain(val bestGuess: CatVoicePrediction?) : CatDetectionOutcome()
}

/**
 * 100% on-device speaker-ID classifier for multi-cat households.
 * Reuses the standardized cosine centroid + weighted k-NN engine to recognize
 * which cat vocalized, so CatSpeak can auto-detect the cat during translation.
 */
class CatVoiceIdentifier {
    private val classifier = PersonalClassifier()

    var metrics: CatVoiceMetrics = CatVoiceMetrics()
        private set

    fun train(samples: List<CatVoiceSample>): CatVoiceMetrics {
        val valid = samples.filter { it.features.isNotEmpty() && it.catId.isNotBlank() }
        val byCat = valid.groupBy { it.catId }
        val eligibleCats = byCat.filterValues { it.size >= MIN_CLIPS_PER_CAT }

        if (eligibleCats.size < 2) {
            classifier.train(emptyList())
            metrics = CatVoiceMetrics(
                trainedClipCount = valid.size,
                trainedCatCount = eligibleCats.size,
                loocvAccuracy = null,
                isActive = false,
            )
            return metrics
        }

        val labeled = eligibleCats.values.flatten().map { sample ->
            LabeledSample(
                id = sample.id,
                intent = sample.catId,
                features = sample.features,
            )
        }
        val m = classifier.train(labeled)
        metrics = CatVoiceMetrics(
            trainedClipCount = m.trainedClipCount,
            trainedCatCount = m.trainedIntentCount,
            loocvAccuracy = m.loocvAccuracy,
            isActive = m.isActive,
        )
        return metrics
    }

    fun identify(features: FloatArray): CatVoicePrediction? {
        if (!metrics.isActive) return null
        val pred = classifier.predict(features) ?: return null
        return CatVoicePrediction(
            catId = pred.intent,
            confidence = pred.confidence,
            topCandidates = pred.topCandidates,
        )
    }

    /**
     * Auto-detects which cat vocalized from [features].
     * Returns [CatDetectionOutcome.NotEnoughData] if fewer than 2 cats have [MIN_CLIPS_PER_CAT] clips,
     * [CatDetectionOutcome.Detected] if the top match meets [minConfidence], or
     * [CatDetectionOutcome.Uncertain] when confidence is below threshold.
     */
    fun detectCat(
        features: FloatArray,
        minConfidence: Float = DEFAULT_AUTO_DETECT_THRESHOLD,
    ): CatDetectionOutcome {
        if (!metrics.isActive) return CatDetectionOutcome.NotEnoughData
        val pred = identify(features) ?: return CatDetectionOutcome.Uncertain(null)
        return if (pred.confidence >= minConfidence) {
            CatDetectionOutcome.Detected(pred)
        } else {
            CatDetectionOutcome.Uncertain(pred)
        }
    }

    /**
     * Returns a suggestion if the vocalization matches a different cat than [activeCatId]
     * with at least [minConfidence] certainty.
     */
    fun suggestAlternateCat(
        features: FloatArray,
        activeCatId: String,
        minConfidence: Float = DEFAULT_SUGGESTION_THRESHOLD,
    ): CatVoicePrediction? {
        val pred = identify(features) ?: return null
        if (pred.catId == activeCatId) return null
        if (pred.confidence < minConfidence) return null
        return pred
    }

    companion object {
        const val MIN_CLIPS_PER_CAT = 2
        const val DEFAULT_AUTO_DETECT_THRESHOLD = 0.55f
        const val DEFAULT_SUGGESTION_THRESHOLD = 0.60f
    }
}

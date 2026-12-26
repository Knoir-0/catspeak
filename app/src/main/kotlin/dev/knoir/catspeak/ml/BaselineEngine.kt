package dev.knoir.catspeak.ml

import kotlin.math.exp

enum class PredictionSource(val displayLabel: String) {
    BASELINE("Day-1 Acoustic"),
    PERSONALIZED("Personal Model"),
}

data class PredictionResult(
    val intent: String,
    val confidence: Float,
    val source: PredictionSource,
    val topCandidates: List<Pair<String, Float>>,
)

/**
 * Day-1 offline prosodic heuristic engine based on feline vocalization acoustics
 * (pitch contour, duration, trill/chirp modulation, energy, roughness/ZCR, bursts).
 */
object BaselineEngine {
    val DEFAULT_INTENTS = listOf(
        "Hungry",
        "Door",
        "Attention",
        "Play",
        "Annoyed",
        "Greeting",
        "Curious",
    )

    fun predict(analysis: AcousticAnalysis, hourOfDay: Int = 12): PredictionResult {
        val scores = mutableMapOf<String, Float>()
        for (intent in DEFAULT_INTENTS) scores[intent] = 0.25f

        val dur = analysis.activeDurationSec
        val pitch = analysis.meanPitchHz
        val slope = analysis.pitchSlopeHzPerSec
        val rms = analysis.rmsEnergy
        val zcr = analysis.zeroCrossingRate
        val bursts = analysis.burstCount

        // Hungry: sustained mid-high meow, insistent energy, slight mealtime boost
        scores["Hungry"] = scores["Hungry"]!! +
            (if (dur > 0.9f) 0.9f else 0.1f) +
            (if (pitch in 420f..740f) 0.6f else 0f) +
            (if (rms > 0.14f) 0.5f else 0f) +
            (if (hourOfDay in 6..9 || hourOfDay in 16..19) 0.35f else 0f)

        // Door: multi-burst or steady insistent mid-pitch demand
        scores["Door"] = scores["Door"]!! +
            (if (bursts >= 2 && dur > 0.8f) 1.0f else 0f) +
            (if (pitch in 380f..650f && rms > 0.12f) 0.5f else 0f) +
            (if (slope in -80f..80f && dur > 0.7f) 0.35f else 0f)

        // Curious: rising pitch contour ("question mark" meow) or inquisitive trill
        scores["Curious"] = scores["Curious"]!! +
            (if (slope > 95f) 1.25f else 0f) +
            (if (analysis.isTrill) 0.75f else 0f) +
            (if (dur in 0.35f..0.95f) 0.4f else 0f)

        // Greeting: short, bright, trilly or gentle mid-high chirp
        scores["Greeting"] = scores["Greeting"]!! +
            (if (dur < 0.62f) 0.95f else 0f) +
            (if (analysis.isTrill) 0.65f else 0f) +
            (if (pitch > 520f && rms < 0.22f) 0.55f else 0f)

        // Play: rapid multiple chirps / high-pitched chatter
        scores["Play"] = scores["Play"]!! +
            (if (bursts >= 3) 1.3f else if (bursts == 2 && pitch > 680f) 0.7f else 0f) +
            (if (pitch > 680f) 0.75f else 0f)

        // Annoyed: low pitch or harsh noisy yowl (high ZCR / high energy / falling)
        scores["Annoyed"] = scores["Annoyed"]!! +
            (if (pitch in 150f..360f) 1.25f else 0f) +
            (if (zcr > 0.14f) 0.9f else 0f) +
            (if (rms > 0.22f && slope < -40f) 0.55f else 0f)

        // Attention: soft-to-medium melodic meow, moderate length
        scores["Attention"] = scores["Attention"]!! +
            (if (dur in 0.55f..1.15f && rms in 0.05f..0.16f) 0.85f else 0f) +
            (if (pitch in 450f..700f && bursts == 1) 0.45f else 0f)

        // Softmax to probabilities (keep cold-start confidence realistic: max ~0.72)
        val maxScore = scores.values.maxOrNull() ?: 0f
        val expMap = scores.mapValues { (_, v) -> exp(((v - maxScore) * 1.4f).toDouble()).toFloat() }
        val sumExp = expMap.values.sum().coerceAtLeast(1e-6f)
        val sorted = expMap
            .map { (k, v) -> k to ((v / sumExp) * 0.82f).coerceIn(0.05f, 0.74f) }
            .sortedByDescending { it.second }

        val best = sorted.first()
        return PredictionResult(
            intent = best.first,
            confidence = best.second,
            source = PredictionSource.BASELINE,
            topCandidates = sorted.take(3),
        )
    }
}

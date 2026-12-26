package dev.knoir.catspeak.ml

import kotlin.math.exp
import kotlin.math.sqrt

data class LabeledSample(
    val id: String,
    val intent: String,
    val features: FloatArray,
)

data class ModelMetrics(
    val trainedClipCount: Int = 0,
    val trainedIntentCount: Int = 0,
    val loocvAccuracy: Float? = null,
    val isActive: Boolean = false,
)

/**
 * 100% on-device personalized few-shot audio classifier.
 * Uses z-score standardization + hybrid cosine centroid & weighted k-NN voting,
 * which generalizes well even with 2-5 clips per intent and scales cleanly to hundreds.
 */
class PersonalClassifier {
    private var featureDim: Int = 0
    private var mean: FloatArray = FloatArray(0)
    private var std: FloatArray = FloatArray(0)
    private var normalizedSamples: List<Pair<String, FloatArray>> = emptyList()
    private var centroids: Map<String, FloatArray> = emptyMap()

    var metrics: ModelMetrics = ModelMetrics()
        private set

    fun train(samples: List<LabeledSample>): ModelMetrics {
        val valid = samples.filter { it.features.isNotEmpty() }
        val distinctIntents = valid.map { it.intent }.distinct()
        if (valid.size < 2 || distinctIntents.size < 2) {
            normalizedSamples = emptyList()
            centroids = emptyMap()
            metrics = ModelMetrics(
                trainedClipCount = valid.size,
                trainedIntentCount = distinctIntents.size,
                loocvAccuracy = null,
                isActive = false,
            )
            return metrics
        }

        featureDim = valid.first().features.size
        val (m, s) = computeStats(valid.map { it.features }, featureDim)
        mean = m
        std = s

        normalizedSamples = valid.map { it.intent to l2Normalize(standardize(it.features, mean, std)) }
        centroids = computeCentroids(normalizedSamples, featureDim)

        val loocv = computeLoocvAccuracy(valid)
        metrics = ModelMetrics(
            trainedClipCount = valid.size,
            trainedIntentCount = distinctIntents.size,
            loocvAccuracy = loocv,
            isActive = true,
        )
        return metrics
    }

    fun predict(features: FloatArray): PredictionResult? {
        if (!metrics.isActive || features.size != featureDim || normalizedSamples.isEmpty()) {
            return null
        }
        val query = l2Normalize(standardize(features, mean, std))
        val probs = scoreQuery(query, normalizedSamples, centroids)
        val sorted = probs.entries.sortedByDescending { it.value }.map { it.key to it.value }
        val best = sorted.firstOrNull() ?: return null

        // Scale confidence slightly down when dataset is still tiny (<6 clips)
        val maturity = (metrics.trainedClipCount.toFloat() / 8f).coerceIn(0.65f, 1.0f)
        return PredictionResult(
            intent = best.first,
            confidence = (best.second * maturity).coerceIn(0.15f, 0.98f),
            source = PredictionSource.PERSONALIZED,
            topCandidates = sorted.take(3),
        )
    }

    private fun computeLoocvAccuracy(samples: List<LabeledSample>): Float? {
        // Need at least 2 samples in at least 2 classes for meaningful LOOCV
        val counts = samples.groupingBy { it.intent }.eachCount()
        val eligible = samples.filter { (counts[it.intent] ?: 0) >= 2 }
        if (eligible.size < 4) return null

        var correct = 0
        for (target in eligible) {
            val fold = samples.filter { it.id != target.id }
            val (m, s) = computeStats(fold.map { it.features }, featureDim)
            val foldNorm = fold.map { it.intent to l2Normalize(standardize(it.features, m, s)) }
            val foldCentroids = computeCentroids(foldNorm, featureDim)
            val q = l2Normalize(standardize(target.features, m, s))
            val pred = scoreQuery(q, foldNorm, foldCentroids).maxByOrNull { it.value }?.key
            if (pred == target.intent) correct++
        }
        return correct.toFloat() / eligible.size
    }

    private fun scoreQuery(
        query: FloatArray,
        samples: List<Pair<String, FloatArray>>,
        classCentroids: Map<String, FloatArray>,
    ): Map<String, Float> {
        val k = minOf(5, samples.size)
        val neighbors = samples
            .map { (label, vec) -> label to dot(query, vec) }
            .sortedByDescending { it.second }
            .take(k)

        val knnScores = mutableMapOf<String, Float>()
        for ((label, sim) in neighbors) {
            val weight = exp((sim * 4.0).toDouble()).toFloat()
            knnScores[label] = (knnScores[label] ?: 0f) + weight
        }
        val knnTotal = knnScores.values.sum().coerceAtLeast(1e-6f)

        // Blend 60% weighted k-NN + 40% nearest-centroid cosine similarity
        val combinedLogits = mutableMapOf<String, Float>()
        for ((label, centroid) in classCentroids) {
            val centroidSim = dot(query, centroid)
            val knnProb = (knnScores[label] ?: 0f) / knnTotal
            combinedLogits[label] = 0.60f * (knnProb * 3.0f) + 0.40f * (centroidSim * 3.0f)
        }

        val maxLogit = combinedLogits.values.maxOrNull() ?: 0f
        val exps = combinedLogits.mapValues { (_, v) -> exp((v - maxLogit).toDouble()).toFloat() }
        val sumExp = exps.values.sum().coerceAtLeast(1e-6f)
        return exps.mapValues { (_, v) -> v / sumExp }
    }

    private fun computeStats(vectors: List<FloatArray>, dim: Int): Pair<FloatArray, FloatArray> {
        val m = FloatArray(dim)
        val s = FloatArray(dim)
        for (d in 0 until dim) {
            var sum = 0.0
            for (v in vectors) sum += v[d]
            val meanVal = sum / vectors.size
            m[d] = meanVal.toFloat()

            var varSum = 0.0
            for (v in vectors) {
                val diff = v[d] - meanVal
                varSum += diff * diff
            }
            val stdVal = sqrt(varSum / vectors.size).toFloat()
            s[d] = if (stdVal > 1e-4f) stdVal else 1f
        }
        return m to s
    }

    private fun computeCentroids(
        samples: List<Pair<String, FloatArray>>,
        dim: Int,
    ): Map<String, FloatArray> {
        return samples.groupBy({ it.first }, { it.second }).mapValues { (_, vecs) ->
            val avg = FloatArray(dim)
            for (v in vecs) {
                for (d in 0 until dim) avg[d] += v[d]
            }
            for (d in 0 until dim) avg[d] /= vecs.size
            l2Normalize(avg)
        }
    }

    private fun standardize(vec: FloatArray, m: FloatArray, s: FloatArray): FloatArray =
        FloatArray(vec.size) { i -> ((vec[i] - m[i]) / s[i]).coerceIn(-5f, 5f) }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var normSq = 0.0
        for (v in vec) normSq += v * v
        val norm = sqrt(normSq).toFloat()
        return if (norm > 1e-6f) FloatArray(vec.size) { vec[it] / norm } else vec.copyOf()
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }
}

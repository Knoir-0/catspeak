package dev.knoir.catspeak.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Second-order IIR biquad filter (Direct Form II Transposed) using double-precision state
 * for numerical stability at low cutoff frequencies.
 */
class BiquadFilter(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun processSample(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    companion object {
        private const val BUTTERWORTH_Q = 0.7071067811865476

        fun highPass(cutoffHz: Float, sampleRate: Int, q: Double = BUTTERWORTH_Q): BiquadFilter {
            val w0 = 2.0 * PI * cutoffHz.toDouble() / sampleRate.toDouble()
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            return BiquadFilter(
                b0 = ((1.0 + cosW0) * 0.5) / a0,
                b1 = -(1.0 + cosW0) / a0,
                b2 = ((1.0 + cosW0) * 0.5) / a0,
                a1 = (-2.0 * cosW0) / a0,
                a2 = (1.0 - alpha) / a0,
            )
        }

        fun lowPass(cutoffHz: Float, sampleRate: Int, q: Double = BUTTERWORTH_Q): BiquadFilter {
            val w0 = 2.0 * PI * cutoffHz.toDouble() / sampleRate.toDouble()
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            return BiquadFilter(
                b0 = ((1.0 - cosW0) * 0.5) / a0,
                b1 = (1.0 - cosW0) / a0,
                b2 = ((1.0 - cosW0) * 0.5) / a0,
                a1 = (-2.0 * cosW0) / a0,
                a2 = (1.0 - alpha) / a0,
            )
        }
    }
}

/**
 * Stateful streaming band-pass filter tuned for feline vocalizations (~210 Hz – 3800 Hz).
 *
 * Uses a 4th-order Butterworth high-pass (two cascaded biquads) to aggressively reject
 * low-frequency room rumble, HVAC/appliance hum, footsteps, and low male speech, followed
 * by a 2nd-order Butterworth low-pass to tame broadband hiss while preserving cat
 * fundamentals and primary harmonics.
 */
class FelineBandPassFilter(
    sampleRate: Int = WavUtils.SAMPLE_RATE,
    lowCutHz: Float = FelineAudioPreprocessor.DEFAULT_LOW_CUT_HZ,
    highCutHz: Float = FelineAudioPreprocessor.DEFAULT_HIGH_CUT_HZ,
) {
    private val hp1 = BiquadFilter.highPass(lowCutHz, sampleRate)
    private val hp2 = BiquadFilter.highPass(lowCutHz, sampleRate)
    private val lp = BiquadFilter.lowPass(highCutHz, sampleRate)

    fun processSample(x: Double): Double {
        return lp.processSample(hp2.processSample(hp1.processSample(x)))
    }

    fun processChunk(samples: ShortArray, count: Int = samples.size): FloatArray {
        val out = FloatArray(count)
        for (i in 0 until count) {
            out[i] = processSample(samples[i] / 32768.0).toFloat()
        }
        return out
    }

    fun processFloatArray(samples: FloatArray): FloatArray {
        val out = FloatArray(samples.size)
        for (i in samples.indices) {
            out[i] = processSample(samples[i].toDouble()).toFloat()
        }
        return out
    }

    fun reset() {
        hp1.reset()
        hp2.reset()
        lp.reset()
    }
}

data class NormalizedAudio(
    val samples: FloatArray,
    val appliedGain: Float,
    val rawActiveRms: Float,
    val normalizedActiveRms: Float,
)

/**
 * Stateless DSP pre-processing utilities for isolating and boosting quiet or brief
 * feline vocalizations prior to acoustic analysis and gating.
 */
object FelineAudioPreprocessor {
    const val DEFAULT_LOW_CUT_HZ = 210f
    const val DEFAULT_HIGH_CUT_HZ = 5200f
    const val DEFAULT_TARGET_RMS = 0.11f
    const val DEFAULT_MAX_GAIN = 12.0f
    const val DEFAULT_MIN_SIGNAL_RMS = 0.0015f
    const val DEFAULT_PEAK_CEILING = 0.92f

    /**
     * Filters [samples] to the feline vocalization band (210 Hz – 3800 Hz by default).
     */
    fun bandPass(
        samples: FloatArray,
        sampleRate: Int = WavUtils.SAMPLE_RATE,
        lowCutHz: Float = DEFAULT_LOW_CUT_HZ,
        highCutHz: Float = DEFAULT_HIGH_CUT_HZ,
    ): FloatArray {
        if (samples.isEmpty()) return samples
        val nyquist = sampleRate * 0.49f
        val clampedLow = lowCutHz.coerceIn(20f, nyquist * 0.5f)
        val clampedHigh = highCutHz.coerceIn(clampedLow + 100f, nyquist)
        val filter = FelineBandPassFilter(sampleRate, clampedLow, clampedHigh)
        return filter.processFloatArray(samples)
    }

    /**
     * Applies capped gain normalization based on the clip's active-frame RMS (top 25% loudest
     * 16 ms frames), so brief meows surrounded by pre-roll/hang silence are boosted reliably
     * without amplifying pure silence or clipping peaks.
     */
    fun normalizeForAnalysis(
        samples: FloatArray,
        sampleRate: Int = WavUtils.SAMPLE_RATE,
        targetRms: Float = DEFAULT_TARGET_RMS,
        maxGain: Float = DEFAULT_MAX_GAIN,
        minSignalRms: Float = DEFAULT_MIN_SIGNAL_RMS,
        peakCeiling: Float = DEFAULT_PEAK_CEILING,
    ): NormalizedAudio {
        if (samples.isEmpty()) {
            return NormalizedAudio(samples, 1f, 0f, 0f)
        }

        val activeRms = computeActiveRms(samples, sampleRate)
        val peak = samples.maxOfOrNull { abs(it) } ?: 0f

        if (activeRms < minSignalRms || peak < 1e-5f) {
            return NormalizedAudio(samples, 1f, activeRms, activeRms)
        }

        val desiredGain = (targetRms / activeRms).coerceIn(1f, maxGain)
        val peakLimitedGain = minOf(desiredGain, peakCeiling / peak).coerceAtLeast(1f)

        if (peakLimitedGain <= 1.02f) {
            return NormalizedAudio(samples, 1f, activeRms, activeRms)
        }

        val out = FloatArray(samples.size) { i ->
            (samples[i] * peakLimitedGain).coerceIn(-1f, 1f)
        }
        return NormalizedAudio(
            samples = out,
            appliedGain = peakLimitedGain,
            rawActiveRms = activeRms,
            normalizedActiveRms = activeRms * peakLimitedGain,
        )
    }

    /**
     * Estimates loudness of the vocalized portion of a clip by averaging the top 25%
     * loudest 16 ms frames, avoiding dilution from pre-roll or trailing silence.
     */
    fun computeActiveRms(samples: FloatArray, sampleRate: Int = WavUtils.SAMPLE_RATE): Float {
        if (samples.isEmpty()) return 0f
        val frameSize = ((sampleRate * 16) / 1000).coerceAtLeast(64)
        if (samples.size <= frameSize) {
            return computeRms(samples, 0, samples.size)
        }
        val hop = frameSize / 2
        val numFrames = ((samples.size - frameSize) / hop) + 1
        val rmsValues = FloatArray(numFrames)
        for (f in 0 until numFrames) {
            rmsValues[f] = computeRms(samples, f * hop, frameSize)
        }
        rmsValues.sort()
        val topCount = (numFrames / 4).coerceAtLeast(1)
        var sum = 0.0
        for (i in (numFrames - topCount) until numFrames) {
            sum += rmsValues[i]
        }
        return (sum / topCount).toFloat()
    }

    private fun computeRms(samples: FloatArray, start: Int, len: Int): Float {
        val end = (start + len).coerceAtMost(samples.size)
        val count = end - start
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in start until end) {
            val v = samples[i].toDouble()
            sumSq += v * v
        }
        return sqrt(sumSq / count).toFloat()
    }
}

package dev.knoir.catspeak.ml

import dev.knoir.catspeak.audio.WavUtils
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class AcousticAnalysis(
    val durationSec: Float,
    val activeDurationSec: Float,
    val meanPitchHz: Float,
    val minPitchHz: Float,
    val maxPitchHz: Float,
    val pitchSlopeHzPerSec: Float,
    val pitchModulationHz: Float,
    val rmsEnergy: Float,
    val peakEnergy: Float,
    val zeroCrossingRate: Float,
    val spectralCentroidHz: Float,
    val voicedRatio: Float,
    val burstCount: Int,
    val isTrill: Boolean,
    val featureVector: FloatArray,
) {
    val pitchLabel: String
        get() = when {
            meanPitchHz <= 0f -> "Quiet"
            meanPitchHz < 380f -> "Low (${meanPitchHz.toInt()} Hz)"
            meanPitchHz < 650f -> "Mid (${meanPitchHz.toInt()} Hz)"
            else -> "High (${meanPitchHz.toInt()} Hz)"
        }

    val contourLabel: String
        get() = when {
            isTrill -> "Trill / Chirp"
            pitchSlopeHzPerSec > 90f -> "Rising ?"
            pitchSlopeHzPerSec < -90f -> "Falling"
            else -> "Steady"
        }

    val urgencyLabel: String
        get() = when {
            rmsEnergy > 0.22f || peakEnergy > 0.72f -> "Urgent"
            rmsEnergy > 0.09f -> "Clear"
            else -> "Soft"
        }
}

/**
 * Pure-Kotlin on-device audio DSP pipeline for feline vocalizations.
 * Produces both human-readable acoustic traits and a fixed 36-dim feature vector
 * (10 prosodic/spectral traits + 13 MFCC means + 13 MFCC stds) for personal classification.
 */
object AudioAnalyzer {
    private const val FRAME_SIZE = 512
    private const val HOP_SIZE = 256
    private const val NUM_MEL_FILTERS = 26
    private const val NUM_MFCC = 13

    fun analyzeFile(file: File): AcousticAnalysis {
        val wav = WavUtils.readWav(file)
        return analyzeSamples(wav.samples, wav.sampleRate)
    }

    fun analyzeSamples(rawSamples: FloatArray, sampleRate: Int = WavUtils.SAMPLE_RATE): AcousticAnalysis {
        val totalDuration = rawSamples.size.toFloat() / sampleRate
        val trimmed = trimSilence(rawSamples, sampleRate)
        val activeDuration = trimmed.size.toFloat() / sampleRate

        if (trimmed.size < FRAME_SIZE) {
            return AcousticAnalysis(
                durationSec = totalDuration,
                activeDurationSec = activeDuration,
                meanPitchHz = 0f,
                minPitchHz = 0f,
                maxPitchHz = 0f,
                pitchSlopeHzPerSec = 0f,
                pitchModulationHz = 0f,
                rmsEnergy = computeRms(trimmed),
                peakEnergy = trimmed.maxOfOrNull { abs(it) } ?: 0f,
                zeroCrossingRate = computeZcr(trimmed),
                spectralCentroidHz = 0f,
                voicedRatio = 0f,
                burstCount = 1,
                isTrill = false,
                featureVector = FloatArray(36),
            )
        }

        val numFrames = ((trimmed.size - FRAME_SIZE) / HOP_SIZE) + 1
        val hann = FloatArray(FRAME_SIZE) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (FRAME_SIZE - 1)))).toFloat()
        }
        val melBank = buildMelFilterBank(NUM_MEL_FILTERS, FRAME_SIZE, sampleRate)

        val pitches = mutableListOf<Pair<Float, Float>>() // (timeSec, pitchHz)
        val mfccFrames = ArrayList<FloatArray>(numFrames)
        var centroidSum = 0.0
        var zcrSum = 0.0
        var rmsSum = 0.0
        var peakMax = 0f
        val frameEnergies = FloatArray(numFrames)

        for (f in 0 until numFrames) {
            val start = f * HOP_SIZE
            val frame = FloatArray(FRAME_SIZE) { i -> trimmed[start + i] }
            val rms = computeRms(frame)
            frameEnergies[f] = rms
            rmsSum += rms
            for (s in frame) {
                val a = abs(s)
                if (a > peakMax) peakMax = a
            }
            zcrSum += computeZcr(frame)

            // Pitch detection (cat vocal range ~160 Hz - 1400 Hz)
            if (rms > 0.015f) {
                val pitch = estimatePitchAutocorr(frame, sampleRate, 160f, 1400f)
                if (pitch > 0f) {
                    val timeSec = (start + FRAME_SIZE / 2f) / sampleRate
                    pitches.add(timeSec to pitch)
                }
            }

            // Windowed FFT for spectral centroid + MFCCs
            val real = FloatArray(FRAME_SIZE) { i -> frame[i] * hann[i] }
            val imag = FloatArray(FRAME_SIZE)
            fft(real, imag)

            val half = FRAME_SIZE / 2 + 1
            val power = FloatArray(half) { k ->
                val re = real[k]
                val im = imag[k]
                (re * re + im * im) / FRAME_SIZE
            }

            var weightedFreq = 0.0
            var magSum = 0.0
            for (k in 1 until half) {
                val mag = sqrt(power[k].toDouble())
                val freq = k.toDouble() * sampleRate / FRAME_SIZE
                weightedFreq += freq * mag
                magSum += mag
            }
            if (magSum > 1e-9) {
                centroidSum += weightedFreq / magSum
            }

            mfccFrames.add(computeMfcc(power, melBank))
        }

        val meanRms = (rmsSum / numFrames).toFloat()
        val meanZcr = (zcrSum / numFrames).toFloat()
        val meanCentroid = (centroidSum / numFrames).toFloat()
        val voicedRatio = pitches.size.toFloat() / numFrames

        val meanPitch = if (pitches.isNotEmpty()) pitches.map { it.second }.average().toFloat() else 0f
        val minPitch = pitches.minOfOrNull { it.second } ?: 0f
        val maxPitch = pitches.maxOfOrNull { it.second } ?: 0f
        val pitchSlope = computeSlope(pitches)
        val pitchMod = computePitchModulation(pitches)
        val burstCount = countBursts(frameEnergies, meanRms * 0.45f)
        val isTrill = pitchMod > 28f && voicedRatio > 0.35f && activeDuration < 1.2f

        // Summarize MFCCs (13 means + 13 stds)
        val mfccMean = FloatArray(NUM_MFCC)
        val mfccStd = FloatArray(NUM_MFCC)
        if (mfccFrames.isNotEmpty()) {
            for (c in 0 until NUM_MFCC) {
                var sum = 0.0
                for (frame in mfccFrames) sum += frame[c]
                val mean = (sum / mfccFrames.size).toFloat()
                mfccMean[c] = mean

                var varSum = 0.0
                for (frame in mfccFrames) {
                    val d = frame[c] - mean
                    varSum += d * d
                }
                mfccStd[c] = sqrt(varSum / mfccFrames.size).toFloat()
            }
        }

        // Build 36-dim feature vector
        val vec = FloatArray(36)
        vec[0] = activeDuration
        vec[1] = meanPitch / 1000f
        vec[2] = (maxPitch - minPitch) / 1000f
        vec[3] = (pitchSlope / 500f).coerceIn(-3f, 3f)
        vec[4] = pitchMod / 100f
        vec[5] = meanRms
        vec[6] = peakMax
        vec[7] = meanZcr
        vec[8] = meanCentroid / 4000f
        vec[9] = burstCount.toFloat() / 4f
        for (c in 0 until NUM_MFCC) {
            vec[10 + c] = mfccMean[c]
            vec[10 + NUM_MFCC + c] = mfccStd[c]
        }

        return AcousticAnalysis(
            durationSec = totalDuration,
            activeDurationSec = activeDuration,
            meanPitchHz = meanPitch,
            minPitchHz = minPitch,
            maxPitchHz = maxPitch,
            pitchSlopeHzPerSec = pitchSlope,
            pitchModulationHz = pitchMod,
            rmsEnergy = meanRms,
            peakEnergy = peakMax,
            zeroCrossingRate = meanZcr,
            spectralCentroidHz = meanCentroid,
            voicedRatio = voicedRatio,
            burstCount = burstCount,
            isTrill = isTrill,
            featureVector = vec,
        )
    }

    private fun trimSilence(samples: FloatArray, sampleRate: Int): FloatArray {
        if (samples.size < 512) return samples
        val win = 256
        val maxAbs = samples.maxOfOrNull { abs(it) } ?: 0f
        val threshold = maxOf(0.012f, maxAbs * 0.08f)

        var startIdx = 0
        while (startIdx + win < samples.size) {
            if (computeRmsSlice(samples, startIdx, win) >= threshold) break
            startIdx += win / 2
        }
        var endIdx = samples.size
        while (endIdx - win > startIdx) {
            if (computeRmsSlice(samples, endIdx - win, win) >= threshold) break
            endIdx -= win / 2
        }
        val margin = (sampleRate * 0.04f).toInt()
        val s = (startIdx - margin).coerceAtLeast(0)
        val e = (endIdx + margin).coerceAtMost(samples.size)
        return if (e - s >= 512) samples.copyOfRange(s, e) else samples
    }

    private fun computeRmsSlice(samples: FloatArray, start: Int, len: Int): Float {
        var sum = 0.0
        for (i in start until (start + len).coerceAtMost(samples.size)) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / len).toFloat()
    }

    private fun computeRms(frame: FloatArray): Float {
        if (frame.isEmpty()) return 0f
        var sum = 0.0
        for (v in frame) sum += v * v
        return sqrt(sum / frame.size).toFloat()
    }

    private fun computeZcr(frame: FloatArray): Float {
        if (frame.size < 2) return 0f
        var crossings = 0
        for (i in 1 until frame.size) {
            if ((frame[i - 1] >= 0f && frame[i] < 0f) || (frame[i - 1] < 0f && frame[i] >= 0f)) {
                crossings++
            }
        }
        return crossings.toFloat() / (frame.size - 1)
    }

    private fun estimatePitchAutocorr(
        frame: FloatArray,
        sampleRate: Int,
        minHz: Float,
        maxHz: Float,
    ): Float {
        val minLag = (sampleRate / maxHz).toInt().coerceAtLeast(2)
        val maxLag = (sampleRate / minHz).toInt().coerceAtMost(frame.size / 2)
        if (maxLag <= minLag) return 0f

        var zeroLagEnergy = 0.0
        for (v in frame) zeroLagEnergy += v * v
        if (zeroLagEnergy < 1e-6) return 0f

        var bestLag = -1
        var bestNormCorr = 0.0
        for (lag in minLag..maxLag) {
            var corr = 0.0
            var e1 = 0.0
            var e2 = 0.0
            val n = frame.size - lag
            for (i in 0 until n) {
                val a = frame[i].toDouble()
                val b = frame[i + lag].toDouble()
                corr += a * b
                e1 += a * a
                e2 += b * b
            }
            val denom = sqrt(e1 * e2)
            val norm = if (denom > 1e-9) corr / denom else 0.0
            if (norm > bestNormCorr) {
                bestNormCorr = norm
                bestLag = lag
            }
        }
        return if (bestLag > 0 && bestNormCorr > 0.42) {
            sampleRate.toFloat() / bestLag
        } else {
            0f
        }
    }

    private fun computeSlope(points: List<Pair<Float, Float>>): Float {
        if (points.size < 3) return 0f
        val n = points.size.toDouble()
        val meanX = points.sumOf { it.first.toDouble() } / n
        val meanY = points.sumOf { it.second.toDouble() } / n
        var num = 0.0
        var den = 0.0
        for ((x, y) in points) {
            val dx = x - meanX
            num += dx * (y - meanY)
            den += dx * dx
        }
        return if (den > 1e-6) (num / den).toFloat() else 0f
    }

    private fun computePitchModulation(points: List<Pair<Float, Float>>): Float {
        if (points.size < 4) return 0f
        var diffSum = 0.0
        for (i in 1 until points.size) {
            diffSum += abs(points[i].second - points[i - 1].second)
        }
        return (diffSum / (points.size - 1)).toFloat()
    }

    private fun countBursts(energies: FloatArray, threshold: Float): Int {
        var bursts = 0
        var active = false
        var quietFrames = 0
        for (e in energies) {
            if (e >= threshold) {
                if (!active) {
                    bursts++
                    active = true
                }
                quietFrames = 0
            } else if (active) {
                quietFrames++
                if (quietFrames >= 3) active = false
            }
        }
        return bursts.coerceAtLeast(1)
    }

    private fun fft(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val halfLen = len shr 1
            val angle = -2.0 * PI / len
            val wLenRe = cos(angle).toFloat()
            val wLenIm = sin(angle).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until halfLen) {
                    val uRe = real[i + k]
                    val uIm = imag[i + k]
                    val vRe = real[i + k + halfLen] * wRe - imag[i + k + halfLen] * wIm
                    val vIm = real[i + k + halfLen] * wIm + imag[i + k + halfLen] * wRe
                    real[i + k] = uRe + vRe
                    imag[i + k] = uIm + vIm
                    real[i + k + halfLen] = uRe - vRe
                    imag[i + k + halfLen] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    private fun buildMelFilterBank(numFilters: Int, fftSize: Int, sampleRate: Int): Array<FloatArray> {
        val lowMel = hzToMel(120.0)
        val highMel = hzToMel(sampleRate / 2.0)
        val melPoints = DoubleArray(numFilters + 2) { i ->
            lowMel + (highMel - lowMel) * i / (numFilters + 1)
        }
        val bins = IntArray(numFilters + 2) { i ->
            ((fftSize + 1) * melToHz(melPoints[i]) / sampleRate).toInt().coerceIn(0, fftSize / 2)
        }
        val half = fftSize / 2 + 1
        return Array(numFilters) { m ->
            val filter = FloatArray(half)
            val left = bins[m]
            val center = bins[m + 1]
            val right = bins[m + 2]
            if (center > left) {
                for (k in left until center) {
                    filter[k] = (k - left).toFloat() / (center - left)
                }
            }
            if (right > center) {
                for (k in center until right) {
                    filter[k] = (right - k).toFloat() / (right - center)
                }
            }
            filter
        }
    }

    private fun computeMfcc(power: FloatArray, melBank: Array<FloatArray>): FloatArray {
        val logMel = DoubleArray(melBank.size) { m ->
            var e = 1e-10
            val filter = melBank[m]
            for (k in power.indices) {
                e += power[k] * filter[k]
            }
            ln(e)
        }
        val mfcc = FloatArray(NUM_MFCC)
        for (c in 0 until NUM_MFCC) {
            var sum = 0.0
            for (m in logMel.indices) {
                sum += logMel[m] * cos(PI * c * (m + 0.5) / logMel.size)
            }
            mfcc[c] = sum.toFloat()
        }
        return mfcc
    }
}

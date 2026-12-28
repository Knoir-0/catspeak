package dev.knoir.catspeak.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.knoir.catspeak.ml.AcousticAnalysis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class ConversationSensitivity(
    val displayName: String,
    val startMultiplier: Float,
    val minStartRms: Float,
    val endMultiplier: Float,
) {
    QUIET(
        displayName = "Quiet",
        startMultiplier = 2.0f,
        minStartRms = 0.0040f,
        endMultiplier = 1.35f,
    ),
    NORMAL(
        displayName = "Normal",
        startMultiplier = 2.4f,
        minStartRms = 0.0065f,
        endMultiplier = 1.50f,
    ),
    NOISY(
        displayName = "Noisy",
        startMultiplier = 3.2f,
        minStartRms = 0.014f,
        endMultiplier = 1.85f,
    );

    fun next(): ConversationSensitivity {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

data class MeowGateResult(
    val passed: Boolean,
    val reason: String? = null,
)

/**
 * Stage 2 feline vocalization gate: filters out room thuds, claps, broadband noise,
 * and low-pitched non-feline sounds before saving or translating a live-clipped candidate.
 */
object MeowAcousticGate {
    const val MIN_ACTIVE_DURATION_SEC = 0.065f
    const val MAX_ACTIVE_DURATION_SEC = 4.2f
    const val MIN_FELINE_PITCH_HZ = 235f
    const val MAX_FELINE_PITCH_HZ = 2150f
    const val MIN_VOICED_RATIO = 0.18f
    const val MIN_RMS_ENERGY = 0.0025f

    fun evaluate(analysis: AcousticAnalysis): MeowGateResult {
        if (analysis.activeDurationSec < MIN_ACTIVE_DURATION_SEC) {
            return MeowGateResult(false, "Too brief (${"%.2f".format(analysis.activeDurationSec)}s)")
        }
        if (analysis.activeDurationSec > MAX_ACTIVE_DURATION_SEC) {
            return MeowGateResult(false, "Too long (${"%.1f".format(analysis.activeDurationSec)}s)")
        }
        val effectiveRms = maxOf(analysis.activeRmsEnergy, analysis.rmsEnergy)
        if (effectiveRms < MIN_RMS_ENERGY) {
            return MeowGateResult(false, "Too quiet")
        }
        if (analysis.voicedRatio < MIN_VOICED_RATIO) {
            return MeowGateResult(false, "Unvoiced room noise")
        }
        if (analysis.meanPitchHz < MIN_FELINE_PITCH_HZ || analysis.meanPitchHz > MAX_FELINE_PITCH_HZ) {
            val detail = if (analysis.meanPitchHz >= 80f && analysis.meanPitchHz < MIN_FELINE_PITCH_HZ) {
                "Human/low voice (${analysis.meanPitchHz.toInt()} Hz)"
            } else {
                "Pitch outside cat range (${analysis.meanPitchHz.toInt()} Hz)"
            }
            return MeowGateResult(false, detail)
        }
        return MeowGateResult(true, null)
    }
}

data class SegmenterStepResult(
    val rms: Float,
    val amplitude: Float,
    val isCapturing: Boolean,
    val isGated: Boolean,
    val completedClip: ShortArray? = null,
)

/**
 * Pure-Kotlin streaming VAD + ring-buffer segmenter for continuous meow detection.
 *
 * - Runs a feline-band (210 Hz – 3800 Hz) biquad band-pass filter on the detection path
 *   so low-frequency room rumble does not mask quiet meows or inflate the noise floor.
 * - Keeps a 300 ms pre-roll ring buffer of raw PCM so the onset of a meow is never clipped.
 * - Adapts to the in-band room noise floor while idle.
 * - Holds capture open for 420 ms of hang time so multi-burst meows stay together.
 * - Supports half-duplex gating (e.g. while TTS is speaking) plus a 400 ms post-gate cooldown.
 */
class LiveMeowSegmenter(
    private val sampleRate: Int = WavUtils.SAMPLE_RATE,
    initialSensitivity: ConversationSensitivity = ConversationSensitivity.NORMAL,
    preRollMs: Int = 300,
    hangMs: Int = 420,
    minVoiceMs: Int = 80,
    maxClipMs: Int = 3500,
    postGateCooldownMs: Int = 400,
) {
    private val bandPassFilter = FelineBandPassFilter(sampleRate)
    private val preRollCapacity = (sampleRate * preRollMs) / 1000
    private val hangLimitSamples = (sampleRate * hangMs) / 1000
    private val minVoiceSamples = (sampleRate * minVoiceMs) / 1000
    private val maxClipSamples = (sampleRate * maxClipMs) / 1000
    private val cooldownLimitSamples = (sampleRate * postGateCooldownMs) / 1000

    private val preRollBuffer = ShortArray(preRollCapacity.coerceAtLeast(1))
    private var preRollWritePos = 0
    private var preRollFilled = 0

    private val activeChunks = mutableListOf<ShortArray>()
    private var activeTotalSamples = 0
    private var voicedSamples = 0
    private var silentHangSamples = 0
    private var capturing = false

    private var noiseFloorRms = 0.003f
    @Volatile
    private var sensitivity: ConversationSensitivity = initialSensitivity

    @Volatile
    private var gated = false
    private var cooldownRemainingSamples = 0

    fun setSensitivity(newSensitivity: ConversationSensitivity) {
        sensitivity = newSensitivity
    }

    fun getSensitivity(): ConversationSensitivity = sensitivity

    fun setGated(isGated: Boolean) {
        if (isGated) {
            gated = true
            cooldownRemainingSamples = cooldownLimitSamples
            bandPassFilter.reset()
            resetCaptureLocked()
        } else if (gated) {
            gated = false
            cooldownRemainingSamples = cooldownLimitSamples
            bandPassFilter.reset()
        }
    }

    fun reset() {
        resetCaptureLocked()
        bandPassFilter.reset()
        preRollWritePos = 0
        preRollFilled = 0
        noiseFloorRms = 0.003f
        cooldownRemainingSamples = 0
    }

    fun processChunk(samples: ShortArray, count: Int = samples.size): SegmenterStepResult {
        if (count <= 0) {
            return SegmenterStepResult(0f, 0f, capturing, gated || cooldownRemainingSamples > 0, null)
        }
        val chunk = if (count == samples.size) samples else samples.copyOf(count)
        val rawRms = computeRms(chunk)
        val bandChunk = bandPassFilter.processChunk(chunk, chunk.size)
        val bandRms = computeRmsFloat(bandChunk)
        val bandRatio = if (rawRms > 1e-5f) (bandRms / rawRms).coerceIn(0f, 1.5f) else 0f
        val amplitude = (bandRms * 7.5f).coerceIn(0f, 1f)

        // Half-duplex gate while TTS or clip playback is active (+ post-speech cooldown)
        if (gated) {
            resetCaptureLocked()
            return SegmenterStepResult(bandRms, amplitude, isCapturing = false, isGated = true, completedClip = null)
        }
        if (cooldownRemainingSamples > 0) {
            cooldownRemainingSamples = (cooldownRemainingSamples - chunk.size).coerceAtLeast(0)
            appendPreRoll(chunk)
            return SegmenterStepResult(bandRms, amplitude, isCapturing = false, isGated = true, completedClip = null)
        }

        val sens = sensitivity
        val startThreshold = maxOf(sens.minStartRms, noiseFloorRms * sens.startMultiplier)
        val endThreshold = maxOf(sens.minStartRms * 0.50f, noiseFloorRms * sens.endMultiplier)

        if (!capturing) {
            if (bandRms >= startThreshold && bandRatio >= MIN_IN_BAND_RATIO) {
                capturing = true
                activeChunks.clear()
                activeTotalSamples = 0
                voicedSamples = chunk.size
                silentHangSamples = 0

                val preRoll = snapshotPreRoll()
                if (preRoll.isNotEmpty()) {
                    activeChunks.add(preRoll)
                    activeTotalSamples += preRoll.size
                }
                activeChunks.add(chunk)
                activeTotalSamples += chunk.size
                return SegmenterStepResult(bandRms, amplitude, isCapturing = true, isGated = false, completedClip = null)
            } else {
                // Adapt ambient in-band room noise floor gently when idle
                noiseFloorRms = (noiseFloorRms * 0.96f + bandRms * 0.04f).coerceIn(0.0008f, 0.04f)
                appendPreRoll(chunk)
                return SegmenterStepResult(bandRms, amplitude, isCapturing = false, isGated = false, completedClip = null)
            }
        } else {
            activeChunks.add(chunk)
            activeTotalSamples += chunk.size

            if (bandRms >= endThreshold) {
                voicedSamples += chunk.size
                silentHangSamples = 0
            } else {
                silentHangSamples += chunk.size
            }

            val hitHangLimit = silentHangSamples >= hangLimitSamples
            val hitMaxDuration = activeTotalSamples >= maxClipSamples

            if (hitHangLimit || hitMaxDuration) {
                val clip = if (voicedSamples >= minVoiceSamples) {
                    mergeActiveChunks()
                } else {
                    null
                }
                resetCaptureLocked()
                appendPreRoll(chunk)
                return SegmenterStepResult(
                    rms = bandRms,
                    amplitude = amplitude,
                    isCapturing = false,
                    isGated = false,
                    completedClip = clip,
                )
            }

            return SegmenterStepResult(bandRms, amplitude, isCapturing = true, isGated = false, completedClip = null)
        }
    }

    private fun resetCaptureLocked() {
        capturing = false
        activeChunks.clear()
        activeTotalSamples = 0
        voicedSamples = 0
        silentHangSamples = 0
    }

    private fun appendPreRoll(chunk: ShortArray) {
        val cap = preRollBuffer.size
        for (sample in chunk) {
            preRollBuffer[preRollWritePos] = sample
            preRollWritePos = (preRollWritePos + 1) % cap
            if (preRollFilled < cap) preRollFilled++
        }
    }

    private fun snapshotPreRoll(): ShortArray {
        if (preRollFilled == 0) return ShortArray(0)
        val cap = preRollBuffer.size
        val out = ShortArray(preRollFilled)
        val start = (preRollWritePos - preRollFilled + cap) % cap
        for (i in 0 until preRollFilled) {
            out[i] = preRollBuffer[(start + i) % cap]
        }
        return out
    }

    private fun mergeActiveChunks(): ShortArray {
        val merged = ShortArray(activeTotalSamples)
        var offset = 0
        for (c in activeChunks) {
            c.copyInto(merged, offset)
            offset += c.size
        }
        return merged
    }

    private fun computeRms(chunk: ShortArray): Float {
        if (chunk.isEmpty()) return 0f
        var sumSq = 0.0
        for (s in chunk) {
            val norm = s / 32768.0
            sumSq += norm * norm
        }
        return sqrt(sumSq / chunk.size).toFloat()
    }

    private fun computeRmsFloat(chunk: FloatArray): Float {
        if (chunk.isEmpty()) return 0f
        var sumSq = 0.0
        for (v in chunk) {
            val d = v.toDouble()
            sumSq += d * d
        }
        return sqrt(sumSq / chunk.size).toFloat()
    }

    companion object {
        private const val MIN_IN_BAND_RATIO = 0.12f
    }
}

/**
 * Foreground microphone listener that continuously streams 16 kHz mono PCM through
 * [LiveMeowSegmenter] and dispatches clipped candidate vocalizations.
 *
 * Prefers [MediaRecorder.AudioSource.UNPROCESSED] when supported by the device so OEM
 * speech-oriented noise suppression does not attenuate cat meows as "background noise".
 */
class LiveMeowDetector(
    private val context: Context? = null,
) {
    private var audioRecord: AudioRecord? = null
    private var listeningJob: Job? = null
    private val segmenter = LiveMeowSegmenter()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isCapturingMeow = MutableStateFlow(false)
    val isCapturingMeow: StateFlow<Boolean> = _isCapturingMeow.asStateFlow()

    private val _isGated = MutableStateFlow(false)
    val isGated: StateFlow<Boolean> = _isGated.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _waveformBars = MutableStateFlow(List(WAVEFORM_BAR_COUNT) { 0f })
    val waveformBars: StateFlow<List<Float>> = _waveformBars.asStateFlow()

    fun setSensitivity(sensitivity: ConversationSensitivity) {
        segmenter.setSensitivity(sensitivity)
    }

    fun setGated(gated: Boolean) {
        segmenter.setGated(gated)
        if (gated) {
            _isCapturingMeow.value = false
            _isGated.value = true
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(bufferSize: Int): Pair<AudioRecord, Int>? {
        val supportsUnprocessed = context
            ?.getSystemService(AudioManager::class.java)
            ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"

        val candidates = buildList {
            if (supportsUnprocessed) add(MediaRecorder.AudioSource.UNPROCESSED)
            add(MediaRecorder.AudioSource.CAMCORDER)
            add(MediaRecorder.AudioSource.MIC)
        }

        for (source in candidates) {
            val recorder = runCatching {
                AudioRecord(
                    source,
                    WavUtils.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                )
            }.getOrNull() ?: continue

            if (recorder.state == AudioRecord.STATE_INITIALIZED) {
                return recorder to source
            }
            recorder.release()
        }
        return null
    }

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        sensitivity: ConversationSensitivity = ConversationSensitivity.NORMAL,
        onCandidateClip: (ShortArray) -> Unit,
    ): Result<Unit> {
        if (_isListening.value) return Result.success(Unit)
        val minBuf = AudioRecord.getMinBufferSize(
            WavUtils.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            return Result.failure(IllegalStateException("AudioRecord buffer size unavailable ($minBuf)"))
        }
        val bufferSize = maxOf(minBuf * 2, 4096)
        val (recorder, activeSource) = createAudioRecord(bufferSize)
            ?: return Result.failure(IllegalStateException("Microphone initialization failed"))

        // UNPROCESSED bypasses HAL AGC/NS and typically outputs ~8-12 dB quieter raw PCM;
        // apply a clean linear pre-gain so quiet cat vocalizations trigger and play back audibly.
        val inputGain = if (activeSource == MediaRecorder.AudioSource.UNPROCESSED) {
            UNPROCESSED_INPUT_GAIN
        } else {
            1.0f
        }

        segmenter.reset()
        segmenter.setSensitivity(sensitivity)
        audioRecord = recorder
        _amplitude.value = 0f
        _isCapturingMeow.value = false
        _isGated.value = false
        _waveformBars.value = List(WAVEFORM_BAR_COUNT) { 0f }
        _isListening.value = true

        recorder.startRecording()
        listeningJob = scope.launch(Dispatchers.IO) {
            val readBuf = ShortArray(256) // 16 ms frames at 16 kHz for responsive short-chirp capture
            val bars = ArrayDeque<Float>(WAVEFORM_BAR_COUNT)
            repeat(WAVEFORM_BAR_COUNT) { bars.addLast(0f) }

            while (isActive && _isListening.value) {
                val read = recorder.read(readBuf, 0, readBuf.size)
                if (read > 0) {
                    if (inputGain != 1.0f) {
                        for (i in 0 until read) {
                            val boosted = (readBuf[i] * inputGain).roundToInt()
                            readBuf[i] = boosted.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                    }
                    val step = segmenter.processChunk(readBuf, read)
                    _amplitude.value = step.amplitude
                    _isCapturingMeow.value = step.isCapturing
                    _isGated.value = step.isGated

                    bars.removeFirst()
                    bars.addLast(if (step.isGated) 0.08f else step.amplitude)
                    _waveformBars.value = bars.toList()

                    if (step.completedClip != null) {
                        onCandidateClip(step.completedClip)
                    }
                }
            }
        }
        return Result.success(Unit)
    }

    fun stop() {
        if (!_isListening.value) return
        _isListening.value = false
        listeningJob?.cancel()
        listeningJob = null
        audioRecord?.apply {
            runCatching { stop() }
            release()
        }
        audioRecord = null
        segmenter.reset()
        _amplitude.value = 0f
        _isCapturingMeow.value = false
        _isGated.value = false
        _waveformBars.value = List(WAVEFORM_BAR_COUNT) { 0f }
    }

    fun release() {
        stop()
    }

    companion object {
        const val WAVEFORM_BAR_COUNT = 28
        private const val UNPROCESSED_INPUT_GAIN = 2.5f
    }
}

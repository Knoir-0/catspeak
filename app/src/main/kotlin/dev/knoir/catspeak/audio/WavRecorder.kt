package dev.knoir.catspeak.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.sqrt

class WavRecorder {
    private var audioRecord: AudioRecord? = null
    private var recordingJob: Job? = null
    private val pcmChunks = mutableListOf<ShortArray>()
    private var targetFile: File? = null

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    @SuppressLint("MissingPermission")
    fun start(outputFile: File, scope: CoroutineScope): Result<Unit> {
        if (_isRecording.value) return Result.success(Unit)
        val minBuf = AudioRecord.getMinBufferSize(
            WavUtils.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            return Result.failure(IllegalStateException("AudioRecord buffer size unavailable ($minBuf)"))
        }
        val bufferSize = maxOf(minBuf * 2, 4096)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            WavUtils.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return Result.failure(IllegalStateException("Microphone initialization failed"))
        }

        pcmChunks.clear()
        targetFile = outputFile
        audioRecord = recorder
        _amplitude.value = 0f
        _elapsedMs.value = 0L
        _isRecording.value = true

        recorder.startRecording()
        val startTime = System.currentTimeMillis()
        recordingJob = scope.launch(Dispatchers.IO) {
            val readBuf = ShortArray(1024)
            while (isActive && _isRecording.value) {
                val read = recorder.read(readBuf, 0, readBuf.size)
                if (read > 0) {
                    val copy = readBuf.copyOf(read)
                    synchronized(pcmChunks) { pcmChunks.add(copy) }
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val norm = copy[i] / 32768.0
                        sumSq += norm * norm
                    }
                    val rms = sqrt(sumSq / read).toFloat()
                    _amplitude.value = (rms * 4.5f).coerceIn(0f, 1f)
                    _elapsedMs.value = System.currentTimeMillis() - startTime
                }
            }
        }
        return Result.success(Unit)
    }

    suspend fun stop(): File? {
        if (!_isRecording.value) return null
        _isRecording.value = false
        recordingJob?.join()
        recordingJob = null

        audioRecord?.apply {
            runCatching { stop() }
            release()
        }
        audioRecord = null
        _amplitude.value = 0f

        val file = targetFile ?: return null
        val allSamples: ShortArray = synchronized(pcmChunks) {
            val total = pcmChunks.sumOf { it.size }
            val merged = ShortArray(total)
            var offset = 0
            for (chunk in pcmChunks) {
                chunk.copyInto(merged, offset)
                offset += chunk.size
            }
            pcmChunks.clear()
            merged
        }
        if (allSamples.isEmpty()) return null
        WavUtils.writeMono16BitPcmShorts(file, allSamples, WavUtils.SAMPLE_RATE)
        return file
    }

    fun release() {
        _isRecording.value = false
        recordingJob?.cancel()
        audioRecord?.release()
        audioRecord = null
    }
}

package dev.knoir.catspeak.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.nio.ByteOrder

/**
 * Decodes any Android-supported audio file (WAV, M4A, MP3, OGG, AAC) into a normalized
 * 16 kHz mono 16-bit PCM WAV file on-device without ffmpeg.
 */
object AudioImporter {
    fun importUriToWav(context: Context, uri: Uri, destFile: File): Result<File> = runCatching {
        // Fast path: if the source is already a valid PCM WAV, read & normalize directly.
        val tempIn = File(context.cacheDir, "import_${System.currentTimeMillis()}.tmp")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempIn.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Unable to open selected audio file")

            val wavTry = runCatching { WavUtils.readWav(tempIn) }
            if (wavTry.isSuccess) {
                val wav = wavTry.getOrThrow()
                WavUtils.writeMono16BitWav(destFile, wav.samples, WavUtils.SAMPLE_RATE)
                return@runCatching destFile
            }

            // General path: decode with MediaExtractor + MediaCodec
            val decoded = decodeWithMediaCodec(tempIn)
            WavUtils.writeMono16BitWav(destFile, decoded, WavUtils.SAMPLE_RATE)
            destFile
        } finally {
            tempIn.delete()
        }
    }

    private fun decodeWithMediaCodec(file: File): FloatArray {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("audio/")) {
                trackIndex = i
                format = f
                break
            }
        }
        require(trackIndex >= 0 && format != null) { "No audio track found in selected file" }
        extractor.selectTrack(trackIndex)

        val mime = format.getString(MediaFormat.KEY_MIME)!!
        var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        val monoSamples = ArrayList<Float>(sampleRate * 4)
        val bufferInfo = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        val maxSamples = sampleRate * 20 // cap at 20s for safety

        try {
            while (!outputDone && monoSamples.size < maxSamples) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(inBuf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val frameCount = shortBuf.remaining() / channelCount
                            for (f in 0 until frameCount) {
                                var sum = 0f
                                for (c in 0 until channelCount) {
                                    sum += shortBuf.get().toFloat() / 32768f
                                }
                                monoSamples.add(sum / channelCount)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFmt = codec.outputFormat
                        if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            extractor.release()
        }

        val raw = FloatArray(monoSamples.size) { monoSamples[it] }
        return WavUtils.resampleLinear(raw, sampleRate, WavUtils.SAMPLE_RATE)
    }
}

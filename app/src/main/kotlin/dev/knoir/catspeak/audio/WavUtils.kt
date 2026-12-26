package dev.knoir.catspeak.audio

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

object WavUtils {
    const val SAMPLE_RATE = 16000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16

    fun writeMono16BitWav(file: File, samples: FloatArray, sampleRate: Int = SAMPLE_RATE) {
        file.parentFile?.mkdirs()
        val numSamples = samples.size
        val dataSize = numSamples * 2
        val byteRate = sampleRate * CHANNELS * (BITS_PER_SAMPLE / 8)
        val blockAlign = CHANNELS * (BITS_PER_SAMPLE / 8)

        BufferedOutputStream(FileOutputStream(file)).use { out ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36 + dataSize)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16) // PCM chunk size
            header.putShort(1) // PCM format
            header.putShort(CHANNELS.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort(blockAlign.toShort())
            header.putShort(BITS_PER_SAMPLE.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataSize)
            out.write(header.array())

            val pcm = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
            for (sample in samples) {
                val clamped = sample.coerceIn(-1f, 1f)
                pcm.putShort((clamped * 32767f).toInt().toShort())
            }
            out.write(pcm.array())
        }
    }

    fun writeMono16BitPcmShorts(file: File, samples: ShortArray, sampleRate: Int = SAMPLE_RATE) {
        file.parentFile?.mkdirs()
        val dataSize = samples.size * 2
        val byteRate = sampleRate * CHANNELS * (BITS_PER_SAMPLE / 8)
        val blockAlign = CHANNELS * (BITS_PER_SAMPLE / 8)

        BufferedOutputStream(FileOutputStream(file)).use { out ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36 + dataSize)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(1)
            header.putShort(CHANNELS.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort(blockAlign.toShort())
            header.putShort(BITS_PER_SAMPLE.toShort())
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataSize)
            out.write(header.array())

            val pcm = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
            for (s in samples) {
                pcm.putShort(s)
            }
            out.write(pcm.array())
        }
    }

    data class WavData(val samples: FloatArray, val sampleRate: Int)

    fun readWav(file: File): WavData {
        val bytes = FileInputStream(file).use { it.readBytes() }
        require(bytes.size >= 44) { "WAV file too small" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val riff = String(bytes, 0, 4, Charsets.US_ASCII)
        val wave = String(bytes, 8, 4, Charsets.US_ASCII)
        require(riff == "RIFF" && wave == "WAVE") { "Invalid WAV header" }

        var offset = 12
        var sampleRate = SAMPLE_RATE
        var channels = 1
        var bitsPerSample = 16
        var dataOffset = -1
        var dataSize = 0

        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(offset + 4)
            val chunkStart = offset + 8
            when (chunkId) {
                "fmt " -> {
                    channels = buf.getShort(chunkStart + 2).toInt()
                    sampleRate = buf.getInt(chunkStart + 4)
                    bitsPerSample = buf.getShort(chunkStart + 14).toInt()
                }
                "data" -> {
                    dataOffset = chunkStart
                    dataSize = minOf(chunkSize, bytes.size - chunkStart)
                    break
                }
            }
            offset = chunkStart + chunkSize + (chunkSize and 1)
        }
        require(dataOffset >= 0 && bitsPerSample == 16) { "Unsupported WAV format (expected 16-bit PCM)" }

        val frameCount = dataSize / (2 * channels)
        val rawMono = FloatArray(frameCount)
        var pos = dataOffset
        for (i in 0 until frameCount) {
            var sum = 0f
            for (c in 0 until channels) {
                sum += buf.getShort(pos).toFloat() / 32768f
                pos += 2
            }
            rawMono[i] = sum / channels
        }

        val resampled = if (sampleRate != SAMPLE_RATE) {
            resampleLinear(rawMono, sampleRate, SAMPLE_RATE)
        } else {
            rawMono
        }
        return WavData(resampled, SAMPLE_RATE)
    }

    fun resampleLinear(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (input.isEmpty() || srcRate == dstRate) return input
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = ((input.size / ratio).toInt()).coerceAtLeast(1)
        val output = FloatArray(outLen)
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx = srcPos.toInt()
            val frac = (srcPos - idx).toFloat()
            val s0 = input[idx.coerceIn(0, input.lastIndex)]
            val s1 = input[(idx + 1).coerceIn(0, input.lastIndex)]
            output[i] = s0 + (s1 - s0) * frac
        }
        return output
    }
}

/**
 * Generates realistic synthetic cat-like vocalizations for testing in the emulator
 * before real cat clips are recorded or imported.
 */
object DemoMeowGenerator {
    enum class DemoPreset(val label: String, val suggestedIntent: String) {
        HUNGRY_WAIL("Long urgent meow", "Hungry"),
        CURIOUS_TRILL("Rising curious trill", "Curious"),
        GREETING_CHIRP("Short happy chirp", "Greeting"),
        ANNOYED_YOWL("Low harsh yowl", "Annoyed"),
        DOOR_DEMAND("Insistent double meow", "Door"),
        PLAY_CHATTER("Quick playful chirps", "Play"),
    }

    fun generatePresetWav(outputFile: File, preset: DemoPreset, seed: Int = Random.nextInt()): File {
        val rng = Random(seed)
        val sr = WavUtils.SAMPLE_RATE
        val durationSec = when (preset) {
            DemoPreset.HUNGRY_WAIL -> 1.35f + rng.nextFloat() * 0.25f
            DemoPreset.CURIOUS_TRILL -> 0.65f + rng.nextFloat() * 0.15f
            DemoPreset.GREETING_CHIRP -> 0.42f + rng.nextFloat() * 0.12f
            DemoPreset.ANNOYED_YOWL -> 1.15f + rng.nextFloat() * 0.2f
            DemoPreset.DOOR_DEMAND -> 1.20f + rng.nextFloat() * 0.2f
            DemoPreset.PLAY_CHATTER -> 0.85f + rng.nextFloat() * 0.15f
        }
        val padSamples = (sr * 0.15f).toInt()
        val voiceSamples = (sr * durationSec).toInt()
        val samples = FloatArray(voiceSamples + padSamples * 2)
        var phase = 0.0

        for (i in 0 until voiceSamples) {
            val t = i.toFloat() / sr
            val progress = i.toFloat() / voiceSamples

            val (f0, amp, noiseMix) = when (preset) {
                DemoPreset.HUNGRY_WAIL -> {
                    val f = 540f + 160f * sin(progress * PI.toFloat()) - 90f * progress
                    val env = envelope(progress, 0.12f, 0.18f) * 0.78f
                    Triple(f, env, 0.05f)
                }
                DemoPreset.CURIOUS_TRILL -> {
                    val trill = 55f * sin(2.0 * PI * 26.0 * t).toFloat()
                    val f = 480f + 340f * progress + trill
                    val env = envelope(progress, 0.10f, 0.15f) * 0.58f
                    Triple(f, env, 0.03f)
                }
                DemoPreset.GREETING_CHIRP -> {
                    val trill = 35f * sin(2.0 * PI * 22.0 * t).toFloat()
                    val f = 620f + 220f * sin(progress * PI.toFloat() * 0.8f) + trill
                    val env = envelope(progress, 0.08f, 0.20f) * 0.50f
                    Triple(f, env, 0.02f)
                }
                DemoPreset.ANNOYED_YOWL -> {
                    val f = 270f + 45f * sin(2.0 * PI * 6.0 * t).toFloat() - 40f * progress
                    val env = envelope(progress, 0.08f, 0.12f) * 0.85f
                    Triple(f, env, 0.26f)
                }
                DemoPreset.DOOR_DEMAND -> {
                    val pulse = if (progress < 0.44f || progress > 0.56f) 1f else 0.06f
                    val f = 490f + 110f * sin(progress * 2f * PI.toFloat())
                    val env = envelope(progress, 0.06f, 0.10f) * pulse * 0.72f
                    Triple(f, env, 0.06f)
                }
                DemoPreset.PLAY_CHATTER -> {
                    val burst = ((progress * 4f) % 1f)
                    val gate = if (burst < 0.55f) 1f else 0.05f
                    val f = 780f + 180f * sin(burst * PI.toFloat())
                    val env = gate * 0.62f * envelope(progress, 0.05f, 0.10f)
                    Triple(f, env, 0.10f)
                }
            }

            phase += 2.0 * PI * (f0 + rng.nextFloat() * 6f - 3f) / sr
            // Harmonic stack approximating feline vocal tract formants
            val harmonic =
                0.55f * sin(phase).toFloat() +
                0.30f * sin(phase * 2.0).toFloat() +
                0.15f * sin(phase * 3.0).toFloat() +
                0.08f * sin(phase * 4.0).toFloat()
            val noise = (rng.nextFloat() * 2f - 1f) * noiseMix
            samples[padSamples + i] = ((harmonic + noise) * amp).coerceIn(-0.95f, 0.95f)
        }

        // Subtle room floor
        for (i in samples.indices) {
            samples[i] = (samples[i] + (rng.nextFloat() * 2f - 1f) * 0.004f).coerceIn(-1f, 1f)
        }
        WavUtils.writeMono16BitWav(outputFile, samples, sr)
        return outputFile
    }

    private fun envelope(p: Float, attack: Float, release: Float): Float {
        return when {
            p < attack -> (p / attack).coerceIn(0f, 1f)
            p > 1f - release -> ((1f - p) / release).coerceIn(0f, 1f)
            else -> 1f
        } * exp(-0.15f * p)
    }
}

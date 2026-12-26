package dev.knoir.catspeak.data

import dev.knoir.catspeak.audio.CatVoicePreset
import dev.knoir.catspeak.ml.CatPersonality
import dev.knoir.catspeak.ml.PredictionSource

data class MeowClip(
    val id: String,
    val catId: String? = CatProfile.DEFAULT_CAT_ID,
    val filePath: String,
    val createdAtMs: Long,
    val durationSec: Float,
    val predictedIntent: String,
    val confirmedIntent: String?,
    val confidence: Float,
    val source: PredictionSource,
    val translationText: String,
    val pitchLabel: String,
    val contourLabel: String,
    val urgencyLabel: String,
    val featureVector: FloatArray,
) {
    val effectiveIntent: String
        get() = confirmedIntent ?: predictedIntent

    val isLabeled: Boolean
        get() = confirmedIntent != null

    val isCatAssigned: Boolean
        get() = !catId.isNullOrBlank()
}

data class CatProfile(
    val id: String = DEFAULT_CAT_ID,
    val name: String = "Whiskers",
    val personality: CatPersonality = CatPersonality.DRAMATIC,
    val voicePreset: CatVoicePreset = CatVoicePreset.defaultFor(personality),
    val voicePitch: Float = voicePreset.defaultPitch,
    val createdAtMs: Long = 0L,
) {
    companion object {
        const val DEFAULT_CAT_ID = "default_cat"
    }
}

object FeatureCodec {
    fun encode(vec: FloatArray): String = vec.joinToString(",") { "%.5f".format(it) }

    fun decode(raw: String): FloatArray {
        if (raw.isBlank()) return FloatArray(0)
        return raw.split(",").mapNotNull { it.trim().toFloatOrNull() }.toFloatArray()
    }
}

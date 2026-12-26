package dev.knoir.catspeak.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.knoir.catspeak.audio.CatVoicePreset
import dev.knoir.catspeak.ml.BaselineEngine
import dev.knoir.catspeak.ml.CatPersonality
import dev.knoir.catspeak.ml.PredictionSource

class CatSpeakDatabase(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE cats (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                personality TEXT NOT NULL,
                voice_preset TEXT NOT NULL DEFAULT 'DIVA',
                voice_pitch REAL NOT NULL DEFAULT 1.15,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE meow_clips (
                id TEXT PRIMARY KEY,
                cat_id TEXT NOT NULL DEFAULT '${CatProfile.DEFAULT_CAT_ID}',
                file_path TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL,
                duration_sec REAL NOT NULL,
                predicted_intent TEXT NOT NULL,
                confirmed_intent TEXT,
                confidence REAL NOT NULL,
                source TEXT NOT NULL,
                translation_text TEXT NOT NULL,
                pitch_label TEXT NOT NULL,
                contour_label TEXT NOT NULL,
                urgency_label TEXT NOT NULL,
                feature_vector TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE custom_intents (
                name TEXT PRIMARY KEY
            )
            """.trimIndent(),
        )
        seedDefaultCat(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS cats (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    personality TEXT NOT NULL,
                    created_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "ALTER TABLE meow_clips ADD COLUMN cat_id TEXT NOT NULL DEFAULT '${CatProfile.DEFAULT_CAT_ID}'",
            )
            seedDefaultCat(db)
        }
        if (oldVersion < 3) {
            db.execSQL(
                "ALTER TABLE cats ADD COLUMN voice_preset TEXT NOT NULL DEFAULT '${CatVoicePreset.DIVA.name}'",
            )
            db.execSQL(
                "ALTER TABLE cats ADD COLUMN voice_pitch REAL NOT NULL DEFAULT ${CatVoicePreset.DIVA.defaultPitch}",
            )
        }
    }

    private fun seedDefaultCat(db: SQLiteDatabase) {
        val legacyName = prefs.getString("cat_name", "Whiskers") ?: "Whiskers"
        val legacyPersonalityStr = prefs.getString("personality", CatPersonality.DRAMATIC.name)
        val legacyPersonality = runCatching { CatPersonality.valueOf(legacyPersonalityStr ?: "") }
            .getOrDefault(CatPersonality.DRAMATIC)

        val legacyPreset = CatVoicePreset.defaultFor(legacyPersonality)

        val values = ContentValues().apply {
            put("id", CatProfile.DEFAULT_CAT_ID)
            put("name", legacyName)
            put("personality", legacyPersonality.name)
            put("voice_preset", legacyPreset.name)
            put("voice_pitch", legacyPreset.defaultPitch)
            put("created_at_ms", System.currentTimeMillis())
        }
        db.insertWithOnConflict("cats", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun getAllCats(): List<CatProfile> {
        val list = mutableListOf<CatProfile>()
        readableDatabase.query(
            "cats",
            null,
            null,
            null,
            null,
            null,
            "created_at_ms ASC",
        ).use { c ->
            while (c.moveToNext()) {
                val personalityStr = c.getString(c.getColumnIndexOrThrow("personality"))
                val personality = runCatching { CatPersonality.valueOf(personalityStr) }
                    .getOrDefault(CatPersonality.DRAMATIC)
                val voicePresetIdx = c.getColumnIndex("voice_preset")
                val voicePreset = if (voicePresetIdx >= 0 && !c.isNull(voicePresetIdx)) {
                    runCatching { CatVoicePreset.valueOf(c.getString(voicePresetIdx)) }
                        .getOrDefault(CatVoicePreset.defaultFor(personality))
                } else {
                    CatVoicePreset.defaultFor(personality)
                }
                val voicePitchIdx = c.getColumnIndex("voice_pitch")
                val voicePitch = if (voicePitchIdx >= 0 && !c.isNull(voicePitchIdx)) {
                    CatVoicePreset.clampPitch(c.getFloat(voicePitchIdx))
                } else {
                    voicePreset.defaultPitch
                }
                list.add(
                    CatProfile(
                        id = c.getString(c.getColumnIndexOrThrow("id")),
                        name = c.getString(c.getColumnIndexOrThrow("name")),
                        personality = personality,
                        voicePreset = voicePreset,
                        voicePitch = voicePitch,
                        createdAtMs = c.getLong(c.getColumnIndexOrThrow("created_at_ms")),
                    ),
                )
            }
        }
        if (list.isEmpty()) {
            val defaultCat = CatProfile(createdAtMs = System.currentTimeMillis())
            upsertCat(defaultCat)
            return listOf(defaultCat)
        }
        return list
    }

    fun upsertCat(cat: CatProfile) {
        val values = ContentValues().apply {
            put("id", cat.id)
            put("name", cat.name)
            put("personality", cat.personality.name)
            put("voice_preset", cat.voicePreset.name)
            put("voice_pitch", CatVoicePreset.clampPitch(cat.voicePitch))
            put("created_at_ms", cat.createdAtMs)
        }
        writableDatabase.insertWithOnConflict(
            "cats",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    /**
     * Deletes a cat and all of its clips from the database.
     * Returns the list of audio file paths belonging to the deleted clips so the caller can remove them.
     */
    fun deleteCat(catId: String): List<String> {
        val filePaths = getClipsForCat(catId).map { it.filePath }
        writableDatabase.delete("meow_clips", "cat_id = ?", arrayOf(catId))
        writableDatabase.delete("cats", "id = ?", arrayOf(catId))
        return filePaths
    }

    fun getActiveCatId(): String? = prefs.getString("active_cat_id", null)

    fun setActiveCatId(catId: String) {
        prefs.edit().putString("active_cat_id", catId).apply()
    }

    fun isAutoSpeakEnabled(): Boolean = prefs.getBoolean("auto_speak_enabled", true)

    fun setAutoSpeakEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("auto_speak_enabled", enabled).apply()
    }

    fun isLlmEnabled(): Boolean = prefs.getBoolean("llm_enabled", false)

    fun setLlmEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("llm_enabled", enabled).apply()
    }

    fun getSelectedLlmModelId(): String? = prefs.getString("selected_llm_model_id", null)

    fun setSelectedLlmModelId(modelId: String?) {
        prefs.edit().apply {
            if (modelId == null) remove("selected_llm_model_id") else putString("selected_llm_model_id", modelId)
        }.apply()
    }

    fun getAllClips(): List<MeowClip> {
        val list = mutableListOf<MeowClip>()
        readableDatabase.query(
            "meow_clips",
            null,
            null,
            null,
            null,
            null,
            "created_at_ms DESC",
        ).use { c ->
            while (c.moveToNext()) {
                list.add(cursorToClip(c))
            }
        }
        return list
    }

    fun getClipsForCat(catId: String): List<MeowClip> {
        val list = mutableListOf<MeowClip>()
        readableDatabase.query(
            "meow_clips",
            null,
            "cat_id = ?",
            arrayOf(catId),
            null,
            null,
            "created_at_ms DESC",
        ).use { c ->
            while (c.moveToNext()) {
                list.add(cursorToClip(c))
            }
        }
        return list
    }

    private fun cursorToClip(c: Cursor): MeowClip {
        val srcName = c.getString(c.getColumnIndexOrThrow("source"))
        val source = runCatching { PredictionSource.valueOf(srcName) }
            .getOrDefault(PredictionSource.BASELINE)
        val confirmedIdx = c.getColumnIndexOrThrow("confirmed_intent")
        val rawCatId = c.getString(c.getColumnIndexOrThrow("cat_id"))
        return MeowClip(
            id = c.getString(c.getColumnIndexOrThrow("id")),
            catId = rawCatId.ifBlank { null },
            filePath = c.getString(c.getColumnIndexOrThrow("file_path")),
            createdAtMs = c.getLong(c.getColumnIndexOrThrow("created_at_ms")),
            durationSec = c.getFloat(c.getColumnIndexOrThrow("duration_sec")),
            predictedIntent = c.getString(c.getColumnIndexOrThrow("predicted_intent")),
            confirmedIntent = if (c.isNull(confirmedIdx)) null else c.getString(confirmedIdx),
            confidence = c.getFloat(c.getColumnIndexOrThrow("confidence")),
            source = source,
            translationText = c.getString(c.getColumnIndexOrThrow("translation_text")),
            pitchLabel = c.getString(c.getColumnIndexOrThrow("pitch_label")),
            contourLabel = c.getString(c.getColumnIndexOrThrow("contour_label")),
            urgencyLabel = c.getString(c.getColumnIndexOrThrow("urgency_label")),
            featureVector = FeatureCodec.decode(
                c.getString(c.getColumnIndexOrThrow("feature_vector")),
            ),
        )
    }

    fun upsertClip(clip: MeowClip) {
        val values = ContentValues().apply {
            put("id", clip.id)
            put("cat_id", clip.catId.orEmpty())
            put("file_path", clip.filePath)
            put("created_at_ms", clip.createdAtMs)
            put("duration_sec", clip.durationSec)
            put("predicted_intent", clip.predictedIntent)
            if (clip.confirmedIntent != null) {
                put("confirmed_intent", clip.confirmedIntent)
            } else {
                putNull("confirmed_intent")
            }
            put("confidence", clip.confidence)
            put("source", clip.source.name)
            put("translation_text", clip.translationText)
            put("pitch_label", clip.pitchLabel)
            put("contour_label", clip.contourLabel)
            put("urgency_label", clip.urgencyLabel)
            put("feature_vector", FeatureCodec.encode(clip.featureVector))
        }
        writableDatabase.insertWithOnConflict(
            "meow_clips",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun updateConfirmedIntent(clipId: String, confirmedIntent: String, updatedTranslation: String) {
        val values = ContentValues().apply {
            put("confirmed_intent", confirmedIntent)
            put("translation_text", updatedTranslation)
        }
        writableDatabase.update("meow_clips", values, "id = ?", arrayOf(clipId))
    }

    fun reassignClipCat(
        clipId: String,
        newCatId: String?,
        predictedIntent: String,
        confidence: Float,
        source: PredictionSource,
        translationText: String,
    ) {
        val values = ContentValues().apply {
            put("cat_id", newCatId.orEmpty())
            put("predicted_intent", predictedIntent)
            put("confidence", confidence)
            put("source", source.name)
            put("translation_text", translationText)
        }
        writableDatabase.update("meow_clips", values, "id = ?", arrayOf(clipId))
    }

    fun deleteClip(clipId: String) {
        writableDatabase.delete("meow_clips", "id = ?", arrayOf(clipId))
    }

    fun getCustomIntents(): List<String> {
        val list = mutableListOf<String>()
        readableDatabase.query("custom_intents", arrayOf("name"), null, null, null, null, "name ASC")
            .use { c ->
                while (c.moveToNext()) list.add(c.getString(0))
            }
        return list
    }

    fun addCustomIntent(name: String) {
        val cleaned = name.trim()
        if (cleaned.isEmpty() || BaselineEngine.DEFAULT_INTENTS.any { it.equals(cleaned, ignoreCase = true) }) {
            return
        }
        val values = ContentValues().apply { put("name", cleaned) }
        writableDatabase.insertWithOnConflict("custom_intents", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun removeCustomIntent(name: String) {
        writableDatabase.delete("custom_intents", "name = ?", arrayOf(name))
    }

    companion object {
        private const val DB_NAME = "catspeak.db"
        private const val DB_VERSION = 3
        private const val PREFS_NAME = "catspeak_profile"
    }
}

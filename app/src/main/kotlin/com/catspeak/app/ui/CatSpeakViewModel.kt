package com.catspeak.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.catspeak.app.audio.AudioImporter
import com.catspeak.app.audio.ClipPlayer
import com.catspeak.app.audio.DemoMeowGenerator
import com.catspeak.app.audio.WavRecorder
import com.catspeak.app.data.CatProfile
import com.catspeak.app.data.CatSpeakDatabase
import com.catspeak.app.data.MeowClip
import com.catspeak.app.ml.AcousticAnalysis
import com.catspeak.app.ml.AudioAnalyzer
import com.catspeak.app.ml.BaselineEngine
import com.catspeak.app.ml.CatPersonality
import com.catspeak.app.ml.CatVoiceIdentifier
import com.catspeak.app.ml.CatVoiceMetrics
import com.catspeak.app.ml.CatVoiceSample
import com.catspeak.app.ml.LabeledSample
import com.catspeak.app.ml.ModelMetrics
import com.catspeak.app.ml.PersonalClassifier
import com.catspeak.app.ml.PhrasingEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import java.util.UUID

data class CatMatchSuggestion(
    val catId: String,
    val catName: String,
    val confidence: Float,
)

data class LatestTranslation(
    val clip: MeowClip,
    val analysis: AcousticAnalysis,
    val topCandidates: List<Pair<String, Float>>,
    val suggestedCat: CatMatchSuggestion? = null,
)

data class CatSpeakUiState(
    val cats: List<CatProfile> = listOf(CatProfile()),
    val activeCat: CatProfile = CatProfile(),
    val clips: List<MeowClip> = emptyList(),
    val clipCountsByCat: Map<String, Int> = emptyMap(),
    val intents: List<String> = BaselineEngine.DEFAULT_INTENTS,
    val customIntents: List<String> = emptyList(),
    val modelMetrics: ModelMetrics = ModelMetrics(),
    val voiceIdMetrics: CatVoiceMetrics = CatVoiceMetrics(),
    val latestTranslation: LatestTranslation? = null,
    val isProcessing: Boolean = false,
    val statusBanner: String? = null,
    val errorMessage: String? = null,
) {
    val profile: CatProfile
        get() = activeCat
}

class CatSpeakViewModel(application: Application) : AndroidViewModel(application) {
    private val db = CatSpeakDatabase(application)
    private val clipsDir = File(application.filesDir, "clips").apply { mkdirs() }
    private val recorder = WavRecorder()
    private val player = ClipPlayer()
    private val personalClassifier = PersonalClassifier()
    private val catVoiceIdentifier = CatVoiceIdentifier()

    val isRecording: StateFlow<Boolean> = recorder.isRecording
    val amplitude: StateFlow<Float> = recorder.amplitude
    val elapsedMs: StateFlow<Long> = recorder.elapsedMs
    val playingClipId: StateFlow<String?> = player.playingClipId

    private val _uiState = MutableStateFlow(CatSpeakUiState())
    val uiState: StateFlow<CatSpeakUiState> = _uiState.asStateFlow()

    init {
        loadInitialState()
    }

    private fun loadInitialState() {
        viewModelScope.launch(Dispatchers.IO) {
            val cats = db.getAllCats()
            val savedActiveId = db.getActiveCatId()
            val activeCat = cats.firstOrNull { it.id == savedActiveId } ?: cats.first()
            if (savedActiveId != activeCat.id) {
                db.setActiveCatId(activeCat.id)
            }
            val allClips = db.getAllClips()
            val activeClips = allClips.filter { it.catId == activeCat.id }
            val countsByCat = allClips.groupingBy { it.catId }.eachCount()
            val custom = db.getCustomIntents()
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            _uiState.update {
                it.copy(
                    cats = cats,
                    activeCat = activeCat,
                    clips = activeClips,
                    clipCountsByCat = countsByCat,
                    customIntents = custom,
                    intents = BaselineEngine.DEFAULT_INTENTS + custom,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                )
            }
        }
    }

    private fun trainClassifierFromClips(
        clips: List<MeowClip>,
        targetClassifier: PersonalClassifier = personalClassifier,
    ): ModelMetrics {
        val labeled = clips.mapNotNull { clip ->
            val label = clip.confirmedIntent ?: return@mapNotNull null
            if (clip.featureVector.isEmpty()) return@mapNotNull null
            LabeledSample(id = clip.id, intent = label, features = clip.featureVector)
        }
        return targetClassifier.train(labeled)
    }

    private fun trainVoiceIdFromClips(allClips: List<MeowClip>): CatVoiceMetrics {
        val samples = allClips.mapNotNull { clip ->
            if (clip.featureVector.isEmpty()) return@mapNotNull null
            CatVoiceSample(id = clip.id, catId = clip.catId, features = clip.featureVector)
        }
        return catVoiceIdentifier.train(samples)
    }

    fun selectCat(catId: String) {
        if (catId == _uiState.value.activeCat.id) return
        clearMessages()
        player.stop()
        viewModelScope.launch(Dispatchers.IO) {
            val cats = db.getAllCats()
            val target = cats.firstOrNull { it.id == catId } ?: return@launch
            db.setActiveCatId(target.id)
            val allClips = db.getAllClips()
            val activeClips = allClips.filter { it.catId == target.id }
            val countsByCat = allClips.groupingBy { it.catId }.eachCount()
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            val updatedLatest = _uiState.value.latestTranslation?.takeIf { it.clip.catId == target.id }
            _uiState.update {
                it.copy(
                    cats = cats,
                    activeCat = target,
                    clips = activeClips,
                    clipCountsByCat = countsByCat,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    latestTranslation = updatedLatest,
                )
            }
        }
    }

    fun addCat(name: String, personality: CatPersonality = CatPersonality.DRAMATIC) {
        val cleaned = name.trim().ifEmpty { "Cat ${_uiState.value.cats.size + 1}" }
        clearMessages()
        player.stop()
        viewModelScope.launch(Dispatchers.IO) {
            val newCat = CatProfile(
                id = UUID.randomUUID().toString(),
                name = cleaned,
                personality = personality,
                createdAtMs = System.currentTimeMillis(),
            )
            db.upsertCat(newCat)
            db.setActiveCatId(newCat.id)
            val cats = db.getAllCats()
            val allClips = db.getAllClips()
            val activeClips = allClips.filter { it.catId == newCat.id }
            val countsByCat = allClips.groupingBy { it.catId }.eachCount()
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            _uiState.update {
                it.copy(
                    cats = cats,
                    activeCat = newCat,
                    clips = activeClips,
                    clipCountsByCat = countsByCat,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    latestTranslation = null,
                    statusBanner = "Added ${newCat.name} — ready to learn their dialect!",
                )
            }
        }
    }

    fun deleteCat(catId: String) {
        if (_uiState.value.cats.size <= 1) return
        clearMessages()
        player.stop()
        viewModelScope.launch(Dispatchers.IO) {
            val removedName = _uiState.value.cats.firstOrNull { it.id == catId }?.name ?: "Cat"
            val deletedFiles = db.deleteCat(catId)
            deletedFiles.forEach { path -> File(path).delete() }

            val cats = db.getAllCats()
            val nextActive = if (_uiState.value.activeCat.id == catId) {
                cats.first()
            } else {
                cats.firstOrNull { it.id == _uiState.value.activeCat.id } ?: cats.first()
            }
            db.setActiveCatId(nextActive.id)

            val allClips = db.getAllClips()
            val activeClips = allClips.filter { it.catId == nextActive.id }
            val countsByCat = allClips.groupingBy { it.catId }.eachCount()
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            val updatedLatest = _uiState.value.latestTranslation?.takeIf { it.clip.catId != catId }

            _uiState.update {
                it.copy(
                    cats = cats,
                    activeCat = nextActive,
                    clips = activeClips,
                    clipCountsByCat = countsByCat,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    latestTranslation = updatedLatest,
                    statusBanner = "Removed $removedName",
                )
            }
        }
    }

    fun startRecording() {
        clearMessages()
        player.stop()
        val id = UUID.randomUUID().toString()
        val outFile = File(clipsDir, "meow_$id.wav")
        val res = recorder.start(outFile, viewModelScope)
        res.onFailure { err ->
            _uiState.update { it.copy(errorMessage = err.message ?: "Could not start microphone") }
        }
    }

    fun stopRecordingAndTranslate() {
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true, errorMessage = null) }
            val file = withContext(Dispatchers.IO) { recorder.stop() }
            if (file == null || !file.exists()) {
                _uiState.update {
                    it.copy(isProcessing = false, errorMessage = "No audio captured — try holding a bit longer.")
                }
                return@launch
            }
            processAudioFile(file)
        }
    }

    fun importAudioUri(uri: Uri) {
        clearMessages()
        player.stop()
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true, errorMessage = null) }
            val id = UUID.randomUUID().toString()
            val destFile = File(clipsDir, "import_$id.wav")
            val imported = withContext(Dispatchers.IO) {
                AudioImporter.importUriToWav(getApplication(), uri, destFile)
            }
            imported.onSuccess { wavFile ->
                processAudioFile(wavFile)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        errorMessage = "Import failed: ${err.message ?: "unsupported audio file"}",
                    )
                }
            }
        }
    }

    fun testDemoPreset(preset: DemoMeowGenerator.DemoPreset) {
        clearMessages()
        player.stop()
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true, errorMessage = null) }
            val id = UUID.randomUUID().toString()
            val destFile = File(clipsDir, "demo_${preset.name.lowercase()}_$id.wav")
            val generated = withContext(Dispatchers.IO) {
                DemoMeowGenerator.generatePresetWav(destFile, preset)
            }
            processAudioFile(generated)
        }
    }

    private suspend fun processAudioFile(wavFile: File) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val analysis = AudioAnalyzer.analyzeFile(wavFile)
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val state = _uiState.value
                val activeCat = state.activeCat

                // Check voice-ID before adding this clip so it doesn't bias against itself
                val voiceSuggestion = catVoiceIdentifier
                    .suggestAlternateCat(analysis.featureVector, activeCat.id)
                    ?.let { pred ->
                        state.cats.firstOrNull { it.id == pred.catId }?.let { matchedCat ->
                            CatMatchSuggestion(
                                catId = matchedCat.id,
                                catName = matchedCat.name,
                                confidence = pred.confidence,
                            )
                        }
                    }

                val prediction = personalClassifier.predict(analysis.featureVector)
                    ?: BaselineEngine.predict(analysis, hour)
                val phrase = PhrasingEngine.translate(
                    intent = prediction.intent,
                    analysis = analysis,
                    personality = activeCat.personality,
                    catName = activeCat.name,
                    hourOfDay = hour,
                    seed = System.currentTimeMillis().toInt(),
                )
                val clip = MeowClip(
                    id = UUID.randomUUID().toString(),
                    catId = activeCat.id,
                    filePath = wavFile.absolutePath,
                    createdAtMs = System.currentTimeMillis(),
                    durationSec = analysis.durationSec,
                    predictedIntent = prediction.intent,
                    confirmedIntent = null,
                    confidence = prediction.confidence,
                    source = prediction.source,
                    translationText = phrase,
                    pitchLabel = analysis.pitchLabel,
                    contourLabel = analysis.contourLabel,
                    urgencyLabel = analysis.urgencyLabel,
                    featureVector = analysis.featureVector,
                )
                db.upsertClip(clip)
                val allClips = db.getAllClips()
                val activeClips = allClips.filter { it.catId == activeCat.id }
                val countsByCat = allClips.groupingBy { it.catId }.eachCount()
                val voiceMetrics = trainVoiceIdFromClips(allClips)
                Triple(
                    activeClips,
                    countsByCat to voiceMetrics,
                    LatestTranslation(
                        clip = clip,
                        analysis = analysis,
                        topCandidates = prediction.topCandidates,
                        suggestedCat = voiceSuggestion,
                    ),
                )
            }
        }
        result.onSuccess { (activeClips, countsAndVoice, latest) ->
            val (countsByCat, voiceMetrics) = countsAndVoice
            _uiState.update {
                it.copy(
                    clips = activeClips,
                    clipCountsByCat = countsByCat,
                    voiceIdMetrics = voiceMetrics,
                    latestTranslation = latest,
                    isProcessing = false,
                )
            }
        }.onFailure { err ->
            _uiState.update {
                it.copy(
                    isProcessing = false,
                    errorMessage = "Analysis error: ${err.message ?: "unknown"}",
                )
            }
        }
    }

    fun reassignClipToCat(
        clipId: String,
        targetCatId: String,
        switchToTargetCat: Boolean = true,
    ) {
        clearMessages()
        viewModelScope.launch(Dispatchers.IO) {
            val allClipsBefore = db.getAllClips()
            val clip = allClipsBefore.firstOrNull { it.id == clipId } ?: return@launch
            if (clip.catId == targetCatId) return@launch

            val cats = db.getAllCats()
            val targetCat = cats.firstOrNull { it.id == targetCatId } ?: return@launch

            val targetExistingClips = allClipsBefore.filter { it.catId == targetCatId && it.id != clipId }
            val tempClassifier = PersonalClassifier()
            trainClassifierFromClips(targetExistingClips, tempClassifier)

            val analysis = runCatching { AudioAnalyzer.analyzeFile(File(clip.filePath)) }.getOrNull()
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val newPred = tempClassifier.predict(clip.featureVector)
                ?: analysis?.let { BaselineEngine.predict(it, hour) }

            val predictedIntent = newPred?.intent ?: clip.predictedIntent
            val confidence = newPred?.confidence ?: clip.confidence
            val source = newPred?.source ?: clip.source
            val effectiveIntent = clip.confirmedIntent ?: predictedIntent

            val updatedTranslation = if (analysis != null) {
                PhrasingEngine.translate(
                    intent = effectiveIntent,
                    analysis = analysis,
                    personality = targetCat.personality,
                    catName = targetCat.name,
                    hourOfDay = hour,
                    seed = clipId.hashCode(),
                )
            } else {
                clip.translationText
            }

            db.reassignClipCat(
                clipId = clipId,
                newCatId = targetCatId,
                predictedIntent = predictedIntent,
                confidence = confidence,
                source = source,
                translationText = updatedTranslation,
            )

            val nextActiveCat = if (switchToTargetCat) {
                db.setActiveCatId(targetCat.id)
                targetCat
            } else {
                _uiState.value.activeCat
            }

            val allClipsAfter = db.getAllClips()
            val activeClips = allClipsAfter.filter { it.catId == nextActiveCat.id }
            val countsByCat = allClipsAfter.groupingBy { it.catId }.eachCount()
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClipsAfter)

            val updatedLatest = _uiState.value.latestTranslation?.let { latest ->
                if (latest.clip.id == clipId) {
                    if (switchToTargetCat) {
                        val movedClip = activeClips.firstOrNull { it.id == clipId } ?: latest.clip
                        latest.copy(
                            clip = movedClip,
                            topCandidates = newPred?.topCandidates ?: latest.topCandidates,
                            suggestedCat = null,
                        )
                    } else {
                        null
                    }
                } else if (latest.clip.catId == nextActiveCat.id) {
                    latest
                } else {
                    null
                }
            }

            _uiState.update {
                it.copy(
                    cats = cats,
                    activeCat = nextActiveCat,
                    clips = activeClips,
                    clipCountsByCat = countsByCat,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    latestTranslation = updatedLatest,
                    statusBanner = "Moved clip to ${targetCat.name}",
                )
            }
        }
    }

    fun confirmClipIntent(clipId: String, confirmedIntent: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentClips = _uiState.value.clips
            val target = currentClips.firstOrNull { it.id == clipId } ?: return@launch
            val activeCat = _uiState.value.activeCat
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

            val updatedTranslation = if (confirmedIntent != target.effectiveIntent) {
                val analysis = runCatching { AudioAnalyzer.analyzeFile(File(target.filePath)) }.getOrNull()
                if (analysis != null) {
                    PhrasingEngine.translate(
                        intent = confirmedIntent,
                        analysis = analysis,
                        personality = activeCat.personality,
                        catName = activeCat.name,
                        hourOfDay = hour,
                        seed = clipId.hashCode(),
                    )
                } else {
                    target.translationText
                }
            } else {
                target.translationText
            }

            db.updateConfirmedIntent(clipId, confirmedIntent, updatedTranslation)
            val refreshed = db.getClipsForCat(activeCat.id)
            val metrics = trainClassifierFromClips(refreshed)
            val updatedLatest = _uiState.value.latestTranslation?.let { latest ->
                if (latest.clip.id == clipId) {
                    val newClip = refreshed.firstOrNull { it.id == clipId } ?: latest.clip
                    latest.copy(clip = newClip)
                } else {
                    latest
                }
            }
            val banner = if (metrics.isActive) {
                "Saved for ${activeCat.name} as '$confirmedIntent' — Model updated (${metrics.trainedClipCount} clips)"
            } else {
                "Saved for ${activeCat.name} as '$confirmedIntent' — Label at least 2 intents to activate personal model"
            }
            _uiState.update {
                it.copy(
                    clips = refreshed,
                    modelMetrics = metrics,
                    latestTranslation = updatedLatest,
                    statusBanner = banner,
                )
            }
        }
    }

    fun deleteClip(clipId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val activeCat = _uiState.value.activeCat
            val clip = _uiState.value.clips.firstOrNull { it.id == clipId }
            if (playingClipId.value == clipId) player.stop()
            db.deleteClip(clipId)
            clip?.let { File(it.filePath).delete() }
            val allClips = db.getAllClips()
            val refreshed = allClips.filter { it.catId == activeCat.id }
            val countsByCat = allClips.groupingBy { it.catId }.eachCount()
            val metrics = trainClassifierFromClips(refreshed)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            val updatedLatest = if (_uiState.value.latestTranslation?.clip?.id == clipId) {
                null
            } else {
                _uiState.value.latestTranslation
            }
            _uiState.update {
                it.copy(
                    clips = refreshed,
                    clipCountsByCat = countsByCat,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    latestTranslation = updatedLatest,
                )
            }
        }
    }

    fun retrainModel() {
        viewModelScope.launch(Dispatchers.IO) {
            val activeCat = _uiState.value.activeCat
            val allClips = db.getAllClips()
            val activeClips = allClips.filter { it.catId == activeCat.id }
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            val msg = when {
                !metrics.isActive -> "${activeCat.name} needs labeled clips in at least 2 intents to train."
                metrics.loocvAccuracy != null -> "Retrained ${activeCat.name}'s model on ${metrics.trainedClipCount} clips (${(metrics.loocvAccuracy * 100).toInt()}% cross-val)"
                else -> "Retrained ${activeCat.name}'s model on ${metrics.trainedClipCount} clips across ${metrics.trainedIntentCount} intents."
            }
            _uiState.update {
                it.copy(
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    statusBanner = msg,
                )
            }
        }
    }

    fun togglePlay(clipId: String, filePath: String) {
        player.togglePlay(clipId, filePath)
    }

    fun updateCatName(name: String) {
        val cleaned = name.trim().ifEmpty { "Whiskers" }
        val updated = _uiState.value.activeCat.copy(name = cleaned)
        viewModelScope.launch(Dispatchers.IO) {
            db.upsertCat(updated)
            val cats = db.getAllCats()
            _uiState.update { it.copy(cats = cats, activeCat = updated) }
        }
    }

    fun updatePersonality(personality: CatPersonality) {
        val updated = _uiState.value.activeCat.copy(personality = personality)
        viewModelScope.launch(Dispatchers.IO) {
            db.upsertCat(updated)
            val cats = db.getAllCats()
            _uiState.update { it.copy(cats = cats, activeCat = updated) }
        }
    }

    fun addCustomIntent(name: String) {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.addCustomIntent(cleaned)
            val custom = db.getCustomIntents()
            _uiState.update {
                it.copy(
                    customIntents = custom,
                    intents = BaselineEngine.DEFAULT_INTENTS + custom,
                    statusBanner = "Added shared custom intent '$cleaned'",
                )
            }
        }
    }

    fun removeCustomIntent(name: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.removeCustomIntent(name)
            val custom = db.getCustomIntents()
            _uiState.update {
                it.copy(
                    customIntents = custom,
                    intents = BaselineEngine.DEFAULT_INTENTS + custom,
                )
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(statusBanner = null, errorMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        recorder.release()
        player.stop()
    }
}

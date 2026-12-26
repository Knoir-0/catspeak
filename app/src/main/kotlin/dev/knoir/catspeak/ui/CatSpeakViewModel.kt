package dev.knoir.catspeak.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.knoir.catspeak.audio.AudioImporter
import dev.knoir.catspeak.audio.CatSpeechEngine
import dev.knoir.catspeak.audio.CatVoicePreset
import dev.knoir.catspeak.audio.ClipPlayer
import dev.knoir.catspeak.audio.ConversationSensitivity
import dev.knoir.catspeak.audio.DemoMeowGenerator
import dev.knoir.catspeak.audio.LiveMeowDetector
import dev.knoir.catspeak.audio.MeowAcousticGate
import dev.knoir.catspeak.audio.WavRecorder
import dev.knoir.catspeak.audio.WavUtils
import dev.knoir.catspeak.data.CatProfile
import dev.knoir.catspeak.data.CatSpeakDatabase
import dev.knoir.catspeak.data.MeowClip
import dev.knoir.catspeak.ml.AcousticAnalysis
import dev.knoir.catspeak.ml.AudioAnalyzer
import dev.knoir.catspeak.ml.BaselineEngine
import dev.knoir.catspeak.ml.CatDetectionOutcome
import dev.knoir.catspeak.ml.CatPersonality
import dev.knoir.catspeak.ml.CatVoiceIdentifier
import dev.knoir.catspeak.ml.CatVoiceMetrics
import dev.knoir.catspeak.ml.CatVoiceSample
import dev.knoir.catspeak.ml.DeviceMemoryEstimator
import dev.knoir.catspeak.ml.DeviceRamInfo
import dev.knoir.catspeak.ml.HybridPhrasingEngine
import dev.knoir.catspeak.ml.LabeledSample
import dev.knoir.catspeak.ml.LlmModelCatalog
import dev.knoir.catspeak.ml.LlmModelDownloader
import dev.knoir.catspeak.ml.LlmModelSpec
import dev.knoir.catspeak.ml.ModelDownloadProgress
import dev.knoir.catspeak.ml.ModelMetrics
import dev.knoir.catspeak.ml.PersonalClassifier
import dev.knoir.catspeak.ml.PhraseRequest
import dev.knoir.catspeak.ml.PhraseResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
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

sealed interface CatDetectionInfo {
    data class SingleCat(val cat: CatProfile) : CatDetectionInfo
    data class AutoDetected(
        val cat: CatProfile,
        val confidence: Float,
        val runnerUp: CatMatchSuggestion? = null,
    ) : CatDetectionInfo
    data class NotEnoughData(
        val readyCatCount: Int,
        val requiredCatCount: Int = 2,
        val minClipsPerCat: Int = CatVoiceIdentifier.MIN_CLIPS_PER_CAT,
    ) : CatDetectionInfo
    data class Uncertain(
        val bestGuess: CatMatchSuggestion? = null,
    ) : CatDetectionInfo
    data class ManuallySet(val cat: CatProfile) : CatDetectionInfo
}

data class LatestTranslation(
    val clip: MeowClip,
    val analysis: AcousticAnalysis,
    val topCandidates: List<Pair<String, Float>>,
    val catDetection: CatDetectionInfo,
    val usedLlm: Boolean = false,
    val llmModelName: String? = null,
)

data class LlmUiState(
    val enabled: Boolean = false,
    val deviceRam: DeviceRamInfo = DeviceRamInfo(totalRamMb = 4096L, availableRamMb = 1536L),
    val visibleModels: List<LlmModelSpec> = emptyList(),
    val hiddenModelCount: Int = 0,
    val installedModelIds: Set<String> = emptySet(),
    val selectedModelId: String? = null,
    val activeBackend: String? = null,
    val isWarmingUp: Boolean = false,
    val downloadProgress: ModelDownloadProgress? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

enum class TranslateMode {
    SINGLE,
    CONVERSATION,
}

data class ConversationTurn(
    val clip: MeowClip,
    val catDetection: CatDetectionInfo,
    val usedLlm: Boolean = false,
    val llmModelName: String? = null,
)

data class ConversationUiState(
    val mode: TranslateMode = TranslateMode.SINGLE,
    val sensitivity: ConversationSensitivity = ConversationSensitivity.NORMAL,
    val turns: List<ConversationTurn> = emptyList(),
    val isTranslatingClip: Boolean = false,
    val filteredNoiseCount: Int = 0,
    val lastFilteredReason: String? = null,
)

data class CatSpeakUiState(
    val cats: List<CatProfile> = listOf(CatProfile()),
    val activeCat: CatProfile = CatProfile(),
    val clips: List<MeowClip> = emptyList(),
    val unassignedClips: List<MeowClip> = emptyList(),
    val clipCountsByCat: Map<String, Int> = emptyMap(),
    val intents: List<String> = BaselineEngine.DEFAULT_INTENTS,
    val customIntents: List<String> = emptyList(),
    val modelMetrics: ModelMetrics = ModelMetrics(),
    val voiceIdMetrics: CatVoiceMetrics = CatVoiceMetrics(),
    val llmState: LlmUiState = LlmUiState(),
    val autoSpeakEnabled: Boolean = true,
    val latestTranslation: LatestTranslation? = null,
    val conversation: ConversationUiState = ConversationUiState(),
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
    private val liveDetector = LiveMeowDetector()
    private val player = ClipPlayer()
    private val speechEngine = CatSpeechEngine(application)
    private val personalClassifier = PersonalClassifier()
    private val catVoiceIdentifier = CatVoiceIdentifier()
    private val hybridPhrasingEngine = HybridPhrasingEngine(application)
    private var downloadJob: Job? = null

    val isRecording: StateFlow<Boolean> = recorder.isRecording
    val amplitude: StateFlow<Float> = recorder.amplitude
    val elapsedMs: StateFlow<Long> = recorder.elapsedMs
    val isConversationListening: StateFlow<Boolean> = liveDetector.isListening
    val isCapturingMeow: StateFlow<Boolean> = liveDetector.isCapturingMeow
    val isMicGated: StateFlow<Boolean> = liveDetector.isGated
    val conversationWaveform: StateFlow<List<Float>> = liveDetector.waveformBars
    val playingClipId: StateFlow<String?> = player.playingClipId
    val speakingId: StateFlow<String?> = speechEngine.speakingId

    private val _uiState = MutableStateFlow(CatSpeakUiState())
    val uiState: StateFlow<CatSpeakUiState> = _uiState.asStateFlow()

    init {
        loadInitialState()
        observeAudioOutputForHalfDuplexGate()
    }

    private fun observeAudioOutputForHalfDuplexGate() {
        viewModelScope.launch {
            combine(speechEngine.speakingId, player.playingClipId) { speaking, playing ->
                speaking != null || playing != null
            }.collect { isAudioPlaying ->
                liveDetector.setGated(isAudioPlaying)
            }
        }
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
            val unassignedClips = allClips.filter { !it.isCatAssigned }
            val countsByCat = allClips.mapNotNull { it.catId }.groupingBy { it }.eachCount()
            val custom = db.getCustomIntents()
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            val llmState = buildLlmUiState()
            val autoSpeakEnabled = db.isAutoSpeakEnabled()
            _uiState.update {
                it.copy(
                    cats = cats,
                    activeCat = activeCat,
                    clips = activeClips,
                    unassignedClips = unassignedClips,
                    clipCountsByCat = countsByCat,
                    customIntents = custom,
                    intents = BaselineEngine.DEFAULT_INTENTS + custom,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    llmState = llmState,
                    autoSpeakEnabled = autoSpeakEnabled,
                )
            }
            if (llmState.enabled) {
                val activeSpec = LlmModelCatalog.byId(llmState.selectedModelId)
                if (activeSpec != null && activeSpec.id in llmState.installedModelIds) {
                    warmUpModel(activeSpec)
                }
            }
        }
    }

    private fun buildLlmUiState(
        previous: LlmUiState = _uiState.value.llmState,
        statusMessage: String? = previous.statusMessage,
        errorMessage: String? = previous.errorMessage,
    ): LlmUiState {
        val app = getApplication<Application>()
        val ram = DeviceMemoryEstimator.readDeviceRam(app)
        val installed = LlmModelCatalog.installedModelIds(app)
        val visible = LlmModelCatalog.visibleModels(ram, installed)
        val hiddenCount = LlmModelCatalog.hiddenModelCount(ram, installed)

        var selectedId = db.getSelectedLlmModelId()
        if (selectedId != null && selectedId !in installed) {
            selectedId = installed.firstOrNull()
            db.setSelectedLlmModelId(selectedId)
        } else if (selectedId == null && installed.isNotEmpty()) {
            selectedId = installed.first()
            db.setSelectedLlmModelId(selectedId)
        }

        val enabled = db.isLlmEnabled() && selectedId != null && selectedId in installed
        if (!enabled && db.isLlmEnabled()) {
            db.setLlmEnabled(false)
        }

        return previous.copy(
            enabled = enabled,
            deviceRam = ram,
            visibleModels = visible,
            hiddenModelCount = hiddenCount,
            installedModelIds = installed,
            selectedModelId = selectedId,
            activeBackend = hybridPhrasingEngine.backendLabel,
            statusMessage = statusMessage,
            errorMessage = errorMessage,
        )
    }

    private suspend fun generateHybridPhrase(request: PhraseRequest): PhraseResult {
        val llm = _uiState.value.llmState
        val selectedSpec = LlmModelCatalog.byId(llm.selectedModelId)
        val result = hybridPhrasingEngine.generatePhrase(
            request = request,
            llmEnabled = llm.enabled,
            selectedModel = selectedSpec,
        )
        val backend = hybridPhrasingEngine.backendLabel
        if (backend != llm.activeBackend) {
            _uiState.update { state ->
                state.copy(llmState = state.llmState.copy(activeBackend = backend))
            }
        }
        return result
    }

    private fun warmUpModel(spec: LlmModelSpec) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(llmState = it.llmState.copy(isWarmingUp = true, errorMessage = null))
            }
            val result = hybridPhrasingEngine.preload(spec)
            _uiState.update { state ->
                state.copy(
                    llmState = state.llmState.copy(
                        isWarmingUp = false,
                        activeBackend = result.getOrNull() ?: hybridPhrasingEngine.backendLabel,
                        statusMessage = result.getOrNull()?.let { backend ->
                            "${spec.displayName} ready ($backend)"
                        },
                        errorMessage = result.exceptionOrNull()?.message,
                    ),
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
            val cid = clip.catId ?: return@mapNotNull null
            if (clip.featureVector.isEmpty()) return@mapNotNull null
            CatVoiceSample(id = clip.id, catId = cid, features = clip.featureVector)
        }
        return catVoiceIdentifier.train(samples)
    }

    fun selectCat(catId: String) {
        if (catId == _uiState.value.activeCat.id) return
        clearMessages()
        player.stop()
        speechEngine.stop()
        viewModelScope.launch(Dispatchers.IO) {
            val cats = db.getAllCats()
            val target = cats.firstOrNull { it.id == catId } ?: return@launch
            db.setActiveCatId(target.id)
            val allClips = db.getAllClips()
            val activeClips = allClips.filter { it.catId == target.id }
            val unassignedClips = allClips.filter { !it.isCatAssigned }
            val countsByCat = allClips.mapNotNull { it.catId }.groupingBy { it }.eachCount()
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            _uiState.update {
                it.copy(
                    cats = cats,
                    activeCat = target,
                    clips = activeClips,
                    unassignedClips = unassignedClips,
                    clipCountsByCat = countsByCat,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                )
            }
        }
    }

    fun addCat(
        name: String,
        personality: CatPersonality = CatPersonality.DRAMATIC,
        assignClipId: String? = null,
    ) {
        val cleaned = name.trim().ifEmpty { "Cat ${_uiState.value.cats.size + 1}" }
        clearMessages()
        player.stop()
        speechEngine.stop()
        viewModelScope.launch(Dispatchers.IO) {
            val newCat = CatProfile(
                id = UUID.randomUUID().toString(),
                name = cleaned,
                personality = personality,
                createdAtMs = System.currentTimeMillis(),
            )
            db.upsertCat(newCat)
            db.setActiveCatId(newCat.id)

            if (assignClipId != null) {
                val clip = db.getAllClips().firstOrNull { it.id == assignClipId }
                if (clip != null) {
                    val analysis = runCatching { AudioAnalyzer.analyzeFile(File(clip.filePath)) }.getOrNull()
                    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                    val basePred = analysis?.let { BaselineEngine.predict(it, hour) }
                    val predictedIntent = basePred?.intent ?: clip.predictedIntent
                    val confidence = basePred?.confidence ?: clip.confidence
                    val source = basePred?.source ?: clip.source
                    val effectiveIntent = clip.confirmedIntent ?: predictedIntent
                    val updatedTranslation = if (analysis != null) {
                        generateHybridPhrase(
                            PhraseRequest(
                                intent = effectiveIntent,
                                analysis = analysis,
                                personality = newCat.personality,
                                catName = newCat.name,
                                hourOfDay = hour,
                                seed = assignClipId.hashCode(),
                            ),
                        ).text
                    } else {
                        clip.translationText
                    }
                    db.reassignClipCat(
                        clipId = assignClipId,
                        newCatId = newCat.id,
                        predictedIntent = predictedIntent,
                        confidence = confidence,
                        source = source,
                        translationText = updatedTranslation,
                    )
                }
            }

            val cats = db.getAllCats()
            val allClips = db.getAllClips()
            val activeClips = allClips.filter { it.catId == newCat.id }
            val unassignedClips = allClips.filter { !it.isCatAssigned }
            val countsByCat = allClips.mapNotNull { it.catId }.groupingBy { it }.eachCount()
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            val updatedLatest = _uiState.value.latestTranslation?.let { latest ->
                if (assignClipId != null && latest.clip.id == assignClipId) {
                    val movedClip = allClips.firstOrNull { it.id == assignClipId } ?: latest.clip
                    latest.copy(
                        clip = movedClip,
                        catDetection = CatDetectionInfo.ManuallySet(newCat),
                    )
                } else {
                    latest
                }
            }
            val updatedTurns = _uiState.value.conversation.turns.map { turn ->
                if (assignClipId != null && turn.clip.id == assignClipId) {
                    val movedClip = allClips.firstOrNull { it.id == assignClipId } ?: turn.clip
                    turn.copy(
                        clip = movedClip,
                        catDetection = CatDetectionInfo.ManuallySet(newCat),
                    )
                } else {
                    turn
                }
            }
            val banner = if (assignClipId != null) {
                "Added ${newCat.name} and assigned this meow"
            } else {
                "Added ${newCat.name} — ready to learn their dialect!"
            }
            _uiState.update {
                it.copy(
                    cats = cats,
                    activeCat = newCat,
                    clips = activeClips,
                    unassignedClips = unassignedClips,
                    clipCountsByCat = countsByCat,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    latestTranslation = updatedLatest,
                    conversation = it.conversation.copy(turns = updatedTurns),
                    statusBanner = banner,
                )
            }
        }
    }

    fun deleteCat(catId: String) {
        if (_uiState.value.cats.size <= 1) return
        clearMessages()
        player.stop()
        speechEngine.stop()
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
            val unassignedClips = allClips.filter { !it.isCatAssigned }
            val countsByCat = allClips.mapNotNull { it.catId }.groupingBy { it }.eachCount()
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            val updatedLatest = _uiState.value.latestTranslation?.takeIf { it.clip.catId != catId }
            val updatedTurns = _uiState.value.conversation.turns.filterNot { it.clip.catId == catId }

            _uiState.update {
                it.copy(
                    cats = cats,
                    activeCat = nextActive,
                    clips = activeClips,
                    unassignedClips = unassignedClips,
                    clipCountsByCat = countsByCat,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    latestTranslation = updatedLatest,
                    conversation = it.conversation.copy(turns = updatedTurns),
                    statusBanner = "Removed $removedName",
                )
            }
        }
    }

    fun setTranslateMode(mode: TranslateMode) {
        if (_uiState.value.conversation.mode == mode) return
        if (mode == TranslateMode.SINGLE) {
            stopConversationListening()
        } else if (recorder.isRecording.value) {
            viewModelScope.launch(Dispatchers.IO) { recorder.stop() }
        }
        _uiState.update {
            it.copy(conversation = it.conversation.copy(mode = mode))
        }
    }

    fun startConversationListening() {
        clearMessages()
        player.stop()
        speechEngine.stop()
        if (recorder.isRecording.value) {
            viewModelScope.launch(Dispatchers.IO) { recorder.stop() }
        }
        val sensitivity = _uiState.value.conversation.sensitivity
        val res = liveDetector.start(
            scope = viewModelScope,
            sensitivity = sensitivity,
            onCandidateClip = { pcm ->
                viewModelScope.launch {
                    handleLiveCandidateClip(pcm)
                }
            },
        )
        res.onFailure { err ->
            _uiState.update { it.copy(errorMessage = err.message ?: "Could not start live listening") }
        }
    }

    fun stopConversationListening() {
        liveDetector.stop()
    }

    fun cycleConversationSensitivity() {
        val next = _uiState.value.conversation.sensitivity.next()
        liveDetector.setSensitivity(next)
        _uiState.update {
            it.copy(conversation = it.conversation.copy(sensitivity = next))
        }
    }

    fun clearConversationFeed() {
        _uiState.update {
            it.copy(
                conversation = it.conversation.copy(
                    turns = emptyList(),
                    filteredNoiseCount = 0,
                    lastFilteredReason = null,
                ),
            )
        }
    }

    fun testConversationDemoPreset(preset: DemoMeowGenerator.DemoPreset) {
        clearMessages()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    conversation = it.conversation.copy(isTranslatingClip = true),
                    errorMessage = null,
                )
            }
            val id = UUID.randomUUID().toString()
            val destFile = File(clipsDir, "conv_demo_${preset.name.lowercase()}_$id.wav")
            val generated = withContext(Dispatchers.IO) {
                DemoMeowGenerator.generatePresetWav(destFile, preset)
            }
            processAudioFile(generated, appendToConversation = true)
        }
    }

    private suspend fun handleLiveCandidateClip(pcmShorts: ShortArray) {
        val floatSamples = FloatArray(pcmShorts.size) { i -> pcmShorts[i] / 32768f }
        val preAnalysis = withContext(Dispatchers.Default) {
            AudioAnalyzer.analyzeSamples(floatSamples, WavUtils.SAMPLE_RATE)
        }
        val gate = MeowAcousticGate.evaluate(preAnalysis)
        if (!gate.passed) {
            _uiState.update { state ->
                state.copy(
                    conversation = state.conversation.copy(
                        filteredNoiseCount = state.conversation.filteredNoiseCount + 1,
                        lastFilteredReason = gate.reason,
                    ),
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                conversation = it.conversation.copy(isTranslatingClip = true),
                errorMessage = null,
            )
        }
        val id = UUID.randomUUID().toString()
        val outFile = File(clipsDir, "conv_$id.wav")
        withContext(Dispatchers.IO) {
            WavUtils.writeMono16BitPcmShorts(outFile, pcmShorts, WavUtils.SAMPLE_RATE)
        }
        processAudioFile(outFile, appendToConversation = true, precomputedAnalysis = preAnalysis)
    }

    fun startRecording() {
        clearMessages()
        stopConversationListening()
        player.stop()
        speechEngine.stop()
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
        speechEngine.stop()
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
        speechEngine.stop()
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

    private data class ProcessedTranslationResult(
        val cats: List<CatProfile>,
        val nextActiveCat: CatProfile,
        val activeClips: List<MeowClip>,
        val unassignedClips: List<MeowClip>,
        val countsByCat: Map<String, Int>,
        val modelMetrics: ModelMetrics,
        val voiceMetrics: CatVoiceMetrics,
        val latest: LatestTranslation,
    )

    private suspend fun processAudioFile(
        wavFile: File,
        appendToConversation: Boolean = false,
        precomputedAnalysis: AcousticAnalysis? = null,
    ) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val analysis = precomputedAnalysis ?: AudioAnalyzer.analyzeFile(wavFile)
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val cats = db.getAllCats()
                val allClipsBefore = db.getAllClips()
                val currentActiveCat = cats.firstOrNull { it.id == _uiState.value.activeCat.id } ?: cats.first()

                // Auto-detect which cat vocalized before inserting this clip
                var detectedCat: CatProfile? = null
                val catDetection: CatDetectionInfo = if (cats.size == 1) {
                    detectedCat = cats.first()
                    CatDetectionInfo.SingleCat(cats.first())
                } else {
                    when (val outcome = catVoiceIdentifier.detectCat(analysis.featureVector)) {
                        is CatDetectionOutcome.Detected -> {
                            val matched = cats.firstOrNull { it.id == outcome.prediction.catId }
                            if (matched != null) {
                                detectedCat = matched
                                val runnerUp = outcome.prediction.topCandidates
                                    .drop(1)
                                    .firstOrNull()
                                    ?.let { (runnerId, runnerConf) ->
                                        cats.firstOrNull { it.id == runnerId }?.let { runnerCat ->
                                            CatMatchSuggestion(runnerCat.id, runnerCat.name, runnerConf)
                                        }
                                    }
                                CatDetectionInfo.AutoDetected(
                                    cat = matched,
                                    confidence = outcome.prediction.confidence,
                                    runnerUp = runnerUp,
                                )
                            } else {
                                CatDetectionInfo.Uncertain(bestGuess = null)
                            }
                        }

                        is CatDetectionOutcome.Uncertain -> {
                            val bestGuess = outcome.bestGuess?.let { pred ->
                                cats.firstOrNull { it.id == pred.catId }?.let { matched ->
                                    CatMatchSuggestion(matched.id, matched.name, pred.confidence)
                                }
                            }
                            CatDetectionInfo.Uncertain(bestGuess = bestGuess)
                        }

                        CatDetectionOutcome.NotEnoughData -> {
                            CatDetectionInfo.NotEnoughData(
                                readyCatCount = catVoiceIdentifier.metrics.trainedCatCount,
                            )
                        }
                    }
                }

                val prediction = if (detectedCat != null) {
                    val catClips = allClipsBefore.filter { it.catId == detectedCat.id }
                    val catClassifier = PersonalClassifier()
                    trainClassifierFromClips(catClips, catClassifier)
                    catClassifier.predict(analysis.featureVector)
                        ?: BaselineEngine.predict(analysis, hour)
                } else {
                    BaselineEngine.predict(analysis, hour)
                }

                val phraseResult = generateHybridPhrase(
                    PhraseRequest(
                        intent = prediction.intent,
                        analysis = analysis,
                        personality = detectedCat?.personality ?: CatPersonality.DRAMATIC,
                        catName = detectedCat?.name ?: "Your cat",
                        hourOfDay = hour,
                        seed = System.currentTimeMillis().toInt(),
                    ),
                )
                val clip = MeowClip(
                    id = UUID.randomUUID().toString(),
                    catId = detectedCat?.id,
                    filePath = wavFile.absolutePath,
                    createdAtMs = System.currentTimeMillis(),
                    durationSec = analysis.durationSec,
                    predictedIntent = prediction.intent,
                    confirmedIntent = null,
                    confidence = prediction.confidence,
                    source = prediction.source,
                    translationText = phraseResult.text,
                    pitchLabel = analysis.pitchLabel,
                    contourLabel = analysis.contourLabel,
                    urgencyLabel = analysis.urgencyLabel,
                    featureVector = analysis.featureVector,
                )
                db.upsertClip(clip)

                val nextActiveCat = if (detectedCat != null) {
                    if (detectedCat.id != currentActiveCat.id) {
                        db.setActiveCatId(detectedCat.id)
                    }
                    detectedCat
                } else {
                    currentActiveCat
                }

                val allClipsAfter = db.getAllClips()
                val activeClips = allClipsAfter.filter { it.catId == nextActiveCat.id }
                val unassignedClips = allClipsAfter.filter { !it.isCatAssigned }
                val countsByCat = allClipsAfter.mapNotNull { it.catId }.groupingBy { it }.eachCount()
                val modelMetrics = trainClassifierFromClips(activeClips)
                val voiceMetrics = trainVoiceIdFromClips(allClipsAfter)

                ProcessedTranslationResult(
                    cats = cats,
                    nextActiveCat = nextActiveCat,
                    activeClips = activeClips,
                    unassignedClips = unassignedClips,
                    countsByCat = countsByCat,
                    modelMetrics = modelMetrics,
                    voiceMetrics = voiceMetrics,
                    latest = LatestTranslation(
                        clip = clip,
                        analysis = analysis,
                        topCandidates = prediction.topCandidates,
                        catDetection = catDetection,
                        usedLlm = phraseResult.usedLlm,
                        llmModelName = phraseResult.modelName,
                    ),
                )
            }
        }
        result.onSuccess { res ->
            _uiState.update { state ->
                val updatedConv = if (appendToConversation) {
                    val newTurn = ConversationTurn(
                        clip = res.latest.clip,
                        catDetection = res.latest.catDetection,
                        usedLlm = res.latest.usedLlm,
                        llmModelName = res.latest.llmModelName,
                    )
                    state.conversation.copy(
                        turns = state.conversation.turns + newTurn,
                        isTranslatingClip = false,
                    )
                } else {
                    state.conversation
                }
                state.copy(
                    cats = res.cats,
                    activeCat = res.nextActiveCat,
                    clips = res.activeClips,
                    unassignedClips = res.unassignedClips,
                    clipCountsByCat = res.countsByCat,
                    modelMetrics = res.modelMetrics,
                    voiceIdMetrics = res.voiceMetrics,
                    latestTranslation = if (appendToConversation) state.latestTranslation else res.latest,
                    conversation = updatedConv,
                    isProcessing = false,
                )
            }
            if (_uiState.value.autoSpeakEnabled) {
                val voiceCat = res.cats.firstOrNull { it.id == res.latest.clip.catId }
                    ?: res.nextActiveCat
                speechEngine.speak(
                    utteranceId = res.latest.clip.id,
                    text = res.latest.clip.translationText,
                    preset = voiceCat.voicePreset,
                    pitch = voiceCat.voicePitch,
                )
            }
        }.onFailure { err ->
            _uiState.update {
                it.copy(
                    isProcessing = false,
                    conversation = it.conversation.copy(isTranslatingClip = false),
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
            val cats = db.getAllCats()
            val targetCat = cats.firstOrNull { it.id == targetCatId } ?: return@launch
            val wasUnassigned = !clip.isCatAssigned

            if (clip.catId == targetCatId) {
                // If the user explicitly taps the auto-detected cat, confirm it as manually set
                val updatedLatest = _uiState.value.latestTranslation?.let { latest ->
                    if (latest.clip.id == clipId && latest.catDetection is CatDetectionInfo.AutoDetected) {
                        latest.copy(catDetection = CatDetectionInfo.ManuallySet(targetCat))
                    } else {
                        latest
                    }
                }
                _uiState.update { it.copy(latestTranslation = updatedLatest) }
                return@launch
            }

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

            val updatedPhraseResult = if (analysis != null) {
                generateHybridPhrase(
                    PhraseRequest(
                        intent = effectiveIntent,
                        analysis = analysis,
                        personality = targetCat.personality,
                        catName = targetCat.name,
                        hourOfDay = hour,
                        seed = clipId.hashCode(),
                    ),
                )
            } else {
                null
            }
            val updatedTranslation = updatedPhraseResult?.text ?: clip.translationText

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
            val unassignedClips = allClipsAfter.filter { !it.isCatAssigned }
            val countsByCat = allClipsAfter.mapNotNull { it.catId }.groupingBy { it }.eachCount()
            val metrics = trainClassifierFromClips(activeClips)
            val voiceMetrics = trainVoiceIdFromClips(allClipsAfter)

            val updatedLatest = _uiState.value.latestTranslation?.let { latest ->
                if (latest.clip.id == clipId) {
                    val movedClip = allClipsAfter.firstOrNull { it.id == clipId } ?: latest.clip
                    latest.copy(
                        clip = movedClip,
                        topCandidates = newPred?.topCandidates ?: latest.topCandidates,
                        catDetection = CatDetectionInfo.ManuallySet(targetCat),
                        usedLlm = updatedPhraseResult?.usedLlm ?: latest.usedLlm,
                        llmModelName = updatedPhraseResult?.modelName ?: latest.llmModelName,
                    )
                } else {
                    latest
                }
            }

            val updatedTurns = _uiState.value.conversation.turns.map { turn ->
                if (turn.clip.id == clipId) {
                    val movedClip = allClipsAfter.firstOrNull { it.id == clipId } ?: turn.clip
                    turn.copy(
                        clip = movedClip,
                        catDetection = CatDetectionInfo.ManuallySet(targetCat),
                        usedLlm = updatedPhraseResult?.usedLlm ?: turn.usedLlm,
                        llmModelName = updatedPhraseResult?.modelName ?: turn.llmModelName,
                    )
                } else {
                    turn
                }
            }

            val banner = if (wasUnassigned) {
                "Assigned meow to ${targetCat.name}"
            } else {
                "Updated cat to ${targetCat.name}"
            }

            _uiState.update {
                it.copy(
                    cats = cats,
                    activeCat = nextActiveCat,
                    clips = activeClips,
                    unassignedClips = unassignedClips,
                    clipCountsByCat = countsByCat,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    latestTranslation = updatedLatest,
                    conversation = it.conversation.copy(turns = updatedTurns),
                    statusBanner = banner,
                )
            }
        }
    }

    fun confirmClipIntent(clipId: String, confirmedIntent: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val allClipsBefore = db.getAllClips()
            val target = allClipsBefore.firstOrNull { it.id == clipId } ?: return@launch
            val cats = db.getAllCats()
            val targetCat = target.catId?.let { cid -> cats.firstOrNull { it.id == cid } }
            val activeCat = _uiState.value.activeCat
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

            val updatedPhraseResult = if (confirmedIntent != target.effectiveIntent) {
                val analysis = runCatching { AudioAnalyzer.analyzeFile(File(target.filePath)) }.getOrNull()
                if (analysis != null) {
                    generateHybridPhrase(
                        PhraseRequest(
                            intent = confirmedIntent,
                            analysis = analysis,
                            personality = targetCat?.personality ?: CatPersonality.DRAMATIC,
                            catName = targetCat?.name ?: "Your cat",
                            hourOfDay = hour,
                            seed = clipId.hashCode(),
                        ),
                    )
                } else {
                    null
                }
            } else {
                null
            }
            val updatedTranslation = updatedPhraseResult?.text ?: target.translationText

            db.updateConfirmedIntent(clipId, confirmedIntent, updatedTranslation)
            val allClipsAfter = db.getAllClips()
            val activeClips = allClipsAfter.filter { it.catId == activeCat.id }
            val unassignedClips = allClipsAfter.filter { !it.isCatAssigned }
            val metrics = trainClassifierFromClips(activeClips)
            val updatedLatest = _uiState.value.latestTranslation?.let { latest ->
                if (latest.clip.id == clipId) {
                    val newClip = allClipsAfter.firstOrNull { it.id == clipId } ?: latest.clip
                    latest.copy(
                        clip = newClip,
                        usedLlm = updatedPhraseResult?.usedLlm ?: latest.usedLlm,
                        llmModelName = updatedPhraseResult?.modelName ?: latest.llmModelName,
                    )
                } else {
                    latest
                }
            }
            val updatedTurns = _uiState.value.conversation.turns.map { turn ->
                if (turn.clip.id == clipId) {
                    val newClip = allClipsAfter.firstOrNull { it.id == clipId } ?: turn.clip
                    turn.copy(
                        clip = newClip,
                        usedLlm = updatedPhraseResult?.usedLlm ?: turn.usedLlm,
                        llmModelName = updatedPhraseResult?.modelName ?: turn.llmModelName,
                    )
                } else {
                    turn
                }
            }
            val banner = when {
                targetCat == null -> "Labeled as '$confirmedIntent' — pick which cat meowed to train their model"
                metrics.isActive && targetCat.id == activeCat.id ->
                    "Saved for ${targetCat.name} as '$confirmedIntent' — Model updated (${metrics.trainedClipCount} clips)"
                else ->
                    "Saved for ${targetCat.name} as '$confirmedIntent' — Label at least 2 intents to activate personal model"
            }
            _uiState.update {
                it.copy(
                    clips = activeClips,
                    unassignedClips = unassignedClips,
                    modelMetrics = metrics,
                    latestTranslation = updatedLatest,
                    conversation = it.conversation.copy(turns = updatedTurns),
                    statusBanner = banner,
                )
            }
        }
    }

    fun deleteClip(clipId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val activeCat = _uiState.value.activeCat
            val clip = db.getAllClips().firstOrNull { it.id == clipId }
            if (playingClipId.value == clipId) player.stop()
            if (speakingId.value == clipId) speechEngine.stop()
            db.deleteClip(clipId)
            clip?.let { File(it.filePath).delete() }
            val allClips = db.getAllClips()
            val refreshed = allClips.filter { it.catId == activeCat.id }
            val unassignedClips = allClips.filter { !it.isCatAssigned }
            val countsByCat = allClips.mapNotNull { it.catId }.groupingBy { it }.eachCount()
            val metrics = trainClassifierFromClips(refreshed)
            val voiceMetrics = trainVoiceIdFromClips(allClips)
            val updatedLatest = if (_uiState.value.latestTranslation?.clip?.id == clipId) {
                null
            } else {
                _uiState.value.latestTranslation
            }
            val updatedTurns = _uiState.value.conversation.turns.filterNot { it.clip.id == clipId }
            _uiState.update {
                it.copy(
                    clips = refreshed,
                    unassignedClips = unassignedClips,
                    clipCountsByCat = countsByCat,
                    modelMetrics = metrics,
                    voiceIdMetrics = voiceMetrics,
                    latestTranslation = updatedLatest,
                    conversation = it.conversation.copy(turns = updatedTurns),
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
        speechEngine.stop()
        player.togglePlay(clipId, filePath)
    }

    fun toggleSpeakTranslation(clipId: String, text: String, catId: String?) {
        player.stop()
        val state = _uiState.value
        val cat = catId?.let { id -> state.cats.firstOrNull { it.id == id } } ?: state.activeCat
        speechEngine.toggleSpeak(
            utteranceId = clipId,
            text = text,
            preset = cat.voicePreset,
            pitch = cat.voicePitch,
        )
    }

    fun previewActiveCatVoice() {
        player.stop()
        val cat = _uiState.value.activeCat
        speechEngine.toggleSpeak(
            utteranceId = VOICE_PREVIEW_UTTERANCE_ID,
            text = cat.voicePreset.sampleLine,
            preset = cat.voicePreset,
            pitch = cat.voicePitch,
        )
    }

    fun updateVoicePreset(preset: CatVoicePreset) {
        player.stop()
        val updated = _uiState.value.activeCat.copy(
            voicePreset = preset,
            voicePitch = preset.defaultPitch,
        )
        _uiState.update { state ->
            state.copy(
                activeCat = updated,
                cats = state.cats.map { if (it.id == updated.id) updated else it },
            )
        }
        speechEngine.speak(
            utteranceId = VOICE_PREVIEW_UTTERANCE_ID,
            text = preset.sampleLine,
            preset = preset,
            pitch = preset.defaultPitch,
        )
        viewModelScope.launch(Dispatchers.IO) {
            db.upsertCat(updated)
        }
    }

    fun updateVoicePitch(pitch: Float) {
        val clamped = CatVoicePreset.clampPitch(pitch)
        val updated = _uiState.value.activeCat.copy(voicePitch = clamped)
        _uiState.update { state ->
            state.copy(
                activeCat = updated,
                cats = state.cats.map { if (it.id == updated.id) updated else it },
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            db.upsertCat(updated)
        }
    }

    fun setAutoSpeakEnabled(enabled: Boolean) {
        if (!enabled) {
            speechEngine.stop()
        }
        _uiState.update { it.copy(autoSpeakEnabled = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            db.setAutoSpeakEnabled(enabled)
        }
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

    fun setLlmEnabled(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val current = _uiState.value.llmState
            val selectedSpec = LlmModelCatalog.byId(current.selectedModelId)
                ?: current.installedModelIds.firstOrNull()?.let { LlmModelCatalog.byId(it) }
            if (enabled && (selectedSpec == null || selectedSpec.id !in current.installedModelIds)) {
                _uiState.update {
                    it.copy(
                        llmState = it.llmState.copy(
                            enabled = false,
                            errorMessage = "Download a model below first to enable AI phrasing.",
                        ),
                    )
                }
                return@launch
            }

            db.setLlmEnabled(enabled)
            if (selectedSpec != null) {
                db.setSelectedLlmModelId(selectedSpec.id)
            }

            if (!enabled) {
                hybridPhrasingEngine.unload()
                val refreshed = buildLlmUiState(
                    statusMessage = "Using instant built-in phrasing",
                    errorMessage = null,
                )
                _uiState.update { it.copy(llmState = refreshed) }
            } else if (selectedSpec != null) {
                val refreshed = buildLlmUiState(statusMessage = null, errorMessage = null)
                _uiState.update { it.copy(llmState = refreshed) }
                warmUpModel(selectedSpec)
            }
        }
    }

    fun selectLlmModel(modelId: String) {
        val spec = LlmModelCatalog.byId(modelId) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            if (!LlmModelCatalog.isInstalled(getApplication(), spec)) return@launch
            db.setSelectedLlmModelId(spec.id)
            db.setLlmEnabled(true)
            val refreshed = buildLlmUiState(statusMessage = null, errorMessage = null)
            _uiState.update { it.copy(llmState = refreshed) }
            warmUpModel(spec)
        }
    }

    fun downloadLlmModel(modelId: String) {
        val spec = LlmModelCatalog.byId(modelId) ?: return
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    llmState = it.llmState.copy(
                        downloadProgress = ModelDownloadProgress(
                            modelId = spec.id,
                            bytesDownloaded = 0L,
                            totalBytes = spec.downloadSizeMb.toLong() * 1024L * 1024L,
                        ),
                        statusMessage = "Downloading ${spec.displayName}…",
                        errorMessage = null,
                    ),
                )
            }
            try {
                val result = LlmModelDownloader.downloadModel(
                    context = getApplication(),
                    spec = spec,
                    onProgress = { progress ->
                        _uiState.update { state ->
                            state.copy(llmState = state.llmState.copy(downloadProgress = progress))
                        }
                    },
                )
                result.onSuccess {
                    db.setSelectedLlmModelId(spec.id)
                    db.setLlmEnabled(true)
                    val refreshed = buildLlmUiState(
                        statusMessage = "Downloaded ${spec.displayName}",
                        errorMessage = null,
                    ).copy(downloadProgress = null)
                    _uiState.update { it.copy(llmState = refreshed) }
                    warmUpModel(spec)
                }.onFailure { err ->
                    val refreshed = buildLlmUiState(
                        statusMessage = null,
                        errorMessage = err.message ?: "Download failed",
                    ).copy(downloadProgress = null)
                    _uiState.update { it.copy(llmState = refreshed) }
                }
            } catch (_: CancellationException) {
                val refreshed = buildLlmUiState(
                    statusMessage = "Download cancelled",
                    errorMessage = null,
                ).copy(downloadProgress = null)
                _uiState.update { it.copy(llmState = refreshed) }
            }
        }
    }

    fun cancelLlmDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun deleteLlmModel(modelId: String) {
        val spec = LlmModelCatalog.byId(modelId) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            if (hybridPhrasingEngine.loadedSpecId == spec.id) {
                hybridPhrasingEngine.unload()
            }
            LlmModelDownloader.deleteModel(getApplication(), spec)
            val refreshed = buildLlmUiState(
                statusMessage = "Removed ${spec.displayName}",
                errorMessage = null,
            )
            _uiState.update { it.copy(llmState = refreshed) }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(statusBanner = null, errorMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        downloadJob?.cancel()
        hybridPhrasingEngine.close()
        recorder.release()
        liveDetector.release()
        player.stop()
        speechEngine.shutdown()
    }

    companion object {
        const val VOICE_PREVIEW_UTTERANCE_ID = "voice_preview"
    }
}

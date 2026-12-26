package dev.knoir.catspeak.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun CatSpeakApp(viewModel: CatSpeakViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsState()
    val isRecording by viewModel.isRecording.collectAsState()
    val amplitude by viewModel.amplitude.collectAsState()
    val elapsedMs by viewModel.elapsedMs.collectAsState()
    val isConversationListening by viewModel.isConversationListening.collectAsState()
    val isCapturingMeow by viewModel.isCapturingMeow.collectAsState()
    val isMicGated by viewModel.isMicGated.collectAsState()
    val conversationWaveform by viewModel.conversationWaveform.collectAsState()
    val playingClipId by viewModel.playingClipId.collectAsState()
    val speakingId by viewModel.speakingId.collectAsState()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Mic, contentDescription = "Translate") },
                    label = { Text("Translate") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.LibraryMusic, contentDescription = "Library") },
                    label = { Text("Library (${uiState.clips.size})") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Pets, contentDescription = "Cats") },
                    label = { Text(if (uiState.cats.size > 1) "Cats (${uiState.cats.size})" else "Profile") },
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (selectedTab) {
                0 -> TranslateScreen(
                    uiState = uiState,
                    isRecording = isRecording,
                    amplitude = amplitude,
                    elapsedMs = elapsedMs,
                    isConversationListening = isConversationListening,
                    isCapturingMeow = isCapturingMeow,
                    isMicGated = isMicGated,
                    conversationWaveform = conversationWaveform,
                    playingClipId = playingClipId,
                    speakingId = speakingId,
                    onSelectTranslateMode = viewModel::setTranslateMode,
                    onStartConversation = viewModel::startConversationListening,
                    onStopConversation = viewModel::stopConversationListening,
                    onCycleSensitivity = viewModel::cycleConversationSensitivity,
                    onClearConversation = viewModel::clearConversationFeed,
                    onTestConversationDemo = viewModel::testConversationDemoPreset,
                    onToggleAutoSpeak = { viewModel.setAutoSpeakEnabled(!uiState.autoSpeakEnabled) },
                    onAddCat = { name, personality, assignClipId ->
                        viewModel.addCat(name, personality, assignClipId)
                    },
                    onStartRecording = viewModel::startRecording,
                    onStopRecording = viewModel::stopRecordingAndTranslate,
                    onImportAudio = viewModel::importAudioUri,
                    onTestDemo = viewModel::testDemoPreset,
                    onConfirmIntent = viewModel::confirmClipIntent,
                    onReassignClipCat = { clipId, catId ->
                        viewModel.reassignClipToCat(clipId, catId, switchToTargetCat = true)
                    },
                    onDeleteClip = viewModel::deleteClip,
                    onTogglePlay = viewModel::togglePlay,
                    onToggleSpeak = viewModel::toggleSpeakTranslation,
                )
                1 -> LibraryScreen(
                    uiState = uiState,
                    playingClipId = playingClipId,
                    speakingId = speakingId,
                    onSelectCat = viewModel::selectCat,
                    onAddCat = { name, personality -> viewModel.addCat(name, personality) },
                    onTogglePlay = viewModel::togglePlay,
                    onToggleSpeak = viewModel::toggleSpeakTranslation,
                    onRelabelClip = viewModel::confirmClipIntent,
                    onReassignClipCat = { clipId, catId ->
                        viewModel.reassignClipToCat(clipId, catId, switchToTargetCat = false)
                    },
                    onDeleteClip = viewModel::deleteClip,
                    onRetrain = viewModel::retrainModel,
                )
                2 -> ProfileScreen(
                    uiState = uiState,
                    isPreviewingVoice = speakingId == CatSpeakViewModel.VOICE_PREVIEW_UTTERANCE_ID,
                    onSelectCat = viewModel::selectCat,
                    onAddCat = { name, personality -> viewModel.addCat(name, personality) },
                    onDeleteCat = viewModel::deleteCat,
                    onUpdateCatName = viewModel::updateCatName,
                    onUpdatePersonality = viewModel::updatePersonality,
                    onUpdateVoicePreset = viewModel::updateVoicePreset,
                    onUpdateVoicePitch = viewModel::updateVoicePitch,
                    onPreviewVoice = viewModel::previewActiveCatVoice,
                    onToggleAutoSpeak = viewModel::setAutoSpeakEnabled,
                    onAddCustomIntent = viewModel::addCustomIntent,
                    onRemoveCustomIntent = viewModel::removeCustomIntent,
                    onToggleLlm = viewModel::setLlmEnabled,
                    onSelectLlmModel = viewModel::selectLlmModel,
                    onDownloadLlmModel = viewModel::downloadLlmModel,
                    onCancelLlmDownload = viewModel::cancelLlmDownload,
                    onDeleteLlmModel = viewModel::deleteLlmModel,
                )
            }
        }
    }
}

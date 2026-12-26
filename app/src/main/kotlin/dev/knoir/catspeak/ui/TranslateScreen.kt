package dev.knoir.catspeak.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.knoir.catspeak.audio.DemoMeowGenerator

@Composable
fun TranslateScreen(
    uiState: CatSpeakUiState,
    isConversationListening: Boolean,
    isCapturingMeow: Boolean,
    isMicGated: Boolean,
    conversationWaveform: List<Float>,
    playingClipId: String?,
    speakingId: String?,
    onStartConversation: () -> Unit,
    onStopConversation: () -> Unit,
    onCycleSensitivity: () -> Unit,
    onClearConversation: () -> Unit,
    onTestConversationDemo: (DemoMeowGenerator.DemoPreset) -> Unit,
    onToggleAutoSpeak: () -> Unit,
    onImportAudio: (android.net.Uri) -> Unit,
    onConfirmIntent: (String, String) -> Unit,
    onReassignClipCat: (String, String) -> Unit,
    onDeleteClip: (String) -> Unit,
    onTogglePlay: (String, String) -> Unit,
    onToggleSpeak: (String, String, String?) -> Unit,
) {
    val context = LocalContext.current
    val isMultiCat = uiState.cats.size >= 2

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            onStartConversation()
        }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onImportAudio(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "CatSpeak",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = when {
                        !isMultiCat -> "Listening for ${uiState.activeCat.name} • ${uiState.activeCat.personality.displayName}"
                        uiState.voiceIdMetrics.isActive -> "Auto-detecting across ${uiState.cats.size} cats"
                        else -> "Auto-detect warming up • ${uiState.cats.size} cats"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val badgeActive = if (isMultiCat) uiState.voiceIdMetrics.isActive else uiState.modelMetrics.isActive
            Surface(
                color = if (badgeActive) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                shape = RoundedCornerShape(20.dp),
            ) {
                Text(
                    text = when {
                        isMultiCat && uiState.voiceIdMetrics.isActive -> "Auto-ID On"
                        isMultiCat -> "Auto-ID Learning"
                        uiState.modelMetrics.isActive -> "Personal (${uiState.modelMetrics.trainedClipCount})"
                        else -> "Day-1 Offline"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (badgeActive) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Banners
        uiState.errorMessage?.let { err ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = err,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        uiState.statusBanner?.let { msg ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        ConversationModeSection(
            uiState = uiState,
            isListening = isConversationListening,
            isCapturingMeow = isCapturingMeow,
            isMicGated = isMicGated,
            waveformBars = conversationWaveform,
            playingClipId = playingClipId,
            speakingId = speakingId,
            onStartListening = {
                val hasPerm = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (hasPerm) {
                    onStartConversation()
                } else {
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onStopListening = onStopConversation,
            onCycleSensitivity = onCycleSensitivity,
            onClearFeed = onClearConversation,
            onToggleAutoSpeak = onToggleAutoSpeak,
            onImportAudio = { audioPickerLauncher.launch(arrayOf("audio/*")) },
            onTestDemo = onTestConversationDemo,
            onConfirmIntent = onConfirmIntent,
            onReassignClipCat = onReassignClipCat,
            onDeleteClip = onDeleteClip,
            onTogglePlay = onTogglePlay,
            onToggleSpeak = onToggleSpeak,
        )
    }
}

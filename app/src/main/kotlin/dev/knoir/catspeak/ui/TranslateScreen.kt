package dev.knoir.catspeak.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.knoir.catspeak.audio.DemoMeowGenerator
import dev.knoir.catspeak.data.CatProfile
import dev.knoir.catspeak.ml.CatPersonality

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranslateScreen(
    uiState: CatSpeakUiState,
    isRecording: Boolean,
    amplitude: Float,
    elapsedMs: Long,
    isConversationListening: Boolean,
    isCapturingMeow: Boolean,
    isMicGated: Boolean,
    conversationWaveform: List<Float>,
    playingClipId: String?,
    speakingId: String?,
    onSelectTranslateMode: (TranslateMode) -> Unit,
    onStartConversation: () -> Unit,
    onStopConversation: () -> Unit,
    onCycleSensitivity: () -> Unit,
    onClearConversation: () -> Unit,
    onTestConversationDemo: (DemoMeowGenerator.DemoPreset) -> Unit,
    onToggleAutoSpeak: () -> Unit,
    onAddCat: (String, CatPersonality, String?) -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onImportAudio: (android.net.Uri) -> Unit,
    onTestDemo: (DemoMeowGenerator.DemoPreset) -> Unit,
    onConfirmIntent: (String, String) -> Unit,
    onReassignClipCat: (String, String) -> Unit,
    onDeleteClip: (String) -> Unit,
    onTogglePlay: (String, String) -> Unit,
    onToggleSpeak: (String, String, String?) -> Unit,
) {
    val context = LocalContext.current
    var showDemoOptions by remember { mutableStateOf(false) }
    var addCatForClipId by remember { mutableStateOf<String?>(null) }
    var showAddCatDialog by remember { mutableStateOf(false) }

    val isMultiCat = uiState.cats.size >= 2

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            if (uiState.conversation.mode == TranslateMode.CONVERSATION) {
                onStartConversation()
            } else {
                onStartRecording()
            }
        }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onImportAudio(uri)
    }

    val pulseScale by animateFloatAsState(
        targetValue = if (isRecording) 1f + (amplitude * 0.35f) else 1f,
        label = "micPulse",
    )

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

        Spacer(modifier = Modifier.height(14.dp))

        // Single Meow | Conversation Mode Switch
        TranslateModeToggle(
            selectedMode = uiState.conversation.mode,
            onSelectMode = onSelectTranslateMode,
        )

        Spacer(modifier = Modifier.height(16.dp))

        if (uiState.conversation.mode == TranslateMode.CONVERSATION) {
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
                onTestDemo = onTestConversationDemo,
                onConfirmIntent = onConfirmIntent,
                onReassignClipCat = onReassignClipCat,
                onDeleteClip = onDeleteClip,
                onTogglePlay = onTogglePlay,
                onToggleSpeak = onToggleSpeak,
            )
        } else {
        // Main Record Button with live amplitude ring
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(168.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(152.dp)
                    .scale(pulseScale)
                    .clip(CircleShape)
                    .background(
                        if (isRecording) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                        } else {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        },
                    ),
            )
            Button(
                onClick = {
                    if (isRecording) {
                        onStopRecording()
                    } else {
                        val hasPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasPerm) {
                            onStartRecording()
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                },
                enabled = !uiState.isProcessing,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRecording) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                ),
                modifier = Modifier.size(120.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = if (isRecording) "Stop recording" else "Record meow",
                        modifier = Modifier.size(36.dp),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isRecording) "Stop" else "Meow",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (isRecording) {
            Text(
                text = if (isMultiCat) {
                    "Recording meow… ${"%.1f".format(elapsedMs / 1000f)}s (tap Stop when done)"
                } else {
                    "Recording ${uiState.activeCat.name}… ${"%.1f".format(elapsedMs / 1000f)}s (tap Stop when done)"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Medium,
            )
        } else if (uiState.isProcessing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isMultiCat) "Identifying cat & analyzing meow…" else "Analyzing vocalization on-device…",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            Text(
                text = if (isMultiCat) {
                    "Tap to record any cat, or import a saved audio clip"
                } else {
                    "Tap to record ${uiState.activeCat.name}, or import a saved audio clip"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Import & Demo Testing Row
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(
                onClick = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                enabled = !isRecording && !uiState.isProcessing,
            ) {
                Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Import Audio")
            }
            OutlinedButton(
                onClick = { showDemoOptions = !showDemoOptions },
                enabled = !isRecording && !uiState.isProcessing,
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (showDemoOptions) "Hide Demos" else "Test Demo")
            }
        }

        AnimatedVisibility(visible = showDemoOptions) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                ),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Synthetic Demo Meows (for emulator testing)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        DemoMeowGenerator.DemoPreset.entries.forEach { preset ->
                            AssistChip(
                                onClick = { onTestDemo(preset) },
                                label = { Text(preset.label) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.GraphicEq,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

        // Banners
        uiState.errorMessage?.let { err ->
            Spacer(modifier = Modifier.height(12.dp))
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
        }

        uiState.statusBanner?.let { msg ->
            Spacer(modifier = Modifier.height(12.dp))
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
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Translation Result Card
        val latest = uiState.latestTranslation
        if (latest != null) {
            TranslationResultCard(
                latest = latest,
                cats = uiState.cats,
                intents = uiState.intents,
                isPlaying = playingClipId == latest.clip.id,
                isSpeaking = speakingId == latest.clip.id,
                onTogglePlay = { onTogglePlay(latest.clip.id, latest.clip.filePath) },
                onToggleSpeak = {
                    onToggleSpeak(latest.clip.id, latest.clip.translationText, latest.clip.catId)
                },
                onConfirmIntent = { intent -> onConfirmIntent(latest.clip.id, intent) },
                onReassignCat = { targetCatId -> onReassignClipCat(latest.clip.id, targetCatId) },
                onAddCatForClip = {
                    addCatForClipId = latest.clip.id
                    showAddCatDialog = true
                },
            )
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        Icons.Default.Pets,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (isMultiCat) {
                            "Ready to auto-detect & translate"
                        } else {
                            "Ready to translate ${uiState.activeCat.name}"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isMultiCat) {
                            "Record any cat—CatSpeak auto-detects who meowed (or lets you pick) and translates their dialect offline."
                        } else {
                            "Every clip you confirm or correct teaches CatSpeak ${uiState.activeCat.name}'s personal dialect—100% offline."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        }
    }

    if (showAddCatDialog) {
        AddCatDialog(
            onDismiss = {
                showAddCatDialog = false
                addCatForClipId = null
            },
            onConfirm = { name, personality ->
                onAddCat(name, personality, addCatForClipId)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranslationResultCard(
    latest: LatestTranslation,
    cats: List<CatProfile>,
    intents: List<String>,
    isPlaying: Boolean,
    isSpeaking: Boolean,
    onTogglePlay: () -> Unit,
    onToggleSpeak: () -> Unit,
    onConfirmIntent: (String) -> Unit,
    onReassignCat: (String) -> Unit,
    onAddCatForClip: () -> Unit,
) {
    val clip = latest.clip
    val pct = (clip.confidence * 100).toInt()
    val assignedCat = cats.firstOrNull { it.id == clip.catId }

    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            // Cat Detection & Human Adjustment / Assignment Section
            CatDetectionSection(
                detection = latest.catDetection,
                cats = cats,
                selectedCatId = clip.catId,
                onSelectCat = onReassignCat,
                onAddCatClick = onAddCatForClip,
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(
                            text = "${clip.effectiveIntent} • $pct%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (latest.usedLlm) {
                            "${clip.source.displayLabel} • AI"
                        } else {
                            clip.source.displayLabel
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleSpeak) {
                        Icon(
                            imageVector = if (isSpeaking) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isSpeaking) "Stop speaking" else "Speak translation",
                            tint = if (isSpeaking) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    IconButton(onClick = onTogglePlay) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Stop meow playback" else "Play original meow",
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "“${clip.translationText}”",
                style = MaterialTheme.typography.titleLarge,
                fontStyle = FontStyle.Italic,
                fontWeight = FontWeight.Medium,
            )

            Spacer(modifier = Modifier.height(12.dp))

            LinearProgressIndicator(
                progress = { clip.confidence.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Acoustic breakdown pills
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AcousticTag(label = clip.pitchLabel)
                AcousticTag(label = clip.contourLabel)
                AcousticTag(label = clip.urgencyLabel)
                AcousticTag(label = "${"%.2f".format(clip.durationSec)}s")
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 1-Tap Feedback
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        clip.isLabeled -> "Labeled as ${clip.confirmedIntent} ✓"
                        assignedCat != null -> "Was this right? Teach ${assignedCat.name}'s model:"
                        else -> "Was this right? Label this meow:"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (clip.isLabeled) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                if (!clip.isLabeled) {
                    FilledTonalButton(onClick = { onConfirmIntent(clip.predictedIntent) }) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Spot on")
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (assignedCat != null) {
                    "Or pick what ${assignedCat.name} actually wanted:"
                } else {
                    "Or pick what they actually wanted:"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                intents.forEach { intent ->
                    FilterChip(
                        selected = clip.confirmedIntent == intent,
                        onClick = { onConfirmIntent(intent) },
                        label = { Text(intent) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatDetectionSection(
    detection: CatDetectionInfo,
    cats: List<CatProfile>,
    selectedCatId: String?,
    onSelectCat: (String) -> Unit,
    onAddCatClick: () -> Unit,
) {
    val containerColor = when (detection) {
        is CatDetectionInfo.AutoDetected -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
        is CatDetectionInfo.NotEnoughData, is CatDetectionInfo.Uncertain ->
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f)
        is CatDetectionInfo.ManuallySet, is CatDetectionInfo.SingleCat ->
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    }
    val contentColor = when (detection) {
        is CatDetectionInfo.AutoDetected -> MaterialTheme.colorScheme.onSecondaryContainer
        is CatDetectionInfo.NotEnoughData, is CatDetectionInfo.Uncertain ->
            MaterialTheme.colorScheme.onTertiaryContainer
        is CatDetectionInfo.ManuallySet, is CatDetectionInfo.SingleCat ->
            MaterialTheme.colorScheme.onSurfaceVariant
    }

    val title = when (detection) {
        is CatDetectionInfo.AutoDetected ->
            "Auto-detected: ${detection.cat.name} (${(detection.confidence * 100).toInt()}%)"
        is CatDetectionInfo.NotEnoughData ->
            "Who meowed?"
        is CatDetectionInfo.Uncertain ->
            "Couldn't tell which cat meowed"
        is CatDetectionInfo.ManuallySet ->
            "Cat: ${detection.cat.name}"
        is CatDetectionInfo.SingleCat ->
            detection.cat.name
    }

    val subtitle = when (detection) {
        is CatDetectionInfo.AutoDetected ->
            "Tap another cat below if this wasn't ${detection.cat.name}"
        is CatDetectionInfo.NotEnoughData ->
            "Not enough data to auto-detect yet (need ${detection.minClipsPerCat}+ clips for ${detection.requiredCatCount}+ cats). Set the cat:"
        is CatDetectionInfo.Uncertain ->
            detection.bestGuess?.let { guess ->
                "Closest match: ${guess.catName} (${(guess.confidence * 100).toInt()}%). Pick who it was:"
            } ?: "Pick which cat meowed:"
        is CatDetectionInfo.ManuallySet ->
            "Set manually • tap another cat to adjust"
        is CatDetectionInfo.SingleCat ->
            null
    }

    // Order cats with best guess first when uncertain
    val orderedCats = remember(cats, detection) {
        val guessId = (detection as? CatDetectionInfo.Uncertain)?.bestGuess?.catId
        if (guessId != null) {
            cats.sortedByDescending { it.id == guessId }
        } else {
            cats
        }
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (detection is CatDetectionInfo.AutoDetected) {
                            Icons.Default.AutoAwesome
                        } else {
                            Icons.Default.Pets
                        },
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                        )
                        if (subtitle != null) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
                if (detection is CatDetectionInfo.SingleCat) {
                    AssistChip(
                        onClick = onAddCatClick,
                        label = { Text("Add cat") },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = "Add cat",
                                modifier = Modifier.size(14.dp),
                            )
                        },
                    )
                }
            }

            if (detection !is CatDetectionInfo.SingleCat) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    orderedCats.forEach { cat ->
                        val isSelected = cat.id == selectedCatId
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectCat(cat.id) },
                            label = { Text(cat.name) },
                            leadingIcon = if (isSelected) {
                                {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                        )
                    }
                    AssistChip(
                        onClick = onAddCatClick,
                        label = { Text("New cat") },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = "Add cat",
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AcousticTag(label: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

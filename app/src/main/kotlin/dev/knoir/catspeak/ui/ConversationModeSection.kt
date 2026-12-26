package dev.knoir.catspeak.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.knoir.catspeak.audio.DemoMeowGenerator
import dev.knoir.catspeak.data.CatProfile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConversationModeSection(
    uiState: CatSpeakUiState,
    isListening: Boolean,
    isCapturingMeow: Boolean,
    isMicGated: Boolean,
    waveformBars: List<Float>,
    playingClipId: String?,
    speakingId: String?,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onCycleSensitivity: () -> Unit,
    onClearFeed: () -> Unit,
    onToggleAutoSpeak: () -> Unit,
    onImportAudio: () -> Unit,
    onTestDemo: (DemoMeowGenerator.DemoPreset) -> Unit,
    onConfirmIntent: (String, String) -> Unit,
    onReassignClipCat: (String, String) -> Unit,
    onDeleteClip: (String) -> Unit,
    onTogglePlay: (String, String) -> Unit,
    onToggleSpeak: (String, String, String?) -> Unit,
) {
    val view = LocalView.current
    DisposableEffect(view, isListening) {
        if (isListening) {
            view.keepScreenOn = true
        }
        onDispose {
            view.keepScreenOn = false
        }
    }

    var showDemoOptions by remember { mutableStateOf(false) }
    var expandedFixClipId by remember { mutableStateOf<String?>(null) }

    val conv = uiState.conversation
    val isMultiCat = uiState.cats.size >= 2

    val liveLevel = waveformBars.lastOrNull()?.coerceIn(0f, 1f) ?: 0f
    val pulseTarget = when {
        !isListening -> 1f
        isCapturingMeow -> 1.08f + (liveLevel * 0.28f)
        isMicGated -> 1.02f
        else -> 1f + (liveLevel * 0.30f)
    }
    val pulseScale by animateFloatAsState(
        targetValue = pulseTarget,
        label = "listenPulse",
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Hero Circular Listen Button with animated amplitude halo ring
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(160.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(144.dp)
                    .scale(pulseScale)
                    .clip(CircleShape)
                    .background(
                        when {
                            isCapturingMeow -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                            isMicGated && isListening -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.24f)
                            isListening -> MaterialTheme.colorScheme.error.copy(alpha = 0.18f)
                            else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        },
                    ),
            )
            Button(
                onClick = {
                    if (isListening) onStopListening() else onStartListening()
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = when {
                        isCapturingMeow -> MaterialTheme.colorScheme.primary
                        isMicGated && isListening -> MaterialTheme.colorScheme.secondary
                        isListening -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.primary
                    },
                ),
                modifier = Modifier.size(116.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = if (isListening) Icons.Default.Pause else Icons.Default.Mic,
                        contentDescription = if (isListening) "Pause listening" else "Start listening",
                        modifier = Modifier.size(34.dp),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isListening) "Pause" else "Listen",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        // Centered Live Status Caption
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (conv.isTranslatingClip) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isMultiCat) {
                            "Identifying cat & translating meow…"
                        } else {
                            "Translating ${uiState.activeCat.name} on-device…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
            } else {
                val statusTitle = when {
                    !isListening && conv.turns.isEmpty() -> if (isMultiCat) {
                        "Tap Listen to auto-capture any cat"
                    } else {
                        "Tap Listen to auto-capture ${uiState.activeCat.name}"
                    }
                    !isListening -> "Listening paused — tap Listen to resume"
                    isCapturingMeow -> "Meow detected — clipping…"
                    isMicGated -> "Speaking · Mic paused"
                    else -> "Listening for meows…"
                }
                val statusColor = when {
                    isCapturingMeow -> MaterialTheme.colorScheme.primary
                    isMicGated && isListening -> MaterialTheme.colorScheme.secondary
                    isListening -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    text = statusTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isListening) FontWeight.Medium else FontWeight.Normal,
                    color = statusColor,
                    textAlign = TextAlign.Center,
                )
            }
        }

        // Compact Live Waveform & Controls Dock
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (isMicGated && isListening) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                },
            ),
            border = BorderStroke(
                width = 1.dp,
                color = when {
                    isCapturingMeow -> MaterialTheme.colorScheme.primary
                    isMicGated && isListening -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
            ),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                // Live Waveform Strip
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        waveformBars.forEach { level ->
                            val barHeight = (4f + level.coerceIn(0f, 1f) * 20f).dp
                            val barColor = when {
                                !isListening -> MaterialTheme.colorScheme.outlineVariant
                                isCapturingMeow -> MaterialTheme.colorScheme.primary
                                isMicGated -> MaterialTheme.colorScheme.secondary
                                level > 0.25f -> MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            }
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(barHeight)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(barColor),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Compact controls row: Sensitivity, Auto-speak, Import, Demo, Clear
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    AssistChip(
                        onClick = onCycleSensitivity,
                        label = { Text("Room: ${conv.sensitivity.displayName}") },
                    )
                    FilterChip(
                        selected = uiState.autoSpeakEnabled,
                        onClick = onToggleAutoSpeak,
                        label = { Text(if (uiState.autoSpeakEnabled) "Auto-speak" else "Muted") },
                        leadingIcon = {
                            Icon(
                                imageVector = if (uiState.autoSpeakEnabled) {
                                    Icons.AutoMirrored.Filled.VolumeUp
                                } else {
                                    Icons.AutoMirrored.Filled.VolumeOff
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    AssistChip(
                        onClick = onImportAudio,
                        enabled = !conv.isTranslatingClip,
                        label = { Text("Import") },
                        leadingIcon = {
                            Icon(
                                Icons.Default.FileUpload,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    AssistChip(
                        onClick = { showDemoOptions = !showDemoOptions },
                        label = { Text(if (showDemoOptions) "Hide Demo" else "Demo") },
                        leadingIcon = {
                            Icon(
                                Icons.Default.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    if (conv.turns.isNotEmpty()) {
                        TextButton(onClick = onClearFeed) {
                            Text("Clear view")
                        }
                    }
                }

                if (conv.filteredNoiseCount > 0) {
                    Text(
                        text = "Filtered ${conv.filteredNoiseCount} non-cat sound(s)" +
                            (conv.lastFilteredReason?.let { " • last: $it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                AnimatedVisibility(visible = showDemoOptions) {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        Text(
                            text = "Simulate live meow (auto-saves to Library):",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            DemoMeowGenerator.DemoPreset.entries.forEach { preset ->
                                AssistChip(
                                    onClick = { onTestDemo(preset) },
                                    label = { Text(preset.label) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.GraphicEq,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Conversation Feed (newest at top)
        if (conv.turns.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Default.Pets,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = when {
                            isListening -> "Waiting for your cat to speak…"
                            isMultiCat -> "Ready to auto-detect & translate"
                            else -> "Ready to translate ${uiState.activeCat.name}"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isMultiCat) {
                            "Set your phone nearby and tap Listen. Every meow is auto-clipped, matched to the right cat, translated, and saved offline."
                        } else {
                            "Set your phone nearby and tap Listen. Every meow is auto-clipped, translated, and saved to teach ${uiState.activeCat.name}'s personal dialect—100% offline."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            val reversedTurns = conv.turns.asReversed()
            reversedTurns.forEachIndexed { index, turn ->
                ConversationTurnCard(
                    turn = turn,
                    isLatest = index == 0,
                    cats = uiState.cats,
                    intents = uiState.intents,
                    isMultiCat = isMultiCat,
                    isPlaying = playingClipId == turn.clip.id,
                    isSpeaking = speakingId == turn.clip.id,
                    isFixExpanded = expandedFixClipId == turn.clip.id,
                    onToggleFix = {
                        expandedFixClipId = if (expandedFixClipId == turn.clip.id) null else turn.clip.id
                    },
                    onConfirmIntent = { intent ->
                        onConfirmIntent(turn.clip.id, intent)
                        expandedFixClipId = null
                    },
                    onReassignCat = { catId ->
                        onReassignClipCat(turn.clip.id, catId)
                    },
                    onDelete = { onDeleteClip(turn.clip.id) },
                    onTogglePlay = { onTogglePlay(turn.clip.id, turn.clip.filePath) },
                    onToggleSpeak = {
                        onToggleSpeak(turn.clip.id, turn.clip.translationText, turn.clip.catId)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConversationTurnCard(
    turn: ConversationTurn,
    isLatest: Boolean,
    cats: List<CatProfile>,
    intents: List<String>,
    isMultiCat: Boolean,
    isPlaying: Boolean,
    isSpeaking: Boolean,
    isFixExpanded: Boolean,
    onToggleFix: () -> Unit,
    onConfirmIntent: (String) -> Unit,
    onReassignCat: (String) -> Unit,
    onDelete: () -> Unit,
    onTogglePlay: () -> Unit,
    onToggleSpeak: () -> Unit,
) {
    val clip = turn.clip
    val catIndex = cats.indexOfFirst { it.id == clip.catId }.coerceAtLeast(0)
    val matchedCat = cats.firstOrNull { it.id == clip.catId }
    val useSecondaryAccent = isMultiCat && (catIndex % 2 == 1)
    val accentColor = if (useSecondaryAccent) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.primary
    }
    val chipBg = if (useSecondaryAccent) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val chipFg = if (useSecondaryAccent) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val timeText = remember(clip.createdAtMs) {
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(clip.createdAtMs))
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isLatest) 2.dp else 0.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                clip.isLabeled -> accentColor.copy(alpha = 0.65f)
                isLatest -> accentColor.copy(alpha = 0.35f)
                else -> MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header: Cat Name + Time + Intent Chip + Play/Speak actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    if (turn.catDetection is CatDetectionInfo.AutoDetected) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Auto-detected",
                            tint = accentColor,
                            modifier = Modifier.size(14.dp),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(accentColor),
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = matchedCat?.name ?: "Unassigned cat",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = " · $timeText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleSpeak, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = if (isSpeaking) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isSpeaking) "Stop speaking" else "Speak translation",
                            tint = if (isSpeaking) accentColor else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onTogglePlay, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Stop playback" else "Play original meow",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Intent badge + model source
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = chipBg,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    val pct = (clip.confidence * 100).toInt()
                    Text(
                        text = if (clip.isLabeled) {
                            "${clip.effectiveIntent} ✓"
                        } else {
                            "${clip.effectiveIntent} • $pct%"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = chipFg,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (turn.usedLlm) {
                        "${clip.source.displayLabel} • AI"
                    } else {
                        clip.source.displayLabel
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Expressive italic quoted translation
            Text(
                text = "“${clip.translationText}”",
                style = if (isLatest) {
                    MaterialTheme.typography.titleLarge
                } else {
                    MaterialTheme.typography.titleMedium
                },
                fontStyle = FontStyle.Italic,
                fontWeight = FontWeight.Medium,
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Confidence progress bar
            LinearProgressIndicator(
                progress = { clip.confidence.coerceIn(0f, 1f) },
                color = accentColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Acoustic breakdown pills
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AcousticTag(label = clip.pitchLabel)
                AcousticTag(label = clip.contourLabel)
                AcousticTag(label = clip.urgencyLabel)
                AcousticTag(label = "${"%.2f".format(clip.durationSec)}s")
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            )

            // Footer: Auto-saved status + Confirm / Fix / Delete
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (clip.isLabeled) {
                        Text(
                            text = "Trained · Saved",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    } else {
                        FilledTonalButton(
                            onClick = { onConfirmIntent(clip.effectiveIntent) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Spot on", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    OutlinedButton(
                        onClick = onToggleFix,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text(
                            text = if (isFixExpanded) "Close" else if (clip.isLabeled) "Relabel" else "Fix",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete clip",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Expandable inline intent & cat relabeling
            AnimatedVisibility(visible = isFixExpanded) {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Text(
                        text = "Pick correct intent (updates Library & model):",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        intents.forEach { intent ->
                            FilterChip(
                                selected = intent == clip.effectiveIntent,
                                onClick = { onConfirmIntent(intent) },
                                label = { Text(intent) },
                            )
                        }
                    }

                    if (isMultiCat) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Which cat meowed?",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            cats.forEach { cat ->
                                FilterChip(
                                    selected = cat.id == clip.catId,
                                    onClick = { onReassignCat(cat.id) },
                                    label = { Text(cat.name) },
                                )
                            }
                        }
                    }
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

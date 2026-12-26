package dev.knoir.catspeak.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Pause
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.knoir.catspeak.audio.DemoMeowGenerator
import dev.knoir.catspeak.data.CatProfile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TranslateModeToggle(
    selectedMode: TranslateMode,
    onSelectMode: (TranslateMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(24.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ModePill(
                label = "Single Meow",
                selected = selectedMode == TranslateMode.SINGLE,
                onClick = { onSelectMode(TranslateMode.SINGLE) },
                modifier = Modifier.weight(1f),
            )
            ModePill(
                label = "Conversation",
                selected = selectedMode == TranslateMode.CONVERSATION,
                onClick = { onSelectMode(TranslateMode.CONVERSATION) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 12.dp),
        )
    }
}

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

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Live Listening Dock
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (isMicGated && isListening) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        val dotColor = when {
                            !isListening -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            isCapturingMeow || conv.isTranslatingClip -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.secondary
                        }
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            val title = when {
                                !isListening -> "Conversation mode paused"
                                conv.isTranslatingClip -> "Translating meow…"
                                isCapturingMeow -> "Meow detected — clipping…"
                                isMicGated -> "Speaking · Mic paused"
                                else -> "Listening for meows…"
                            }
                            val subtitle = when {
                                !isListening -> "Auto-clips & saves meows to Library"
                                conv.isTranslatingClip -> "Running pitch, intent & phrasing"
                                isCapturingMeow -> "Capturing vocalization + 500ms hang"
                                isMicGated -> "Half-duplex guard prevents echo"
                                else -> "300ms pre-roll · Screen stays awake"
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    if (isListening) {
                        FilledTonalButton(
                            onClick = onStopListening,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        ) {
                            Icon(Icons.Default.Pause, contentDescription = "Pause", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Pause")
                        }
                    } else {
                        Button(onClick = onStartListening) {
                            Icon(Icons.Default.Hearing, contentDescription = "Start listening", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Listen")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Live Waveform Strip
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        waveformBars.forEach { level ->
                            val barHeight = (4f + level.coerceIn(0f, 1f) * 22f).dp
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

                // Compact controls row: Sensitivity, Auto-speak, Demo, Clear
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

        // Translating indicator
        if (conv.isTranslatingClip) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth(),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Translating detected meow…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Conversation Feed (newest first or chronological — chronological with newest at top for single-scroll TranslateScreen)
        if (conv.turns.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Default.Hearing,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (isListening) "Waiting for your cat to speak…" else "Hands-Free Cat Conversation",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Set your phone nearby and tap Listen. Every detected meow is clipped, translated, spoken aloud, and auto-saved to your Library.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            // Show newest turns at top so they are immediately visible under the live dock
            conv.turns.asReversed().forEach { turn ->
                ConversationTurnCard(
                    turn = turn,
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
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (clip.isLabeled) accentColor.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Header: Cat Name + Time + Intent Chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(accentColor),
                    )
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

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    color = chipBg,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    val pct = (clip.confidence * 100).toInt()
                    Text(
                        text = if (clip.isLabeled) {
                            "${clip.effectiveIntent} ✓"
                        } else {
                            "${clip.effectiveIntent} · $pct%"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = chipFg,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Translated phrase
            Text(
                text = "“${clip.translationText}”",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Acoustic metadata + Play/Speak actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val metaText = buildString {
                    if (turn.usedLlm) append("LLM · ")
                    append("${"%.1f".format(clip.durationSec)}s · ${clip.pitchLabel} · ${clip.contourLabel}")
                }
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onTogglePlay, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Stop playback" else "Play clip",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onToggleSpeak, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = if (isSpeaking) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isSpeaking) "Stop speaking" else "Speak translation",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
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
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                horizontal = 12.dp,
                                vertical = 4.dp,
                            ),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Spot on", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    OutlinedButton(
                        onClick = onToggleFix,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 10.dp,
                            vertical = 4.dp,
                        ),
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

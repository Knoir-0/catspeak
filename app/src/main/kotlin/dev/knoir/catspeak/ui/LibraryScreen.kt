package dev.knoir.catspeak.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ModelTraining
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.knoir.catspeak.data.MeowClip
import dev.knoir.catspeak.ml.CatPersonality
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    uiState: CatSpeakUiState,
    playingClipId: String?,
    onSelectCat: (String) -> Unit,
    onAddCat: (String, CatPersonality) -> Unit,
    onTogglePlay: (String, String) -> Unit,
    onRelabelClip: (String, String) -> Unit,
    onReassignClipCat: (String, String) -> Unit,
    onDeleteClip: (String) -> Unit,
    onRetrain: () -> Unit,
) {
    var selectedFilter by remember { mutableStateOf("All") }
    var viewingUnassigned by remember { mutableStateOf(false) }
    var editingClip by remember { mutableStateOf<MeowClip?>(null) }
    var showAddCatDialog by remember { mutableStateOf(false) }

    // Fall back to active cat if all unassigned clips were assigned/deleted
    val showingUnassigned = viewingUnassigned && uiState.unassignedClips.isNotEmpty()
    val sourceClips = if (showingUnassigned) uiState.unassignedClips else uiState.clips

    val filteredClips = remember(sourceClips, selectedFilter) {
        when (selectedFilter) {
            "All" -> sourceClips
            "Unlabeled" -> sourceClips.filter { !it.isLabeled }
            else -> sourceClips.filter { it.effectiveIntent == selectedFilter }
        }
    }

    val filterOptions = listOf("All", "Unlabeled") + uiState.intents

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = "Meow Library & Training",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(8.dp))

        CatSwitcherBar(
            cats = uiState.cats,
            activeCatId = if (showingUnassigned) "" else uiState.activeCat.id,
            clipCountsByCat = uiState.clipCountsByCat,
            onSelectCat = { catId ->
                viewingUnassigned = false
                onSelectCat(catId)
            },
            onAddCatClick = { showAddCatDialog = true },
        )

        if (uiState.unassignedClips.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            FilterChip(
                selected = showingUnassigned,
                onClick = { viewingUnassigned = !showingUnassigned },
                label = { Text("Unassigned (${uiState.unassignedClips.size}) — tap to assign cat") },
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Model Status Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
            ),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (uiState.modelMetrics.isActive) {
                                "${uiState.activeCat.name}'s Model Active"
                            } else {
                                "${uiState.activeCat.name}'s Model Warming Up"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        val accuracyText = uiState.modelMetrics.loocvAccuracy?.let {
                            " • ${(it * 100).toInt()}% cross-val accuracy"
                        } ?: ""
                        Text(
                            text = "${uiState.modelMetrics.trainedClipCount} labeled clips across ${uiState.modelMetrics.trainedIntentCount} intents$accuracyText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = onRetrain) {
                        Icon(Icons.Default.ModelTraining, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retrain")
                    }
                }
                if (!uiState.modelMetrics.isActive) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Tip: Confirm or label clips across at least 2 different intents for ${uiState.activeCat.name} to activate personalized predictions.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                if (uiState.cats.size >= 2) {
                    Spacer(modifier = Modifier.height(4.dp))
                    val voiceText = if (uiState.voiceIdMetrics.isActive) {
                        val acc = uiState.voiceIdMetrics.loocvAccuracy?.let { " (${(it * 100).toInt()}% acc)" } ?: ""
                        "Auto Cat-ID active across ${uiState.voiceIdMetrics.trainedCatCount} cats$acc"
                    } else {
                        "Auto Cat-ID activates once at least 2 cats have 2+ clips each."
                    }
                    Text(
                        text = voiceText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Filter Chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(filterOptions) { filter ->
                val count = when (filter) {
                    "All" -> sourceClips.size
                    "Unlabeled" -> sourceClips.count { !it.isLabeled }
                    else -> sourceClips.count { it.effectiveIntent == filter }
                }
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { selectedFilter = filter },
                    label = { Text("$filter ($count)") },
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (filteredClips.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "No clips for ${uiState.activeCat.name} yet",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Record, import, or run a demo meow on the Translate tab.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(filteredClips, key = { it.id }) { clip ->
                    ClipLibraryCard(
                        clip = clip,
                        isPlaying = playingClipId == clip.id,
                        onTogglePlay = { onTogglePlay(clip.id, clip.filePath) },
                        onEdit = { editingClip = clip },
                        onDelete = { onDeleteClip(clip.id) },
                    )
                }
            }
        }
    }

    editingClip?.let { clip ->
        val otherCats = uiState.cats.filter { it.id != clip.catId }
        AlertDialog(
            onDismissRequest = { editingClip = null },
            title = { Text("Edit meow clip") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Intent label:",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        uiState.intents.forEach { intent ->
                            FilterChip(
                                selected = clip.confirmedIntent == intent,
                                onClick = {
                                    onRelabelClip(clip.id, intent)
                                    editingClip = null
                                },
                                label = { Text(intent) },
                            )
                        }
                    }

                    if (otherCats.isNotEmpty()) {
                        Text(
                            text = if (clip.isCatAssigned) "Move clip to another cat:" else "Assign clip to a cat:",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            otherCats.forEach { other ->
                                AssistChip(
                                    onClick = {
                                        onReassignClipCat(clip.id, other.id)
                                        editingClip = null
                                    },
                                    label = { Text(other.name) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.SwapHoriz,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { editingClip = null }) { Text("Close") }
            },
        )
    }

    if (showAddCatDialog) {
        AddCatDialog(
            onDismiss = { showAddCatDialog = false },
            onConfirm = { name, personality -> onAddCat(name, personality) },
        )
    }
}

@Composable
private fun ClipLibraryCard(
    clip: MeowClip,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val timeStr = remember(clip.createdAtMs) {
        SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(clip.createdAtMs))
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onTogglePlay) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Stop" else "Play",
                        )
                    }
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = if (clip.isLabeled) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(
                                    text = if (clip.isLabeled) {
                                        "${clip.confirmedIntent} ✓"
                                    } else {
                                        "${clip.predictedIntent} (unlabeled)"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "${"%.1f".format(clip.durationSec)}s",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "$timeStr • ${clip.pitchLabel} • ${clip.contourLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit clip")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete clip")
                    }
                }
            }
            Text(
                text = "“${clip.translationText}”",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp),
            )
        }
    }
}

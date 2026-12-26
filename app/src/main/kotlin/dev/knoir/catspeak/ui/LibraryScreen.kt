package dev.knoir.catspeak.ui

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.ModelTraining
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.knoir.catspeak.data.CatProfile
import dev.knoir.catspeak.data.MeowClip
import dev.knoir.catspeak.ml.CatPersonality
import dev.knoir.catspeak.ml.CatVoiceMetrics
import dev.knoir.catspeak.ml.ModelMetrics
import dev.knoir.catspeak.ml.PredictionSource
import dev.knoir.catspeak.ui.theme.CatSpeakTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val LibraryCardShape = RoundedCornerShape(20.dp)
private val LibraryInnerTileShape = RoundedCornerShape(14.dp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    uiState: CatSpeakUiState,
    playingClipId: String?,
    speakingId: String?,
    onSelectCat: (String) -> Unit,
    onAddCat: (String, CatPersonality) -> Unit,
    onTogglePlay: (String, String) -> Unit,
    onToggleSpeak: (String, String, String?) -> Unit,
    onRelabelClip: (String, String) -> Unit,
    onReassignClipCat: (String, String) -> Unit,
    onDeleteClip: (String) -> Unit,
    onRetrain: () -> Unit,
) {
    var selectedFilter by remember { mutableStateOf("All") }
    var viewingUnassigned by remember { mutableStateOf(false) }
    var editingClip by remember { mutableStateOf<MeowClip?>(null) }
    var clipPendingDelete by remember { mutableStateOf<MeowClip?>(null) }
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

    val filterOptions = remember(uiState.intents) {
        listOf("All", "Unlabeled") + uiState.intents
    }

    val cardColors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface,
    )
    val cardBorder = BorderStroke(
        width = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Screen Header
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Meow Library",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Review recordings, confirm labels & train personal models",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Cat Switcher & Unassigned Alert
        item(key = "cat_switcher") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    UnassignedBanner(
                        count = uiState.unassignedClips.size,
                        selected = showingUnassigned,
                        onClick = { viewingUnassigned = !viewingUnassigned },
                    )
                }
            }
        }

        // Model Status Hero Card
        item(key = "model_status") {
            ModelStatusHeroCard(
                activeCat = uiState.activeCat,
                totalCatCount = uiState.cats.size,
                clipCount = uiState.clips.size,
                modelMetrics = uiState.modelMetrics,
                voiceIdMetrics = uiState.voiceIdMetrics,
                onRetrain = onRetrain,
            )
        }

        // Clips Section Header & Filter Bar
        item(key = "clips_header_and_filters") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (showingUnassigned) {
                            "Unassigned Clips"
                        } else {
                            "${uiState.activeCat.name}'s Clips"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = "${filteredClips.size} shown",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(filterOptions, key = { it }) { filter ->
                        val count = when (filter) {
                            "All" -> sourceClips.size
                            "Unlabeled" -> sourceClips.count { !it.isLabeled }
                            else -> sourceClips.count { it.effectiveIntent == filter }
                        }
                        FilterPill(
                            label = filter,
                            count = count,
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                        )
                    }
                }
            }
        }

        // Clips List or Empty State
        if (filteredClips.isEmpty()) {
            item(key = "empty_state") {
                EmptyLibraryCard(
                    catName = uiState.activeCat.name,
                    showingUnassigned = showingUnassigned,
                    selectedFilter = selectedFilter,
                    hasAnySourceClips = sourceClips.isNotEmpty(),
                    cardColors = cardColors,
                    cardBorder = cardBorder,
                    onResetFilter = { selectedFilter = "All" },
                )
            }
        } else {
            items(filteredClips, key = { it.id }) { clip ->
                ClipLibraryCard(
                    clip = clip,
                    isPlaying = playingClipId == clip.id,
                    isSpeaking = speakingId == clip.id,
                    cardColors = cardColors,
                    cardBorder = cardBorder,
                    onTogglePlay = { onTogglePlay(clip.id, clip.filePath) },
                    onToggleSpeak = { onToggleSpeak(clip.id, clip.translationText, clip.catId) },
                    onEdit = { editingClip = clip },
                    onDelete = { clipPendingDelete = clip },
                )
            }
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    editingClip?.let { clip ->
        val otherCats = uiState.cats.filter { it.id != clip.catId }
        AlertDialog(
            onDismissRequest = { editingClip = null },
            title = { Text("Edit Meow Clip") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        shape = LibraryInnerTileShape,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "“${clip.translationText}”",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(10.dp),
                        )
                    }

                    Text(
                        text = "Confirm intent label",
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
                            text = if (clip.isCatAssigned) "Move to another cat" else "Assign to a cat",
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

    clipPendingDelete?.let { clip ->
        AlertDialog(
            onDismissRequest = { clipPendingDelete = null },
            title = { Text("Delete meow clip?") },
            text = {
                Text(
                    "This will permanently remove this ${clip.effectiveIntent} recording and retrain ${uiState.activeCat.name}'s model if needed.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteClip(clip.id)
                        clipPendingDelete = null
                    },
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { clipPendingDelete = null }) { Text("Cancel") }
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
private fun UnassignedBanner(
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = LibraryInnerTileShape,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = if (selected) 0.7f else 0.35f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(LibraryInnerTileShape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    modifier = Modifier.size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.SwapHoriz,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "$count unassigned clip${if (count == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (selected) {
                            "Showing unassigned • tap a clip's edit icon to assign"
                        } else {
                            "Tap to review and assign to a cat"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)
                },
            ) {
                Text(
                    text = if (selected) "Viewing" else "Review",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ModelStatusHeroCard(
    activeCat: CatProfile,
    totalCatCount: Int,
    clipCount: Int,
    modelMetrics: ModelMetrics,
    voiceIdMetrics: CatVoiceMetrics,
    onRetrain: () -> Unit,
) {
    val isActive = modelMetrics.isActive
    val accentColor = if (isActive) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.primary
    }
    val containerColor = if (isActive) {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.34f)
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = LibraryCardShape,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = accentColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
                        modifier = Modifier.size(46.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isActive) Icons.Default.AutoAwesome else Icons.Default.ModelTraining,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${activeCat.name}'s Model",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (isActive) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)
                            },
                        ) {
                            Text(
                                text = if (isActive) "Personalized Active" else "Warming Up",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.onSecondary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                FilledTonalButton(
                    onClick = onRetrain,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.ModelTraining,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Retrain", maxLines = 1, softWrap = false)
                }
            }

            // Compact 3-stat strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModelMetricTile(
                    label = "Labeled",
                    value = "${modelMetrics.trainedClipCount}/$clipCount",
                    modifier = Modifier.weight(1f),
                )
                ModelMetricTile(
                    label = "Intents",
                    value = "${modelMetrics.trainedIntentCount}",
                    modifier = Modifier.weight(1f),
                )
                ModelMetricTile(
                    label = "Accuracy",
                    value = modelMetrics.loocvAccuracy?.let { "${(it * 100).toInt()}%" } ?: "—",
                    modifier = Modifier.weight(1f),
                )
            }

            if (!isActive) {
                Text(
                    text = "Confirm or label clips across at least 2 different intents for ${activeCat.name} to activate personalized predictions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (totalCatCount >= 2) {
                Surface(
                    shape = LibraryInnerTileShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.RecordVoiceOver,
                            contentDescription = null,
                            tint = if (voiceIdMetrics.isActive) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        val voiceText = if (voiceIdMetrics.isActive) {
                            val acc = voiceIdMetrics.loocvAccuracy?.let { " • ${(it * 100).toInt()}% acc" } ?: ""
                            "Auto Cat-ID active across ${voiceIdMetrics.trainedCatCount} cats$acc"
                        } else {
                            "Auto Cat-ID activates once 2+ cats have at least 2 clips each."
                        }
                        Text(
                            text = voiceText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = LibraryInnerTileShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun FilterPill(
    label: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            },
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                softWrap = false,
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                },
            ) {
                Text(
                    text = "$count",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
    }
}

@Composable
private fun EmptyLibraryCard(
    catName: String,
    showingUnassigned: Boolean,
    selectedFilter: String,
    hasAnySourceClips: Boolean,
    cardColors: CardColors,
    cardBorder: BorderStroke,
    onResetFilter: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = LibraryCardShape,
        colors = cardColors,
        border = cardBorder,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (hasAnySourceClips) Icons.Default.LibraryMusic else Icons.Default.Pets,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = when {
                    hasAnySourceClips -> "No \"$selectedFilter\" clips"
                    showingUnassigned -> "No unassigned clips"
                    else -> "No clips for $catName yet"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = if (hasAnySourceClips) {
                    "Try switching filters to view other recordings."
                } else {
                    "Record, import, or run a demo meow on the Translate tab to start building a library."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (hasAnySourceClips) {
                Spacer(modifier = Modifier.height(4.dp))
                FilledTonalButton(onClick = onResetFilter) {
                    Text("Show All Clips")
                }
            }
        }
    }
}

@Composable
private fun ClipLibraryCard(
    clip: MeowClip,
    isPlaying: Boolean,
    isSpeaking: Boolean,
    cardColors: CardColors,
    cardBorder: BorderStroke,
    onTogglePlay: () -> Unit,
    onToggleSpeak: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val timeStr = remember(clip.createdAtMs) {
        SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(clip.createdAtMs))
    }
    val isActiveAudio = isPlaying || isSpeaking

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = LibraryCardShape,
        colors = cardColors,
        border = if (isActiveAudio) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f))
        } else {
            cardBorder
        },
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top Row: Intent badge + timestamp + Edit/Delete actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            color = if (clip.isLabeled) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            },
                            shape = RoundedCornerShape(50),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            ) {
                                if (clip.isLabeled) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                Text(
                                    text = if (clip.isLabeled) {
                                        clip.confirmedIntent ?: clip.predictedIntent
                                    } else {
                                        "${clip.predictedIntent} • Unlabeled"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (clip.isLabeled) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Text(
                            text = "${(clip.confidence * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    Text(
                        text = timeStr,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Edit clip",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete clip",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }

            // Translation Quote Box
            Surface(
                shape = LibraryInnerTileShape,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "“${clip.translationText}”",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }

            // Bottom Row: Acoustic details + Play/Speak controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${"%.1f".format(clip.durationSec)}s • ${clip.pitchLabel} • ${clip.contourLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilledTonalButton(
                        onClick = onTogglePlay,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isPlaying) "Stop" else "Meow",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    FilledTonalIconButton(
                        onClick = onToggleSpeak,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = if (isSpeaking) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isSpeaking) "Stop speaking" else "Speak translation",
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun libraryPreviewUiState(): CatSpeakUiState {
    val whiskers = CatProfile(id = "whiskers", name = "Whiskers", personality = CatPersonality.DRAMATIC)
    val mochi = CatProfile(id = "mochi", name = "Mochi", personality = CatPersonality.GREMLIN)
    val now = 1798300000000L
    val sampleClips = listOf(
        MeowClip(
            id = "clip_1",
            catId = "whiskers",
            filePath = "/tmp/c1.wav",
            createdAtMs = now - 600_000L,
            durationSec = 1.4f,
            predictedIntent = "Hungry",
            confirmedIntent = "Hungry",
            confidence = 0.91f,
            source = PredictionSource.PERSONALIZED,
            translationText = "My bowl has been tragically empty for ten whole minutes. Rectify this at once.",
            pitchLabel = "High pitch",
            contourLabel = "Rising",
            urgencyLabel = "Urgent",
            featureVector = FloatArray(0),
        ),
        MeowClip(
            id = "clip_2",
            catId = "whiskers",
            filePath = "/tmp/c2.wav",
            createdAtMs = now - 3_600_000L,
            durationSec = 0.8f,
            predictedIntent = "Attention",
            confirmedIntent = null,
            confidence = 0.74f,
            source = PredictionSource.BASELINE,
            translationText = "You have two hands and neither of them is currently admiring my chin.",
            pitchLabel = "Mid pitch",
            contourLabel = "Trill",
            urgencyLabel = "Moderate",
            featureVector = FloatArray(0),
        ),
        MeowClip(
            id = "clip_3",
            catId = "whiskers",
            filePath = "/tmp/c3.wav",
            createdAtMs = now - 86_400_000L,
            durationSec = 1.9f,
            predictedIntent = "Door",
            confirmedIntent = "Door",
            confidence = 0.86f,
            source = PredictionSource.PERSONALIZED,
            translationText = "Open the sacred balcony portal immediately. I may or may not go outside.",
            pitchLabel = "Low pitch",
            contourLabel = "Falling",
            urgencyLabel = "Calm",
            featureVector = FloatArray(0),
        ),
    )
    val unassigned = listOf(
        MeowClip(
            id = "clip_u1",
            catId = null,
            filePath = "/tmp/u1.wav",
            createdAtMs = now - 120_000L,
            durationSec = 1.1f,
            predictedIntent = "Play",
            confirmedIntent = null,
            confidence = 0.68f,
            source = PredictionSource.BASELINE,
            translationText = "The feather wand is not going to wave itself.",
            pitchLabel = "High pitch",
            contourLabel = "Chirp",
            urgencyLabel = "Playful",
            featureVector = FloatArray(0),
        ),
    )
    return CatSpeakUiState(
        cats = listOf(whiskers, mochi),
        activeCat = whiskers,
        clips = sampleClips,
        unassignedClips = unassigned,
        clipCountsByCat = mapOf("whiskers" to 3, "mochi" to 5),
        modelMetrics = ModelMetrics(
            trainedClipCount = 2,
            trainedIntentCount = 2,
            loocvAccuracy = 0.88f,
            isActive = true,
        ),
        voiceIdMetrics = CatVoiceMetrics(
            trainedClipCount = 17,
            trainedCatCount = 2,
            loocvAccuracy = 0.92f,
            isActive = true,
        ),
    )
}

@Preview(
    name = "Library Dark",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
    heightDp = 960,
)
@Composable
private fun LibraryScreenDarkPreview() {
    CatSpeakTheme(darkTheme = true) {
        Surface(color = MaterialTheme.colorScheme.background) {
            LibraryScreen(
                uiState = libraryPreviewUiState(),
                playingClipId = "clip_1",
                speakingId = null,
                onSelectCat = {},
                onAddCat = { _, _ -> },
                onTogglePlay = { _, _ -> },
                onToggleSpeak = { _, _, _ -> },
                onRelabelClip = { _, _ -> },
                onReassignClipCat = { _, _ -> },
                onDeleteClip = {},
                onRetrain = {},
            )
        }
    }
}

@Preview(
    name = "Library Light",
    uiMode = Configuration.UI_MODE_NIGHT_NO,
    showBackground = true,
    heightDp = 960,
)
@Composable
private fun LibraryScreenLightPreview() {
    CatSpeakTheme(darkTheme = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            LibraryScreen(
                uiState = libraryPreviewUiState(),
                playingClipId = null,
                speakingId = "clip_2",
                onSelectCat = {},
                onAddCat = { _, _ -> },
                onTogglePlay = { _, _ -> },
                onToggleSpeak = { _, _, _ -> },
                onRelabelClip = { _, _ -> },
                onReassignClipCat = { _, _ -> },
                onDeleteClip = {},
                onRetrain = {},
            )
        }
    }
}

package com.example.music_f1forhelp_dev.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.music_f1forhelp_dev.AppState
import com.example.music_f1forhelp_dev.data.LocalFile
import com.example.music_f1forhelp_dev.data.Track
import com.example.music_f1forhelp_dev.data.formatDuration
import com.example.music_f1forhelp_dev.data.formatSize
import com.example.music_f1forhelp_dev.ui.components.StatusPill

private data class LocalLibraryEntry(
    val file: LocalFile,
    val track: Track?,
    val isExtra: Boolean,
)

@Composable
fun LocalScreen() {
    var search by remember { mutableStateOf("") }
    var extraOnly by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val folder = AppState.folder
    val localFilesMap = AppState.localFiles
    val tracksByPath = remember(AppState.tracks) {
        AppState.tracks.associateBy { it.filePath }
    }
    val extraPaths = remember(AppState.plan) {
        AppState.plan?.extra?.mapTo(HashSet()) { it.relPath } ?: emptySet()
    }
    val selectedExtra = AppState.selectedExtraPaths

    val entries = remember(localFilesMap, tracksByPath, extraPaths, search, extraOnly) {
        val q = search.trim().lowercase()
        localFilesMap.values
            .asSequence()
            .filter { it.relPath != "library.db" }
            .map { file ->
                LocalLibraryEntry(
                    file = file,
                    track = tracksByPath[file.relPath],
                    isExtra = file.relPath in extraPaths,
                )
            }
            .filter { entry ->
                if (extraOnly && !entry.isExtra) return@filter false
                if (q.isEmpty()) return@filter true
                val t = entry.track
                entry.file.relPath.lowercase().contains(q) ||
                    (t?.title?.lowercase()?.contains(q) == true) ||
                    (t?.artist?.lowercase()?.contains(q) == true) ||
                    (t?.album?.lowercase()?.contains(q) == true) ||
                    (t?.format?.lowercase()?.contains(q) == true)
            }
            .sortedBy { it.track?.display?.lowercase() ?: it.file.relPath.lowercase() }
            .toList()
    }

    val totalBytes = remember(localFilesMap) {
        localFilesMap.values.sumOf { it.sizeBytes }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete extra files?") },
            text = {
                Text("This permanently deletes ${selectedExtra.size} file(s) from your device folder that are not in the server catalog.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDelete = false
                        AppState.deleteSelectedExtras()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = folder?.displayPath ?: "No music folder chosen",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (folder == null) {
                            "Pick a folder in Settings to browse your local library."
                        } else {
                            "${localFilesMap.size} files · ${formatSize(totalBytes)} · ${extraPaths.size} extra"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { AppState.readFolder() },
                        enabled = !AppState.busy && folder != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("↻ Rescan Local Folder")
                    }
                }
            }
        }

        if (selectedExtra.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { confirmDelete = true },
                        enabled = !AppState.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Delete selected (${selectedExtra.size})")
                    }
                    OutlinedButton(
                        onClick = { AppState.clearExtraSelection() },
                        enabled = !AppState.busy,
                    ) {
                        Text("Clear")
                    }
                }
            }
        }

        if (localFilesMap.isNotEmpty()) {
            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search title, artist, album, format, or path…") },
                    singleLine = true,
                    trailingIcon = if (search.isNotEmpty()) {
                        {
                            TextButton(onClick = { search = "" }) {
                                Text("✕")
                            }
                        }
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = !extraOnly,
                        onClick = { extraOnly = false },
                        label = { Text("All (${entries.size})") },
                    )
                    if (extraPaths.isNotEmpty()) {
                        FilterChip(
                            selected = extraOnly,
                            onClick = { extraOnly = true },
                            label = { Text("Extra only (${extraPaths.size})") },
                        )
                    }
                }
            }

            items(entries, key = { it.file.relPath }) { entry ->
                val isSelected = entry.file.relPath in selectedExtra
                val track = entry.track
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = entry.isExtra && !AppState.busy) {
                            AppState.toggleExtraSelection(entry.file.relPath)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (entry.isExtra) {
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = {
                                if (!AppState.busy) AppState.toggleExtraSelection(entry.file.relPath)
                            },
                            enabled = !AppState.busy,
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = if (entry.isExtra) 6.dp else 4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = track?.title ?: entry.file.relPath.substringAfterLast('/'),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (entry.isExtra) {
                                StatusPill(
                                    text = "Extra",
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            } else if (!track?.format.isNullOrBlank()) {
                                StatusPill(
                                    text = track!!.format!!.uppercase(),
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Text(
                            text = if (track != null) {
                                buildString {
                                    append(track.artist)
                                    if (!track.album.isNullOrBlank()) append(" · ").append(track.album)
                                    val dur = formatDuration(track.durationSeconds)
                                    if (dur.isNotEmpty()) append(" · ").append(dur)
                                    append(" · ").append(formatSize(entry.file.sizeBytes))
                                }
                            } else {
                                "${entry.file.relPath} · ${formatSize(entry.file.sizeBytes)}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (track != null && track.folderPath.isNotEmpty()) {
                            Text(
                                text = track.folderPath,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

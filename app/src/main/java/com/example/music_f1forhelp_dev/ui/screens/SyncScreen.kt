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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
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
import com.example.music_f1forhelp_dev.data.Track
import com.example.music_f1forhelp_dev.data.TrackSyncStatus
import com.example.music_f1forhelp_dev.data.formatDuration
import com.example.music_f1forhelp_dev.data.formatSize
import com.example.music_f1forhelp_dev.ui.components.StatusPill
import com.example.music_f1forhelp_dev.ui.components.middleEllipsis

private enum class TrackFilter(val label: String) {
    ALL("All"),
    MISSING("Missing"),
    CHANGED("Changed"),
    UP_TO_DATE("Synced"),
}

@Composable
fun SyncScreen() {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(TrackFilter.ALL) }

    val plan = AppState.plan
    val allTracks = AppState.tracks
    val selectedIds = AppState.selectedTrackIds

    val filteredTracks = remember(allTracks, plan, search, filter) {
        val q = search.trim().lowercase()
        allTracks.filter { track ->
            val matchesFilter = when (filter) {
                TrackFilter.ALL -> true
                TrackFilter.MISSING -> plan?.statusOf(track) == TrackSyncStatus.MISSING
                TrackFilter.CHANGED -> plan?.statusOf(track) == TrackSyncStatus.CHANGED
                TrackFilter.UP_TO_DATE -> plan?.statusOf(track) == TrackSyncStatus.UP_TO_DATE
            }
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) true
            else {
                track.title.lowercase().contains(q) ||
                    track.artist.lowercase().contains(q) ||
                    (track.album?.lowercase()?.contains(q) == true) ||
                    track.filePath.lowercase().contains(q)
            }
        }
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = middleEllipsis(AppState.serverUrl, 34),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        AppState.catalogSource?.let { source ->
                            StatusPill(
                                text = source.label,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    when {
                        allTracks.isEmpty() -> {
                            Text(
                                text = "No catalog loaded yet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Tap Refresh to fetch the library from your server.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        plan == null -> {
                            Text(
                                text = "${allTracks.size} tracks on server",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Choose a music folder in Settings to compare and sync.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        else -> {
                            val needed = plan.toDownload.size
                            val toRemove = plan.extra.size
                            Text(
                                text = when {
                                    !plan.hasChanges -> "All ${plan.upToDate.size} tracks in sync"
                                    needed > 0 && toRemove > 0 -> "$needed to download (${formatSize(plan.bytesToDownload)}) · $toRemove to remove"
                                    needed > 0 -> "$needed to download (${formatSize(plan.bytesToDownload)})"
                                    else -> "$toRemove local file(s) to remove"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${plan.missing.size} missing · ${plan.changed.size} changed · ${plan.upToDate.size} synced · ${plan.extra.size} to remove",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { AppState.refreshAll() },
                            enabled = !AppState.busy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("↻ Refresh")
                        }
                        Button(
                            onClick = { AppState.syncMissingAndChanged() },
                            enabled = !AppState.busy && AppState.folder != null && (plan?.hasChanges == true),
                            modifier = Modifier.weight(1f),
                        ) {
                            val count = plan?.totalChanges ?: 0
                            Text(if (count > 0) "↓ Sync ($count)" else "↓ Sync")
                        }
                    }

                    if (plan != null && plan.toDownload.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = {
                                    if (selectedIds.isEmpty()) AppState.selectAllNeededTracks()
                                    else AppState.clearTrackSelection()
                                },
                                enabled = !AppState.busy,
                            ) {
                                Text(if (selectedIds.isEmpty()) "Select needed" else "Clear (${selectedIds.size})")
                            }
                        }
                    }
                }
            }
        }

        if (selectedIds.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { AppState.downloadSelectedTracks() },
                        enabled = !AppState.busy && AppState.folder != null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Download selected (${selectedIds.size})")
                    }
                    OutlinedButton(
                        onClick = { AppState.clearTrackSelection() },
                        enabled = !AppState.busy,
                    ) {
                        Text("Clear")
                    }
                }
            }
        }

        if (allTracks.isNotEmpty()) {
            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search title, artist, album, or path…") },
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

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(TrackFilter.entries) { entry ->
                        val countLabel = when (entry) {
                            TrackFilter.ALL -> "${entry.label} (${allTracks.size})"
                            TrackFilter.MISSING -> "${entry.label} (${plan?.missing?.size ?: 0})"
                            TrackFilter.CHANGED -> "${entry.label} (${plan?.changed?.size ?: 0})"
                            TrackFilter.UP_TO_DATE -> "${entry.label} (${plan?.upToDate?.size ?: 0})"
                        }
                        FilterChip(
                            selected = filter == entry,
                            onClick = { filter = entry },
                            label = { Text(countLabel) },
                        )
                    }
                }
            }

            items(filteredTracks, key = { it.id }) { track ->
                val status = plan?.statusOf(track)
                val isSelected = track.id in selectedIds
                TrackRow(
                    track = track,
                    status = status,
                    selected = isSelected,
                    enabled = !AppState.busy,
                    onToggleSelect = { AppState.toggleTrackSelection(track.id) },
                    onDownloadOne = { AppState.downloadSingleTrack(track) },
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

@Composable
private fun TrackRow(
    track: Track,
    status: TrackSyncStatus?,
    selected: Boolean,
    enabled: Boolean,
    onToggleSelect: () -> Unit,
    onDownloadOne: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onToggleSelect)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = selected,
            onCheckedChange = { if (enabled) onToggleSelect() },
            enabled = enabled,
        )

        Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                status?.let { TrackStatusBadge(it) }
            }
            Text(
                text = buildString {
                    append(track.artist)
                    if (!track.album.isNullOrBlank()) append(" · ").append(track.album)
                    val dur = formatDuration(track.durationSeconds)
                    if (dur.isNotEmpty()) append(" · ").append(dur)
                    if (track.sizeBytes > 0) append(" · ").append(formatSize(track.sizeBytes))
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (track.folderPath.isNotEmpty()) {
                Text(
                    text = track.folderPath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (status != TrackSyncStatus.UP_TO_DATE && AppState.folder != null) {
            TextButton(
                onClick = onDownloadOne,
                enabled = enabled,
            ) {
                Text("↓")
            }
        }
    }
}

@Composable
private fun TrackStatusBadge(status: TrackSyncStatus) {
    when (status) {
        TrackSyncStatus.MISSING -> StatusPill(
            text = "Missing",
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
        TrackSyncStatus.CHANGED -> StatusPill(
            text = "Changed",
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        TrackSyncStatus.UP_TO_DATE -> StatusPill(
            text = "✓",
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

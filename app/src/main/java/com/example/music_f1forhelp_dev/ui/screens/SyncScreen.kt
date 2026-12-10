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
import com.example.music_f1forhelp_dev.data.SyncedPlaylistRecord
import com.example.music_f1forhelp_dev.data.SyncedTrackRecord
import com.example.music_f1forhelp_dev.data.Track
import com.example.music_f1forhelp_dev.data.TrackMove
import com.example.music_f1forhelp_dev.data.TrackSyncStatus
import com.example.music_f1forhelp_dev.data.WantedPlaylist
import com.example.music_f1forhelp_dev.data.formatDuration
import com.example.music_f1forhelp_dev.data.formatSize
import com.example.music_f1forhelp_dev.ui.components.SectionHeader
import com.example.music_f1forhelp_dev.ui.components.StatusPill
import com.example.music_f1forhelp_dev.ui.components.middleEllipsis
import java.text.DateFormat
import java.util.Date

private enum class SyncFilter(val label: String) {
    ALL("All"),
    DOWNLOAD("Download"),
    MOVE("Move"),
    REMOVE("Remove"),
    SYNCED("Synced"),
    PLAYLISTS("Playlists"),
}

@Composable
fun SyncScreen() {
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(SyncFilter.ALL) }

    val plan = AppState.plan
    val syncTracks = remember(AppState.tracks) {
        AppState.tracks.filter { it.inSyncSet }
    }
    val moveFromBySongId = remember(plan) {
        plan?.toMove?.associate { it.track.songId to it.fromPath } ?: emptyMap()
    }
    val selectedIds = AppState.selectedSongIds

    val filteredTracks = remember(syncTracks, plan, search, filter) {
        if (filter == SyncFilter.REMOVE || filter == SyncFilter.PLAYLISTS) return@remember emptyList()
        val q = search.trim().lowercase()
        syncTracks.filter { track ->
            val matchesFilter = when (filter) {
                SyncFilter.ALL -> true
                SyncFilter.DOWNLOAD -> plan?.statusOf(track) == TrackSyncStatus.DOWNLOAD
                SyncFilter.MOVE -> plan?.statusOf(track) == TrackSyncStatus.MOVE
                SyncFilter.SYNCED -> plan?.statusOf(track) == TrackSyncStatus.UP_TO_DATE
                SyncFilter.REMOVE, SyncFilter.PLAYLISTS -> false
            }
            if (!matchesFilter) return@filter false
            matchesQuery(track, q)
        }
    }

    val filteredRemovals = remember(plan, search, filter) {
        if (filter != SyncFilter.REMOVE && filter != SyncFilter.ALL) return@remember emptyList()
        val removals = plan?.toRemoveTracks ?: emptyList()
        val q = search.trim().lowercase()
        if (q.isEmpty()) removals
        else removals.filter { it.path.lowercase().contains(q) || it.songId.contains(q) }
    }

    val filteredWantedPlaylists = remember(AppState.wantedPlaylists, search, filter) {
        if (filter != SyncFilter.PLAYLISTS) return@remember emptyList()
        val q = search.trim().lowercase()
        AppState.wantedPlaylists.filter {
            q.isEmpty() || it.name.lowercase().contains(q) || it.file.lowercase().contains(q)
        }
    }

    val filteredRemovedPlaylists = remember(plan, search, filter) {
        if (filter != SyncFilter.PLAYLISTS && filter != SyncFilter.REMOVE) return@remember emptyList()
        val list = plan?.playlistsToRemove ?: emptyList()
        val q = search.trim().lowercase()
        if (q.isEmpty()) list
        else list.filter { it.file.lowercase().contains(q) }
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = AppState.activeLibrary.name,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val subtitle = buildString {
                                if (AppState.activeLibrary.folderPath.isNotBlank()) {
                                    append(AppState.activeLibrary.folderPath).append(" · ")
                                }
                                append(middleEllipsis(AppState.serverUrl, 32))
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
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
                        AppState.tracks.isEmpty() -> {
                            Text(
                                text = "No catalog loaded yet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Tap Refresh to fetch library.db from your server.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        plan == null -> {
                            Text(
                                text = "${syncTracks.size} tracks in sync set",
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
                            val plChanges = plan.playlistsToWrite.size + plan.playlistsToRemove.size
                            Text(
                                text = if (!plan.hasChanges) {
                                    "All ${plan.upToDate.size} tracks & ${AppState.wantedPlaylists.size} playlists in sync"
                                } else {
                                    buildList {
                                        if (plan.toDownload.isNotEmpty()) {
                                            add("${plan.toDownload.size} download (${formatSize(plan.bytesToDownload)})")
                                        }
                                        if (plan.toMove.isNotEmpty()) add("${plan.toMove.size} move")
                                        if (plan.toRemoveTracks.isNotEmpty()) add("${plan.toRemoveTracks.size} remove")
                                        if (plChanges > 0) add("$plChanges playlist(s)")
                                    }.joinToString(" · ")
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${plan.toDownload.size} download · ${plan.toMove.size} move · ${plan.toRemoveTracks.size} remove · ${plan.upToDate.size} synced · ${AppState.wantedPlaylists.size} playlists",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (AppState.lastSyncMs > 0L) {
                                val formatted = remember(AppState.lastSyncMs) {
                                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                        .format(Date(AppState.lastSyncMs))
                                }
                                Text(
                                    text = "Last synced: $formatted",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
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
                            onClick = { AppState.syncAll() },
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
                                Text(
                                    if (selectedIds.isEmpty()) "Select downloads"
                                    else "Clear (${selectedIds.size})"
                                )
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

        if (plan != null && plan.hasChanges) {
            item {
                SectionHeader("Pending Sync Changes (${plan.totalChanges})")
            }

            items(plan.toDownload, key = { "pending_dl:${it.songId}" }) { track ->
                PendingChangeRow(
                    title = track.title,
                    detail = "[${track.songId}] ${track.artist} · ${track.path} · ${formatSize(track.sizeBytes)}",
                    badgeText = "Download",
                    isDestructive = false,
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            items(plan.toMove, key = { "pending_mv:${it.track.songId}" }) { move: TrackMove ->
                PendingChangeRow(
                    title = move.track.title,
                    detail = "[${move.track.songId}] ${middleEllipsis(move.fromPath, 24)} → ${middleEllipsis(move.track.path, 24)}",
                    badgeText = "Move",
                    isDestructive = false,
                    isTertiary = true,
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            items(plan.toRemoveTracks, key = { "pending_rm:${it.songId}" }) { rec ->
                PendingChangeRow(
                    title = rec.path.substringAfterLast('/'),
                    detail = "[${rec.songId}] ${rec.path} · ${formatSize(rec.sizeBytes)}",
                    badgeText = "Remove",
                    isDestructive = true,
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            items(plan.playlistsToWrite, key = { "pending_plw:${it.file}" }) { pl ->
                PendingChangeRow(
                    title = pl.name,
                    detail = "${pl.file} · ${pl.trackCount} track(s)",
                    badgeText = "Playlist",
                    isDestructive = false,
                    isTertiary = true,
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            items(plan.playlistsToRemove, key = { "pending_plr:${it.file}" }) { pl ->
                PendingChangeRow(
                    title = pl.file.substringAfterLast('/'),
                    detail = pl.file,
                    badgeText = "Remove Playlist",
                    isDestructive = true,
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }

        if (syncTracks.isNotEmpty() || (plan?.toRemoveTracks?.isNotEmpty() == true) || AppState.wantedPlaylists.isNotEmpty()) {
            item {
                Spacer(Modifier.height(6.dp))
                SectionHeader("Server Library — Sync Set (${syncTracks.size} tracks)")
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search title, artist, album, folder, or song ID…") },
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
                    items(SyncFilter.entries) { entry ->
                        val countLabel = when (entry) {
                            SyncFilter.ALL -> "${entry.label} (${syncTracks.size})"
                            SyncFilter.DOWNLOAD -> "${entry.label} (${plan?.toDownload?.size ?: 0})"
                            SyncFilter.MOVE -> "${entry.label} (${plan?.toMove?.size ?: 0})"
                            SyncFilter.REMOVE -> "${entry.label} (${plan?.toRemoveTracks?.size ?: 0})"
                            SyncFilter.SYNCED -> "${entry.label} (${plan?.upToDate?.size ?: 0})"
                            SyncFilter.PLAYLISTS -> "${entry.label} (${AppState.wantedPlaylists.size})"
                        }
                        FilterChip(
                            selected = filter == entry,
                            onClick = { filter = entry },
                            label = { Text(countLabel) },
                        )
                    }
                }
            }

            if (filteredRemovals.isNotEmpty()) {
                items(filteredRemovals, key = { "rm:${it.songId}" }) { rec ->
                    RemovalRow(rec)
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }

            if (filteredRemovedPlaylists.isNotEmpty()) {
                items(filteredRemovedPlaylists, key = { "rmpl:${it.file}" }) { pl ->
                    RemovedPlaylistRow(pl)
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }

            if (filteredWantedPlaylists.isNotEmpty()) {
                val dirtyFiles = plan?.playlistsToWrite?.mapTo(HashSet()) { it.file } ?: emptySet()
                items(filteredWantedPlaylists, key = { "pl:${it.file}" }) { pl ->
                    PlaylistRow(pl, needsWrite = pl.file in dirtyFiles)
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }

            items(filteredTracks, key = { it.songId }) { track ->
                val status = plan?.statusOf(track)
                val isSelected = track.songId in selectedIds
                TrackRow(
                    track = track,
                    status = status,
                    moveFromPath = moveFromBySongId[track.songId],
                    selected = isSelected,
                    enabled = !AppState.busy,
                    onToggleSelect = { AppState.toggleTrackSelection(track.songId) },
                    onDownloadOne = { AppState.downloadSingleTrack(track) },
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

private fun matchesQuery(track: Track, q: String): Boolean {
    if (q.isEmpty()) return true
    return track.title.lowercase().contains(q) ||
        track.artist.lowercase().contains(q) ||
        (track.album?.lowercase()?.contains(q) == true) ||
        track.path.lowercase().contains(q) ||
        track.songId.contains(q)
}

@Composable
private fun TrackRow(
    track: Track,
    status: TrackSyncStatus?,
    moveFromPath: String?,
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
                    append("[${track.songId}] ").append(track.artist)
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
            val subPath = if (moveFromPath != null) {
                "${middleEllipsis(moveFromPath, 24)} → ${middleEllipsis(track.path, 24)}"
            } else {
                track.folder
            }
            if (subPath.isNotEmpty()) {
                Text(
                    text = subPath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (status == TrackSyncStatus.DOWNLOAD && AppState.folder != null) {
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
private fun RemovalRow(rec: SyncedTrackRecord) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = rec.path.substringAfterLast('/'),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                StatusPill(
                    text = "Remove",
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(
                text = "[${rec.songId}] ${rec.path} · ${formatSize(rec.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlaylistRow(pl: WantedPlaylist, needsWrite: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = pl.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                StatusPill(
                    text = if (needsWrite) "Update" else "✓",
                    containerColor = if (needsWrite) MaterialTheme.colorScheme.tertiaryContainer
                                     else MaterialTheme.colorScheme.primaryContainer,
                    contentColor = if (needsWrite) MaterialTheme.colorScheme.onTertiaryContainer
                                   else MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Text(
                text = "${pl.file} · ${pl.trackCount} track(s)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RemovedPlaylistRow(pl: SyncedPlaylistRecord) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = pl.file.substringAfterLast('/'),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                StatusPill(
                    text = "Remove",
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(
                text = pl.file,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PendingChangeRow(
    title: String,
    detail: String,
    badgeText: String,
    isDestructive: Boolean,
    isTertiary: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val (bg, fg) = when {
                    isDestructive -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
                    isTertiary -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                    else -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                }
                StatusPill(text = badgeText, containerColor = bg, contentColor = fg)
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TrackStatusBadge(status: TrackSyncStatus) {
    when (status) {
        TrackSyncStatus.DOWNLOAD -> StatusPill(
            text = "Download",
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
        TrackSyncStatus.MOVE -> StatusPill(
            text = "Move",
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

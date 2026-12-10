package com.example.music_f1forhelp_dev.ui.screens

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
import com.example.music_f1forhelp_dev.data.formatDuration
import com.example.music_f1forhelp_dev.data.formatSize
import com.example.music_f1forhelp_dev.ui.components.StatusPill

private enum class LocalTabFilter {
    TRACKS,
    PLAYLISTS,
}

private data class LocalLibraryEntry(
    val record: SyncedTrackRecord,
    val track: Track?,
    val diskSize: Long,
)

@Composable
fun LocalScreen() {
    var search by remember { mutableStateOf("") }
    var tabFilter by remember { mutableStateOf(LocalTabFilter.TRACKS) }

    val folder = AppState.folder
    val localFilesMap = AppState.localFiles
    val recordedTracksMap = AppState.recordedTracks
    val recordedPlaylistsMap = AppState.recordedPlaylists

    val tracksBySongId = remember(AppState.tracks) {
        AppState.tracks.associateBy { it.songId }
    }
    val wantedPlaylistsByFile = remember(AppState.wantedPlaylists) {
        AppState.wantedPlaylists.associateBy { it.file }
    }

    val entries = remember(recordedTracksMap, localFilesMap, tracksBySongId, search) {
        val q = search.trim().lowercase()
        recordedTracksMap.values
            .asSequence()
            .mapNotNull { rec ->
                val diskFile = localFilesMap[rec.path] ?: return@mapNotNull null
                LocalLibraryEntry(
                    record = rec,
                    track = tracksBySongId[rec.songId],
                    diskSize = diskFile.sizeBytes,
                )
            }
            .filter { entry ->
                if (q.isEmpty()) return@filter true
                val t = entry.track
                entry.record.path.lowercase().contains(q) ||
                    entry.record.songId.contains(q) ||
                    (t?.title?.lowercase()?.contains(q) == true) ||
                    (t?.artist?.lowercase()?.contains(q) == true) ||
                    (t?.album?.lowercase()?.contains(q) == true) ||
                    (t?.genre?.lowercase()?.contains(q) == true) ||
                    (t?.format?.lowercase()?.contains(q) == true)
            }
            .sortedBy { it.track?.display?.lowercase() ?: it.record.path.lowercase() }
            .toList()
    }

    val playlistEntries = remember(recordedPlaylistsMap, localFilesMap, search) {
        val q = search.trim().lowercase()
        recordedPlaylistsMap.values
            .asSequence()
            .filter { it.file in localFilesMap }
            .filter { q.isEmpty() || it.file.lowercase().contains(q) }
            .sortedBy { it.file.lowercase() }
            .toList()
    }

    val totalBytes = remember(entries) {
        entries.sumOf { it.diskSize }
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
                        text = if (folder != null) {
                            "On Device · ${AppState.activeLibrary.name}"
                        } else {
                            "On Device · No folder chosen"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (AppState.activeLibrary.folderPath.isNotBlank()) {
                        Text(
                            text = AppState.activeLibrary.folderPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (folder == null) {
                            "Pick a folder in Settings to browse your synced music."
                        } else {
                            "${entries.size} synced track(s) · ${formatSize(totalBytes)} · ${playlistEntries.size} playlist(s)"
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

        if (recordedTracksMap.isNotEmpty() || recordedPlaylistsMap.isNotEmpty()) {
            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search title, artist, album, genre, or song ID…") },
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
                        selected = tabFilter == LocalTabFilter.TRACKS,
                        onClick = { tabFilter = LocalTabFilter.TRACKS },
                        label = { Text("Tracks (${entries.size})") },
                    )
                    FilterChip(
                        selected = tabFilter == LocalTabFilter.PLAYLISTS,
                        onClick = { tabFilter = LocalTabFilter.PLAYLISTS },
                        label = { Text("Playlists (${playlistEntries.size})") },
                    )
                }
            }

            if (tabFilter == LocalTabFilter.TRACKS) {
                items(entries, key = { it.record.songId }) { entry ->
                    val track = entry.track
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
                                    text = track?.title ?: entry.record.path.substringAfterLast('/'),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (!track?.format.isNullOrBlank()) {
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
                                        append("[${track.songId}] ").append(track.artist)
                                        if (!track.album.isNullOrBlank()) append(" · ").append(track.album)
                                        if (!track.genre.isNullOrBlank()) append(" · ").append(track.genre)
                                        val dur = formatDuration(track.durationSeconds)
                                        if (dur.isNotEmpty()) append(" · ").append(dur)
                                        append(" · ").append(formatSize(entry.diskSize))
                                    }
                                } else {
                                    "[${entry.record.songId}] ${entry.record.path} · ${formatSize(entry.diskSize)}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val folderLabel = track?.folder ?: entry.record.path.substringBeforeLast('/', "")
                            if (folderLabel.isNotEmpty()) {
                                Text(
                                    text = folderLabel,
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
            } else {
                items(playlistEntries, key = { it.file }) { rec: SyncedPlaylistRecord ->
                    val wanted = wantedPlaylistsByFile[rec.file]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = wanted?.name ?: rec.file.substringAfterLast('/').removeSuffix(".m3u8"),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (wanted != null) {
                                    "${rec.file} · ${wanted.trackCount} track(s)"
                                } else {
                                    rec.file
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}

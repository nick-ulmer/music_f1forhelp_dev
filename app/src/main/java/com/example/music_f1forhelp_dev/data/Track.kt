package com.example.music_f1forhelp_dev.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale

enum class CatalogSource(val label: String) {
    SQLITE_DB("library.db"),
    JSON_API("/tracks"),
}

enum class TrackSyncStatus {
    DOWNLOAD,
    MOVE,
    UP_TO_DATE,
}

/**
 * One track row from `v_tracks` in `library.db` or `GET /tracks?status=active`.
 */
data class Track(
    val songId: String,
    val path: String,
    val folder: String,
    val filename: String,
    val status: String,
    val folderSync: Boolean,
    val title: String,
    val artist: String,
    val album: String?,
    val genre: String?,
    val year: Int?,
    val durationSeconds: Int?,
    val format: String?,
    val sizeBytes: Long,
    val sha256: String?,
) {
    val display: String get() = "$artist - $title"
    val inSyncSet: Boolean get() = status == "active" && folderSync

    companion object {
        fun listFromJson(body: String): List<Track> {
            val array = JSONArray(body)
            val tracks = ArrayList<Track>(array.length())
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                fromJson(row)?.let(tracks::add)
            }
            return tracks
        }

        private fun fromJson(row: JSONObject): Track? {
            val songId = row.optStringOrNull("song_id") ?: return null
            val rawPath = row.optStringOrNull("path") ?: return null
            val path = rawPath.trim().trimStart('/').replace('\\', '/')
            if (path.isBlank()) return null

            val folder = row.optStringOrNull("folder")?.trim('/') ?: path.substringBeforeLast('/', "")
            val filename = row.optStringOrNull("filename") ?: path.substringAfterLast('/')
            val status = row.optStringOrNull("status") ?: "active"
            val folderSync = when {
                row.has("folder_sync") && !row.isNull("folder_sync") -> row.optInt("folder_sync", 1) != 0
                else -> true
            }

            return Track(
                songId = songId.lowercase(Locale.US),
                path = path,
                folder = folder,
                filename = filename,
                status = status,
                folderSync = folderSync,
                title = row.optStringOrNull("title") ?: filename,
                artist = row.optStringOrNull("artist") ?: "Unknown artist",
                album = row.optStringOrNull("album"),
                genre = row.optStringOrNull("genre"),
                year = if (row.isNull("year")) null else row.optInt("year").takeIf { it > 0 },
                durationSeconds = if (row.isNull("duration_s")) null
                                  else row.optInt("duration_s").takeIf { it > 0 },
                format = row.optStringOrNull("extension"),
                sizeBytes = row.optLong("size_bytes", 0L),
                sha256 = row.optStringOrNull("sha256")?.lowercase(Locale.US),
            )
        }
    }
}

fun JSONObject.optStringOrNull(name: String): String? {
    if (!has(name) || isNull(name)) return null
    val value = optString(name, "")
    return value.ifBlank { null }
}

/**
 * A synced playlist file (`_PLAYLISTS/<name>.m3u8` or `_PLAYLISTS/Folders/<folder>.m3u8`)
 * generated from `library.db` matching `services/playlists.py`.
 */
data class WantedPlaylist(
    val file: String,
    val name: String,
    val content: String,
    val sha256: String,
    val trackCount: Int,
)

/** Record of a track placed on the phone by this app (`_sync/library.db`). */
data class SyncedTrackRecord(
    val songId: String,
    val path: String,
    val sha256: String,
    val sizeBytes: Long,
    val syncedAt: String,
)

/** Record of a playlist file placed on the phone by this app (`_sync/library.db`). */
data class SyncedPlaylistRecord(
    val file: String,
    val sha256: String,
    val syncedAt: String,
)

/** A track file that exists on disk at `fromPath` and only needs moving/renaming to `track.path`. */
data class TrackMove(
    val track: Track,
    val fromPath: String,
)

/** A file present in the chosen Storage Access Framework folder. */
data class LocalFile(
    val relPath: String,
    val sizeBytes: Long,
    val documentId: String,
)

/**
 * Complete diff between the server's sync set (`status = 'active' AND folder_sync = 1`,
 * plus synced playlists) and what this app actually owns on the phone (`_sync/library.db` + disk).
 *
 * No smart adoption: only files recorded in `_sync/library.db` are considered owned/synced,
 * and removals only ever delete files recorded in `_sync/library.db`.
 */
data class SyncPlan(
    val syncTracks: List<Track>,
    val toDownload: List<Track>,
    val toMove: List<TrackMove>,
    val upToDate: List<Track>,
    val toRemoveTracks: List<SyncedTrackRecord>,
    val playlistsToWrite: List<WantedPlaylist>,
    val playlistsUpToDate: List<WantedPlaylist>,
    val playlistsToRemove: List<SyncedPlaylistRecord>,
) {
    val bytesToDownload: Long get() = toDownload.sumOf { it.sizeBytes }
    val totalChanges: Int
        get() = toDownload.size + toMove.size + toRemoveTracks.size +
            playlistsToWrite.size + playlistsToRemove.size
    val hasChanges: Boolean get() = totalChanges > 0

    private val statusBySongId: Map<String, TrackSyncStatus> by lazy {
        buildMap(toDownload.size + toMove.size + upToDate.size) {
            toDownload.forEach { put(it.songId, TrackSyncStatus.DOWNLOAD) }
            toMove.forEach { put(it.track.songId, TrackSyncStatus.MOVE) }
            upToDate.forEach { put(it.songId, TrackSyncStatus.UP_TO_DATE) }
        }
    }

    fun statusOf(track: Track): TrackSyncStatus =
        statusBySongId[track.songId] ?: TrackSyncStatus.DOWNLOAD

    companion object {
        fun build(
            serverTracks: List<Track>,
            wantedPlaylists: List<WantedPlaylist>,
            recordedTracks: Map<String, SyncedTrackRecord>,
            recordedPlaylists: Map<String, SyncedPlaylistRecord>,
            localFiles: Map<String, LocalFile>,
        ): SyncPlan {
            val activeSyncTracks = serverTracks.filter { it.inSyncSet }
            val toDownload = ArrayList<Track>()
            val toMove = ArrayList<TrackMove>()
            val upToDate = ArrayList<Track>()

            for (track in activeSyncTracks) {
                val rec = recordedTracks[track.songId]
                val diskFile = rec?.let { localFiles[it.path] }

                if (rec == null || diskFile == null) {
                    toDownload.add(track)
                    continue
                }

                val hashMatches = hashesMatch(
                    serverHash = track.sha256,
                    serverSize = track.sizeBytes,
                    recordedHash = rec.sha256,
                    recordedSize = rec.sizeBytes,
                    diskSize = diskFile.sizeBytes,
                )

                when {
                    !hashMatches -> toDownload.add(track)
                    rec.path != track.path -> toMove.add(TrackMove(track = track, fromPath = rec.path))
                    else -> upToDate.add(track)
                }
            }

            val wantedIds = activeSyncTracks.mapTo(HashSet(activeSyncTracks.size)) { it.songId }
            val toRemoveTracks = recordedTracks.values
                .filter { it.songId !in wantedIds }
                .sortedBy { it.path }

            val playlistsToWrite = ArrayList<WantedPlaylist>()
            val playlistsUpToDate = ArrayList<WantedPlaylist>()
            for (pl in wantedPlaylists) {
                val rec = recordedPlaylists[pl.file]
                val diskFile = localFiles[pl.file]
                if (rec == null || diskFile == null || !rec.sha256.equals(pl.sha256, ignoreCase = true)) {
                    playlistsToWrite.add(pl)
                } else {
                    playlistsUpToDate.add(pl)
                }
            }

            val wantedPlaylistFiles = wantedPlaylists.mapTo(HashSet(wantedPlaylists.size)) { it.file }
            val playlistsToRemove = recordedPlaylists.values
                .filter { it.file !in wantedPlaylistFiles }
                .sortedBy { it.file }

            return SyncPlan(
                syncTracks = activeSyncTracks,
                toDownload = toDownload,
                toMove = toMove,
                upToDate = upToDate,
                toRemoveTracks = toRemoveTracks,
                playlistsToWrite = playlistsToWrite,
                playlistsUpToDate = playlistsUpToDate,
                playlistsToRemove = playlistsToRemove,
            )
        }

        private fun hashesMatch(
            serverHash: String?,
            serverSize: Long,
            recordedHash: String,
            recordedSize: Long,
            diskSize: Long,
        ): Boolean {
            if (serverSize > 0L && diskSize > 0L && serverSize != diskSize) return false
            if (!serverHash.isNullOrBlank() && recordedHash.isNotBlank()) {
                return serverHash.equals(recordedHash, ignoreCase = true)
            }
            if (serverSize > 0L && recordedSize > 0L) {
                return serverSize == recordedSize
            }
            return true
        }
    }
}

fun buildM3u8Content(playlistFile: String, trackPaths: List<String>): String {
    val cleanFile = playlistFile.trimStart('/')
    val parent = cleanFile.substringBeforeLast('/', "")
    val depth = if (parent.isEmpty()) 0 else parent.split('/').count { it.isNotEmpty() }
    val prefix = "../".repeat(depth)
    return buildString {
        for (trackPath in trackPaths) {
            append(prefix).append(trackPath.trimStart('/')).append('\n')
        }
    }
}

fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { "%02x".format(it) }
}

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return if (unit == 0) "${value.toInt()} B"
    else String.format(Locale.US, "%.1f %s", value, units[unit])
}

fun formatDuration(seconds: Int?): String {
    if (seconds == null || seconds <= 0) return ""
    val mins = seconds / 60
    val secs = seconds % 60
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

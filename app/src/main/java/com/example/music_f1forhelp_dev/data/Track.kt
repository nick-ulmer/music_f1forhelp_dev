package com.example.music_f1forhelp_dev.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Where the current track catalog was loaded from.
 */
enum class CatalogSource(val label: String) {
    SQLITE_DB("library.db"),
    JSON_API("/tracks"),
}

/**
 * Sync status of a server track relative to the chosen local folder.
 */
enum class TrackSyncStatus {
    MISSING,
    CHANGED,
    UP_TO_DATE,
}

/**
 * One track entry from either `library.db` or `GET /tracks`.
 */
data class Track(
    val id: Long,
    val filePath: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationSeconds: Int?,
    val format: String?,
    val sizeBytes: Long,
    val sha256: String?,
) {
    val display: String get() = "$artist - $title"

    val folderPath: String
        get() = filePath.substringBeforeLast('/', "")

    val fileName: String
        get() = filePath.substringAfterLast('/')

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
            val id = row.optLong("id", -1L)
            val path = row.optStringOrNull("file_path")
            if (id < 0 || path.isNullOrBlank()) return null

            val normalizedPath = path.trim().trimStart('/').replace('\\', '/')
            return Track(
                id = id,
                filePath = normalizedPath,
                title = row.optStringOrNull("title") ?: normalizedPath.substringAfterLast('/'),
                artist = row.optStringOrNull("artist") ?: "Unknown artist",
                album = row.optStringOrNull("album"),
                durationSeconds = if (row.isNull("duration_seconds")) null
                                  else row.optInt("duration_seconds").takeIf { it > 0 },
                format = row.optStringOrNull("format"),
                sizeBytes = row.optLong("size_bytes", 0L),
                sha256 = row.optStringOrNull("sha256"),
            )
        }
    }
}

fun JSONObject.optStringOrNull(name: String): String? {
    if (!has(name) || isNull(name)) return null
    val value = optString(name, "")
    return value.ifBlank { null }
}

/** A file present in the chosen Storage Access Framework folder. */
data class LocalFile(
    val relPath: String,
    val sizeBytes: Long,
    val documentId: String,
)

/**
 * Diff between the server catalog and the chosen local folder.
 *
 * Matching is by relative path and file size (with explicit SHA-256 verification
 * available on demand). `library.db` itself is excluded from `extra` so pulling
 * the database into the folder does not show up as an orphan audio file.
 */
data class SyncPlan(
    val missing: List<Track>,
    val changed: List<Track>,
    val upToDate: List<Track>,
    val extra: List<LocalFile>,
) {
    val toDownload: List<Track> get() = missing + changed
    val bytesToDownload: Long get() = toDownload.sumOf { it.sizeBytes }
    val totalChanges: Int get() = missing.size + changed.size + extra.size
    val hasChanges: Boolean get() = totalChanges > 0

    private val statusByPath: Map<String, TrackSyncStatus> by lazy {
        buildMap(missing.size + changed.size + upToDate.size) {
            missing.forEach { put(it.filePath, TrackSyncStatus.MISSING) }
            changed.forEach { put(it.filePath, TrackSyncStatus.CHANGED) }
            upToDate.forEach { put(it.filePath, TrackSyncStatus.UP_TO_DATE) }
        }
    }

    fun statusOf(track: Track): TrackSyncStatus =
        statusByPath[track.filePath] ?: TrackSyncStatus.MISSING

    companion object {
        private val IGNORED_LOCAL_FILES = setOf("library.db", "library.db-wal", "library.db-shm")

        fun build(serverTracks: List<Track>, localFiles: Map<String, LocalFile>): SyncPlan {
            val missing = ArrayList<Track>()
            val changed = ArrayList<Track>()
            val upToDate = ArrayList<Track>()

            for (track in serverTracks) {
                val local = localFiles[track.filePath]
                when {
                    local == null -> missing.add(track)
                    track.sizeBytes > 0 && local.sizeBytes > 0 &&
                        track.sizeBytes != local.sizeBytes -> changed.add(track)
                    else -> upToDate.add(track)
                }
            }

            val serverPaths = serverTracks.mapTo(HashSet(serverTracks.size)) { it.filePath }
            val extra = localFiles.values
                .filter { it.relPath !in serverPaths && it.relPath !in IGNORED_LOCAL_FILES }
                .sortedBy { it.relPath }

            return SyncPlan(missing, changed, upToDate, extra)
        }
    }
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

fun sha256Hex(file: java.io.File): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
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

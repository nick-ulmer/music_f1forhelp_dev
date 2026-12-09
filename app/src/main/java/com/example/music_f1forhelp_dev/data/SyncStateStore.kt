package com.example.music_f1forhelp_dev.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Manages `_sync/library.db` — the record of every track and playlist placed in
 * the chosen phone folder by this app.
 *
 * SQLiteDatabase requires a local filesystem path, so edits happen against a
 * private staging DB in `filesDir` and are mirrored to `_sync/library.db` inside
 * the SAF folder.
 */
class SyncStateStore(private val context: Context) {

    private val localDbFile: File
        get() = File(context.filesDir, "sync_state.db")

    private val folderMarkerFile: File
        get() = File(context.filesDir, "sync_state.uri")

    /**
     * Ensures the local working DB matches `folder`. If `folder` changed or our
     * local copy doesn't exist yet, restores `_sync/library.db` from SAF if present.
     */
    @Synchronized
    fun prepareForFolder(folder: LocalFolder?) {
        if (folder == null) return
        val currentUri = folder.treeUri.toString()
        val previousUri = if (folderMarkerFile.exists()) folderMarkerFile.readText() else null

        if (previousUri != currentUri || !localDbFile.exists()) {
            if (localDbFile.exists()) localDbFile.delete()
            folder.readSyncDb(localDbFile)
            folderMarkerFile.writeText(currentUri)
        }
        ensureSchema()
    }

    @Synchronized
    fun loadTracks(): Map<String, SyncedTrackRecord> {
        ensureSchema()
        val result = HashMap<String, SyncedTrackRecord>()
        openDb().use { db ->
            db.rawQuery(
                "SELECT song_id, path, sha256, size_bytes, synced_at FROM synced_tracks",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val songId = cursor.getString(0) ?: continue
                    val path = cursor.getString(1) ?: continue
                    val sha = cursor.getString(2) ?: ""
                    val size = cursor.getLong(3)
                    val syncedAt = cursor.getString(4) ?: ""
                    result[songId] = SyncedTrackRecord(songId, path, sha, size, syncedAt)
                }
            }
        }
        return result
    }

    @Synchronized
    fun loadPlaylists(): Map<String, SyncedPlaylistRecord> {
        ensureSchema()
        val result = HashMap<String, SyncedPlaylistRecord>()
        openDb().use { db ->
            db.rawQuery(
                "SELECT file, sha256, synced_at FROM synced_playlists",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val file = cursor.getString(0) ?: continue
                    val sha = cursor.getString(1) ?: ""
                    val syncedAt = cursor.getString(2) ?: ""
                    result[file] = SyncedPlaylistRecord(file, sha, syncedAt)
                }
            }
        }
        return result
    }

    @Synchronized
    fun upsertTrack(songId: String, path: String, sha256: String, sizeBytes: Long) {
        ensureSchema()
        val values = ContentValues().apply {
            put("song_id", songId)
            put("path", path)
            put("sha256", sha256)
            put("size_bytes", sizeBytes)
            put("synced_at", nowUtcIso())
        }
        openDb().use { db ->
            db.insertWithOnConflict("synced_tracks", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    @Synchronized
    fun deleteTrack(songId: String) {
        ensureSchema()
        openDb().use { db ->
            db.delete("synced_tracks", "song_id = ?", arrayOf(songId))
        }
    }

    @Synchronized
    fun upsertPlaylist(file: String, sha256: String) {
        ensureSchema()
        val values = ContentValues().apply {
            put("file", file)
            put("sha256", sha256)
            put("synced_at", nowUtcIso())
        }
        openDb().use { db ->
            db.insertWithOnConflict("synced_playlists", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    @Synchronized
    fun deletePlaylist(file: String) {
        ensureSchema()
        openDb().use { db ->
            db.delete("synced_playlists", "file = ?", arrayOf(file))
        }
    }

    @Synchronized
    fun flushToFolder(folder: LocalFolder) {
        ensureSchema()
        if (localDbFile.exists()) {
            folder.writeSyncDb(localDbFile)
            folderMarkerFile.writeText(folder.treeUri.toString())
        }
    }

    private fun openDb(): SQLiteDatabase =
        SQLiteDatabase.openOrCreateDatabase(localDbFile, null)

    private fun ensureSchema() {
        openDb().use { db ->
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS synced_tracks (
                    song_id TEXT PRIMARY KEY,
                    path TEXT NOT NULL,
                    sha256 TEXT NOT NULL,
                    size_bytes INTEGER NOT NULL,
                    synced_at TEXT NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS synced_playlists (
                    file TEXT PRIMARY KEY,
                    sha256 TEXT NOT NULL,
                    synced_at TEXT NOT NULL
                )
                """.trimIndent()
            )
        }
    }

    private fun nowUtcIso(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }
}

package com.example.music_f1forhelp_dev.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.Locale

data class ServerSnapshot(
    val tracks: List<Track>,
    val playlists: List<WantedPlaylist>,
)

/**
 * Reads tracks and synced playlists directly from a downloaded `library.db`
 * (schema version 2) using Android's built-in `SQLiteDatabase`.
 */
object LibraryDbReader {

    fun readSnapshot(dbFile: File): ServerSnapshot {
        if (!dbFile.exists() || dbFile.length() == 0L) {
            throw IllegalStateException("library.db is missing or empty.")
        }

        val db = SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY,
        )
        return db.use { database ->
            val tracks = readTracksInternal(database)
            val playlists = readSyncedPlaylistsInternal(database)
            ServerSnapshot(tracks = tracks, playlists = playlists)
        }
    }

    fun readTracks(dbFile: File): List<Track> = readSnapshot(dbFile).tracks

    private fun readTracksInternal(database: SQLiteDatabase): List<Track> {
        val source = findRelation(database, "v_tracks", "tracks")
            ?: throw IllegalStateException("No v_tracks view or tracks table found in library.db.")

        val columns = readColumnNames(database, source)
        if ("song_id" !in columns) {
            throw IllegalStateException("'$source' is missing song_id (expected schema version 2).")
        }

        val selected = listOfNotNull(
            "song_id",
            "path".takeIf { it in columns },
            "folder".takeIf { it in columns },
            "filename".takeIf { it in columns },
            "status".takeIf { it in columns },
            "folder_sync".takeIf { it in columns },
            "title".takeIf { it in columns },
            "artist".takeIf { it in columns },
            "album".takeIf { it in columns },
            "genre".takeIf { it in columns },
            "year".takeIf { it in columns },
            "duration_s".takeIf { it in columns },
            "extension".takeIf { it in columns },
            "size_bytes".takeIf { it in columns },
            "sha256".takeIf { it in columns },
        )

        val tracks = ArrayList<Track>()
        val orderCol = if ("path" in columns) "path COLLATE NOCASE" else "song_id"
        val sql = "SELECT ${selected.joinToString(", ")} FROM $source ORDER BY $orderCol"
        database.rawQuery(sql, null).use { cursor ->
            val idxSongId = cursor.getColumnIndexOrThrow("song_id")
            val idxPath = cursor.getColumnIndex("path")
            val idxFolder = cursor.getColumnIndex("folder")
            val idxFilename = cursor.getColumnIndex("filename")
            val idxStatus = cursor.getColumnIndex("status")
            val idxFolderSync = cursor.getColumnIndex("folder_sync")
            val idxTitle = cursor.getColumnIndex("title")
            val idxArtist = cursor.getColumnIndex("artist")
            val idxAlbum = cursor.getColumnIndex("album")
            val idxGenre = cursor.getColumnIndex("genre")
            val idxYear = cursor.getColumnIndex("year")
            val idxDuration = cursor.getColumnIndex("duration_s")
            val idxExt = cursor.getColumnIndex("extension")
            val idxSize = cursor.getColumnIndex("size_bytes")
            val idxSha = cursor.getColumnIndex("sha256")

            while (cursor.moveToNext()) {
                val songId = cursor.optString(idxSongId)?.lowercase(Locale.US) ?: continue
                val folder = cursor.optString(idxFolder)?.trim('/') ?: ""
                val filename = cursor.optString(idxFilename) ?: ""
                val rawPath = cursor.optString(idxPath)
                    ?: if (folder.isNotEmpty() && filename.isNotEmpty()) "$folder/$filename" else filename
                val path = rawPath.trim().trimStart('/').replace('\\', '/')
                if (path.isBlank()) continue

                val status = cursor.optString(idxStatus) ?: "active"
                val folderSync = if (idxFolderSync >= 0 && !cursor.isNull(idxFolderSync)) {
                    cursor.getInt(idxFolderSync) != 0
                } else {
                    true
                }

                tracks.add(
                    Track(
                        songId = songId,
                        path = path,
                        folder = folder.ifEmpty { path.substringBeforeLast('/', "") },
                        filename = filename.ifEmpty { path.substringAfterLast('/') },
                        status = status,
                        folderSync = folderSync,
                        title = cursor.optString(idxTitle) ?: path.substringAfterLast('/'),
                        artist = cursor.optString(idxArtist) ?: "Unknown artist",
                        album = cursor.optString(idxAlbum),
                        genre = cursor.optString(idxGenre),
                        year = if (idxYear >= 0 && !cursor.isNull(idxYear)) {
                            cursor.getInt(idxYear).takeIf { it > 0 }
                        } else null,
                        durationSeconds = if (idxDuration >= 0 && !cursor.isNull(idxDuration)) {
                            cursor.getInt(idxDuration).takeIf { it > 0 }
                        } else null,
                        format = cursor.optString(idxExt),
                        sizeBytes = if (idxSize >= 0 && !cursor.isNull(idxSize)) cursor.getLong(idxSize) else 0L,
                        sha256 = cursor.optString(idxSha)?.lowercase(Locale.US),
                    )
                )
            }
        }
        return tracks
    }

    private fun readSyncedPlaylistsInternal(database: SQLiteDatabase): List<WantedPlaylist> {
        val result = ArrayList<WantedPlaylist>()

        // 1. Manual playlists (`v_playlists` + `playlist_tracks`)
        if (relationExists(database, "v_playlists") && relationExists(database, "playlist_tracks") && relationExists(database, "v_tracks")) {
            val manualTracks = HashMap<Long, MutableList<String>>()
            database.rawQuery(
                """
                SELECT pt.playlist_id, t.path
                FROM playlist_tracks pt
                JOIN v_tracks t ON t.song_id = pt.song_id AND t.status = 'active'
                ORDER BY pt.playlist_id, pt.position
                """.trimIndent(),
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val pid = cursor.getLong(0)
                    val trackPath = cursor.getString(1)?.trimStart('/')?.replace('\\', '/') ?: continue
                    manualTracks.getOrPut(pid) { ArrayList() }.add(trackPath)
                }
            }

            val cols = readColumnNames(database, "v_playlists")
            val hasSynced = "synced" in cols
            val where = if (hasSynced) "synced = 1" else "status = 'active' AND sync = 1"
            database.rawQuery(
                "SELECT id, name, file FROM v_playlists WHERE $where ORDER BY name COLLATE NOCASE",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val name = cursor.getString(1) ?: continue
                    val file = cursor.getString(2)?.trimStart('/')?.replace('\\', '/') ?: continue
                    val paths = manualTracks[id].orEmpty()
                    val content = buildM3u8Content(file, paths)
                    val hash = sha256Hex(content.toByteArray(Charsets.UTF_8))
                    result.add(
                        WantedPlaylist(
                            file = file,
                            name = name,
                            content = content,
                            sha256 = hash,
                            trackCount = paths.size,
                        )
                    )
                }
            }
        }

        // 2. Folder playlists (`v_folder_playlists` + `v_folder_playlist_tracks`)
        if (relationExists(database, "v_folder_playlists") && relationExists(database, "v_folder_playlist_tracks")) {
            val folderTracks = HashMap<String, MutableList<String>>()
            database.rawQuery(
                "SELECT folder, path FROM v_folder_playlist_tracks ORDER BY folder, position",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val folder = cursor.getString(0) ?: continue
                    val trackPath = cursor.getString(1)?.trimStart('/')?.replace('\\', '/') ?: continue
                    folderTracks.getOrPut(folder) { ArrayList() }.add(trackPath)
                }
            }

            val fpCols = readColumnNames(database, "v_folder_playlists")
            val sql = when {
                "synced" in fpCols -> "SELECT folder, file FROM v_folder_playlists WHERE synced = 1 ORDER BY folder COLLATE NOCASE"
                "sync" in fpCols -> "SELECT folder, file FROM v_folder_playlists WHERE sync = 1 ORDER BY folder COLLATE NOCASE"
                relationExists(database, "folders") ->
                    "SELECT fp.folder, fp.file FROM v_folder_playlists fp JOIN folders f ON f.path = fp.folder WHERE f.sync = 1 ORDER BY fp.folder COLLATE NOCASE"
                else -> "SELECT folder, file FROM v_folder_playlists ORDER BY folder COLLATE NOCASE"
            }

            database.rawQuery(sql, null).use { cursor ->
                while (cursor.moveToNext()) {
                    val folder = cursor.getString(0) ?: continue
                    val file = cursor.getString(1)?.trimStart('/')?.replace('\\', '/') ?: continue
                    val paths = folderTracks[folder].orEmpty()
                    val content = buildM3u8Content(file, paths)
                    val hash = sha256Hex(content.toByteArray(Charsets.UTF_8))
                    result.add(
                        WantedPlaylist(
                            file = file,
                            name = folder.replace('/', '·').let { "Folder: $folder" },
                            content = content,
                            sha256 = hash,
                            trackCount = paths.size,
                        )
                    )
                }
            }
        }

        return result
    }

    private fun relationExists(db: SQLiteDatabase, name: String): Boolean {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type IN ('table', 'view') AND name = ?",
            arrayOf(name),
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    private fun findRelation(db: SQLiteDatabase, vararg names: String): String? {
        for (name in names) {
            if (relationExists(db, name)) return name
        }
        return null
    }

    private fun readColumnNames(db: SQLiteDatabase, relationName: String): Set<String> {
        val names = HashSet<String>()
        db.rawQuery("PRAGMA table_info($relationName)", null).use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIdx >= 0) names.add(cursor.getString(nameIdx))
            }
        }
        return names
    }

    private fun Cursor.optString(index: Int): String? {
        if (index < 0 || isNull(index)) return null
        return getString(index)?.takeIf { it.isNotBlank() }
    }
}

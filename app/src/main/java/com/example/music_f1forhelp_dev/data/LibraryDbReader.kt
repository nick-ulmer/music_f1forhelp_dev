package com.example.music_f1forhelp_dev.data

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Reads tracks directly from a downloaded `library.db` SQLite snapshot using
 * Android's built-in SQLiteDatabase so no extra dependencies are needed.
 */
object LibraryDbReader {

    fun readTracks(dbFile: File): List<Track> {
        if (!dbFile.exists() || dbFile.length() == 0L) {
            throw IllegalStateException("library.db is missing or empty.")
        }

        val db = SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY,
        )
        return db.use { database ->
            val tableName = findTracksTable(database)
                ?: throw IllegalStateException("No tracks table found in library.db.")

            val columns = readColumnNames(database, tableName)
            if ("id" !in columns || "file_path" !in columns) {
                throw IllegalStateException("Table '$tableName' is missing id or file_path.")
            }

            val selected = listOfNotNull(
                "id",
                "file_path",
                "title".takeIf { it in columns },
                "artist".takeIf { it in columns },
                "album".takeIf { it in columns },
                "duration_seconds".takeIf { it in columns },
                "format".takeIf { it in columns },
                "size_bytes".takeIf { it in columns },
                "sha256".takeIf { it in columns },
            )

            val tracks = ArrayList<Track>()
            val sql = "SELECT ${selected.joinToString(", ")} FROM $tableName ORDER BY file_path"
            database.rawQuery(sql, null).use { cursor ->
                val idxId = cursor.getColumnIndexOrThrow("id")
                val idxPath = cursor.getColumnIndexOrThrow("file_path")
                val idxTitle = cursor.getColumnIndex("title")
                val idxArtist = cursor.getColumnIndex("artist")
                val idxAlbum = cursor.getColumnIndex("album")
                val idxDuration = cursor.getColumnIndex("duration_seconds")
                val idxFormat = cursor.getColumnIndex("format")
                val idxSize = cursor.getColumnIndex("size_bytes")
                val idxSha = cursor.getColumnIndex("sha256")

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idxId)
                    val rawPath = cursor.getString(idxPath) ?: continue
                    val normalizedPath = rawPath.trim().trimStart('/').replace('\\', '/')
                    if (normalizedPath.isBlank()) continue

                    tracks.add(
                        Track(
                            id = id,
                            filePath = normalizedPath,
                            title = cursor.optString(idxTitle) ?: normalizedPath.substringAfterLast('/'),
                            artist = cursor.optString(idxArtist) ?: "Unknown artist",
                            album = cursor.optString(idxAlbum),
                            durationSeconds = if (idxDuration >= 0 && !cursor.isNull(idxDuration)) {
                                cursor.getInt(idxDuration).takeIf { it > 0 }
                            } else null,
                            format = cursor.optString(idxFormat),
                            sizeBytes = if (idxSize >= 0 && !cursor.isNull(idxSize)) cursor.getLong(idxSize) else 0L,
                            sha256 = cursor.optString(idxSha),
                        )
                    )
                }
            }
            tracks
        }
    }

    private fun findTracksTable(db: SQLiteDatabase): String? {
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name IN ('tracks', 'track')",
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        return null
    }

    private fun readColumnNames(db: SQLiteDatabase, tableName: String): Set<String> {
        val names = HashSet<String>()
        db.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIdx >= 0) names.add(cursor.getString(nameIdx))
            }
        }
        return names
    }

    private fun android.database.Cursor.optString(index: Int): String? {
        if (index < 0 || isNull(index)) return null
        return getString(index)?.takeIf { it.isNotBlank() }
    }
}

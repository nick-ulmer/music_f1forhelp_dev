package com.example.music_f1forhelp_dev

import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.music_f1forhelp_dev.data.AppVersionInfo
import com.example.music_f1forhelp_dev.data.LibraryDbReader
import com.example.music_f1forhelp_dev.data.LibraryProfile
import com.example.music_f1forhelp_dev.data.LocalFile
import com.example.music_f1forhelp_dev.data.Prefs
import com.example.music_f1forhelp_dev.data.SyncPlan
import com.example.music_f1forhelp_dev.data.SyncStateStore
import com.example.music_f1forhelp_dev.data.TrackSyncStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DeviceDbAndSyncTests {

    @Test
    fun libraryDbReaderParsesV2TracksAndSyncedPlaylistsOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbFile = File(context.cacheDir, "test_v2_library.db")
        if (dbFile.exists()) dbFile.delete()

        try {
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
                db.execSQL(
                    """
                    CREATE TABLE v_tracks (
                        song_id TEXT PRIMARY KEY,
                        path TEXT NOT NULL,
                        folder TEXT NOT NULL,
                        filename TEXT NOT NULL,
                        status TEXT NOT NULL,
                        folder_sync INTEGER NOT NULL,
                        title TEXT,
                        artist TEXT,
                        album TEXT,
                        genre TEXT,
                        year INTEGER,
                        duration_s INTEGER,
                        extension TEXT,
                        size_bytes INTEGER,
                        sha256 TEXT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE v_playlists (
                        id INTEGER PRIMARY KEY,
                        name TEXT NOT NULL,
                        status TEXT NOT NULL,
                        sync INTEGER NOT NULL,
                        synced INTEGER NOT NULL,
                        file TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE playlist_tracks (
                        playlist_id INTEGER NOT NULL,
                        position INTEGER NOT NULL,
                        song_id TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE v_folder_playlists (
                        folder TEXT NOT NULL,
                        file TEXT NOT NULL,
                        synced INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE v_folder_playlist_tracks (
                        folder TEXT NOT NULL,
                        position INTEGER NOT NULL,
                        path TEXT NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    INSERT INTO v_tracks VALUES
                    ('05ce', 'Electronic/_Misc/Spark [05ce].mp3', 'Electronic/_Misc', 'Spark [05ce].mp3', 'active', 1, 'Spark', 'DJ Test', 'Singles', 'Electronic', 2025, 195, 'mp3', 4096, 'hash05ce'),
                    ('01a0', '_INTAKE/Unreviewed [01a0].mp3', '_INTAKE', 'Unreviewed [01a0].mp3', 'intake', 0, 'Unreviewed', 'Artist', NULL, NULL, NULL, 120, 'mp3', 2048, 'hash01a0'),
                    ('02b1', '_ARCHIVE/_Misc/Old [02b1].mp3', '_ARCHIVE/_Misc', 'Old [02b1].mp3', 'archived', 0, 'Old', 'Artist', NULL, NULL, NULL, 150, 'mp3', 1024, 'hash02b1')
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO v_playlists VALUES
                    (1, 'Chill', 'active', 1, 1, '_PLAYLISTS/Chill.m3u8'),
                    (2, 'LocalOnly', 'active', 0, 0, '_PLAYLISTS/LocalOnly.m3u8'),
                    (3, 'OldList', 'archived', 1, 0, '_PLAYLISTS/_ARCHIVE/OldList.m3u8')
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO playlist_tracks VALUES
                    (1, 1, '05ce'),
                    (1, 2, '02b1')
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO v_folder_playlists VALUES
                    ('Electronic/_Misc', '_PLAYLISTS/Folders/Electronic - _Misc.m3u8', 1),
                    ('_ARCHIVE', '_PLAYLISTS/Folders/_ARCHIVE.m3u8', 0)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO v_folder_playlist_tracks VALUES
                    ('Electronic/_Misc', 1, 'Electronic/_Misc/Spark [05ce].mp3')
                    """.trimIndent()
                )
            }

            val snapshot = LibraryDbReader.readSnapshot(dbFile)
            assertEquals(3, snapshot.tracks.size)
            val syncTracks = snapshot.tracks.filter { it.inSyncSet }
            assertEquals(1, syncTracks.size)
            assertEquals("05ce", syncTracks[0].songId)

            assertEquals(2, snapshot.playlists.size)
            assertEquals("_PLAYLISTS/Chill.m3u8", snapshot.playlists[0].file)
            assertEquals("../Electronic/_Misc/Spark [05ce].mp3\n", snapshot.playlists[0].content)
            assertEquals("_PLAYLISTS/Folders/Electronic - _Misc.m3u8", snapshot.playlists[1].file)
            assertEquals("../../Electronic/_Misc/Spark [05ce].mp3\n", snapshot.playlists[1].content)
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun syncStateStoreTracksOwnedFilesAndDrivesSyncPlan() {
        val baseContext = InstrumentationRegistry.getInstrumentation().targetContext
        val isolatedFilesDir = File(baseContext.cacheDir, "isolated_sync_store_test").apply {
            deleteRecursively()
            mkdirs()
        }
        val wrappedContext = object : ContextWrapper(baseContext) {
            override fun getFilesDir(): File = isolatedFilesDir
        }

        try {
            val store = SyncStateStore(wrappedContext)
            store.upsertTrack("05ce", "Old/Spark [05ce].mp3", "hash05ce", 4096L)
            store.upsertTrack("09ff", "Removed/Gone [09ff].mp3", "hash09ff", 1024L)
            store.upsertPlaylist("_PLAYLISTS/Removed.m3u8", "plhash_old")

            val loadedTracks = store.loadTracks()
            val loadedPlaylists = store.loadPlaylists()
            assertEquals(2, loadedTracks.size)
            assertEquals(1, loadedPlaylists.size)

            val serverTrack = com.example.music_f1forhelp_dev.data.Track(
                songId = "05ce",
                path = "Electronic/Spark [05ce].mp3",
                folder = "Electronic",
                filename = "Spark [05ce].mp3",
                status = "active",
                folderSync = true,
                title = "Spark",
                artist = "DJ Test",
                album = null,
                genre = null,
                year = null,
                durationSeconds = 180,
                format = "mp3",
                sizeBytes = 4096L,
                sha256 = "hash05ce",
            )
            val localFiles = mapOf(
                "Old/Spark [05ce].mp3" to LocalFile("Old/Spark [05ce].mp3", 4096L, "doc1"),
                "Removed/Gone [09ff].mp3" to LocalFile("Removed/Gone [09ff].mp3", 1024L, "doc2"),
                "_PLAYLISTS/Removed.m3u8" to LocalFile("_PLAYLISTS/Removed.m3u8", 20L, "doc3"),
                "Unowned/KeepMe.mp3" to LocalFile("Unowned/KeepMe.mp3", 999L, "doc4"),
            )

            val plan = SyncPlan.build(
                serverTracks = listOf(serverTrack),
                wantedPlaylists = emptyList(),
                recordedTracks = loadedTracks,
                recordedPlaylists = loadedPlaylists,
                localFiles = localFiles,
            )

            assertEquals(TrackSyncStatus.MOVE, plan.statusOf(serverTrack))
            assertEquals(1, plan.toMove.size)
            assertEquals("Old/Spark [05ce].mp3", plan.toMove[0].fromPath)
            assertEquals(listOf("09ff"), plan.toRemoveTracks.map { it.songId })
            assertEquals(listOf("_PLAYLISTS/Removed.m3u8"), plan.playlistsToRemove.map { it.file })
            assertFalse(plan.toRemoveTracks.any { it.path.contains("KeepMe") })

            store.deleteTrack("09ff")
            store.deletePlaylist("_PLAYLISTS/Removed.m3u8")
            assertEquals(1, store.loadTracks().size)
            assertTrue(store.loadPlaylists().isEmpty())
        } finally {
            isolatedFilesDir.deleteRecursively()
        }
    }

    @Test
    fun prefsMigratesLegacySettingsAndPersistsLibraries() {
        val baseContext = InstrumentationRegistry.getInstrumentation().targetContext
        val prefsName = "test_prefs_migration"
        baseContext.deleteSharedPreferences(prefsName)

        try {
            // Test in an isolated ContextWrapper pointing getSharedPreferences to prefsName
            val isolatedContext = object : ContextWrapper(baseContext) {
                override fun getSharedPreferences(name: String?, mode: Int) =
                    baseContext.getSharedPreferences(prefsName, mode)
            }
            val legacy = baseContext.getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
            legacy.edit()
                .putString("server_url", "https://music.f1forhelp.dev")
                .putString("password", "secret123")
                .putString("folder_uri", "content://com.android.externalstorage.documents/tree/primary%3AMusic%2FProd")
                .putLong("last_sync_ms", 123456L)
                .apply()

            val prefs = Prefs(isolatedContext)
            val libs = prefs.libraries
            assertEquals(1, libs.size)
            assertEquals("Prod", libs[0].name)
            assertEquals("Music/Prod", libs[0].folderPath)
            assertEquals("https://music.f1forhelp.dev", libs[0].serverUrl)
            assertEquals("secret123", libs[0].password)
            assertEquals(123456L, libs[0].lastSyncMs)

            val second = LibraryProfile(
                id = "dev",
                name = "TestMusic",
                serverUrl = "http://192.168.1.5:8001",
                password = "pw2",
                folderUri = "content://com.android.externalstorage.documents/tree/primary%3ATestMusic",
                folderPath = "TestMusic",
            )
            prefs.libraries = libs + second
            prefs.activeLibraryId = "dev"

            val reloaded = Prefs(isolatedContext)
            assertEquals(2, reloaded.libraries.size)
            assertEquals("dev", reloaded.activeLibraryId)
            assertEquals("TestMusic", reloaded.libraries[1].name)
        } finally {
            baseContext.deleteSharedPreferences(prefsName)
        }
    }

    @Test
    fun appVersionInfoParsesLiveServerApkContract() {
        val json = """
            {
              "version_name": "1.1",
              "version_code": 2,
              "notes": "Self-update and libraries",
              "uploaded_at": "2026-12-13T22:24:39+00:00",
              "size_bytes": 5123456,
              "sha256": "AABBCCDD"
            }
        """.trimIndent()
        val info = AppVersionInfo.fromJson(json)
        assertEquals(2L, info.versionCode)
        assertEquals("1.1", info.versionName)
        assertEquals("Self-update and libraries", info.notes)
        assertEquals("2026-12-13T22:24:39+00:00", info.uploadedAt)
        assertEquals(5123456L, info.sizeBytes)
        assertEquals("aabbccdd", info.sha256)
    }
}

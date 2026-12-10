package com.example.music_f1forhelp_dev

import com.example.music_f1forhelp_dev.data.LocalFile
import com.example.music_f1forhelp_dev.data.SyncPlan
import com.example.music_f1forhelp_dev.data.SyncedPlaylistRecord
import com.example.music_f1forhelp_dev.data.SyncedTrackRecord
import com.example.music_f1forhelp_dev.data.Track
import com.example.music_f1forhelp_dev.data.TrackSyncStatus
import com.example.music_f1forhelp_dev.data.WantedPlaylist
import com.example.music_f1forhelp_dev.data.buildM3u8Content
import com.example.music_f1forhelp_dev.data.folderNameFromPath
import com.example.music_f1forhelp_dev.data.formatDuration
import com.example.music_f1forhelp_dev.data.formatSize
import com.example.music_f1forhelp_dev.data.normaliseUrl
import com.example.music_f1forhelp_dev.data.sha256Hex
import com.example.music_f1forhelp_dev.ui.components.middleEllipsis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SyncAndUpdateTests {

    private fun track(
        songId: String,
        path: String,
        sha256: String,
        size: Long = 1000L,
        status: String = "active",
        folderSync: Boolean = true,
    ) = Track(
        songId = songId,
        path = path,
        folder = path.substringBeforeLast('/', ""),
        filename = path.substringAfterLast('/'),
        status = status,
        folderSync = folderSync,
        title = path.substringAfterLast('/'),
        artist = "Artist",
        album = null,
        genre = null,
        year = null,
        durationSeconds = 125,
        format = "mp3",
        sizeBytes = size,
        sha256 = sha256,
    )

    @Test
    fun syncPlanKeysOnSongIdAndSha256WithMovesHashChangesAndOwnedOnlyDeletes() {
        val tUpToDate = track("0001", "Game/Track [0001].mp3", sha256 = "aaaa", size = 100)
        val tMoved = track("0002", "Electronic/New Folder/Track [0002].mp3", sha256 = "bbbb", size = 200)
        val tTagEdited = track("0003", "Rock/Edited [0003].mp3", sha256 = "cccc_new", size = 300)
        val tUnownedOnDisk = track("0004", "Pop/PreExisting [0004].mp3", sha256 = "dddd", size = 400)
        val tIntakeExcluded = track("0005", "_INTAKE/New [0005].mp3", sha256 = "eeee", size = 500, status = "intake")
        val tFolderNoSync = track("0006", "NoSync/Song [0006].mp3", sha256 = "ffff", size = 600, folderSync = false)

        val recordedTracks = mapOf(
            "0001" to SyncedTrackRecord("0001", "Game/Track [0001].mp3", "aaaa", 100, "2026-12-09T00:00:00Z"),
            "0002" to SyncedTrackRecord("0002", "Electronic/Old/Track [0002].mp3", "bbbb", 200, "2026-12-09T00:00:00Z"),
            "0003" to SyncedTrackRecord("0003", "Rock/Edited [0003].mp3", "cccc_old", 300, "2026-12-09T00:00:00Z"),
            // 0099 was synced previously, now deleted/archived on server -> should be removed
            "0099" to SyncedTrackRecord("0099", "Old/Deleted [0099].mp3", "9999", 99, "2026-12-09T00:00:00Z"),
        )

        val localFiles = mapOf(
            "Game/Track [0001].mp3" to LocalFile("Game/Track [0001].mp3", 100, "d1"),
            "Electronic/Old/Track [0002].mp3" to LocalFile("Electronic/Old/Track [0002].mp3", 200, "d2"),
            "Rock/Edited [0003].mp3" to LocalFile("Rock/Edited [0003].mp3", 300, "d3"),
            // Pre-existing file at exact path, NOT in _sync/library.db -> no smart adoption, must download
            "Pop/PreExisting [0004].mp3" to LocalFile("Pop/PreExisting [0004].mp3", 400, "d4"),
            "Old/Deleted [0099].mp3" to LocalFile("Old/Deleted [0099].mp3", 99, "d5"),
            // Unowned user file -> must NEVER appear in toRemoveTracks
            "PersonalNotes/readme.txt" to LocalFile("PersonalNotes/readme.txt", 42, "d6"),
        )

        val plan = SyncPlan.build(
            serverTracks = listOf(tUpToDate, tMoved, tTagEdited, tUnownedOnDisk, tIntakeExcluded, tFolderNoSync),
            wantedPlaylists = emptyList(),
            recordedTracks = recordedTracks,
            recordedPlaylists = emptyMap(),
            localFiles = localFiles,
        )

        assertEquals(listOf(tUpToDate, tMoved, tTagEdited, tUnownedOnDisk), plan.syncTracks)
        assertEquals(listOf(tUpToDate), plan.upToDate)
        assertEquals(1, plan.toMove.size)
        assertEquals("0002", plan.toMove[0].track.songId)
        assertEquals("Electronic/Old/Track [0002].mp3", plan.toMove[0].fromPath)
        assertEquals(listOf(tTagEdited, tUnownedOnDisk), plan.toDownload)
        assertEquals(listOf("0099"), plan.toRemoveTracks.map { it.songId })
        assertEquals(TrackSyncStatus.UP_TO_DATE, plan.statusOf(tUpToDate))
        assertEquals(TrackSyncStatus.MOVE, plan.statusOf(tMoved))
        assertEquals(TrackSyncStatus.DOWNLOAD, plan.statusOf(tTagEdited))
        assertEquals(700L, plan.bytesToDownload)
    }

    @Test
    fun syncPlanHandlesPlaylistWritesAndRemovals() {
        val p1 = WantedPlaylist(
            file = "_PLAYLISTS/Mix.m3u8",
            name = "Mix",
            content = "../A/Song [0001].mp3\n",
            sha256 = "hash1",
            trackCount = 1,
        )
        val p2 = WantedPlaylist(
            file = "_PLAYLISTS/Folders/Game.m3u8",
            name = "Folder: Game",
            content = "../../Game/Ost [0002].mp3\n",
            sha256 = "hash2_new",
            trackCount = 1,
        )
        val recordedPlaylists = mapOf(
            "_PLAYLISTS/Mix.m3u8" to SyncedPlaylistRecord("_PLAYLISTS/Mix.m3u8", "hash1", "2026-12-09T00:00:00Z"),
            "_PLAYLISTS/Folders/Game.m3u8" to SyncedPlaylistRecord("_PLAYLISTS/Folders/Game.m3u8", "hash2_old", "2026-12-09T00:00:00Z"),
            "_PLAYLISTS/Removed.m3u8" to SyncedPlaylistRecord("_PLAYLISTS/Removed.m3u8", "hash3", "2026-12-09T00:00:00Z"),
        )
        val localFiles = mapOf(
            "_PLAYLISTS/Mix.m3u8" to LocalFile("_PLAYLISTS/Mix.m3u8", 20, "p1"),
            "_PLAYLISTS/Folders/Game.m3u8" to LocalFile("_PLAYLISTS/Folders/Game.m3u8", 24, "p2"),
            "_PLAYLISTS/Removed.m3u8" to LocalFile("_PLAYLISTS/Removed.m3u8", 18, "p3"),
        )

        val plan = SyncPlan.build(
            serverTracks = emptyList(),
            wantedPlaylists = listOf(p1, p2),
            recordedTracks = emptyMap(),
            recordedPlaylists = recordedPlaylists,
            localFiles = localFiles,
        )

        assertEquals(listOf(p1), plan.playlistsUpToDate)
        assertEquals(listOf(p2), plan.playlistsToWrite)
        assertEquals(listOf("_PLAYLISTS/Removed.m3u8"), plan.playlistsToRemove.map { it.file })
    }

    @Test
    fun buildM3u8ContentMatchesServerRelativeDepthFormat() {
        val manual = buildM3u8Content("_PLAYLISTS/Favorites.m3u8", listOf("Electronic/_Misc/Track [05ce].mp3"))
        assertEquals("../Electronic/_Misc/Track [05ce].mp3\n", manual)

        val folderPl = buildM3u8Content(
            "_PLAYLISTS/Folders/Game - Hollow Knight.m3u8",
            listOf("Game/Hollow Knight/City [01a0].mp3"),
        )
        assertEquals("../../Game/Hollow Knight/City [01a0].mp3\n", folderPl)
    }

    @Test
    fun normaliseUrlAddsHttpsAndTrimsTrailingSlash() {
        assertEquals("https://music.f1forhelp.dev", normaliseUrl("music.f1forhelp.dev/"))
        assertEquals("http://192.168.1.5:8000", normaliseUrl("  http://192.168.1.5:8000/  "))
        assertEquals("", normaliseUrl("   "))
    }

    @Test
    fun formattingHelpersProduceReadableOutput() {
        assertEquals("0 B", formatSize(0))
        assertEquals("512 B", formatSize(512))
        assertEquals("1.5 KB", formatSize(1536))
        assertEquals("2:05", formatDuration(125))
        assertEquals("", formatDuration(null))
    }

    @Test
    fun middleEllipsisPreservesStartAndEnd() {
        val url = "https://lunchroom-starlight-drift.ngrok-free.dev"
        val shortened = middleEllipsis(url, maxChars = 24)
        assertTrue(shortened.length == 24)
        assertTrue(shortened.startsWith("https://"))
        assertTrue(shortened.endsWith(".dev"))
        assertEquals("short", middleEllipsis("short", maxChars = 24))
    }

    @Test
    fun folderNameFromPathUsesLeafDirectoryOrUrlHostFallback() {
        assertEquals("Sync", folderNameFromPath("Music/Sync", "https://music.f1forhelp.dev"))
        assertEquals("MyTunes", folderNameFromPath("MyTunes/", "https://music.f1forhelp.dev"))
        assertEquals("music.f1forhelp.dev", folderNameFromPath("", "https://music.f1forhelp.dev"))
    }

    @Test
    fun sha256HexComputesExpectedDigest() {
        val temp = File.createTempFile("sha-test", ".txt")
        try {
            temp.writeText("abc", Charsets.UTF_8)
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                sha256Hex(temp),
            )
        } finally {
            temp.delete()
        }
    }
}

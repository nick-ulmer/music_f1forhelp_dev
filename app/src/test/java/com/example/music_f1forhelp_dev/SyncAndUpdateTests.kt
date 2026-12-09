package com.example.music_f1forhelp_dev

import com.example.music_f1forhelp_dev.data.LocalFile
import com.example.music_f1forhelp_dev.data.SyncPlan
import com.example.music_f1forhelp_dev.data.Track
import com.example.music_f1forhelp_dev.data.TrackSyncStatus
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
        id: Long,
        path: String,
        size: Long = 1000L,
    ) = Track(
        id = id,
        filePath = path,
        title = path.substringAfterLast('/'),
        artist = "Artist",
        album = null,
        durationSeconds = 125,
        format = "mp3",
        sizeBytes = size,
        sha256 = null,
    )

    @Test
    fun syncPlanCategorizesMissingChangedUpToDateAndExtra() {
        val server = listOf(
            track(1, "A/one.mp3", size = 100),
            track(2, "A/two.mp3", size = 200),
            track(3, "B/three.mp3", size = 300),
        )
        val local = mapOf(
            "A/one.mp3" to LocalFile("A/one.mp3", 100, "doc1"),
            "A/two.mp3" to LocalFile("A/two.mp3", 999, "doc2"),
            "Old/orphan.mp3" to LocalFile("Old/orphan.mp3", 50, "doc3"),
            "library.db" to LocalFile("library.db", 4096, "doc4"),
        )

        val plan = SyncPlan.build(server, local)

        assertEquals(listOf(server[2]), plan.missing)
        assertEquals(listOf(server[1]), plan.changed)
        assertEquals(listOf(server[0]), plan.upToDate)
        assertEquals(listOf("Old/orphan.mp3"), plan.extra.map { it.relPath })
        assertEquals(TrackSyncStatus.UP_TO_DATE, plan.statusOf(server[0]))
        assertEquals(TrackSyncStatus.CHANGED, plan.statusOf(server[1]))
        assertEquals(TrackSyncStatus.MISSING, plan.statusOf(server[2]))
        assertEquals(500L, plan.bytesToDownload)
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

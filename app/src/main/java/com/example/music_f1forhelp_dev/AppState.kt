package com.example.music_f1forhelp_dev

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.music_f1forhelp_dev.data.AppUpdater
import com.example.music_f1forhelp_dev.data.AppVersionInfo
import com.example.music_f1forhelp_dev.data.CatalogSource
import com.example.music_f1forhelp_dev.data.InstalledAppVersion
import com.example.music_f1forhelp_dev.data.LibraryDbReader
import com.example.music_f1forhelp_dev.data.LibraryProfile
import com.example.music_f1forhelp_dev.data.LocalFile
import com.example.music_f1forhelp_dev.data.LocalFolder
import com.example.music_f1forhelp_dev.data.Prefs
import com.example.music_f1forhelp_dev.data.Server
import com.example.music_f1forhelp_dev.data.ServerSnapshot
import com.example.music_f1forhelp_dev.data.SyncPlan
import com.example.music_f1forhelp_dev.data.SyncStateStore
import com.example.music_f1forhelp_dev.data.SyncedPlaylistRecord
import com.example.music_f1forhelp_dev.data.SyncedTrackRecord
import com.example.music_f1forhelp_dev.data.Track
import com.example.music_f1forhelp_dev.data.TrackMove
import com.example.music_f1forhelp_dev.data.WantedPlaylist
import com.example.music_f1forhelp_dev.data.folderNameFromPath
import com.example.music_f1forhelp_dev.data.formatSize
import com.example.music_f1forhelp_dev.data.normaliseUrl
import com.example.music_f1forhelp_dev.data.sha256Hex
import com.example.music_f1forhelp_dev.sync.SyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data object NoneOnServer : UpdateStatus
    data class UpToDate(val current: InstalledAppVersion, val remote: AppVersionInfo) : UpdateStatus
    data class Available(val current: InstalledAppVersion, val remote: AppVersionInfo) : UpdateStatus
    data class ReadyToInstall(val remote: AppVersionInfo, val apkFile: File) : UpdateStatus
    data class Error(val message: String) : UpdateStatus
}

object AppState {

    const val NEW_LIBRARY_DRAFT_ID = "__new_library__"

    private lateinit var appContext: Context
    private lateinit var prefs: Prefs
    private lateinit var syncStore: SyncStateStore

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var runningJob: Job? = null

    @Volatile
    private var cancelRequested = false

    // ---- libraries & settings -----------------------------------------------
    var libraries by mutableStateOf<List<LibraryProfile>>(emptyList())
        private set
    var activeLibraryId by mutableStateOf("default")
        private set
    var folder by mutableStateOf<LocalFolder?>(null)
        private set
    var preferDbCatalog by mutableStateOf(true)
        private set
    var useRangeResume by mutableStateOf(true)
        private set

    // Draft state for adding a new library via the folder picker.
    var pendingFolderTargetId by mutableStateOf<String?>(null)
    var draftNewLibraryFolderUri by mutableStateOf<String?>(null)
        private set
    var draftNewLibraryFolderPath by mutableStateOf("")
        private set

    val activeLibrary: LibraryProfile
        get() = libraries.firstOrNull { it.id == activeLibraryId }
            ?: libraries.firstOrNull()
            ?: LibraryProfile(
                id = "default",
                name = "music.f1forhelp.dev",
                serverUrl = Prefs.DEFAULT_SERVER_URL,
                password = "",
                folderUri = null,
                folderPath = "",
            )

    val serverUrl: String get() = activeLibrary.serverUrl
    val password: String get() = activeLibrary.password
    val lastSyncMs: Long get() = activeLibrary.lastSyncMs

    // ---- catalog & local state ----------------------------------------------
    var tracks by mutableStateOf<List<Track>>(emptyList())
        private set
    var wantedPlaylists by mutableStateOf<List<WantedPlaylist>>(emptyList())
        private set
    var catalogSource by mutableStateOf<CatalogSource?>(null)
        private set
    var localFiles by mutableStateOf<Map<String, LocalFile>>(emptyMap())
        private set
    var recordedTracks by mutableStateOf<Map<String, SyncedTrackRecord>>(emptyMap())
        private set
    var recordedPlaylists by mutableStateOf<Map<String, SyncedPlaylistRecord>>(emptyMap())
        private set
    var plan by mutableStateOf<SyncPlan?>(null)
        private set

    // ---- selection state ----------------------------------------------------
    var selectedSongIds by mutableStateOf<Set<String>>(emptySet())
        private set

    // ---- activity & progress ------------------------------------------------
    var activity by mutableStateOf<String?>(null)
        private set
    var progressDone by mutableIntStateOf(0)
        private set
    var progressTotal by mutableIntStateOf(0)
        private set
    var progressDetail by mutableStateOf("")
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var activityLog by mutableStateOf<List<String>>(emptyList())
        private set

    // ---- app self-update ----------------------------------------------------
    var installedVersion by mutableStateOf(InstalledAppVersion(1L, "1.0"))
        private set
    var updateStatus by mutableStateOf<UpdateStatus>(UpdateStatus.Idle)
        private set
    var dismissedUpdateVersionCode by mutableStateOf<Long?>(null)
        private set
    private var pendingInstallApkFile: File? = null

    val hasActionableUpdate: Boolean
        get() = updateStatus is UpdateStatus.Available || updateStatus is UpdateStatus.ReadyToInstall

    val busy: Boolean get() = activity != null

    fun initialise(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        prefs = Prefs(appContext)
        syncStore = SyncStateStore(appContext)

        libraries = prefs.libraries
        activeLibraryId = prefs.activeLibraryId
        preferDbCatalog = prefs.preferDbCatalog
        useRangeResume = prefs.useRangeResume
        installedVersion = AppUpdater.getInstalledVersion()
        updateStatus = UpdateStatus.Idle

        attachFolderForActiveLibrary(showRevokedNotice = true)
        loadLibraryState(autoRefreshIfConfigured = true, silentRefresh = true)
    }

    private fun attachFolderForActiveLibrary(showRevokedNotice: Boolean) {
        val current = activeLibrary
        val attached = LocalFolder.fromSaved(appContext, current.folderUri)
        if (attached == null && current.folderUri != null) {
            if (showRevokedNotice) {
                postMessage("Folder access for ${current.name} was revoked—please choose its folder again.")
            }
            updateLibraryRecord(current.id) {
                it.copy(folderUri = null)
            }
        } else if (attached != null && current.folderPath.isBlank()) {
            val path = attached.displayPath
            updateLibraryRecord(current.id) {
                it.copy(
                    folderPath = path,
                    name = folderNameFromPath(path, it.serverUrl),
                )
            }
        }
        folder = attached
    }

    fun consumeMessage() {
        message = null
    }

    private fun postMessage(text: String, showSnackbar: Boolean = true) {
        if (showSnackbar) {
            message = text
        }
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        activityLog = (listOf("[$stamp] $text") + activityLog).take(40)
    }

    private fun catalogDbFileFor(libraryId: String): File =
        File(appContext.filesDir, "library_$libraryId.db")

    private fun loadLibraryState(autoRefreshIfConfigured: Boolean, silentRefresh: Boolean) {
        val lib = activeLibrary
        val cachedDb = catalogDbFileFor(lib.id)
        val currentFolder = folder

        scope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                if ((!cachedDb.exists() || cachedDb.length() == 0L) && currentFolder != null) {
                    runCatching { currentFolder.readCatalogDb(cachedDb) }
                }
                if (cachedDb.exists() && cachedDb.length() > 0L) {
                    runCatching { LibraryDbReader.readSnapshot(cachedDb) }.getOrNull()
                } else null
            }

            val localState = if (currentFolder != null) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        syncStore.prepareForFolder(currentFolder)
                        val files = currentFolder.listAll()
                        val recTracks = syncStore.loadTracks()
                        val recPlaylists = syncStore.loadPlaylists()
                        Triple(files, recTracks, recPlaylists)
                    }.getOrNull()
                }
            } else null

            // Guard in case the user switched libraries while IO was running.
            if (activeLibraryId != lib.id) return@launch

            if (snapshot != null) {
                tracks = snapshot.tracks
                wantedPlaylists = snapshot.playlists
                catalogSource = CatalogSource.SQLITE_DB
            }
            if (localState != null) {
                localFiles = localState.first
                recordedTracks = localState.second
                recordedPlaylists = localState.third
            }
            recomputePlan()

            if (autoRefreshIfConfigured && !busy) {
                if (lib.password.isNotBlank()) {
                    refreshAll(silentOnSuccess = silentRefresh)
                } else if (!silentRefresh) {
                    postMessage("Switched to ${lib.name}. Enter password to connect.")
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // Library management
    // ------------------------------------------------------------------------
    fun selectLibrary(libraryId: String) {
        if (busy || libraryId == activeLibraryId) return
        if (libraries.none { it.id == libraryId }) return

        prefs.activeLibraryId = libraryId
        activeLibraryId = libraryId
        Server.clearSession()

        tracks = emptyList()
        wantedPlaylists = emptyList()
        catalogSource = null
        localFiles = emptyMap()
        recordedTracks = emptyMap()
        recordedPlaylists = emptyMap()
        plan = null
        selectedSongIds = emptySet()
        updateStatus = UpdateStatus.Idle
        dismissedUpdateVersionCode = null

        attachFolderForActiveLibrary(showRevokedNotice = true)
        loadLibraryState(autoRefreshIfConfigured = true, silentRefresh = false)
    }

    fun clearNewLibraryDraft() {
        draftNewLibraryFolderUri = null
        draftNewLibraryFolderPath = ""
    }

    fun addLibrary(
        serverUrlInput: String,
        passwordInput: String,
        folderUri: String?,
        folderPath: String,
    ) {
        if (busy) return
        val cleanedUrl = normaliseUrl(serverUrlInput)
        if (cleanedUrl.isBlank()) {
            postMessage("Server address cannot be blank.")
            return
        }
        val cleanPath = folderPath.trim()
        val newLib = LibraryProfile(
            id = UUID.randomUUID().toString(),
            name = folderNameFromPath(cleanPath, cleanedUrl),
            serverUrl = cleanedUrl,
            password = passwordInput,
            folderUri = folderUri,
            folderPath = cleanPath,
            lastSyncMs = 0L,
        )
        val updated = libraries + newLib
        libraries = updated
        prefs.libraries = updated
        clearNewLibraryDraft()
        selectLibrary(newLib.id)
    }

    fun deleteLibrary(libraryId: String) {
        if (busy) return
        if (libraries.size <= 1) {
            postMessage("At least one library must remain.")
            return
        }
        val remaining = libraries.filterNot { it.id == libraryId }
        if (remaining.size == libraries.size) return

        libraries = remaining
        prefs.libraries = remaining
        runCatching { catalogDbFileFor(libraryId).delete() }

        if (activeLibraryId == libraryId) {
            val nextId = remaining.first().id
            prefs.activeLibraryId = nextId
            activeLibraryId = nextId
            Server.clearSession()
            tracks = emptyList()
            wantedPlaylists = emptyList()
            catalogSource = null
            localFiles = emptyMap()
            recordedTracks = emptyMap()
            recordedPlaylists = emptyMap()
            plan = null
            selectedSongIds = emptySet()
            attachFolderForActiveLibrary(showRevokedNotice = false)
            loadLibraryState(autoRefreshIfConfigured = true, silentRefresh = false)
        } else {
            postMessage("Library removed.")
        }
    }

    fun updateActiveLibraryCredentials(serverUrlInput: String, passwordInput: String) {
        if (busy) return
        val cleanedUrl = normaliseUrl(serverUrlInput)
        if (cleanedUrl.isBlank()) {
            postMessage("Server address cannot be blank.")
            return
        }
        val current = activeLibrary
        val updatedName = if (current.folderPath.isNotBlank()) {
            folderNameFromPath(current.folderPath, cleanedUrl)
        } else {
            folderNameFromPath("", cleanedUrl)
        }
        updateLibraryRecord(current.id) {
            it.copy(
                name = updatedName,
                serverUrl = cleanedUrl,
                password = passwordInput,
            )
        }
        Server.clearSession()
        updateStatus = UpdateStatus.Idle
        dismissedUpdateVersionCode = null
        postMessage("Saved settings for ${activeLibrary.name}.")
    }

    fun onFolderPicked(uri: Uri) {
        val displayPath = LocalFolder.extractDisplayPath(uri)
        val targetId = pendingFolderTargetId
        pendingFolderTargetId = null

        if (targetId == NEW_LIBRARY_DRAFT_ID) {
            draftNewLibraryFolderUri = uri.toString()
            draftNewLibraryFolderPath = displayPath
            return
        }

        val resolvedId = targetId ?: activeLibraryId
        val targetLib = libraries.firstOrNull { it.id == resolvedId } ?: return
        updateLibraryRecord(resolvedId) {
            it.copy(
                folderUri = uri.toString(),
                folderPath = displayPath,
                name = folderNameFromPath(displayPath, targetLib.serverUrl),
            )
        }
        if (resolvedId == activeLibraryId) {
            folder = LocalFolder(appContext, uri)
            selectedSongIds = emptySet()
            readFolder()
        } else {
            postMessage("Updated folder for ${folderNameFromPath(displayPath, targetLib.serverUrl)}.")
        }
    }

    private fun updateLibraryRecord(
        libraryId: String,
        transform: (LibraryProfile) -> LibraryProfile,
    ) {
        val updated = libraries.map { if (it.id == libraryId) transform(it) else it }
        libraries = updated
        prefs.libraries = updated
    }

    // ------------------------------------------------------------------------
    // Settings
    // ------------------------------------------------------------------------
    fun updatePreferDbCatalog(enabled: Boolean) {
        prefs.preferDbCatalog = enabled
        preferDbCatalog = enabled
    }

    fun updateUseRangeResume(enabled: Boolean) {
        prefs.useRangeResume = enabled
        useRangeResume = enabled
    }

    fun testConnection() = runExclusively("Testing connection") {
        val failure = withContext(Dispatchers.IO) { Server.testConnection(serverUrl, password) }
        postMessage(failure ?: "Connected to ${activeLibrary.name} ($serverUrl)")
    }

    // ------------------------------------------------------------------------
    // Selection helpers
    // ------------------------------------------------------------------------
    fun toggleTrackSelection(songId: String) {
        selectedSongIds = if (songId in selectedSongIds) {
            selectedSongIds - songId
        } else {
            selectedSongIds + songId
        }
    }

    fun selectAllNeededTracks() {
        selectedSongIds = plan?.toDownload?.map { it.songId }?.toSet() ?: emptySet()
    }

    fun clearTrackSelection() {
        selectedSongIds = emptySet()
    }

    // ------------------------------------------------------------------------
    // Catalog & Folder actions (Refresh = git fetch)
    // ------------------------------------------------------------------------
    fun refreshAll(silentOnSuccess: Boolean = false) = runExclusively("Refreshing ${activeLibrary.name}") {
        val libId = activeLibraryId
        val currentFolder = folder
        val (snapshot, source) = withContext(Dispatchers.IO) {
            fetchCatalog(libId, currentFolder)
        }
        tracks = snapshot.tracks
        wantedPlaylists = snapshot.playlists
        catalogSource = source
        selectedSongIds = emptySet()

        if (currentFolder != null) {
            val (files, recTracks, recPlaylists) = withContext(Dispatchers.IO) {
                syncStore.prepareForFolder(currentFolder)
                Triple(
                    currentFolder.listAll(),
                    syncStore.loadTracks(),
                    syncStore.loadPlaylists(),
                )
            }
            localFiles = files
            recordedTracks = recTracks
            recordedPlaylists = recPlaylists
        }
        recomputePlan()

        val p = plan
        val summaryText = if (p == null) {
            "Loaded ${snapshot.tracks.count { it.inSyncSet }} synced tracks (${source.label}). Choose a folder to diff."
        } else {
            val plChanges = p.playlistsToWrite.size + p.playlistsToRemove.size
            buildString {
                append("${activeLibrary.name}: ${p.syncTracks.size} in sync set (${source.label})")
                append(" · ${p.toDownload.size} download")
                if (p.toMove.isNotEmpty()) append(" · ${p.toMove.size} move")
                if (p.toRemoveTracks.isNotEmpty()) append(" · ${p.toRemoveTracks.size} remove")
                if (plChanges > 0) append(" · $plChanges playlist(s)")
            }
        }
        postMessage(summaryText, showSnackbar = !silentOnSuccess)

        if (!cancelRequested && password.isNotBlank()) {
            checkForAppUpdateInternal(silent = true)
        }
    }

    fun readFolder() = runExclusively("Scanning local folder") {
        val current = folder ?: run {
            postMessage("Choose a folder in Settings first.")
            return@runExclusively
        }
        val (scanned, recTracks, recPlaylists) = withContext(Dispatchers.IO) {
            syncStore.prepareForFolder(current)
            Triple(current.listAll(), syncStore.loadTracks(), syncStore.loadPlaylists())
        }
        localFiles = scanned
        recordedTracks = recTracks
        recordedPlaylists = recPlaylists
        recomputePlan()
        postMessage("${recTracks.size} synced track(s), ${recPlaylists.size} playlist(s) in ${current.displayPath}.")
    }

    private fun fetchCatalog(
        libraryId: String,
        currentFolder: LocalFolder?,
    ): Pair<ServerSnapshot, CatalogSource> {
        if (preferDbCatalog) {
            val dbResult = runCatching {
                val cachedDb = catalogDbFileFor(libraryId)
                val tempDb = File(appContext.cacheDir, "library_$libraryId.db.part")
                Server.downloadDatabase(serverUrl, password, tempDb) { received, _ ->
                    progressDetail = "library.db · ${formatSize(received)}"
                    !cancelRequested
                }
                if (tempDb.exists()) {
                    tempDb.copyTo(cachedDb, overwrite = true)
                    // Store library.db alongside the music in the SAF folder so they stay paired.
                    currentFolder?.writeCatalogDb(tempDb)
                    tempDb.delete()
                }
                LibraryDbReader.readSnapshot(cachedDb) to CatalogSource.SQLITE_DB
            }
            if (dbResult.isSuccess) return dbResult.getOrThrow()
        }
        val jsonTracks = Server.fetchTracks(serverUrl, password)
        return ServerSnapshot(tracks = jsonTracks, playlists = emptyList()) to CatalogSource.JSON_API
    }

    // ------------------------------------------------------------------------
    // Syncing tracks & playlists (Sync = git pull, Foreground Service)
    // ------------------------------------------------------------------------
    fun syncAll() {
        val p = plan
        if (p == null || !p.hasChanges) {
            postMessage("Nothing to sync—everything matches the server.")
            return
        }
        executeSync(
            downloads = p.toDownload,
            moves = p.toMove,
            removals = p.toRemoveTracks,
            playlistsWrite = p.playlistsToWrite,
            playlistsRemove = p.playlistsToRemove,
            label = "Syncing ${activeLibrary.name}",
        )
    }

    fun downloadSelectedTracks() {
        val selected = tracks.filter { it.songId in selectedSongIds && it.inSyncSet }
        if (selected.isEmpty()) {
            postMessage("Select at least one track first.")
            return
        }
        executeSync(
            downloads = selected,
            moves = emptyList(),
            removals = emptyList(),
            playlistsWrite = emptyList(),
            playlistsRemove = emptyList(),
            label = "Downloading selected",
        )
    }

    fun downloadSingleTrack(track: Track) {
        executeSync(
            downloads = listOf(track),
            moves = emptyList(),
            removals = emptyList(),
            playlistsWrite = emptyList(),
            playlistsRemove = emptyList(),
            label = "Downloading track",
        )
    }

    private fun executeSync(
        downloads: List<Track>,
        moves: List<TrackMove>,
        removals: List<SyncedTrackRecord>,
        playlistsWrite: List<WantedPlaylist>,
        playlistsRemove: List<SyncedPlaylistRecord>,
        label: String,
    ) = runExclusively(label, useForegroundService = true) {
        val libId = activeLibraryId
        val current = folder ?: run {
            postMessage("Choose a music folder for ${activeLibrary.name} in Settings first.")
            return@runExclusively
        }

        val totalSteps = removals.size + moves.size + downloads.size +
            playlistsWrite.size + playlistsRemove.size
        progressTotal = totalSteps
        progressDone = 0

        var downloaded = 0
        var moved = 0
        var removed = 0
        var playlistsUpdated = 0
        var failed = 0
        val problems = ArrayList<String>()
        val emptyDirCandidates = HashSet<String>()
        var opsSinceFlush = 0

        withContext(Dispatchers.IO) {
            syncStore.prepareForFolder(current)
        }

        try {
            // 1. Remove tracks that left the sync set (owned files only).
            for (rec in removals) {
                if (cancelRequested) break
                progressDetail = "Removing ${rec.path}"
                updateNotification(label, progressDone, totalSteps, progressDetail)
                val ok = withContext(Dispatchers.IO) {
                    val deleted = current.deleteByRelPath(rec.path)
                    if (deleted || !localFiles.containsKey(rec.path)) {
                        syncStore.deleteTrack(rec.songId)
                        rec.path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }
                            ?.let(emptyDirCandidates::add)
                        true
                    } else {
                        false
                    }
                }
                if (ok) {
                    removed++
                    opsSinceFlush++
                } else {
                    failed++
                    if (problems.size < 5) problems.add("Remove ${rec.path}: failed")
                }
                progressDone++
                if (opsSinceFlush >= 10) {
                    withContext(Dispatchers.IO) { syncStore.flushToFolder(current) }
                    opsSinceFlush = 0
                }
            }

            // 2. Move/rename tracks whose song_id + sha256 match but path changed.
            val pendingMoves = ArrayDeque(moves)
            val stagedCycleMoves = ArrayList<Pair<Track, File>>()
            var deferredStreak = 0
            while (pendingMoves.isNotEmpty() && !cancelRequested) {
                val move = pendingMoves.removeFirst()
                val blockedByAnotherSource = pendingMoves.any { it.fromPath == move.track.path }
                if (blockedByAnotherSource && deferredStreak <= pendingMoves.size) {
                    pendingMoves.addLast(move)
                    deferredStreak++
                    continue
                }
                deferredStreak = 0

                val stillInCycle = pendingMoves.any { it.fromPath == move.track.path }
                progressDetail = "Moving ${move.track.display}"
                updateNotification(label, progressDone, totalSteps, progressDetail)

                try {
                    withContext(Dispatchers.IO) {
                        if (stillInCycle) {
                            val staging = File(appContext.cacheDir, "partials/${move.track.songId}.move")
                            staging.parentFile?.mkdirs()
                            val tempLocal = current.listAll()[move.fromPath]
                                ?: throw IllegalStateException("Missing source file for move")
                            val tempUri = DocumentsContract.buildDocumentUriUsingTree(
                                current.treeUri, tempLocal.documentId
                            )
                            appContext.contentResolver.openInputStream(tempUri)?.use { input ->
                                staging.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                            } ?: throw IllegalStateException("Could not read ${move.fromPath}")
                            current.delete(tempLocal)
                            stagedCycleMoves.add(move.track to staging)
                            move.fromPath.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }
                                ?.let(emptyDirCandidates::add)
                        } else {
                            current.moveFile(move.fromPath, move.track.path)
                            val recordedSha = move.track.sha256
                                ?: recordedTracks[move.track.songId]?.sha256
                                ?: ""
                            val recordedSize = if (move.track.sizeBytes > 0L) move.track.sizeBytes
                            else recordedTracks[move.track.songId]?.sizeBytes ?: 0L
                            syncStore.upsertTrack(move.track.songId, move.track.path, recordedSha, recordedSize)
                            move.fromPath.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }
                                ?.let(emptyDirCandidates::add)
                            moved++
                            opsSinceFlush++
                        }
                    }
                } catch (error: Exception) {
                    failed++
                    if (problems.size < 5) {
                        problems.add("Move ${move.track.display}: ${error.message ?: "failed"}")
                    }
                }
                if (!stillInCycle) progressDone++
                if (opsSinceFlush >= 10) {
                    withContext(Dispatchers.IO) { syncStore.flushToFolder(current) }
                    opsSinceFlush = 0
                }
            }

            for ((track, staging) in stagedCycleMoves) {
                progressDetail = "Moving ${track.display}"
                updateNotification(label, progressDone, totalSteps, progressDetail)
                try {
                    withContext(Dispatchers.IO) {
                        current.writeFile(track.path, staging)
                        staging.delete()
                        val recordedSha = track.sha256
                            ?: recordedTracks[track.songId]?.sha256
                            ?: ""
                        val recordedSize = if (track.sizeBytes > 0L) track.sizeBytes
                        else recordedTracks[track.songId]?.sizeBytes ?: 0L
                        syncStore.upsertTrack(track.songId, track.path, recordedSha, recordedSize)
                    }
                    moved++
                    opsSinceFlush++
                } catch (error: Exception) {
                    failed++
                    if (problems.size < 5) {
                        problems.add("Move ${track.display}: ${error.message ?: "failed"}")
                    }
                }
                progressDone++
            }

            // 3. Download new or hash-changed tracks.
            val partialDir = File(appContext.cacheDir, "partials").apply { mkdirs() }
            for (track in downloads) {
                if (cancelRequested) break
                progressDetail = track.display
                updateNotification(label, progressDone, totalSteps, progressDetail)

                val partFile = File(partialDir, "${track.songId}.part")
                try {
                    withContext(Dispatchers.IO) {
                        Server.downloadTrack(
                            baseUrl = serverUrl,
                            password = password,
                            track = track,
                            destination = partFile,
                            allowResume = useRangeResume,
                        ) { received, total ->
                            val sizeInfo = if (total > 0) {
                                "${formatSize(received)} / ${formatSize(total)}"
                            } else {
                                formatSize(received)
                            }
                            progressDetail = "${track.display} ($sizeInfo)"
                            !cancelRequested
                        }

                        if (track.sizeBytes > 0L && partFile.length() != track.sizeBytes) {
                            partFile.delete()
                            throw IllegalStateException(
                                "Size mismatch (${partFile.length()} vs ${track.sizeBytes})"
                            )
                        }

                        progressDetail = "Verifying ${track.display}"
                        val actualHash = sha256Hex(partFile)
                        if (!track.sha256.isNullOrBlank() &&
                            !actualHash.equals(track.sha256, ignoreCase = true)
                        ) {
                            partFile.delete()
                            throw IllegalStateException("SHA-256 mismatch")
                        }

                        current.writeFile(track.path, partFile)
                        syncStore.upsertTrack(
                            songId = track.songId,
                            path = track.path,
                            sha256 = track.sha256 ?: actualHash,
                            sizeBytes = partFile.length(),
                        )
                        partFile.delete()
                    }
                    downloaded++
                    opsSinceFlush++
                } catch (error: Exception) {
                    if (cancelRequested || error.message == "Cancelled.") {
                        partFile.delete()
                        break
                    }
                    failed++
                    if (problems.size < 5) {
                        problems.add("${track.display}: ${error.message ?: "failed"}")
                    }
                }
                progressDone++
                if (opsSinceFlush >= 10) {
                    withContext(Dispatchers.IO) { syncStore.flushToFolder(current) }
                    opsSinceFlush = 0
                }
            }

            // 4. Remove playlists that are no longer synced.
            for (pl in playlistsRemove) {
                if (cancelRequested) break
                progressDetail = "Removing ${pl.file}"
                updateNotification(label, progressDone, totalSteps, progressDetail)
                withContext(Dispatchers.IO) {
                    val deleted = current.deleteByRelPath(pl.file)
                    if (deleted || !localFiles.containsKey(pl.file)) {
                        syncStore.deletePlaylist(pl.file)
                        pl.file.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }
                            ?.let(emptyDirCandidates::add)
                    }
                }
                playlistsUpdated++
                opsSinceFlush++
                progressDone++
            }

            // 5. Write new or updated `.m3u8` playlists.
            for (pl in playlistsWrite) {
                if (cancelRequested) break
                progressDetail = pl.file
                updateNotification(label, progressDone, totalSteps, progressDetail)
                try {
                    withContext(Dispatchers.IO) {
                        current.writeBytes(pl.file, pl.content.toByteArray(Charsets.UTF_8))
                        syncStore.upsertPlaylist(pl.file, pl.sha256)
                    }
                    playlistsUpdated++
                    opsSinceFlush++
                } catch (error: Exception) {
                    failed++
                    if (problems.size < 5) {
                        problems.add("Playlist ${pl.name}: ${error.message ?: "failed"}")
                    }
                }
                progressDone++
            }

            // 6. Prune empty subfolders created/left behind after moves & deletes.
            if (emptyDirCandidates.isNotEmpty() && !cancelRequested) {
                progressDetail = "Cleaning empty folders"
                withContext(Dispatchers.IO) {
                    current.pruneEmptyDirectories(emptyDirCandidates)
                }
            }
        } finally {
            withContext(Dispatchers.IO) {
                runCatching { syncStore.flushToFolder(current) }
            }
        }

        val (files, recTracks, recPlaylists) = withContext(Dispatchers.IO) {
            Triple(current.listAll(), syncStore.loadTracks(), syncStore.loadPlaylists())
        }
        localFiles = files
        recordedTracks = recTracks
        recordedPlaylists = recPlaylists
        recomputePlan()
        selectedSongIds = emptySet()

        if (!cancelRequested && (downloaded > 0 || moved > 0 || removed > 0 || playlistsUpdated > 0)) {
            val now = System.currentTimeMillis()
            updateLibraryRecord(libId) { it.copy(lastSyncMs = now) }
        }

        val summary = buildString {
            if (cancelRequested) {
                append("Cancelled ($downloaded downloaded, $moved moved, $removed removed)")
            } else {
                val parts = ArrayList<String>()
                if (downloads.isNotEmpty()) parts.add("$downloaded/${downloads.size} downloaded")
                if (moves.isNotEmpty()) parts.add("$moved/${moves.size} moved")
                if (removals.isNotEmpty()) parts.add("$removed/${removals.size} removed")
                if (playlistsWrite.isNotEmpty() || playlistsRemove.isNotEmpty()) {
                    parts.add("$playlistsUpdated playlist(s) updated")
                }
                append(if (parts.isEmpty()) "In sync" else parts.joinToString(", "))
            }
            if (failed > 0) {
                append(", $failed failed")
                problems.forEach { append("\n  • ").append(it) }
            }
        }
        postMessage(summary)
    }

    private fun updateNotification(label: String, done: Int, total: Int, detail: String) {
        SyncService.startOrUpdate(
            appContext,
            title = label,
            detail = "${done + 1}/$total · $detail",
            done = done,
            total = total,
        )
    }

    // ------------------------------------------------------------------------
    // Local audit utility
    // ------------------------------------------------------------------------
    fun verifyAll() = runExclusively("Verifying SHA-256", useForegroundService = true) {
        val current = folder ?: run {
            postMessage("Choose a folder in Settings first.")
            return@runExclusively
        }
        val checkable = recordedTracks.values.filter {
            it.sha256.isNotBlank() && localFiles.containsKey(it.path)
        }
        if (checkable.isEmpty()) {
            postMessage("Nothing to verify yet. Sync some tracks first.")
            return@runExclusively
        }

        progressTotal = checkable.size
        progressDone = 0
        var matched = 0
        val mismatched = ArrayList<String>()

        for (rec in checkable) {
            if (cancelRequested) break
            progressDetail = rec.path
            updateNotification("Verifying SHA-256", progressDone, checkable.size, rec.path)
            val local = localFiles[rec.path]
            if (local != null) {
                val digest = withContext(Dispatchers.IO) { current.sha256(local) }
                if (digest != null && digest.equals(rec.sha256, ignoreCase = true)) {
                    matched++
                } else if (mismatched.size < 20) {
                    mismatched.add(rec.path)
                }
            }
            progressDone++
        }

        postMessage(
            buildString {
                append("Verified: $matched of ${checkable.size} match")
                if (mismatched.isNotEmpty()) {
                    append("\nMismatched:")
                    mismatched.forEach { append("\n  • ").append(it) }
                }
                if (cancelRequested) append("\n(stopped early)")
            }
        )
    }

    // ------------------------------------------------------------------------
    // App self-update
    // ------------------------------------------------------------------------
    fun dismissUpdateBanner(versionCode: Long) {
        dismissedUpdateVersionCode = versionCode
    }

    fun checkForAppUpdate() {
        if (busy) return
        checkForAppUpdateInternal(silent = false)
    }

    private fun checkForAppUpdateInternal(silent: Boolean) {
        if (password.isBlank()) {
            if (!silent) {
                updateStatus = UpdateStatus.Error("Set a server password first.")
            }
            return
        }
        if (!silent) {
            updateStatus = UpdateStatus.Checking
        }
        val targetUrl = serverUrl
        val targetPassword = password
        scope.launch {
            try {
                val remote = withContext(Dispatchers.IO) {
                    Server.fetchAppVersion(targetUrl, targetPassword)
                }
                if (remote == null) {
                    updateStatus = UpdateStatus.NoneOnServer
                    return@launch
                }
                if (remote.versionCode <= installedVersion.versionCode) {
                    updateStatus = UpdateStatus.UpToDate(installedVersion, remote)
                    return@launch
                }

                // Reuse already-verified cached APK if present for this exact version.
                val cachedApk = AppUpdater.updateFile(appContext, remote)
                val alreadyVerified = withContext(Dispatchers.IO) {
                    cachedApk.exists() &&
                        (remote.sizeBytes <= 0L || cachedApk.length() == remote.sizeBytes) &&
                        (remote.sha256.isNullOrBlank() || sha256Hex(cachedApk).equals(remote.sha256, ignoreCase = true))
                }
                updateStatus = if (alreadyVerified) {
                    UpdateStatus.ReadyToInstall(remote, cachedApk)
                } else {
                    UpdateStatus.Available(installedVersion, remote)
                }
            } catch (error: Exception) {
                if (!silent) {
                    updateStatus = UpdateStatus.Error(error.message ?: "Update check failed.")
                }
            }
        }
    }

    fun downloadUpdateApk(remote: AppVersionInfo) = runExclusively("Downloading app update") {
        val apkFile = AppUpdater.updateFile(appContext, remote)
        progressTotal = 1
        progressDone = 0
        withContext(Dispatchers.IO) {
            Server.downloadApk(
                versionCode = remote.versionCode,
                expectedSize = remote.sizeBytes,
                baseUrl = serverUrl,
                password = password,
                destination = apkFile,
            ) { received, total ->
                progressDetail = if (total > 0) {
                    "v${remote.versionName} · ${formatSize(received)} / ${formatSize(total)}"
                } else {
                    "v${remote.versionName} · ${formatSize(received)}"
                }
                !cancelRequested
            }

            if (remote.sizeBytes > 0L && apkFile.length() != remote.sizeBytes) {
                apkFile.delete()
                throw IllegalStateException("APK size mismatch (${apkFile.length()} vs ${remote.sizeBytes})")
            }

            if (!remote.sha256.isNullOrBlank()) {
                progressDetail = "Verifying APK SHA-256"
                val actualHash = sha256Hex(apkFile)
                if (!actualHash.equals(remote.sha256, ignoreCase = true)) {
                    apkFile.delete()
                    throw IllegalStateException("APK SHA-256 verification failed")
                }
            }

            AppUpdater.cleanupOtherUpdates(appContext, apkFile)
        }
        progressDone = 1
        updateStatus = UpdateStatus.ReadyToInstall(remote, apkFile)
        postMessage("Update v${remote.versionName} verified and ready to install.")
    }

    fun installDownloadedApk(apkFile: File) {
        if (!apkFile.exists()) {
            postMessage("Downloaded APK is missing—please download it again.")
            updateStatus = UpdateStatus.Idle
            return
        }
        if (!AppUpdater.canInstallPackages(appContext)) {
            pendingInstallApkFile = apkFile
            postMessage("Allow 'Install unknown apps' for Music Sync to install updates.")
            try {
                appContext.startActivity(AppUpdater.buildUnknownSourcesIntent(appContext))
            } catch (error: Exception) {
                postMessage("Open Settings to allow unknown apps: ${error.message}")
            }
            return
        }
        pendingInstallApkFile = null
        try {
            val intent = AppUpdater.buildInstallIntent(appContext, apkFile)
            appContext.startActivity(intent)
        } catch (error: Exception) {
            postMessage("Could not launch installer: ${error.message}")
        }
    }

    fun resumePendingInstallIfPermitted() {
        val pending = pendingInstallApkFile ?: return
        if (AppUpdater.canInstallPackages(appContext)) {
            pendingInstallApkFile = null
            installDownloadedApk(pending)
        }
    }

    fun cancel() {
        cancelRequested = true
        activity = "Stopping…"
    }

    // ------------------------------------------------------------------------
    // Plumbing
    // ------------------------------------------------------------------------
    private fun recomputePlan() {
        plan = if (tracks.isEmpty() && wantedPlaylists.isEmpty() && recordedTracks.isEmpty() && recordedPlaylists.isEmpty()) {
            null
        } else {
            SyncPlan.build(
                serverTracks = tracks,
                wantedPlaylists = wantedPlaylists,
                recordedTracks = recordedTracks,
                recordedPlaylists = recordedPlaylists,
                localFiles = localFiles,
            )
        }
    }

    private fun runExclusively(
        label: String,
        useForegroundService: Boolean = false,
        block: suspend () -> Unit,
    ) {
        if (busy) return
        cancelRequested = false
        activity = label
        progressDone = 0
        progressTotal = 0
        progressDetail = ""

        if (useForegroundService) {
            SyncService.startOrUpdate(appContext, label, "Starting…", 0, 0)
        }

        runningJob = scope.launch {
            try {
                block()
            } catch (error: Exception) {
                postMessage(error.message ?: error.javaClass.simpleName)
            } finally {
                if (useForegroundService) {
                    SyncService.stop(appContext)
                }
                activity = null
                progressDetail = ""
                cancelRequested = false
            }
        }
    }
}

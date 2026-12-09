package com.example.music_f1forhelp_dev

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.music_f1forhelp_dev.data.AppUpdater
import com.example.music_f1forhelp_dev.data.AppVersionInfo
import com.example.music_f1forhelp_dev.data.CatalogSource
import com.example.music_f1forhelp_dev.data.InstalledAppVersion
import com.example.music_f1forhelp_dev.data.LibraryDbReader
import com.example.music_f1forhelp_dev.data.LocalFile
import com.example.music_f1forhelp_dev.data.LocalFolder
import com.example.music_f1forhelp_dev.data.Prefs
import com.example.music_f1forhelp_dev.data.Server
import com.example.music_f1forhelp_dev.data.SyncPlan
import com.example.music_f1forhelp_dev.data.Track
import com.example.music_f1forhelp_dev.data.formatSize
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

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data class UpToDate(val current: InstalledAppVersion) : UpdateStatus
    data class Available(val current: InstalledAppVersion, val remote: AppVersionInfo) : UpdateStatus
    data class ReadyToInstall(val remote: AppVersionInfo, val apkFile: File) : UpdateStatus
    data class Error(val message: String) : UpdateStatus
}

object AppState {

    private lateinit var appContext: Context
    private lateinit var prefs: Prefs

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var runningJob: Job? = null

    @Volatile
    private var cancelRequested = false

    // ---- settings -----------------------------------------------------------
    var serverUrl by mutableStateOf(Prefs.DEFAULT_SERVER_URL)
        private set
    var savedUrls by mutableStateOf(Prefs.DEFAULT_URLS)
        private set
    var password by mutableStateOf("")
        private set
    var folder by mutableStateOf<LocalFolder?>(null)
        private set
    var preferDbCatalog by mutableStateOf(true)
        private set
    var useRangeResume by mutableStateOf(true)
        private set
    var lastSyncMs by mutableLongStateOf(0L)
        private set

    // ---- catalog & local state ----------------------------------------------
    var tracks by mutableStateOf<List<Track>>(emptyList())
        private set
    var catalogSource by mutableStateOf<CatalogSource?>(null)
        private set
    var localFiles by mutableStateOf<Map<String, LocalFile>>(emptyMap())
        private set
    var plan by mutableStateOf<SyncPlan?>(null)
        private set

    // ---- selection state ----------------------------------------------------
    var selectedTrackIds by mutableStateOf<Set<Long>>(emptySet())
        private set
    var selectedExtraPaths by mutableStateOf<Set<String>>(emptySet())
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

    val busy: Boolean get() = activity != null

    fun initialise(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        prefs = Prefs(appContext)
        serverUrl = prefs.serverUrl
        savedUrls = prefs.savedUrls
        password = prefs.password
        preferDbCatalog = prefs.preferDbCatalog
        useRangeResume = prefs.useRangeResume
        lastSyncMs = prefs.lastSyncMs
        installedVersion = AppUpdater.getInstalledVersion(appContext)
        updateStatus = UpdateStatus.Idle

        folder = LocalFolder.fromSaved(appContext, prefs.folderUri)
        if (folder == null && prefs.folderUri != null) {
            postMessage("Folder access was revoked—please choose your music folder again.")
            prefs.folderUri = null
        }

        // Load cached library.db and scan the local folder together on startup so
        // the initial diff reflects what is actually on the device.
        loadStartupState()
    }

    fun consumeMessage() {
        message = null
    }

    private fun postMessage(text: String) {
        message = text
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        activityLog = (listOf("[$stamp] $text") + activityLog).take(40)
    }

    private fun loadStartupState() {
        val cachedDb = File(appContext.filesDir, "library.db")
        val currentFolder = folder
        if ((!cachedDb.exists() || cachedDb.length() == 0L) && currentFolder == null) return

        scope.launch {
            val loadedTracks = if (cachedDb.exists() && cachedDb.length() > 0L) {
                withContext(Dispatchers.IO) {
                    runCatching { LibraryDbReader.readTracks(cachedDb) }.getOrNull()
                }
            } else null

            val scannedLocal = if (currentFolder != null) {
                withContext(Dispatchers.IO) {
                    runCatching { currentFolder.listAll() }.getOrNull()
                }
            } else null

            if (loadedTracks != null && tracks.isEmpty()) {
                tracks = loadedTracks
                catalogSource = CatalogSource.SQLITE_DB
            }
            if (scannedLocal != null && localFiles.isEmpty()) {
                localFiles = scannedLocal
            }
            recomputePlan()
        }
    }

    // ------------------------------------------------------------------------
    // Settings
    // ------------------------------------------------------------------------
    fun useServerUrl(url: String) {
        val cleaned = com.example.music_f1forhelp_dev.data.normaliseUrl(url)
        if (cleaned.isBlank()) {
            postMessage("Server address cannot be blank.")
            return
        }
        prefs.serverUrl = cleaned
        serverUrl = prefs.serverUrl
        Server.clearSession()
        postMessage("Using $serverUrl")
    }

    fun rememberCurrentUrl() {
        prefs.rememberUrl(serverUrl)
        savedUrls = prefs.savedUrls
        postMessage("Saved $serverUrl")
    }

    fun forgetUrl(url: String) {
        prefs.forgetUrl(url)
        savedUrls = prefs.savedUrls
    }

    fun savePassword(value: String) {
        prefs.password = value
        password = value
        Server.clearSession()
        postMessage(if (value.isEmpty()) "Password cleared." else "Password saved.")
    }

    fun updatePreferDbCatalog(enabled: Boolean) {
        prefs.preferDbCatalog = enabled
        preferDbCatalog = enabled
    }

    fun updateUseRangeResume(enabled: Boolean) {
        prefs.useRangeResume = enabled
        useRangeResume = enabled
    }

    fun useFolder(uri: Uri) {
        prefs.folderUri = uri.toString()
        folder = LocalFolder(appContext, uri)
        selectedExtraPaths = emptySet()
        readFolder()
    }

    fun testConnection() = runExclusively("Testing connection") {
        val failure = withContext(Dispatchers.IO) { Server.testConnection(serverUrl, password) }
        postMessage(failure ?: "Connected to $serverUrl")
    }

    // ------------------------------------------------------------------------
    // Selection helpers
    // ------------------------------------------------------------------------
    fun toggleTrackSelection(trackId: Long) {
        selectedTrackIds = if (trackId in selectedTrackIds) {
            selectedTrackIds - trackId
        } else {
            selectedTrackIds + trackId
        }
    }

    fun selectAllNeededTracks() {
        val needed = plan?.toDownload?.map { it.id }?.toSet() ?: emptySet()
        selectedTrackIds = needed
    }

    fun clearTrackSelection() {
        selectedTrackIds = emptySet()
    }

    fun toggleExtraSelection(relPath: String) {
        selectedExtraPaths = if (relPath in selectedExtraPaths) {
            selectedExtraPaths - relPath
        } else {
            selectedExtraPaths + relPath
        }
    }

    fun clearExtraSelection() {
        selectedExtraPaths = emptySet()
    }

    // ------------------------------------------------------------------------
    // Catalog & Folder actions
    // ------------------------------------------------------------------------
    fun refreshAll() = runExclusively("Refreshing catalog & folder") {
        val (loadedTracks, source) = withContext(Dispatchers.IO) {
            fetchCatalog()
        }
        tracks = loadedTracks
        catalogSource = source
        selectedTrackIds = emptySet()

        val currentFolder = folder
        if (currentFolder != null) {
            localFiles = withContext(Dispatchers.IO) { currentFolder.listAll() }
        }
        recomputePlan()

        val p = plan
        postMessage(
            if (p == null) "Loaded ${loadedTracks.size} tracks (${source.label}). Choose a folder to diff."
            else "${loadedTracks.size} on server (${source.label}) · ${p.missing.size} missing · ${p.changed.size} changed · ${p.extra.size} to remove"
        )
    }

    fun readFolder() = runExclusively("Scanning local folder") {
        val current = folder ?: run {
            postMessage("Choose a folder in Settings first.")
            return@runExclusively
        }
        val scanned = withContext(Dispatchers.IO) { current.listAll() }
        localFiles = scanned
        selectedExtraPaths = emptySet()
        recomputePlan()
        postMessage("${scanned.size} files in ${current.displayPath}.")
    }

    private fun fetchCatalog(): Pair<List<Track>, CatalogSource> {
        if (preferDbCatalog) {
            val dbResult = runCatching {
                val cachedDb = File(appContext.filesDir, "library.db")
                val tempDb = File(appContext.cacheDir, "library.db.part")
                Server.downloadDatabase(serverUrl, password, tempDb) { received, _ ->
                    progressDetail = "library.db · ${formatSize(received)}"
                    !cancelRequested
                }
                if (tempDb.exists()) {
                    tempDb.copyTo(cachedDb, overwrite = true)
                    folder?.writeFile("library.db", tempDb)
                    tempDb.delete()
                }
                LibraryDbReader.readTracks(cachedDb) to CatalogSource.SQLITE_DB
            }
            if (dbResult.isSuccess) return dbResult.getOrThrow()
        }
        val jsonTracks = Server.fetchTracks(serverUrl, password)
        return jsonTracks to CatalogSource.JSON_API
    }

    // ------------------------------------------------------------------------
    // Syncing tracks (Foreground Service)
    // ------------------------------------------------------------------------
    fun syncMissingAndChanged() {
        val currentPlan = plan
        val queue = currentPlan?.toDownload ?: emptyList()
        val extras = currentPlan?.extra ?: emptyList()
        if (queue.isEmpty() && extras.isEmpty()) {
            postMessage("Nothing to sync—everything matches the server.")
            return
        }
        syncChanges(queue, extras, label = "Syncing music")
    }

    fun downloadSelectedTracks() {
        val selected = tracks.filter { it.id in selectedTrackIds }
        if (selected.isEmpty()) {
            postMessage("Select at least one track first.")
            return
        }
        syncChanges(selected, emptyList(), label = "Downloading selected")
    }

    fun downloadSingleTrack(track: Track) {
        syncChanges(listOf(track), emptyList(), label = "Downloading track")
    }

    private fun syncChanges(
        queue: List<Track>,
        extrasToDelete: List<LocalFile>,
        label: String,
    ) =
        runExclusively(label, useForegroundService = true) {
            val current = folder ?: run {
                postMessage("Choose a music folder in Settings first.")
                return@runExclusively
            }

            val totalSteps = queue.size + extrasToDelete.size
            progressTotal = totalSteps
            progressDone = 0
            var copied = 0
            var deleted = 0
            var failed = 0
            val problems = ArrayList<String>()

            val partialDir = File(appContext.cacheDir, "partials").apply { mkdirs() }

            for (track in queue) {
                if (cancelRequested) break
                progressDetail = track.display
                SyncService.startOrUpdate(
                    appContext,
                    title = label,
                    detail = "${progressDone + 1}/$totalSteps · ${track.display}",
                    done = progressDone,
                    total = totalSteps,
                )

                val partFile = File(partialDir, "${track.id}.part")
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
                        if (!track.sha256.isNullOrBlank()) {
                            progressDetail = "Verifying ${track.display}"
                            val actualHash = sha256Hex(partFile)
                            if (!actualHash.equals(track.sha256, ignoreCase = true)) {
                                partFile.delete()
                                throw IllegalStateException("SHA-256 mismatch")
                            }
                        }
                        current.writeFile(track.filePath, partFile)
                        partFile.delete()
                    }
                    copied++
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
            }

            for (extra in extrasToDelete) {
                if (cancelRequested) break
                progressDetail = "Removing ${extra.relPath}"
                SyncService.startOrUpdate(
                    appContext,
                    title = label,
                    detail = "${progressDone + 1}/$totalSteps · Removing ${extra.relPath}",
                    done = progressDone,
                    total = totalSteps,
                )
                val ok = withContext(Dispatchers.IO) { current.delete(extra) }
                if (ok) deleted++ else failed++
                progressDone++
            }

            localFiles = withContext(Dispatchers.IO) { current.listAll() }
            recomputePlan()
            selectedTrackIds = emptySet()

            if (!cancelRequested && (copied > 0 || deleted > 0)) {
                val now = System.currentTimeMillis()
                prefs.lastSyncMs = now
                lastSyncMs = now
            }

            val summary = buildString {
                if (cancelRequested) {
                    append("Cancelled ($copied downloaded, $deleted removed)")
                } else {
                    val parts = ArrayList<String>()
                    if (queue.isNotEmpty()) parts.add("$copied/${queue.size} downloaded")
                    if (extrasToDelete.isNotEmpty()) parts.add("$deleted/${extrasToDelete.size} removed")
                    append(if (parts.isEmpty()) "In sync" else parts.joinToString(", "))
                }
                if (failed > 0) {
                    append(", $failed failed")
                    problems.forEach { append("\n  • ").append(it) }
                }
            }
            postMessage(summary)
        }

    // ------------------------------------------------------------------------
    // Local folder utilities
    // ------------------------------------------------------------------------
    fun deleteSelectedExtras() = runExclusively("Removing extra files") {
        val current = folder ?: return@runExclusively
        val extras = plan?.extra?.filter { it.relPath in selectedExtraPaths } ?: emptyList()
        if (extras.isEmpty()) {
            postMessage("No extra files selected.")
            return@runExclusively
        }

        progressTotal = extras.size
        progressDone = 0
        var deleted = 0

        for (file in extras) {
            if (cancelRequested) break
            progressDetail = file.relPath
            val ok = withContext(Dispatchers.IO) { current.delete(file) }
            if (ok) deleted++
            progressDone++
        }

        localFiles = withContext(Dispatchers.IO) { current.listAll() }
        selectedExtraPaths = emptySet()
        recomputePlan()
        postMessage("Removed $deleted of ${extras.size} extra file(s).")
    }

    fun verifyAll() = runExclusively("Verifying SHA-256", useForegroundService = true) {
        val current = folder ?: run {
            postMessage("Choose a folder in Settings first.")
            return@runExclusively
        }
        val checkable = tracks.filter { !it.sha256.isNullOrBlank() && localFiles.containsKey(it.filePath) }
        if (checkable.isEmpty()) {
            postMessage("Nothing to verify. Refresh catalog & scan the folder first.")
            return@runExclusively
        }

        progressTotal = checkable.size
        progressDone = 0
        var matched = 0
        val mismatched = ArrayList<String>()

        for (track in checkable) {
            if (cancelRequested) break
            progressDetail = track.display
            SyncService.startOrUpdate(
                appContext,
                title = "Verifying SHA-256",
                detail = "${progressDone + 1}/${checkable.size} · ${track.display}",
                done = progressDone,
                total = checkable.size,
            )
            val local = localFiles[track.filePath]
            if (local != null) {
                val digest = withContext(Dispatchers.IO) { current.sha256(local) }
                if (digest != null && digest.equals(track.sha256, ignoreCase = true)) {
                    matched++
                } else if (mismatched.size < 20) {
                    mismatched.add(track.filePath)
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
    fun checkForAppUpdate() {
        if (busy) return
        updateStatus = UpdateStatus.Checking
        scope.launch {
            try {
                val remote = withContext(Dispatchers.IO) {
                    Server.fetchAppVersion(serverUrl, password)
                }
                updateStatus = if (remote.versionCode > installedVersion.versionCode) {
                    UpdateStatus.Available(installedVersion, remote)
                } else {
                    UpdateStatus.UpToDate(installedVersion)
                }
            } catch (error: Exception) {
                updateStatus = UpdateStatus.Error(error.message ?: "Update check failed.")
            }
        }
    }

    fun downloadUpdateApk(remote: AppVersionInfo) = runExclusively("Downloading app update") {
        val apkFile = AppUpdater.updateFile(appContext)
        progressTotal = 1
        progressDone = 0
        withContext(Dispatchers.IO) {
            Server.downloadApk(
                apkUrl = remote.apkUrl,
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
        }
        progressDone = 1
        updateStatus = UpdateStatus.ReadyToInstall(remote, apkFile)
        postMessage("Update v${remote.versionName} downloaded and ready to install.")
    }

    fun installDownloadedApk(apkFile: File) {
        try {
            val intent = AppUpdater.buildInstallIntent(appContext, apkFile)
            appContext.startActivity(intent)
        } catch (error: Exception) {
            postMessage("Could not launch installer: ${error.message}")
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
        plan = if (tracks.isEmpty() && localFiles.isEmpty()) null
        else SyncPlan.build(tracks, localFiles)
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

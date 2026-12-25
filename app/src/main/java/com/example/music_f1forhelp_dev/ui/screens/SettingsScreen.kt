package com.example.music_f1forhelp_dev.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.music_f1forhelp_dev.AppState
import com.example.music_f1forhelp_dev.UpdateStatus
import com.example.music_f1forhelp_dev.data.LibraryProfile
import com.example.music_f1forhelp_dev.data.Prefs
import com.example.music_f1forhelp_dev.data.folderNameFromPath
import com.example.music_f1forhelp_dev.data.formatSize
import com.example.music_f1forhelp_dev.ui.components.SectionHeader
import com.example.music_f1forhelp_dev.ui.components.StatusPill
import com.example.music_f1forhelp_dev.ui.components.middleEllipsis

@Composable
fun SettingsScreen(onPickFolderFor: (targetId: String) -> Unit) {
    val active = AppState.activeLibrary
    var urlDraft by remember(active.id, active.serverUrl) { mutableStateOf(active.serverUrl) }
    var passwordDraft by remember(active.id, active.password) { mutableStateOf(active.password) }

    var showAddDialog by remember { mutableStateOf(false) }
    var newUrlDraft by remember { mutableStateOf(Prefs.DEFAULT_SERVER_URL) }
    var newPasswordDraft by remember { mutableStateOf("") }
    var libraryPendingDelete by remember { mutableStateOf<LibraryProfile?>(null) }

    if (showAddDialog) {
        val draftPath = AppState.draftNewLibraryFolderPath
        val derivedName = folderNameFromPath(draftPath, newUrlDraft)
        AlertDialog(
            onDismissRequest = {
                showAddDialog = false
                AppState.clearNewLibraryDraft()
            },
            title = { Text("Add Library") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Name: $derivedName",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    OutlinedTextField(
                        value = newUrlDraft,
                        onValueChange = { newUrlDraft = it },
                        label = { Text("Server URL") },
                        placeholder = { Text(Prefs.DEFAULT_SERVER_URL) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newPasswordDraft,
                        onValueChange = { newPasswordDraft = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = if (draftPath.isNotBlank()) "Folder: $draftPath" else "Folder: Not chosen yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    OutlinedButton(
                        onClick = { onPickFolderFor(AppState.NEW_LIBRARY_DRAFT_ID) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (draftPath.isBlank()) "Choose Folder" else "Change Folder")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showAddDialog = false
                        AppState.addLibrary(
                            serverUrlInput = newUrlDraft,
                            passwordInput = newPasswordDraft,
                            folderUri = AppState.draftNewLibraryFolderUri,
                            folderPath = AppState.draftNewLibraryFolderPath,
                        )
                        newUrlDraft = Prefs.DEFAULT_SERVER_URL
                        newPasswordDraft = ""
                    },
                    enabled = newUrlDraft.isNotBlank(),
                ) {
                    Text("Save & Use")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showAddDialog = false
                        AppState.clearNewLibraryDraft()
                    },
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    libraryPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { libraryPendingDelete = null },
            title = { Text("Remove library?") },
            text = {
                Text("Remove \"${target.name}\" from saved libraries? Your local music files on disk will not be deleted.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        libraryPendingDelete = null
                        AppState.deleteLibrary(target.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { libraryPendingDelete = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        // ---- Libraries list ------------------------------------------------
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader("Libraries")
                TextButton(
                    onClick = {
                        AppState.clearNewLibraryDraft()
                        newUrlDraft = Prefs.DEFAULT_SERVER_URL
                        newPasswordDraft = ""
                        showAddDialog = true
                    },
                    enabled = !AppState.busy,
                ) {
                    Text("+ Add Library")
                }
            }
        }

        items(AppState.libraries, key = { it.id }) { lib ->
            val isActive = lib.id == active.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !AppState.busy && !isActive) {
                        AppState.selectLibrary(lib.id)
                    }
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (isActive) "● ${lib.name}" else "○ ${lib.name}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isActive) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isActive) {
                            StatusPill(
                                text = "Active",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                    Text(
                        text = if (lib.folderPath.isNotBlank()) lib.folderPath else "No folder chosen",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = middleEllipsis(lib.serverUrl, 44),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (AppState.libraries.size > 1) {
                    TextButton(
                        onClick = { libraryPendingDelete = lib },
                        enabled = !AppState.busy,
                    ) {
                        Text("✕")
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        // ---- Focused library details ---------------------------------------
        item {
            Spacer(Modifier.height(12.dp))
            SectionHeader("Focused Library · ${active.name}")
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    OutlinedTextField(
                        value = urlDraft,
                        onValueChange = { urlDraft = it },
                        label = { Text("Server URL") },
                        placeholder = { Text(Prefs.DEFAULT_SERVER_URL) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = passwordDraft,
                        onValueChange = { passwordDraft = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                AppState.updateActiveLibraryCredentials(urlDraft, passwordDraft)
                            },
                            enabled = !AppState.busy,
                            modifier = Modifier.weight(1f),
                        ) { Text("Save") }
                        OutlinedButton(
                            onClick = {
                                AppState.updateActiveLibraryCredentials(urlDraft, passwordDraft)
                                AppState.testConnection()
                            },
                            enabled = !AppState.busy,
                            modifier = Modifier.weight(1f),
                        ) { Text("Test") }
                    }

                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = if (active.folderPath.isNotBlank()) {
                            "Folder: ${active.folderPath}"
                        } else {
                            "Folder: Not chosen yet"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Stores music, playlists, library.db, and _sync/library.db together in this folder.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onPickFolderFor(active.id) },
                            enabled = !AppState.busy,
                        ) {
                            Text(if (AppState.folder == null) "Choose Folder" else "Change Folder")
                        }
                        OutlinedButton(
                            onClick = { AppState.verifyAll() },
                            enabled = !AppState.busy && AppState.folder != null && AppState.recordedTracks.isNotEmpty(),
                        ) {
                            Text("Audit SHA-256")
                        }
                    }
                }
            }
        }

        // ---- Sync options --------------------------------------------------
        item {
            Spacer(Modifier.height(12.dp))
            SectionHeader("Sync Behavior")
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Prefer library.db catalog", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Download SQLite snapshot into the music folder and diff locally (falls back to /tracks).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = AppState.preferDbCatalog,
                        onCheckedChange = { AppState.updatePreferDbCatalog(it) },
                        enabled = !AppState.busy,
                    )
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Resume interrupted downloads", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Use HTTP Range requests to continue partial track files.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = AppState.useRangeResume,
                        onCheckedChange = { AppState.updateUseRangeResume(it) },
                        enabled = !AppState.busy,
                    )
                }
            }
        }

        // ---- App self-update -----------------------------------------------
        item {
            Spacer(Modifier.height(12.dp))
            SectionHeader("App Updates")
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Installed: v${AppState.installedVersion.versionName} (code ${AppState.installedVersion.versionCode})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(6.dp))

                    when (val status = AppState.updateStatus) {
                        UpdateStatus.Idle -> {
                            Text(
                                text = "Checks GET /apk/version on ${active.name} for a newer APK.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        UpdateStatus.Checking -> {
                            Text(
                                text = "Checking server for updates…",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        UpdateStatus.NoneOnServer -> {
                            Text(
                                text = "No APK published on server (404).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        is UpdateStatus.UpToDate -> {
                            Text(
                                text = "You are on the latest version (server has v${status.remote.versionName}, code ${status.remote.versionCode}).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        is UpdateStatus.Available -> {
                            Text(
                                text = buildString {
                                    append("Available: v${status.remote.versionName} (code ${status.remote.versionCode})")
                                    if (status.remote.sizeBytes > 0L) {
                                        append(" · ").append(formatSize(status.remote.sizeBytes))
                                    }
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            status.remote.notes?.let { notes ->
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = notes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = { AppState.downloadUpdateApk(status.remote) },
                                enabled = !AppState.busy,
                            ) {
                                Text("Download APK")
                            }
                        }
                        is UpdateStatus.ReadyToInstall -> {
                            Text(
                                text = "v${status.remote.versionName} is verified and ready to install.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = { AppState.installDownloadedApk(status.apkFile) },
                                enabled = !AppState.busy,
                            ) {
                                Text("Install APK")
                            }
                        }
                        is UpdateStatus.Error -> {
                            Text(
                                text = status.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { AppState.checkForAppUpdate() },
                        enabled = !AppState.busy && AppState.updateStatus != UpdateStatus.Checking,
                    ) {
                        Text("Check for Update")
                    }
                }
            }
        }

        // ---- Activity log --------------------------------------------------
        if (AppState.activityLog.isNotEmpty()) {
            item {
                Spacer(Modifier.height(12.dp))
                SectionHeader("Recent Activity")
            }
            items(AppState.activityLog) { entry ->
                Text(
                    text = entry,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp),
                )
            }
        }
    }
}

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
import androidx.compose.material3.Button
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
import com.example.music_f1forhelp_dev.data.Prefs
import com.example.music_f1forhelp_dev.ui.components.SectionHeader
import com.example.music_f1forhelp_dev.ui.components.middleEllipsis

@Composable
fun SettingsScreen(onPickFolder: () -> Unit) {
    var urlDraft by remember(AppState.serverUrl) { mutableStateOf(AppState.serverUrl) }
    var passwordDraft by remember(AppState.password) { mutableStateOf(AppState.password) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        // ---- Server address ------------------------------------------------
        item {
            SectionHeader("Server")
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                OutlinedTextField(
                    value = urlDraft,
                    onValueChange = { urlDraft = it },
                    label = { Text("Server URL") },
                    placeholder = { Text(Prefs.DEFAULT_SERVER_URL) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "https:// is added automatically if omitted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { AppState.useServerUrl(urlDraft) },
                        enabled = !AppState.busy,
                        modifier = Modifier.weight(1f),
                    ) { Text("Use") }
                    OutlinedButton(
                        onClick = {
                            AppState.useServerUrl(urlDraft)
                            AppState.rememberCurrentUrl()
                        },
                        enabled = !AppState.busy,
                        modifier = Modifier.weight(1f),
                    ) { Text("Save to list") }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        items(AppState.savedUrls, key = { it }) { saved ->
            val inUse = saved == AppState.serverUrl
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !AppState.busy) {
                        urlDraft = saved
                        AppState.useServerUrl(saved)
                    }
                    .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (inUse) "● ${middleEllipsis(saved, 46)}" else "   ${middleEllipsis(saved, 46)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (inUse) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (inUse) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { AppState.forgetUrl(saved) },
                    enabled = !AppState.busy,
                ) { Text("✕") }
            }
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }

        // ---- Password ------------------------------------------------------
        item {
            Spacer(Modifier.height(12.dp))
            SectionHeader("Authentication")
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                OutlinedTextField(
                    value = passwordDraft,
                    onValueChange = { passwordDraft = it },
                    label = { Text("Server password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { AppState.savePassword(passwordDraft) },
                        enabled = !AppState.busy,
                        modifier = Modifier.weight(1f),
                    ) { Text("Save") }
                    OutlinedButton(
                        onClick = {
                            passwordDraft = ""
                            AppState.savePassword("")
                        },
                        enabled = !AppState.busy,
                        modifier = Modifier.weight(1f),
                    ) { Text("Clear") }
                    OutlinedButton(
                        onClick = {
                            AppState.useServerUrl(urlDraft)
                            AppState.savePassword(passwordDraft)
                            AppState.testConnection()
                        },
                        enabled = !AppState.busy,
                        modifier = Modifier.weight(1f),
                    ) { Text("Test") }
                }
            }
        }

        // ---- Music folder --------------------------------------------------
        item {
            Spacer(Modifier.height(12.dp))
            SectionHeader("Local Music Folder")
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = AppState.folder?.displayPath ?: "Not chosen yet",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Granted via Storage Access Framework for this folder only.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onPickFolder, enabled = !AppState.busy) {
                            Text(if (AppState.folder == null) "Choose folder" else "Change folder")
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
                            "Download SQLite snapshot and diff locally (falls back to /tracks).",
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
                                text = "Checks GET /app/version on your server for a newer APK.",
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
                        is UpdateStatus.UpToDate -> {
                            Text(
                                text = "You are on the latest version.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        is UpdateStatus.Available -> {
                            Text(
                                text = "Available: v${status.remote.versionName} (code ${status.remote.versionCode})",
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
                                text = "v${status.remote.versionName} is downloaded and ready.",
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

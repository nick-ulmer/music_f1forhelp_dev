package com.example.music_f1forhelp_dev

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.music_f1forhelp_dev.data.formatSize
import com.example.music_f1forhelp_dev.ui.components.SyncProgressBanner
import com.example.music_f1forhelp_dev.ui.screens.LocalScreen
import com.example.music_f1forhelp_dev.ui.screens.SettingsScreen
import com.example.music_f1forhelp_dev.ui.screens.SyncScreen
import com.example.music_f1forhelp_dev.ui.theme.Music_f1forhelp_devTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppState.initialise(this)

        setContent {
            Music_f1forhelp_devTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppRoot()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AppState.resumePendingInstallIfPermitted()
    }
}

private enum class AppTab(val label: String, val iconRes: Int) {
    SYNC("Sync", R.drawable.ic_nav_sync),
    LOCAL("On Device", R.drawable.ic_nav_library),
    SETTINGS("Settings", R.drawable.ic_nav_settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppRoot() {
    var currentTab by remember { mutableStateOf(AppTab.SYNC) }
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val pendingMessage = AppState.message
    LaunchedEffect(pendingMessage) {
        if (pendingMessage != null) {
            snackbarHostState.showSnackbar(pendingMessage)
            AppState.consumeMessage()
        }
    }

    val pickFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            AppState.onFolderPicked(uri)
        } else {
            AppState.pendingFolderTargetId = null
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_brand_keycap),
                            contentDescription = "Music Sync",
                            modifier = Modifier.size(28.dp),
                        )
                        Text("Music Sync")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Column {
                if (AppState.busy) {
                    SyncProgressBanner()
                }
                NavigationBar {
                    AppTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (tab == AppTab.SETTINGS && AppState.hasActionableUpdate) {
                                            Badge()
                                        }
                                    },
                                ) {
                                    Icon(
                                        painter = painterResource(tab.iconRes),
                                        contentDescription = tab.label,
                                    )
                                }
                            },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            AppUpdateTopBanner()
            when (currentTab) {
                AppTab.SYNC -> SyncScreen()
                AppTab.LOCAL -> LocalScreen()
                AppTab.SETTINGS -> SettingsScreen(
                    onPickFolderFor = { targetId ->
                        AppState.pendingFolderTargetId = targetId
                        pickFolder.launch(null)
                    },
                )
            }
        }
    }
}

@Composable
private fun AppUpdateTopBanner() {
    val status = AppState.updateStatus
    val remote = when (status) {
        is UpdateStatus.Available -> status.remote
        is UpdateStatus.ReadyToInstall -> status.remote
        else -> null
    } ?: return

    if (AppState.dismissedUpdateVersionCode == remote.versionCode) return

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        tonalElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (status is UpdateStatus.ReadyToInstall) {
                        "Update v${remote.versionName} ready to install"
                    } else {
                        "Update v${remote.versionName} available"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val details = buildString {
                    if (!remote.notes.isNullOrBlank()) append(remote.notes)
                    if (remote.sizeBytes > 0L) {
                        if (isNotEmpty()) append(" · ")
                        append(formatSize(remote.sizeBytes))
                    }
                }
                if (details.isNotEmpty()) {
                    Text(
                        text = details,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when (status) {
                is UpdateStatus.Available -> Button(
                    onClick = { AppState.downloadUpdateApk(status.remote) },
                    enabled = !AppState.busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary,
                    ),
                ) {
                    Text("Download")
                }
                is UpdateStatus.ReadyToInstall -> Button(
                    onClick = { AppState.installDownloadedApk(status.apkFile) },
                    enabled = !AppState.busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary,
                    ),
                ) {
                    Text("Install")
                }
                else -> {}
            }
            TextButton(
                onClick = { AppState.dismissUpdateBanner(remote.versionCode) },
            ) {
                Text("✕", color = MaterialTheme.colorScheme.onTertiaryContainer)
            }
        }
    }
}

# AGENTS.md — `music_f1forhelp_dev`

This file is automatically read by Antigravity at the repository root. It captures the architecture, design rules, and current state of the Android sync client so a new session on another machine can continue seamlessly.

## Project Context

This repo is the Android client (`com.example.music_f1forhelp_dev`, `minSdk 26`, Jetpack Compose + Material 3) for a personal self-hosted music platform:
1. **`music-server`** (`https://music.f1forhelp.dev`, plus ngrok fallback) — FastAPI backend and single source of truth.
2. **`music_f1forhelp_dev`** (this repo) — Sync client ("like a `git pull`"), **not** a full API client or player.
3. **`music-inventory`** — Separate Python desktop tool for cleaning/organizing the archive before server intake.

## Non-Negotiable Constraints

- **Zero third-party dependencies:** Use only Android SDK + standard library + existing Compose BOM (`HttpURLConnection`, `CookieManager`, `org.json`, `SQLiteDatabase`, `DocumentsContract`, `FileProvider`). Do not add Retrofit, OkHttp, Room, Hilt, or external icon packs unless asked.
- **Storage Access Framework (SAF) only:** No `READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE`. The user picks one folder once via `OpenDocumentTree` with persistable URI permission (`data/LocalFolder.kt`).
- **Sync mirrors the server (no local retention):** `Sync` downloads `missing` + `changed` tracks and **deletes `extra` local files** so server deletions and moves are reflected cleanly.
- **Edge-to-edge & dark mode:** `MainActivity.kt` calls `enableEdgeToEdge()` and wraps `AppRoot()` in a full-screen `Surface(color = MaterialTheme.colorScheme.background)` outside `WindowInsets.safeDrawing` so system bars match the theme in light and dark mode.
- **Workspace & build preference:** Keep agent commands sandboxed; builds and USB phone runs are triggered from Android Studio.

## Sync Architecture (`Refresh` = `git fetch`, `Sync` = `git pull`)

- **Startup (`AppState.loadStartupState`):** Loads cached `filesDir/library.db` **and** scans the SAF folder (`LocalFolder.listAll()`) together before computing `SyncPlan`, so launching offline does not falsely mark synced tracks as `Missing`.
- **Refresh (`AppState.refreshAll`):** Pulls `library.db` via `GET /database` (falling back to `GET /tracks` if preferred/needed) and rescans the SAF folder without modifying audio files.
- **Sync (`AppState.syncMissingAndChanged`):** Runs inside `SyncService` (a `dataSync` foreground service with a progress notification + Cancel action):
  - Downloads `missing` and `changed` tracks to `cacheDir/partials/` with HTTP `Range` resume (`Server.downloadTrack`).
  - Verifies each downloaded file's **SHA-256** (`sha256Hex`) in cache before writing to the SAF folder.
  - Deletes `extra` local files (excluding `library.db`).

## Repository Map

- `app/src/main/java/com/example/music_f1forhelp_dev/MainActivity.kt` — `enableEdgeToEdge()`, `Music_f1forhelp_devTheme`, `Scaffold` with `Sync`, `On Device`, `Settings` tabs, `SnackbarHost`, and `SyncProgressBanner`.
- `app/src/main/java/com/example/music_f1forhelp_dev/AppState.kt` — Process-level state, sync orchestration, selection state, self-update flow, and `activityLog`.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/Track.kt` — `Track`, `LocalFile`, `SyncPlan`, `CatalogSource`, `TrackSyncStatus`, `formatSize`, `formatDuration`, `sha256Hex`.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/LibraryDbReader.kt` — Reads `library.db` via `SQLiteDatabase.OPEN_READONLY` with defensive column discovery.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/Server.kt` — Cookie-based `POST /login` (with 303 redirect check + auto-relogin on `401`/`403`), `GET /tracks`, `GET /database`, `GET /app/version`, and `Range`-resumable downloads.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/LocalFolder.kt` — SAF cursor directory walker, delete-before-create writes, and SHA-256 hashing.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/Prefs.kt` — `SharedPreferences` for server URL, saved URL list, password, SAF URI, and sync toggles.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/AppUpdater.kt` — `GET /app/version` parser and `FileProvider` APK install intent (`res/xml/file_paths.xml`, `REQUEST_INSTALL_PACKAGES`).
- `app/src/main/java/com/example/music_f1forhelp_dev/sync/SyncService.kt` — Foreground service (`FOREGROUND_SERVICE_TYPE_DATA_SYNC`) for long syncs.
- `app/src/main/java/com/example/music_f1forhelp_dev/ui/components/CommonComponents.kt` — `SectionHeader`, `StatusPill`, `SyncProgressBanner`, `middleEllipsis`.
- `app/src/main/java/com/example/music_f1forhelp_dev/ui/screens/SyncScreen.kt` — Summary card, `Refresh` / `Sync` buttons, search/status chips, selective track downloads.
- `app/src/main/java/com/example/music_f1forhelp_dev/ui/screens/LocalScreen.kt` — Local library browser joining SAF files with `library.db` metadata, search, and `Extra only` filter.
- `app/src/main/java/com/example/music_f1forhelp_dev/ui/screens/SettingsScreen.kt` — Server URLs (with `middleEllipsis`), password, SAF folder picker, `Audit SHA-256`, sync toggles, App Updates card, and Recent Activity log.
- `app/src/test/java/com/example/music_f1forhelp_dev/SyncAndUpdateTests.kt` — JUnit tests for `SyncPlan`, `normaliseUrl`, formatting, `middleEllipsis`, and `sha256Hex`.

## Backend Contract for Self-Update (`music-server`)

`GET /app/version` should return:
```json
{
  "versionCode": 2,
  "versionName": "1.1",
  "apkUrl": "/app/download",
  "notes": "Optional release notes"
}
```

## Current Status & Next Steps

- **Done:** Full Material 3 UI refactor, `library.db` local diffing, deletion mirroring on `Sync`, in-cache SHA-256 verification, HTTP `Range` resume, `SyncService` foreground service, self-update client, startup local scan, dark-mode edge-to-edge fix.
- **Next:**
  1. Commit this baseline to Git (and transfer via `git bundle` if moving off this machine).
  2. Implement `GET /app/version` + APK download on `music-server`.
  3. End-to-end test adding, moving, and deleting real tracks against `https://music.f1forhelp.dev`.
  4. Later: `.m3u8` playlist sync once `music-server` generates playlists.

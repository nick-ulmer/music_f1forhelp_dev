# AGENTS.md — `music_f1forhelp_dev`

This file is automatically read by Antigravity at the repository root. It captures the architecture, design rules, and current state of the Android sync client so a new session on another machine can continue seamlessly.

## Project Context

This repo is the Android client (`com.example.music_f1forhelp_dev`, `minSdk 26`, Jetpack Compose + Material 3) for a personal self-hosted music platform:
1. **`music-server`** (`https://music.f1forhelp.dev`) — FastAPI backend and single source of truth (`library.db` schema v2).
2. **`music_f1forhelp_dev`** (this repo) — One-way sync client ("like a `git pull`"), **not** a full API client or player.
3. **`music-inventory`** — Separate Python desktop tool for cleaning/organizing the archive before server intake.

## Non-Negotiable Constraints

- **Zero third-party dependencies:** Use only Android SDK + standard library + existing Compose BOM (`HttpURLConnection`, `CookieManager`, `org.json`, `SQLiteDatabase`, `DocumentsContract`, `FileProvider`). Do not add Retrofit, OkHttp, Room, Hilt, or external icon packs unless asked.
- **Storage Access Framework (SAF) only:** No `READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE`. The user picks one folder once via `OpenDocumentTree` with persistable URI permission (`data/LocalFolder.kt`).
- **Sync mirrors the server for owned files (`library.db` + `_sync/library.db`, no smart adoption):**
  - The server's `library.db` snapshot is saved at the root of the chosen SAF music folder (alongside a fast per-library staging copy in `filesDir/library_<id>.db`) so the database stays with the music.
  - `_sync/library.db` inside the chosen phone folder tracks every track (`song_id`, `path`, `sha256`, `size_bytes`, `synced_at`) and playlist (`file`, `sha256`, `synced_at`) placed by the app.
  - Pre-existing unowned files at a matching path are **not** adopted; Sync downloads into place cleanly and **only** removes files recorded in `_sync/library.db` when they leave the sync set.
- **Consolidated Libraries (`data/Prefs.kt` -> `LibraryProfile`):**
  - Each Library bundles `(name, serverUrl, password, folderUri, folderPath, lastSyncMs)`, named automatically from the chosen SAF folder's leaf name (or URL host if no folder is picked yet). Switching the active library clears the HTTP session cookie, switches the SAF folder + DB, and logs in + refreshes.
- **Edge-to-edge & dark mode:** `MainActivity.kt` calls `enableEdgeToEdge()` and wraps `AppRoot()` in a full-screen `Surface(color = MaterialTheme.colorScheme.background)` outside `WindowInsets.safeDrawing` so system bars match the theme in light and dark mode.
- **Workspace & build preference:** Keep agent commands sandboxed; builds and USB phone runs are triggered from Android Studio.

## Sync Architecture (`Refresh` = `git fetch`, `Sync` = `git pull`)

- **Sync set:** Tracks from `v_tracks` where `status = 'active'` and `folder_sync = 1` (excluding `_INTAKE`, `_ARCHIVE`, `deleted`), plus synced `.m3u8` playlists (`v_playlists` active + `sync = 1`, and `v_folder_playlists` with folder `sync = 1`).
- **Keying (`song_id` + `sha256`):**
  - Same `song_id`, same `sha256`, same `path` → `UpToDate`.
  - Same `song_id`, same `sha256`, different `path` → `Move` locally via SAF (`LocalFolder.moveFile`, no re-download).
  - New `song_id`, missing on disk, or different `sha256` → `Download` (`GET /tracks/{song_id}/download` with HTTP `Range` resume and cache SHA-256 verification).
  - Recorded `song_id` / playlist no longer in the sync set → `Remove` owned file from disk and `_sync/library.db`, then prune empty subfolders.
- **Startup (`AppState.loadLibraryState`):** Loads cached `filesDir/library_<id>.db` (restoring from SAF root `library.db` if absent), restores `_sync/library.db` (`SyncStateStore`), scans the SAF folder (`LocalFolder.listAll()`), computes `SyncPlan`, and automatically runs `Refresh`.
- **Refresh (`AppState.refreshAll`):** Downloads `library.db` via `GET /database` into `filesDir/library_<id>.db` and writes `library.db` into the SAF folder root (falling back to `GET /tracks?status=active`), prepares `_sync/library.db`, and rescans the SAF folder without modifying audio files.
- **Sync (`AppState.syncAll`):** Runs inside `SyncService` (`dataSync` foreground service with Cancel action) executing removals, cycle-safe moves, downloads, playlist writes (`_PLAYLISTS/`), `_sync/library.db` flush, and empty-directory pruning.

## Repository Map

- `app/src/main/java/com/example/music_f1forhelp_dev/MainActivity.kt` — `enableEdgeToEdge()`, `Music_f1forhelp_devTheme`, `Scaffold` with `Sync`, `On Device`, `Settings` tabs, `SnackbarHost`, and `SyncProgressBanner`.
- `app/src/main/java/com/example/music_f1forhelp_dev/AppState.kt` — Process-level state, sync orchestration, selection state, self-update flow, and `activityLog`.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/Track.kt` — `Track` (`songId`, `path`, `status`, `folderSync`, `sha256`), `WantedPlaylist`, `SyncedTrackRecord`, `SyncedPlaylistRecord`, `SyncPlan`, `buildM3u8Content`, `sha256Hex`.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/LibraryDbReader.kt` — Reads `v_tracks`, `v_playlists`, `playlist_tracks`, `v_folder_playlists`, and `v_folder_playlist_tracks` from `library.db` (schema v2).
- `app/src/main/java/com/example/music_f1forhelp_dev/data/SyncStateStore.kt` — Manages `_sync/library.db` (`synced_tracks`, `synced_playlists`) staged in `filesDir` and synced to SAF `_sync/library.db`.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/Server.kt` — Cookie-based `POST /login` (303 redirect check + auto-relogin on `401`/`403`), `GET /tracks?status=active`, `GET /database`, `GET /apk/version` (404-safe), `GET /apk/download/{versionCode}`, and `Range`-resumable `GET /tracks/{songId}/download`.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/LocalFolder.kt` — SAF cursor walker (skipping `_sync`), move/rename with copy+delete fallback, playlist writes, empty directory pruning, and SHA-256 hashing.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/Prefs.kt` — `SharedPreferences` for server URL, saved URL list, password, SAF URI, and sync toggles.
- `app/src/main/java/com/example/music_f1forhelp_dev/data/AppUpdater.kt` — `GET /apk/version` parser (`BuildConfig.VERSION_CODE`), `canRequestPackageInstalls()` check, and `FileProvider` APK install intent (`res/xml/file_paths.xml`, `REQUEST_INSTALL_PACKAGES`).
- `app/src/main/java/com/example/music_f1forhelp_dev/sync/SyncService.kt` — Foreground service (`FOREGROUND_SERVICE_TYPE_DATA_SYNC`) for long syncs.
- `app/src/main/java/com/example/music_f1forhelp_dev/ui/components/CommonComponents.kt` — `SectionHeader`, `StatusPill`, `SyncProgressBanner`, `middleEllipsis`.
- `app/src/main/java/com/example/music_f1forhelp_dev/ui/screens/SyncScreen.kt` — Summary card, `Refresh` / `Sync` buttons, search/filter chips (`All`, `Download`, `Move`, `Remove`, `Synced`, `Playlists`), selective track downloads.
- `app/src/main/java/com/example/music_f1forhelp_dev/ui/screens/LocalScreen.kt` — Local library browser joining `_sync/library.db` + SAF files with `library.db` metadata (`Tracks` / `Playlists`).
- `app/src/main/java/com/example/music_f1forhelp_dev/ui/screens/SettingsScreen.kt` — Server URLs (with `middleEllipsis`), password, SAF folder picker, `Audit SHA-256`, sync toggles, App Updates card, and Recent Activity log.
- `app/src/test/java/com/example/music_f1forhelp_dev/SyncAndUpdateTests.kt` — JUnit tests for `song_id` + `sha256` `SyncPlan`, playlist diffing, `buildM3u8Content`, `normaliseUrl`, formatting, `middleEllipsis`, and `sha256Hex`.

## Backend Contract for Self-Update (`music-server`)

`GET /apk/version` returns (or 404 if none uploaded):
```json
{
  "version_name": "1.1",
  "version_code": 2,
  "notes": "Optional release notes",
  "uploaded_at": "2026-12-13T22:24:39+00:00",
  "size_bytes": 5123456,
  "sha256": "<64 hex chars>"
}
```
And `GET /apk/download/{version_code}` serves that specific APK.

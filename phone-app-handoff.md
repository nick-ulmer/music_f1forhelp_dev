# Phone app ↔ music server: handoff

This brief is for the chat that finishes the Android app and connects it to the
music server. The server is built and running (steps 1–4). The phone app is
step 5. Written 2026-12-09.

## 0. Working rules (from the owner, Nicholas). Read these first.

- **Never write or change code, scripts, schemas or files without an explicit
  "build" / "code it" / "go ahead" for that specific change.** Agreeing with a
  plan ("sounds good", "yes I agree") approves the PLAN only. Present the plan,
  then wait.
- Don't add anything that wasn't agreed (extra settings, env variables,
  features, files). Don't assume setups. Ask.
- Plain, direct language. Answer exactly what was asked. Ask before producing
  large documents or using a lot of tokens.
- The server architecture is considered done. Server changes for the phone
  should be the minimum the sync needs (section 5), and each one is proposed
  and approved first.

## 1. What exists

| Thing | Where |
|---|---|
| Server source (current) | `/mnt/project-files/music-server/music-server-source-after-step4.zip` |
| Server README (endpoints, editor, playlists) | `README.md` inside that zip |
| Library database (master copy here) | `/mnt/project-files/music-library/library.db` (schema version 2) and `schema.sql` |
| Android app source | **not uploaded yet**. Ask Nicholas for it before building; change it rather than start over. |

Server: FastAPI in Docker, at `https://music.f1forhelp.dev` (Cloudflare
tunnel). The library is one folder (bind mount `./data/music` → `/data/music`)
holding the music folders, `library.db`, `_INTAKE/`, `_ARCHIVE/` and
`_PLAYLISTS/`. **library.db is the source of truth**: tags, file names,
locations and playlist files are all written from it.

## 2. The old app (from earlier notes; check against the source)

Kotlin, minSdk 26. The user picks a phone folder (Storage Access Framework).
It logs in with the password, compares the old `GET /tracks` output with the
folder by **path + size**, and downloads what is missing to the same relative
path. No local database. Never deletes anything.

That no longer fits the server:
- The track fields changed (see 3.2). The old app will break or re-download.
- Tracks now move and get renamed (the editor changes folders and titles).
  Path matching would re-download moved tracks and leave the old copies.
- Tag/cover edits change a file's content but often not its size.
- `_INTAKE` and `_ARCHIVE` tracks must not come down.

## 3. Server facts the app relies on

### 3.1 Login (decided: password, not the API token)

- `POST /login` with form field `password` (`application/x-www-form-urlencoded`).
- Success: **303** redirect to `/` and a `Set-Cookie: music_session=...`
  (signed, 30 days, `SameSite=Lax`, `Secure` when COOKIE_SECURE is on).
- Wrong password: **303** to `/login?error=1` after a 1 s delay, no session.
- **Do not follow redirects**: read the `Location` header to tell success from
  failure, and store the cookie.
- Every API call sends the cookie. A **401** means the session expired. If
  `SESSION_SECRET` is empty in the server's `.env`, every server restart logs
  everyone out. The app must handle 401 by logging in again with the saved
  password.
- (The server also accepts `Authorization: Bearer <API_TOKEN>`, but the decision
  is password login.)

### 3.2 Tracks

`GET /tracks?status=active` returns rows of the `v_tracks` view. Fields that
matter to sync:

| Field | Meaning |
|---|---|
| `song_id` | permanent 4-digit lowercase hex id (`05ce`). **The identity of a track.** Never reused. |
| `path` | relative path in the library, `/`-separated: `Folder/Sub/Title [05ce].ext` |
| `folder` | folder path (`Electronic/_Misc`) |
| `filename` | `Title [song_id].ext`; Windows-forbidden characters in the title are full-width look-alikes |
| `status` | `intake` / `active` / `archived` / `deleted` |
| `folder_sync` | 1 if the track's folder syncs to devices, 0 if not |
| `size_bytes`, `sha256` | refreshed every time the server writes the file |
| `updated_at` | ISO 8601 UTC |
| also | title, artist (`A/B` for several), album, genre, year, track, disc, duration_s, extension... |

`GET /tracks/{song_id}/download` serves the file and supports HTTP Range
(resumable downloads).

### 3.3 What should be on the phone (the sync set)

**Tracks:** `status = 'active'` AND `folder_sync = 1`.
- Sync is per folder (`folders.sync`). If a folder is set to sync, it syncs.
- `_INTAKE` is status `intake`, so it never syncs.
- **Archive must be sync OFF by default.** In the current library.db every
  `_ARCHIVE` folder has `sync = 0` and archived tracks have status `archived`,
  so they are excluded twice over. Note: `folders.sync` has `DEFAULT 1` in the
  schema, so an `_ARCHIVE` subfolder added later in DB Browser would get
  sync 1 unless set to 0. Making archive default off for new folders as well is
  a small server/schema change. Propose it and get approval; it is not done.

**Playlists** (files in `_PLAYLISTS/`, written by the server):
- Manual: `_PLAYLISTS/<name>.m3u8`. Sync when `synced = 1` in `GET /playlists`
  (= active AND sync on). Archived ones live in `_PLAYLISTS/_ARCHIVE/` and
  never sync.
- Folder playlists: `_PLAYLISTS/Folders/<folder path with " - ">.m3u8`. Sync
  when that folder syncs (`v_folder_playlists.synced` = `folders.sync`).
  `GET /folder-playlists` lists every folder with `playlist` (on/off) and `sync`.
- File format: UTF-8, one relative path per line, no `#EXTM3U` / `#EXTINF`.
  Paths are relative to the playlist file (`../Electronic/_Misc/Title [05ce].mp3`,
  `../../...` from `Folders/`), so they work unchanged on the phone **if the
  phone folder mirrors the library layout**: tracks at their `path`, playlists
  at their `_PLAYLISTS/...` path. VLC on Android reads them.
- Only active tracks are written into playlist files.

## 4. Planned sync behaviour (agreed with Nicholas)

1. **Key on `song_id` + `sha256`.** Not on path.
   - Same id, same hash, different path → **rename/move** the phone file (no download).
   - Same id, different hash → **download again** (tags or cover changed).
   - Same id, same hash, same path → nothing.
   - New id in the sync set → download to `path`.
2. **A record on the phone of what the app placed**: `_sync/library.db` inside
   the phone folder (song_id, path, sha256, size, synced_at, plus playlist
   files). This is how the app knows which files are its own.
3. **Removal (decided: yes).** When a track leaves the sync set (deleted,
   archived, moved back to `_INTAKE`, or its folder's sync turned off), the app
   removes its file, **but only files recorded in `_sync/library.db`**. It never
   touches any other file in the phone folder. The same applies to playlist
   files that stop syncing.
4. **Playlists:** download the synced `.m3u8` files to the same relative path
   under `_PLAYLISTS/`; replace when content changes; remove ones that stopped
   syncing (own files only).
5. **Safe file handling:** download to a temporary name, check size and sha256,
   then rename into place. Never leave a half file at a track's path. Clean up
   empty folders the app created (optional, ask).
6. **No archive-sync option** for now: sync simply follows the folder flags.

## 5. Server additions the sync needs (proposed, NOT built)

The current endpoints can do it (`/tracks?status=active` filtered by
`folder_sync`, `/playlists`, `/folder-playlists`), but playlist files can only
be fetched one manual playlist at a time (`/playlists/{id}/file`), and folder
playlists have no download. The smallest clean addition:

- `GET /sync/manifest`: one response with everything the phone should hold:
  - `tracks`: `[{song_id, path, size_bytes, sha256}]` for status active + folder sync 1
  - `playlists`: `[{file, sha256}]` for synced manual playlists and synced folder playlists
  - `generated_at`
- `GET /sync/file?path=_PLAYLISTS/...`: download one playlist file by its
  path (only paths under `_PLAYLISTS/` that are in the manifest).

Server code layout: `app/routes/` (one router per group; auth applied once in
`routes/__init__.py`), `app/services/playlists.py` (`wanted_files(conn)`
already produces `{relative path: content}` for every playlist file, which the
manifest can hash), `app/db.py` (SQLite, stdlib only, short connections,
`busy_timeout` 30 s, no WAL). Package a server change as a zip of changed
files plus a new full-source snapshot in `/mnt/project-files/music-server/`,
with install steps (`docker compose down`, unzip and overwrite,
`docker compose up -d --build`).

## 6. Open questions to settle with Nicholas before building

1. Upload of the current Android source (he said "not yet").
2. Approve the two server endpoints in section 5 (or another shape).
3. Whether the app should also tidy empty folders it created.
4. When the sync runs: manual button only, or also on a schedule / on Wi-Fi.
5. Should archive default to sync off for **new** folders too (schema default
   or the server forcing `_ARCHIVE*` to 0)? Currently true for all existing ones.

## 7. Things not to change

- Song IDs, file naming (`Title [id].ext`), folder layout, tag writing: all
  server-side and settled.
- The phone never writes to the server's library or database. Sync is one way,
  server → phone.

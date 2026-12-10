package com.example.music_f1forhelp_dev.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A single consolidated sync library pairing a local SAF folder, a server URL,
 * and its password.
 */
data class LibraryProfile(
    val id: String,
    val name: String,
    val serverUrl: String,
    val password: String,
    val folderUri: String?,
    val folderPath: String,
    val lastSyncMs: Long = 0L,
)

/**
 * Plain SharedPreferences storage for library profiles and app sync options.
 */
class Prefs(context: Context) {

    private val store: SharedPreferences =
        context.getSharedPreferences("music_sync", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_LIBRARIES = "libraries"
        private const val KEY_ACTIVE_LIBRARY_ID = "active_library_id"

        // Legacy single-library keys (migrated automatically on first read).
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_PASSWORD = "password"
        private const val KEY_FOLDER_URI = "folder_uri"
        private const val KEY_LAST_SYNC_MS = "last_sync_ms"

        private const val KEY_PREFER_DB_CATALOG = "prefer_db_catalog"
        private const val KEY_USE_RANGE_RESUME = "use_range_resume"

        const val DEFAULT_SERVER_URL = "https://music.f1forhelp.dev"
    }

    var libraries: List<LibraryProfile>
        get() {
            val raw = store.getString(KEY_LIBRARIES, null)
            if (raw != null) {
                val parsed = parseLibraries(raw)
                if (parsed.isNotEmpty()) return parsed
            }
            val migrated = migrateLegacyLibrary()
            saveLibraries(migrated)
            if (store.getString(KEY_ACTIVE_LIBRARY_ID, null) == null) {
                store.edit().putString(KEY_ACTIVE_LIBRARY_ID, migrated.first().id).apply()
            }
            return migrated
        }
        set(value) {
            saveLibraries(value)
        }

    var activeLibraryId: String
        get() {
            val libs = libraries
            val saved = store.getString(KEY_ACTIVE_LIBRARY_ID, null)
            return if (saved != null && libs.any { it.id == saved }) saved else libs.first().id
        }
        set(value) {
            store.edit().putString(KEY_ACTIVE_LIBRARY_ID, value).apply()
        }

    var preferDbCatalog: Boolean
        get() = store.getBoolean(KEY_PREFER_DB_CATALOG, true)
        set(value) = store.edit().putBoolean(KEY_PREFER_DB_CATALOG, value).apply()

    var useRangeResume: Boolean
        get() = store.getBoolean(KEY_USE_RANGE_RESUME, true)
        set(value) = store.edit().putBoolean(KEY_USE_RANGE_RESUME, value).apply()

    private fun migrateLegacyLibrary(): List<LibraryProfile> {
        val url = normaliseUrl(store.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL)
            .ifBlank { DEFAULT_SERVER_URL }
        val password = store.getString(KEY_PASSWORD, "") ?: ""
        val folderUri = store.getString(KEY_FOLDER_URI, null)
        val folderPath = folderUri?.let { extractSafDisplayPath(it) } ?: ""
        val lastSyncMs = store.getLong(KEY_LAST_SYNC_MS, 0L)
        val name = folderNameFromPath(folderPath, url)
        return listOf(
            LibraryProfile(
                id = "default",
                name = name,
                serverUrl = url,
                password = password,
                folderUri = folderUri,
                folderPath = folderPath,
                lastSyncMs = lastSyncMs,
            )
        )
    }

    private fun saveLibraries(list: List<LibraryProfile>) {
        val array = JSONArray()
        for (lib in list) {
            array.put(
                JSONObject().apply {
                    put("id", lib.id)
                    put("name", lib.name)
                    put("serverUrl", lib.serverUrl)
                    put("password", lib.password)
                    if (lib.folderUri != null) put("folderUri", lib.folderUri)
                    put("folderPath", lib.folderPath)
                    put("lastSyncMs", lib.lastSyncMs)
                }
            )
        }
        store.edit().putString(KEY_LIBRARIES, array.toString()).apply()
    }

    private fun parseLibraries(raw: String): List<LibraryProfile> =
        try {
            val array = JSONArray(raw)
            val result = ArrayList<LibraryProfile>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                val url = normaliseUrl(obj.optString("serverUrl", DEFAULT_SERVER_URL))
                    .ifBlank { DEFAULT_SERVER_URL }
                val folderUri = obj.optStringOrNull("folderUri")
                val folderPath = obj.optString("folderPath", "")
                    .ifBlank { folderUri?.let { extractSafDisplayPath(it) } ?: "" }
                val name = obj.optString("name", "")
                    .ifBlank { folderNameFromPath(folderPath, url) }
                result.add(
                    LibraryProfile(
                        id = id,
                        name = name,
                        serverUrl = url,
                        password = obj.optString("password", ""),
                        folderUri = folderUri,
                        folderPath = folderPath,
                        lastSyncMs = obj.optLong("lastSyncMs", 0L),
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
}

fun normaliseUrl(input: String): String {
    var url = input.trim()
    if (url.isEmpty()) return ""
    if (!url.startsWith("http://") && !url.startsWith("https://")) {
        url = "https://$url"
    }
    return url.trimEnd('/')
}

fun extractSafDisplayPath(uriString: String): String =
    try {
        val uri = Uri.parse(uriString)
        Uri.decode(uri.lastPathSegment ?: uriString).substringAfter(':')
    } catch (_: Exception) {
        uriString
    }

fun folderNameFromPath(folderPath: String, fallbackUrl: String = ""): String {
    val clean = folderPath.trim().trimEnd('/', '\\')
    if (clean.isNotEmpty()) {
        return clean.substringAfterLast('/').substringAfterLast('\\').ifBlank { clean }
    }
    return fallbackUrl
        .removePrefix("https://")
        .removePrefix("http://")
        .substringBefore('/')
        .ifBlank { "New Library" }
}

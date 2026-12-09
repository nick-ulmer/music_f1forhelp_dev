package com.example.music_f1forhelp_dev.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

/**
 * Plain SharedPreferences storage for app settings.
 */
class Prefs(context: Context) {

    private val store: SharedPreferences =
        context.getSharedPreferences("music_sync", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_SAVED_URLS = "saved_urls"
        private const val KEY_PASSWORD = "password"
        private const val KEY_FOLDER_URI = "folder_uri"
        private const val KEY_PREFER_DB_CATALOG = "prefer_db_catalog"
        private const val KEY_USE_RANGE_RESUME = "use_range_resume"
        private const val KEY_LAST_SYNC_MS = "last_sync_ms"

        const val DEFAULT_SERVER_URL = "https://music.f1forhelp.dev"
        const val DEFAULT_NGROK_URL = "https://lunchroom-starlight-drift.ngrok-free.dev"
        val DEFAULT_URLS = listOf(DEFAULT_SERVER_URL, DEFAULT_NGROK_URL)
    }

    var serverUrl: String
        get() = store.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
        set(value) = store.edit().putString(KEY_SERVER_URL, normaliseUrl(value)).apply()

    var savedUrls: List<String>
        get() {
            val raw = store.getString(KEY_SAVED_URLS, null) ?: return DEFAULT_URLS
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).map { array.getString(it) }
            } catch (_: Exception) {
                DEFAULT_URLS
            }
        }
        set(value) {
            val array = JSONArray()
            value.forEach { array.put(it) }
            store.edit().putString(KEY_SAVED_URLS, array.toString()).apply()
        }

    var password: String
        get() = store.getString(KEY_PASSWORD, "") ?: ""
        set(value) = store.edit().putString(KEY_PASSWORD, value).apply()

    var folderUri: String?
        get() = store.getString(KEY_FOLDER_URI, null)
        set(value) = store.edit().putString(KEY_FOLDER_URI, value).apply()

    var preferDbCatalog: Boolean
        get() = store.getBoolean(KEY_PREFER_DB_CATALOG, true)
        set(value) = store.edit().putBoolean(KEY_PREFER_DB_CATALOG, value).apply()

    var useRangeResume: Boolean
        get() = store.getBoolean(KEY_USE_RANGE_RESUME, true)
        set(value) = store.edit().putBoolean(KEY_USE_RANGE_RESUME, value).apply()

    var lastSyncMs: Long
        get() = store.getLong(KEY_LAST_SYNC_MS, 0L)
        set(value) = store.edit().putLong(KEY_LAST_SYNC_MS, value).apply()

    fun rememberUrl(url: String) {
        val cleaned = normaliseUrl(url)
        if (cleaned.isBlank()) return
        savedUrls = (listOf(cleaned) + savedUrls.filter { it != cleaned }).take(8)
    }

    fun forgetUrl(url: String) {
        savedUrls = savedUrls.filter { it != url }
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

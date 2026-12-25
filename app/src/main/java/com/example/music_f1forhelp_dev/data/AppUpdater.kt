package com.example.music_f1forhelp_dev.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.music_f1forhelp_dev.BuildConfig
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Metadata returned by `GET /apk/version` on the music server.
 */
data class AppVersionInfo(
    val versionCode: Long,
    val versionName: String,
    val notes: String?,
    val uploadedAt: String?,
    val sizeBytes: Long,
    val sha256: String?,
) {
    companion object {
        fun fromJson(body: String): AppVersionInfo {
            val json = JSONObject(body)
            val versionCode = when {
                json.has("version_code") -> json.optLong("version_code", -1L)
                json.has("versionCode") -> json.optLong("versionCode", -1L)
                else -> -1L
            }
            if (versionCode <= 0L) {
                throw IllegalArgumentException("Invalid version_code in /apk/version response.")
            }

            val versionName = json.optStringOrNull("version_name")
                ?: json.optStringOrNull("versionName")
                ?: versionCode.toString()
            val notes = json.optStringOrNull("notes")
                ?: json.optStringOrNull("changelog")
            val uploadedAt = json.optStringOrNull("uploaded_at")
                ?: json.optStringOrNull("uploadedAt")
            val sizeBytes = when {
                json.has("size_bytes") -> json.optLong("size_bytes", -1L)
                json.has("sizeBytes") -> json.optLong("sizeBytes", -1L)
                else -> -1L
            }
            val sha256 = json.optStringOrNull("sha256")?.lowercase(Locale.US)

            return AppVersionInfo(
                versionCode = versionCode,
                versionName = versionName,
                notes = notes,
                uploadedAt = uploadedAt,
                sizeBytes = sizeBytes,
                sha256 = sha256,
            )
        }
    }
}

data class InstalledAppVersion(
    val versionCode: Long,
    val versionName: String,
)

object AppUpdater {

    fun getInstalledVersion(): InstalledAppVersion =
        InstalledAppVersion(
            versionCode = BuildConfig.VERSION_CODE.toLong(),
            versionName = BuildConfig.VERSION_NAME,
        )

    fun updatesDir(context: Context): File =
        File(context.cacheDir, "updates").apply { mkdirs() }

    fun updateFile(context: Context, remote: AppVersionInfo): File {
        val safeName = remote.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(updatesDir(context), "music-$safeName-${remote.versionCode}.apk")
    }

    fun cleanupOtherUpdates(context: Context, keepFile: File) {
        updatesDir(context).listFiles()?.forEach { file ->
            if (file.isFile && file.absolutePath != keepFile.absolutePath) {
                file.delete()
            }
        }
    }

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun buildUnknownSourcesIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun buildInstallIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

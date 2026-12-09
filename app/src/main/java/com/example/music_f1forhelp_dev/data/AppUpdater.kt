package com.example.music_f1forhelp_dev.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File

/**
 * Metadata returned by `GET /app/version` on the music server.
 */
data class AppVersionInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val notes: String?,
) {
    companion object {
        fun fromJson(body: String, baseUrl: String): AppVersionInfo {
            val json = JSONObject(body)
            val versionCode = when {
                json.has("versionCode") -> json.optLong("versionCode", -1L)
                json.has("version_code") -> json.optLong("version_code", -1L)
                else -> -1L
            }
            val versionName = json.optStringOrNull("versionName")
                ?: json.optStringOrNull("version_name")
                ?: versionCode.toString()
            val rawApkUrl = json.optStringOrNull("apkUrl")
                ?: json.optStringOrNull("apk_url")
                ?: "/app/download"
            val resolvedUrl = when {
                rawApkUrl.startsWith("http://") || rawApkUrl.startsWith("https://") -> rawApkUrl
                rawApkUrl.startsWith("/") -> "${baseUrl.trimEnd('/')}$rawApkUrl"
                else -> "${baseUrl.trimEnd('/')}/$rawApkUrl"
            }
            val notes = json.optStringOrNull("notes")
                ?: json.optStringOrNull("changelog")

            if (versionCode <= 0L) {
                throw IllegalArgumentException("Invalid versionCode in /app/version response.")
            }
            return AppVersionInfo(
                versionCode = versionCode,
                versionName = versionName,
                apkUrl = resolvedUrl,
                notes = notes,
            )
        }
    }
}

data class InstalledAppVersion(
    val versionCode: Long,
    val versionName: String,
)

object AppUpdater {

    fun getInstalledVersion(context: Context): InstalledAppVersion {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        return InstalledAppVersion(
            versionCode = code,
            versionName = info.versionName ?: code.toString(),
        )
    }

    fun updateFile(context: Context): File =
        File(File(context.cacheDir, "updates").apply { mkdirs() }, "music-sync-update.apk")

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

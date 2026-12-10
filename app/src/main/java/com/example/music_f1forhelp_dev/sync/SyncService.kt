package com.example.music_f1forhelp_dev.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.music_f1forhelp_dev.AppState
import com.example.music_f1forhelp_dev.MainActivity

/**
 * Foreground service that keeps long music syncs alive when the user switches
 * apps or locks the screen, and exposes a live progress notification with Cancel.
 */
class SyncService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            AppState.cancel()
            return START_NOT_STICKY
        }

        ensureChannel()
        val notification = buildNotification(
            title = intent?.getStringExtra(EXTRA_TITLE) ?: "Syncing music",
            detail = intent?.getStringExtra(EXTRA_DETAIL) ?: "Preparing…",
            done = intent?.getIntExtra(EXTRA_DONE, 0) ?: 0,
            total = intent?.getIntExtra(EXTRA_TOTAL, 0) ?: 0,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Music Sync",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shows progress while downloading tracks from your music server."
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        title: String,
        detail: String,
        done: Int,
        total: Int,
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SyncService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(com.example.music_f1forhelp_dev.R.drawable.ic_stat_music_sync)
            .setContentTitle(title)
            .setContentText(detail.ifBlank { "Working…" })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent)

        if (total > 0) {
            builder.setProgress(total, done.coerceIn(0, total), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "music_sync"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_CANCEL = "com.example.music_f1forhelp_dev.CANCEL_SYNC"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_DETAIL = "detail"
        private const val EXTRA_DONE = "done"
        private const val EXTRA_TOTAL = "total"

        fun startOrUpdate(
            context: Context,
            title: String,
            detail: String,
            done: Int,
            total: Int,
        ) {
            val intent = Intent(context, SyncService::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_DETAIL, detail)
                putExtra(EXTRA_DONE, done)
                putExtra(EXTRA_TOTAL, total)
            }
            try {
                context.startForegroundService(intent)
            } catch (_: Exception) {
                // Ignore if OS denies background start; in-process coroutine continues.
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, SyncService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}

package com.ark.proot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder

/**
 * Optional ready-to-use `specialUse` ForegroundService that holds [ProotWakeGuard]
 * so PRoot sessions continue running reliably with the screen off.
 */
open class ProotForegroundService : Service() {
    companion object {
        const val ACTION_START = "com.ark.proot.action.START"
        const val ACTION_STOP = "com.ark.proot.action.STOP"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
        private const val CHANNEL_ID = "proot_runtime_channel"
        private const val NOTIF_ID = 4101
    }

    private lateinit var wakeGuard: ProotWakeGuard

    override fun onCreate() {
        super.onCreate()
        wakeGuard = ProotWakeGuard(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "PRoot Linux Runtime",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            wakeGuard.release()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Linux Runtime Active"
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "PRoot developer session running"
        startForeground(NOTIF_ID, buildNotification(title, text))
        wakeGuard.acquire()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeGuard.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    protected open fun buildNotification(title: String, text: String): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, this::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(null, "Stop", stopIntent).build()
            )
            .build()
    }
}

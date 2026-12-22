package com.ayesha.voice.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.ayesha.voice.MainActivity
import com.ayesha.voice.R

/**
 * A foreground service that keeps Vox alive and reachable from the lock screen. The persistent
 * notification has a mic button: tap it to start listening, even without unlocking.
 */
class VoxService : Service() {

    companion object {
        private const val CHANNEL_ID = "vox_channel"
        private const val NOTIFICATION_ID = 1
        const val ACTION_LISTEN = "com.ayesha.voice.LISTEN"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, VoxService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VoxService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_LISTEN) {
            // Broadcast to the activity / overlay to start listening
            sendBroadcast(Intent(ACTION_LISTEN).setPackage(packageName))
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Vox Assistant", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Keeps Vox ready to listen"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val listenIntent = PendingIntent.getService(
            this, 1,
            Intent(this, VoxService::class.java).setAction(ACTION_LISTEN),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Vox is ready")
            .setContentText("Tap to listen")
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_btn_speak_now, "Listen", listenIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }
}

package com.gregmking.soonersaid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/** Runs only while listening. Without a microphone foreground service, Android hands a background app silence. */
class MicService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.mic_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_quote_open)
            .setContentTitle(getString(R.string.mic_notification))
            .build()
        val callback = onResult
        onResult = null
        val started = try {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            true
        } catch (_: RuntimeException) {
            false
        }
        // No one is waiting: the take was cancelled before this ran.
        if (!started || callback == null) stopSelf()
        callback?.invoke(started)
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "dictation"
        private var onResult: ((Boolean) -> Unit)? = null

        /** Main thread only, as is [callback]. */
        fun start(context: Context, callback: (Boolean) -> Unit) {
            onResult = callback
            try {
                context.startForegroundService(Intent(context, MicService::class.java))
            } catch (_: RuntimeException) {
                onResult = null
                callback(false)
            }
        }

        fun stop(context: Context) {
            // Still starting: it stops itself once it has shown its notification, which Android insists on.
            if (onResult != null) onResult = null else context.stopService(Intent(context, MicService::class.java))
        }
    }
}

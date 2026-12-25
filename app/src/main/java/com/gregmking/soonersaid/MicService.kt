package com.gregmking.soonersaid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/** All commands, including the notification action, belong to exactly one capture. Main thread only. */
class MicService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    private var active = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getIntExtra(ID, 0) ?: 0
        val request = current
        if (request == null || request.id != id) {
            if (request == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == STOP) {
            request.finish()
            return START_NOT_STICKY
        }
        active = id
        val failure = try {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.mic_channel), NotificationManager.IMPORTANCE_LOW),
            )
            val stop = Intent(this, MicService::class.java).setAction(STOP).putExtra(ID, id)
            val action = PendingIntent.getService(this, id, stop, PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_quote_open)
                .setContentTitle(getString(R.string.mic_notification))
                .addAction(Notification.Action.Builder(null, getString(R.string.stop), action).build())
                .build()
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            null
        } catch (_: RuntimeException) {
            Trouble.Restricted
        }
        request.ready(failure)
        if (failure != null) stopSelfResult(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        current?.takeIf { it.id == active }?.finish?.invoke()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "dictation"
        private const val STOP = "finish"
        private const val ID = "capture"
        private class Request(val id: Int, val finish: () -> Unit, val ready: (Trouble?) -> Unit)
        private var sequence = 0
        private var current: Request? = null

        fun start(context: Context, finish: () -> Unit, ready: (Trouble?) -> Unit) {
            val request = Request(++sequence, finish, ready)
            current = request
            try {
                context.startForegroundService(Intent(context, MicService::class.java).putExtra(ID, request.id))
            } catch (_: RuntimeException) {
                current = null
                ready(Trouble.Restricted)
            }
        }

        fun stop(context: Context) {
            if (current == null) return
            current = null
            context.stopService(Intent(context, MicService::class.java))
        }
    }
}

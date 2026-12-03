package com.sdnext.runpod.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.sdnext.runpod.MainActivity
import com.sdnext.runpod.data.RunPodClient
import com.sdnext.runpod.data.VaultStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class PodMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        when (intent?.action) {
            ACTION_STOP_POD -> {
                val podId = intent.getStringExtra(EXTRA_POD_ID).orEmpty()
                scope.launch {
                    val cfg = VaultStore(applicationContext).load()
                    if (cfg.runpodApiKey.isNotBlank() && podId.isNotBlank()) {
                        RunPodClient().stopPod(cfg.runpodApiKey, podId)
                    }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_DISMISS -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val podId = intent?.getStringExtra(EXTRA_POD_ID).orEmpty()
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "SD.Next Pod Active"
                val subtitle = intent?.getStringExtra(EXTRA_SUBTITLE) ?: "Pod $podId running on RunPod"
                startForeground(NOTIFICATION_ID, buildNotification(podId, title, subtitle))
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "RunPod Active Session",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Keeps SD.Next session active and lets you stop your GPU pod anytime."
                    }
                )
            }
        }
    }

    private fun buildNotification(podId: String, title: String, subtitle: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPodIntent = Intent(this, PodMonitorService::class.java).apply {
            action = ACTION_STOP_POD
            putExtra(EXTRA_POD_ID, podId)
        }
        val stopPodPi = PendingIntent.getService(
            this, 1, stopPodIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        if (podId.isNotBlank()) {
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Pod", stopPodPi)
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "sdnext_runpod_session"
        private const val NOTIFICATION_ID = 7860
        const val ACTION_START = "com.sdnext.runpod.START_MONITOR"
        const val ACTION_STOP_POD = "com.sdnext.runpod.STOP_POD"
        const val ACTION_DISMISS = "com.sdnext.runpod.DISMISS_MONITOR"
        const val EXTRA_POD_ID = "pod_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"

        fun start(context: Context, podId: String, title: String, subtitle: String) {
            val intent = Intent(context, PodMonitorService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_POD_ID, podId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SUBTITLE, subtitle)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PodMonitorService::class.java))
        }
    }
}

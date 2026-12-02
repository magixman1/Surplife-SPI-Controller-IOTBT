package com.adam.surplifespi.service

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
import com.adam.surplifespi.MainActivity
import com.adam.surplifespi.ble.SurplifeBleManager
import com.adam.surplifespi.data.DevicePreferences
import com.adam.surplifespi.webhook.LocalWebhookServer

class SurplifeBridgeService : Service() {

    companion object {
        const val CHANNEL_ID = "surplife_iotbt_bridge"
        const val NOTIF_ID = 6250
        const val ACTION_START = "com.adam.surplifespi.START_BRIDGE"
        const val ACTION_STOP = "com.adam.surplifespi.STOP_BRIDGE"

        @Volatile
        var webhookServer: LocalWebhookServer? = null
            private set

        fun getOrCreateWebhookServer(context: Context): LocalWebhookServer {
            return webhookServer ?: synchronized(this) {
                webhookServer ?: LocalWebhookServer(
                    SurplifeBleManager.getInstance(context),
                    DevicePreferences(context)
                ).also { webhookServer = it }
            }
        }

        fun startBridge(context: Context, port: Int = 8080) {
            try {
                val intent = Intent(context, SurplifeBridgeService::class.java).apply {
                    action = ACTION_START
                    putExtra("port", port)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                // Fallback: start HTTP server in-process even if background foreground launch is restricted
                getOrCreateWebhookServer(context).start(port)
            }
        }

        fun stopBridge(context: Context) {
            try {
                val intent = Intent(context, SurplifeBridgeService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            } catch (_: Exception) {
                getOrCreateWebhookServer(context).stop()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            getOrCreateWebhookServer(this).stop()
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val port = intent?.getIntExtra("port", 8080) ?: 8080
        createNotificationChannel()
        val server = getOrCreateWebhookServer(this)
        server.start(port)

        val ip = server.getLocalIpAddress()
        val notification = buildNotification("Webhook active at http://$ip:$port")

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Exception) {
            // Keep service running without crashing if OS denies foreground promotion
        }

        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Surplife SmartThings Webhook Bridge",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the local HTTP webhook and IOTBT625 BLE link active"
            }
            val mgr = getSystemService(NotificationManager::class.java)
            mgr?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Surplife IOTBT625 Bridge Active")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }
}

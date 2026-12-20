package com.magpie.yingtao.core.service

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
import com.magpie.yingtao.R
import com.magpie.yingtao.core.float.FloatingWindowManager
import com.magpie.yingtao.core.gateway.gatewayServer
import com.magpie.yingtao.core.store.gatewaySettings
import com.magpie.yingtao.ui.MainActivity

/**
 * 前台服务：保持本地网关在后台运行，并在通知栏显示监听地址。
 * 启动时根据设置开启悬浮窗。
 */
class GatewayService : Service() {

    companion object {
        const val CHANNEL_ID = "gateway_service"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.magpie.yingtao.action.START_GATEWAY"
        const val ACTION_STOP = "com.magpie.yingtao.action.STOP_GATEWAY"

        fun start(context: Context) {
            val intent = Intent(context, GatewayService::class.java).setAction(ACTION_START)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, GatewayService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                gatewayServer.stop()
                FloatingWindowManager.hide()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForegroundWithNotification()
                gatewayServer.start()
                if (gatewaySettings.floatingWindow) {
                    FloatingWindowManager.show(this)
                } else {
                    FloatingWindowManager.hide()
                }
            }
        }
        return START_STICKY
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "网关运行状态",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "本地网关运行时的常驻通知"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun startForegroundWithNotification() {
        val intent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, GatewayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_gateway)
            .setContentTitle("樱桃网关正在运行")
            .setContentText("监听 ${gatewayServer.address} · 密钥${if (gatewaySettings.keyEnabled) "已启用" else "未启用"}")
            .setContentIntent(pending)
            .addAction(0, "停止网关", stopIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        FloatingWindowManager.hide()
        gatewayServer.stop()
        super.onDestroy()
    }
}

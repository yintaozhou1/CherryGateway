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
import com.magpie.yingtao.ui.MainActivity

/**
 * 浏览器登录等待期间的前台保活服务。
 * 跳转到系统浏览器后，应用会进入后台；前台服务避免进程被冻结/回收，
 * 保证本地环回回调服务器与 WorkBuddy state 轮询能正常完成。
 */
class LoginWaitService : Service() {

    companion object {
        const val CHANNEL_ID = "login_wait"
        const val NOTIFICATION_ID = 1002
        private const val ACTION_START = "com.magpie.yingtao.action.LOGIN_WAIT_START"
        private const val ACTION_STOP = "com.magpie.yingtao.action.LOGIN_WAIT_STOP"

        fun start(context: Context) {
            val intent = Intent(context, LoginWaitService::class.java).setAction(ACTION_START)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, LoginWaitService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "登录等待", NotificationManager.IMPORTANCE_LOW).apply {
                description = "浏览器登录等待回调期间的常驻通知"
                setShowBadge(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_gateway)
            .setContentTitle("等待登录授权")
            .setContentText("请在浏览器中完成登录，完成后会自动返回樱桃网关")
            .setContentIntent(pending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }
}

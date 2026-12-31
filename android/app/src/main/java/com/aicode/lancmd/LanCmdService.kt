package com.aicode.lancmd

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
import com.aicode.lancmd.net.ConnectionManager
import com.aicode.lancmd.net.ConnectionManager.LogKind
import com.aicode.lancmd.net.ConnectionManager.State
import com.aicode.lancmd.net.ConnectionManager.Status

/**
 * 常驻前台服务，保证 App 退到后台后长连接不被系统冻结。
 * 通知为最低优先级、可折叠，不打扰使用。
 */
class LanCmdService : Service(), ConnectionManager.Listener {

    companion object {
        private const val CHANNEL_ID = "lancmd_conn"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning = false
            private set

        @Volatile
        private var cameraAlerts = 0

        @Volatile
        private var instance: LanCmdService? = null

        /** 提醒数量显示在前台常驻通知里；服务没跑时由 Application 负责启动。 */
        fun updateCameraAlerts(count: Int) {
            cameraAlerts = count
            instance?.postNotification()
        }

        fun start(ctx: Context) {
            val intent = Intent(ctx, LanCmdService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
            } catch (t: Throwable) {
                // Android 12+ 在后台启动前台服务会抛
                // ForegroundServiceStartNotAllowedException；部分 ROM 直接抛 SecurityException。
                // 这里吞掉是刻意为之：保活失败可以接受，闪退不行。
                android.util.Log.w("LanCmd", "前台服务启动被拒绝: " + t.javaClass.simpleName)
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, LanCmdService::class.java))
            } catch (_: Exception) {
            }
        }
    }

    private var lastText = "正在连接…"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannel()
        ConnectionManager.addListener(this)
        ConnectionManager.start(this)
        if (!promoteToForeground()) {
            // 无法成为前台服务就自我了断，避免占用 Service 又被系统判为 ANR
            stopSelf()
            return
        }
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!promoteToForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    /**
     * startForeground 在 Android 12+ 可能抛 ForegroundServiceStartNotAllowedException，
     * Android 14+ 还要求先满足前台服务类型的前置条件，失败都会让进程直接崩溃。
     */
    private fun promoteToForeground(): Boolean = try {
        startForeground(NOTIF_ID, buildNotification(currentText()))
        true
    } catch (t: Throwable) {
        android.util.Log.w("LanCmd", "startForeground 失败: " + t.javaClass.simpleName)
        false
    }

    /**
     * Android 15+ 对 dataSync 类型前台服务有每日时长上限，超时会回调这里。
     * 不实现会被系统按崩溃处理，所以这里主动降级：
     * 停掉前台状态但保留连接，通知栏提示原因。
     */
    override fun onTimeout(startId: Int) {
        onTimeout(startId, 0)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        lastText = "后台保活已达系统时限，连接可能被挂起"
        postNotification()
        runCatching { stopForeground(STOP_FOREGROUND_DETACH) }
        isRunning = false
        // 连接本身不动：App 在前台时照常可用，用户可手动重开保活
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        isRunning = false
        ConnectionManager.removeListener(this)
        super.onDestroy()
    }

    /** Android 16 起带任务移除后仍尽量重建常驻服务。 */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!isRunning || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            startForegroundService(Intent(applicationContext, LanCmdService::class.java))
        } catch (_: Throwable) {
        }
    }

    override fun onStatus(status: Status) {
        lastText = when (status.state) {
            State.CONNECTED -> "${status.name} · ${status.host}"
            State.CONNECTING -> "正在连接 ${status.name.ifEmpty { status.host }}…"
            State.WAITING -> "已掉线，自动重连中…"
            State.STOPPED -> "已断开"
            State.IDLE -> "正在查找电脑…"
        }
        postNotification()
    }

    override fun onEvent(text: String, kind: LogKind) {
        if (kind == LogKind.ERROR) postNotification()
    }

    private fun currentText(): String =
        if (cameraAlerts > 0) "$lastText · 摄像头提醒 $cameraAlerts 台" else lastText

    private fun postNotification() {
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIF_ID, buildNotification(currentText()))
        } catch (t: Throwable) {
            android.util.Log.w("LanCmd", "通知更新失败: " + t.javaClass.simpleName)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "连接状态",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "保持与电脑的连接，掉线时自动重连"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            else PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LanCmd")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_terminal)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }
}

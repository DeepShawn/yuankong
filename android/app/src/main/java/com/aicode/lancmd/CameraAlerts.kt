package com.aicode.lancmd

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.aicode.lancmd.net.AgentClient
import com.aicode.lancmd.net.ConnectionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException

internal data class AlertCamera(val id: String, val name: String) {
    val label get() = "$name · ${id.take(8)}"
}

internal object CameraNotification {
    const val CHANNEL = "lancmd_camera_access"
    const val ID = 1102

    fun prepare(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "摄像头访问提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "所选 Windows 摄像头开始传输视频时提醒"
                }
            )
        }
    }

    fun enabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 26 ||
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)
    }

    fun post(context: Context, title: String, detail: String, id: Int = ID) {
        check(enabled(context)) { "请允许 LanCmd 发送摄像头通知" }
        val intent = Intent(context, CameraAlertsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(context, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_camera)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_SOUND)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(id, notification)
    }
}

/** Windows counts rising edges, including accesses that end between polls. */
internal class CameraEvents(private val deviceId: String) {
    private var last = 0L

    fun consume(frame: JSONObject): Long {
        require(frame.getString("device_id") == deviceId) { "提醒设备已改变" }
        if (frame.getString("status") != "watching") return 0
        val sequence = frame.getLong("sequence")
        require(sequence >= last) { "提醒会话已改变" }
        val delta = sequence - last
        last = sequence
        return delta
    }
}

/** Main-thread state outlives the settings screen, but never follows a reconnect. */
internal object CameraAlerts {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<String, Job>()
    var selected by mutableStateOf<List<AlertCamera>>(emptyList())
        private set
    var message by mutableStateOf("")
        private set
    var failed by mutableStateOf(false)
        private set

    fun clearPreviousResult() {
        if (selected.isEmpty()) {
            message = ""
            failed = false
        }
    }

    fun stop() {
        jobs.values.toList().forEach { it.cancel() }
    }

    fun stop(camera: AlertCamera) {
        jobs[camera.id]?.cancel()
    }

    fun start(context: Context, origin: AgentClient, camera: AlertCamera) {
        if (selected.any { it.id == camera.id }) return
        val app = context.applicationContext
        val computer = ConnectionManager.snapshot().name.ifBlank { origin.host }
        val notifyId = CameraNotification.ID + (camera.id.hashCode() and 0x0FFF)
        selected = selected + camera
        failed = false
        message = "正在连接 $computer…"
        val job = scope.launch {
            // A dedicated socket per camera lets alerts arrive independently.
            val channel = AgentClient(origin.host, origin.port)
            fun checkOrigin() {
                check(!origin.closed && ConnectionManager.sessionClient() === origin) {
                    "电脑连接已改变，提醒已停止。请重新选择摄像头。"
                }
            }
            try {
                checkOrigin()
                check(CameraNotification.enabled(app)) { "请允许 LanCmd 发送摄像头通知" }
                ConnectionManager.connectFeatureClient(channel, origin)
                val events = CameraEvents(camera.id)
                var request = JSONObject().put("action", "start").put("device_id", camera.id)
                while (true) {
                    checkOrigin()
                    check(CameraNotification.enabled(app)) { "通知权限已关闭，已停止提醒" }
                    val response = channel.call("camera_alerts", request, 15_000)
                    checkOrigin()
                    if (!response.optBoolean("ok")) throw IOException(response.optString("error", "提醒请求失败"))
                    when (response.getString("status")) {
                        "pending" -> message = "正在启动 $computer 上的 ${camera.label} 监测…"
                        "watching" -> {
                            val count = events.consume(response)
                            val active = response.optBoolean("active")
                            message = "${camera.label} · " + if (active) "$computer · 摄像头正在使用" else "$computer · 正在等待摄像头开启"
                            if (count > 0) {
                                val title = if (count > 1) "${camera.name} 已开启 $count 次" else "${camera.name} 已开启"
                                val detail = "$computer · ${camera.label}" + if (active) "" else " · 使用已结束"
                                CameraNotification.post(app, title, detail, notifyId)
                            }
                        }
                        "stopped" -> { message = "${camera.label} · 电脑端已停止提醒"; break }
                        "denied" -> throw IOException("电脑端未同意摄像头提醒")
                        "missing" -> throw IOException("摄像头已断开，请重新选择")
                        "unsupported" -> throw IOException("此 Windows 版本不支持摄像头活动监测")
                        else -> throw IOException("监测中断，请检查 Windows 媒体功能和摄像头驱动")
                    }
                    request = JSONObject().put("action", "status")
                    delay(1500)
                }
            } catch (e: CancellationException) {
                message = "${camera.label} · 已停止提醒"
                throw e
            } catch (e: Exception) {
                failed = true
                message = "${camera.label} · " + (e.message ?: "提醒已停止，请重新连接")
            } finally {
                channel.close() // The receiver releases the local watch on EOF.
                jobs.remove(camera.id)
                selected = selected.filterNot { it.id == camera.id }
                app.getSystemService(NotificationManager::class.java).cancel(notifyId)
            }
        }
        jobs[camera.id] = job
    }
}

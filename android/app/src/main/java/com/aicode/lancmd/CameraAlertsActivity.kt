package com.aicode.lancmd

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.json.JSONObject

class CameraAlertsActivity : WorkspaceActivity() {
    private var cameras by mutableStateOf<List<AlertCamera>>(emptyList())
    private var busy by mutableStateOf(false)
    private var allowed by mutableStateOf(false)
    private var headsUp by mutableStateOf(false)
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        updatePermission()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CameraNotification.prepare(this)
        content { Screen() }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        updatePermission()
    }

    private fun updatePermission() {
        allowed = CameraNotification.enabled(this)
        headsUp = Build.VERSION.SDK_INT < 26 ||
            (getSystemService(NotificationManager::class.java).getNotificationChannel(CameraNotification.CHANNEL)
                ?.importance ?: 0) >= NotificationManager.IMPORTANCE_HIGH
    }

    @Composable
    private fun Screen() = Page("摄像头访问提醒") {
        val picked = CameraAlerts.selected
        SectionCard("本次连接") {
            Note("选择摄像头后开始提醒，无需电脑确认。只检测视频流状态，不采集画面。可以同时监测多台摄像头；断线或切换电脑后需重新开启。")
            picked.forEach { camera ->
                InfoItem("已选摄像头", camera.label)
                Action("停止 ${camera.label}", primary = true) { CameraAlerts.stop(camera) }
            }
            if (CameraAlerts.message.isNotBlank()) StatusNote(CameraAlerts.message, CameraAlerts.failed)
            if (picked.size > 1) Action("停止全部提醒", primary = true) { CameraAlerts.stop() }
        }
        SectionCard("选择摄像头") {
            cameras.forEach { item ->
                val running = picked.any { it.id == item.id }
                Action(if (running) "${item.label}（监测中）" else item.label,
                    enabled = allowed && !busy && !running, primary = !running, modifier = Modifier.fillMaxWidth()) {
                    val client = origin
                    if (client == null) status("请先连接电脑并重新打开此页", true)
                    else CameraAlerts.start(this@CameraAlertsActivity, client, item)
                }
            }
            if (cameras.isEmpty()) Note("未找到支持提醒的摄像头")
            Action("刷新列表", enabled = !busy) { refresh() }
        }
        SectionCard("手机通知") {
            Note(when {
                !allowed -> "通知已关闭。请先允许 LanCmd 发送通知。"
                !headsUp -> "请在通知设置中开启悬浮通知，并提高此渠道的重要程度。"
                else -> "弹窗受系统悬浮通知、勿扰模式和后台运行限制影响。"
            })
            ActionRow {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    Action("允许通知") { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
                Action("通知设置") { openNotificationSettings() }
                Action("发送测试通知", enabled = allowed) {
                    runCatching {
                        CameraNotification.post(this@CameraAlertsActivity, "摄像头提醒测试", "这是一条本机测试通知，未访问摄像头。")
                    }.onFailure { status("无法发送，请检查通知权限", true) }
                }
            }
        }
    }

    private fun refresh() {
        if (busy) return
        CameraAlerts.clearPreviousResult()
        busy = true
        status("正在读取视频设备…")
        task {
            try {
                cameras = emptyList()
                val result = pinnedCall(origin, "camera_alerts", JSONObject().put("action", "list"))
                val items = result.getJSONArray("items")
                cameras = List(items.length()) { index ->
                    val item = items.getJSONObject(index)
                    AlertCamera(item.getString("device_id"), item.getString("name"))
                }
                status(if (cameras.isEmpty()) "未找到支持提醒的摄像头" else "找到 ${cameras.size} 台摄像头")
            } finally {
                busy = false
            }
        }
    }

    private fun openNotificationSettings() {
        val intent = when {
            Build.VERSION.SDK_INT >= 26 && getSystemService(NotificationManager::class.java).areNotificationsEnabled() ->
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, CameraNotification.CHANNEL)
            Build.VERSION.SDK_INT >= 26 -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        }
        runCatching { startActivity(intent) }.onFailure { status("请在系统设置中打开 LanCmd 通知", true) }
    }
}

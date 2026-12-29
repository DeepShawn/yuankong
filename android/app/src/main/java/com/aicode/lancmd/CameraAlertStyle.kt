package com.aicode.lancmd

import android.content.Context

/** 手机摄像头提醒的展示方式。 */
internal enum class CameraAlertStyle(val label: String) {
    NOTIFICATION("系统通知"),
    FULLSCREEN("全屏提醒"),
    CENTER("屏幕中心弹窗"),
}

/** 按用户选择的提醒方式发送：始终发系统通知，全屏/居中样式额外弹出悬浮提醒。 */
internal fun showCameraAlert(context: Context, title: String, detail: String, notificationId: Int = CameraNotification.ID): Boolean {
    CameraNotification.post(context, title, detail, notificationId)
    return when (Prefs.cameraAlertStyle(context)) {
        CameraAlertStyle.NOTIFICATION -> true
        CameraAlertStyle.FULLSCREEN -> CameraAlertOverlay.show(context, title, detail, fullScreen = true)
        CameraAlertStyle.CENTER -> CameraAlertOverlay.show(context, title, detail, fullScreen = false)
    }
}

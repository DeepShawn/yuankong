package com.aicode.lancmd

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** 显示在其他应用上层的提醒（全屏 / 屏幕中心弹窗），需要悬浮窗权限。 */
internal object CameraAlertOverlay {
    private var current: View? = null
    private var manager: WindowManager? = null

    fun canShow(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun show(context: Context, title: String, detail: String, fullScreen: Boolean): Boolean {
        if (!canShow(context)) return false
        val app = context.applicationContext
        val wm = app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        dismiss()
        val density = app.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        val screenWidth = app.resources.displayMetrics.widthPixels
        val root = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(28))
            background = GradientDrawable().apply {
                setColor(Color.rgb(28, 30, 34))
                cornerRadius = dp(18).toFloat()
            }
        }
        root.addView(TextView(app).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(if (fullScreen) 24f else 20f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        root.addView(TextView(app).apply {
            text = detail
            setTextColor(Color.rgb(210, 214, 220))
            setTextSize(16f)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(24))
        })
        root.addView(Button(app).apply {
            text = "关闭"
            setOnClickListener { dismiss() }
        })

        @Suppress("DEPRECATION")
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            if (fullScreen) WindowManager.LayoutParams.MATCH_PARENT else (screenWidth * 0.86f).toInt(),
            if (fullScreen) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }
        return try {
            wm.addView(root, params)
            current = root
            manager = wm
            true
        } catch (t: Throwable) {
            false
        }
    }

    fun dismiss() {
        val view = current ?: return
        current = null
        runCatching { manager?.removeViewImmediate(view) }
    }
}

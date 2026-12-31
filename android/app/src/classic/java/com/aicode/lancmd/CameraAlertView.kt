package com.aicode.lancmd

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

internal fun cameraAlertView(app: Context, title: String, detail: String, fullScreen: Boolean, dismiss: () -> Unit): View {
    val density = app.resources.displayMetrics.density
    fun dp(value: Int) = (value * density + 0.5f).toInt()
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

    return root
}

package com.aicode.lancmd

import android.content.Context

private fun Context.px(value: Int) = (value * resources.displayMetrics.density).toInt()

/**
 * 供系统确认框内使用的输入框。确认与删除一类的弹窗仍用系统对话框，
 * 这里让其中的控件与页面外观一致。
 */
internal fun Context.dialogInput(
    hint: String = "",
    text: String = "",
    singleLine: Boolean = true,
    enabled: Boolean = true
): android.widget.EditText = android.widget.EditText(this).apply {
    this.hint = hint
    setText(text)
    isEnabled = enabled
    if (singleLine) setSingleLine()
    Themes.styleInput(this)
    textSize = 14f
}

/** 供系统确认框内使用的下拉框。 */
internal fun Context.dialogSpinner(items: List<String>, selected: Int = 0, title: String): android.widget.Spinner =
    android.widget.Spinner(this).apply {
        contentDescription = title
        adapter = android.widget.ArrayAdapter(
            this@dialogSpinner,
            android.R.layout.simple_spinner_dropdown_item,
            items
        )
        if (selected in items.indices) setSelection(selected)
        setBackgroundResource(R.drawable.input_bg)
        minimumHeight = px(48)
        setPadding(px(14), paddingTop, px(14), paddingBottom)
    }

/** 供系统确认框内使用的按钮。 */
internal fun Context.dialogButton(text: String, onClick: () -> Unit) =
    com.google.android.material.button.MaterialButton(this).apply {
        this.text = text
        minHeight = px(48)
        setTextColor(Themes.color(this@dialogButton, R.color.accent))
        backgroundTintList = android.content.res.ColorStateList.valueOf(
            Themes.color(this@dialogButton, R.color.surface_variant)
        )
        cornerRadius = px(Themes.corner(context))
        isAllCaps = false
        setOnClickListener { onClick() }
    }

/** 系统确认框内的纵向容器。 */
internal fun Context.dialogBox(): android.widget.LinearLayout = android.widget.LinearLayout(this).apply {
    orientation = android.widget.LinearLayout.VERTICAL
    setPadding(px(20), 0, px(20), 0)
}

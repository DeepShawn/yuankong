package com.aicode.lancmd

import android.content.Context
import android.widget.*

internal class TransferPanel(private val ctx: Context, initialTitle: String) {
    private fun px(value: Int) = (value * ctx.resources.displayMetrics.density).toInt()
    private val heading = android.widget.TextView(ctx).apply {
        text = initialTitle
        setTextColor(Themes.color(ctx, R.color.text))
        textSize = 14.5f
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
    }
    private val bar = android.widget.ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progress = 0
        progressTintList = android.content.res.ColorStateList.valueOf(Themes.color(ctx, R.color.accent))
    }
    private val info = android.widget.TextView(ctx).apply {
        text = "0%"
        setTextColor(Themes.color(ctx, R.color.dim))
        textSize = 12f
    }
    val body = ctx.dialogBox()

    init {
        body.setPadding(px(22), px(18), px(22), px(6))
        body.addView(heading)
        body.addView(
            bar,
            android.widget.LinearLayout.LayoutParams(-1, px(6)).apply { topMargin = px(14) }
        )
        body.addView(
            info,
            android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) }
        )
    }

    var title: String
        get() = heading.text.toString()
        set(value) { heading.text = value }
    var progress: Int
        get() = bar.progress
        set(value) { bar.progress = value }
    var detail: String
        get() = info.text.toString()
        set(value) { info.text = value }
}

internal class PreviewPanel(private val context: Context) {
    private val text = TextView(context).apply {
        setPadding(24, 24, 24, 24)
        setTextColor(Themes.color(context, R.color.text))
        textSize = 13f
        setTextIsSelectable(true)
    }
    val body = ScrollView(context).apply { addView(text) }
    var mono = false
        set(value) {
            field = value
            text.typeface = if (value) android.graphics.Typeface.MONOSPACE else android.graphics.Typeface.DEFAULT
        }
    var value: String
        get() = text.text.toString()
        set(value) { text.text = value }
    fun showImage(bitmap: android.graphics.Bitmap) {
        body.removeAllViews()
        body.addView(ImageView(context).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(bitmap)
        })
    }
}

internal class JobPanel(private val context: Context) {
    private val label = TextView(context).apply {
        text = "正在读取…"
        setTextColor(Themes.color(context, R.color.dim))
        textSize = 12f
    }
    private val list = ListView(context)
    val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(24, 8, 24, 8)
        addView(label)
        addView(list, LinearLayout.LayoutParams(-1, (320 * context.resources.displayMetrics.density).toInt()))
    }
    var status: String?
        get() = label.text.toString()
        set(value) { label.text = value }
    fun onSelect(action: (Int) -> Unit) = list.setOnItemClickListener { _, _, index, _ -> action(index) }
    fun display(items: List<String>) {
        list.adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, items)
    }
}

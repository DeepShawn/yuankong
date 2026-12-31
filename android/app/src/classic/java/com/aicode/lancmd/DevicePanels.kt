package com.aicode.lancmd

import android.content.Context
import android.widget.*
import com.google.android.material.button.MaterialButton

internal class AudioPanel(private val activity: Context) {
    fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
    val info = TextView(activity).apply { text = "正在读取电脑音量…"; textSize = 16f }
    val slider = SeekBar(activity).apply { max = 100; contentDescription = "电脑主音量"; id = R.id.audioSlider }
    val row = LinearLayout(activity)
    val controls = ArrayList<android.view.View>().apply { add(slider) }
    private lateinit var mute: MaterialButton
    var message: String
        get() = info.text.toString()
        set(value) { info.text = value }

    fun busy() { controls.forEach { it.isEnabled = false } }
    fun ready(loaded: Boolean) { controls.forEach { it.isEnabled = loaded || it.tag == "refresh" } }
    fun display(volume: Int, muted: Boolean) {
        slider.progress = volume
        info.text = "$volume%${if (muted) " · 已静音" else ""}"
        mute.text = if (muted) "取消静音" else "静音"
    }

    fun bind(change: (Int) -> Unit, toggle: () -> Unit, refresh: () -> Unit) {
        body.addView(info)
        body.addView(slider)
        body.addView(row)
        listOf("−10" to -10, "+10" to 10).forEach { (title, amount) ->
            val button = MaterialButton(activity).apply {
                text = title; minWidth = 0
                setOnClickListener { change(slider.progress + amount) }
            }
            controls.add(button); row.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }
        mute = MaterialButton(activity).apply {
            text = "静音"; minWidth = 0; id = R.id.audioMute
            setOnClickListener { toggle() }
        }
        controls.add(mute); row.addView(mute, LinearLayout.LayoutParams(0, -2, 1f))
        val presets = LinearLayout(activity)
        listOf(0, 25, 50, 75, 100).forEach { percent ->
            val button = MaterialButton(activity).apply {
                text = "$percent%"; textSize = 11f; minWidth = 0; setPadding(0, 0, 0, 0)
                setOnClickListener { change(percent) }
            }
            controls.add(button); presets.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }
        body.addView(presets)
        body.addView(MaterialButton(activity).apply {
            text = "刷新"; tag = "refresh"; controls.add(this); setOnClickListener { refresh() }
        })
        body.addView(TextView(activity).apply { text = "调节 Windows 默认输出设备的主音量。静音状态单独控制。"; textSize = 12f })
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, user: Boolean) { if (user) info.text = "$progress%" }
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) { change(bar.progress) }
        })
    }
}

internal class DirectoryPanel(private val activity: Context) {
    fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), 0) }
    val location = TextView(activity).apply { setTextIsSelectable(true); textSize = 13f }
    val drives = LinearLayout(activity)
    val up = MaterialButton(activity).apply { text = "上一级" }
    val list = ListView(activity)
    val note = TextView(activity).apply { textSize = 12f; text = "点选文件夹进入，再选择当前文件夹" }

    init {
        body.addView(location)
        body.addView(HorizontalScrollView(activity).apply { addView(drives) })
        body.addView(up)
        body.addView(list, LinearLayout.LayoutParams(-1, dp(240)))
        body.addView(note)
    }

    var listEnabled: Boolean
        get() = list.isEnabled
        set(value) { list.isEnabled = value }
    var upEnabled: Boolean
        get() = up.isEnabled
        set(value) { up.isEnabled = value }
    var message: String
        get() = note.text.toString()
        set(value) { note.text = value }
    var path: String
        get() = location.text.toString()
        set(value) { location.text = value }

    fun addDrive(root: String, load: () -> Unit) {
        drives.addView(MaterialButton(activity).apply { text = root; setOnClickListener { load() } })
    }
    fun onParent(load: () -> Unit) = up.setOnClickListener { load() }
    fun display(folders: List<String>, select: (String) -> Unit) {
        list.adapter = ArrayAdapter(activity, android.R.layout.simple_list_item_1, folders.map { "📁  $it" })
        list.setOnItemClickListener { _, _, index, _ -> select(folders[index]) }
    }
}

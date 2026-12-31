package com.aicode.lancmd

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.preference.SliderPreference
import kotlin.math.roundToInt

internal class AudioPanel(context: Context) : DialogField {
    val body get() = this
    var message by mutableStateOf("正在读取电脑音量…")
    private var volume by mutableIntStateOf(0)
    private var muted by mutableStateOf(false)
    private var enabled by mutableStateOf(false)
    private var loading by mutableStateOf(true)
    private lateinit var change: (Int) -> Unit
    private lateinit var toggle: () -> Unit
    private lateinit var refresh: () -> Unit

    fun bind(change: (Int) -> Unit, toggle: () -> Unit, refresh: () -> Unit) {
        this.change = change
        this.toggle = toggle
        this.refresh = refresh
    }
    fun busy() { loading = true; enabled = false }
    fun ready(loaded: Boolean) { loading = false; enabled = loaded }
    fun display(volume: Int, muted: Boolean) {
        this.volume = volume
        this.muted = muted
        message = ""
    }

    @Composable override fun Render() {
        var level by remember(volume, loading) { mutableFloatStateOf(volume.toFloat()) }
        if (message.isNotBlank()) Note(message)
        DialogCard {
            SliderPreference(
                value = level, onValueChange = { level = it }, title = "电脑主音量",
                valueRange = 0f..100f, valueText = "${level.roundToInt()}%", enabled = enabled,
                onValueChangeFinished = { if (enabled) change(level.roundToInt()) }
            )
            SuperSwitch(title = "静音", checked = muted, enabled = enabled, onCheckedChange = { toggle() })
        }
        Spacer(Modifier.height(8.dp))
        ActionRow {
            Action("−10", enabled, modifier = Modifier.weight(1f)) { change(volume - 10) }
            Action("+10", enabled, modifier = Modifier.weight(1f)) { change(volume + 10) }
            Action("刷新", !loading, modifier = Modifier.weight(1f), onClick = refresh)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val capacity = (maxWidth.value / (54f * LocalDensity.current.fontScale)).toInt()
            FlowRow(
                Modifier.fillMaxWidth(), maxItemsInEachRow = if (capacity >= 5) 5 else capacity.coerceIn(1, 3),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                InlineActions {
                    listOf(0, 25, 50, 75, 100).forEach { preset ->
                        SelectionAction("$preset%", volume == preset, enabled, Modifier.weight(1f)) { change(preset) }
                    }
                }
            }
        }
        Note("调节 Windows 默认输出设备的主音量。静音状态单独控制。")
    }
}

internal class DirectoryPanel(context: Context) : DialogField {
    val body get() = this
    var path by mutableStateOf("")
    var message by mutableStateOf("点选文件夹进入，再选择当前文件夹")
    var listEnabled by mutableStateOf(false)
    var upEnabled by mutableStateOf(false)
    private val drives = mutableStateMapOf<String, () -> Unit>()
    private var folders by mutableStateOf(emptyList<String>())
    private var openFolder: (String) -> Unit = {}
    private var parent: () -> Unit = {}

    fun addDrive(root: String, load: () -> Unit) { drives[root] = load }
    fun onParent(load: () -> Unit) { parent = load }
    fun display(folders: List<String>, select: (String) -> Unit) {
        this.folders = folders
        openFolder = select
    }

    @Composable override fun Render() {
        SelectionContainer { Text(path) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            InlineActions {
                Action("上一级", enabled = upEnabled, onClick = parent)
                drives.forEach { (drive, open) -> Action(drive, onClick = open) }
            }
        }
        DialogCard {
            LazyColumn(Modifier.heightIn(max = 240.dp)) {
                items(folders, key = { it }) { name ->
                    RowItem(name, enabled = listEnabled, leadingIcon = AppIcons.Folder) { openFolder(name) }
                }
            }
        }
        Note(message)
    }
}

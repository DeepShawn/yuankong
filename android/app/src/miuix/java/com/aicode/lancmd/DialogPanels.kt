package com.aicode.lancmd

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class TransferPanel(context: Context, initialTitle: String) : DialogField {
    val body get() = this
    var title by mutableStateOf(initialTitle)
    var progress by mutableIntStateOf(0)
    var detail by mutableStateOf("0%")

    @Composable override fun Render() {
        MiuixText(title, style = MiuixTheme.textStyles.headline1)
        Progress(progress / 100f)
        Note(detail)
    }
}

internal class PreviewPanel(context: Context) : DialogField {
    val body get() = this
    var mono by mutableStateOf(false)
    var value by mutableStateOf("")
    private var image by mutableStateOf<Bitmap?>(null)
    fun showImage(bitmap: Bitmap) { image = bitmap }

    @Composable override fun Render() {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), "图片预览", Modifier.fillMaxWidth().heightIn(max = 480.dp))
        } else SelectionContainer {
            Text(value, fontFamily = if (mono) FontFamily.Monospace else null)
        }
    }
}

internal class JobPanel(context: Context) : DialogField {
    val body get() = this
    var status by mutableStateOf<String?>("正在读取…")
    private var entries by mutableStateOf(emptyList<String>())
    private var onOpen: (Int) -> Unit = {}
    fun onSelect(action: (Int) -> Unit) { onOpen = action }
    fun display(items: List<String>) { entries = items }

    @Composable override fun Render() {
        Note(status.orEmpty())
        GlassCard(Modifier.fillMaxWidth()) {
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(entries.size) { index ->
                    val title = entries[index]
                    BasicComponent(title = title, onClick = { if (entries.getOrNull(index) == title) onOpen(index) })
                }
            }
        }
    }
}

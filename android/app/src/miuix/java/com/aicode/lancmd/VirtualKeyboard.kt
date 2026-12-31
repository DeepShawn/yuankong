package com.aicode.lancmd

import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Android view boundary retained for the desktop's detachable controls pane. */
class VirtualKeyboard(context: Context, private val send: (List<String>) -> Unit) : AbstractComposeView(context) {
    private var page by mutableIntStateOf(0)
    private val modifiers = mutableStateListOf<String>()
    private var active by mutableStateOf(true)

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        active = enabled
        if (!enabled) resetModifiers()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) resetModifiers()
    }

    fun resetModifiers() = modifiers.clear()

    private fun press(label: String) {
        if (!active) return
        val code = KeyboardLayout.keyName(label)
        if (code in KeyboardLayout.MODIFIERS) {
            if (!modifiers.remove(code)) modifiers.add(code)
        } else {
            val chord = KeyboardLayout.chord(modifiers, label)
            resetModifiers()
            send(chord)
        }
    }

    @Composable
    override fun Content() {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(6.dp)) {
                SegmentedTabs(KeyboardLayout.tabs, page) { page = it }
                KeyLine(KeyboardLayout.modifiers)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val label = when {
                        !active -> "开始控制后可发送按键"
                        modifiers.isEmpty() -> if (page == 1) "符号按美式键位发送" else "修饰键仅作用于下一个按键"
                        else -> modifiers.joinToString(" + ") + " · 下一键"
                    }
                    Text(label, Modifier.weight(1f).padding(start = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        color = secondaryTextColor(), fontSize = 12.sp)
                    TextButton(
                        "清除", ::resetModifiers, enabled = active && modifiers.isNotEmpty(),
                        modifier = Modifier.semantics { contentDescription = "清除已选修饰键" },
                        minHeight = 36.dp, insideMargin = PaddingValues(6.dp), textStyle = MiuixTheme.textStyles.footnote1
                    )
                }
                KeyboardLayout.pages[page].forEach { KeyLine(it) }
                KeyboardLayout.editing.forEach { KeyLine(it) }
            }
        }
    }

    @Composable
    private fun KeyLine(row: KeyRow) {
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (row.inset > 0f) Spacer(Modifier.weight(row.inset))
            row.labels.forEachIndexed { index, label ->
                val code = KeyboardLayout.keyName(label)
                val selectedKey = code in modifiers
                val size = when {
                    label.length == 1 -> 16.sp
                    label.length >= 5 -> 11.sp
                    else -> 12.sp
                }
                TextButton(
                    text = label, onClick = { press(label) }, enabled = active,
                    modifier = Modifier.weight(row.weights[index]).semantics {
                        contentDescription = KeyboardLayout.description(label)
                        if (code in KeyboardLayout.MODIFIERS) {
                            selected = selectedKey
                            stateDescription = if (selectedKey) "已选，仅用于下一个按键" else "未选"
                        }
                    },
                    colors = if (selectedKey || label == "Enter") ButtonDefaults.textButtonColorsPrimary()
                        else ButtonDefaults.textButtonColors(),
                    cornerRadius = 12.dp, minWidth = 0.dp, minHeight = 44.dp,
                    insideMargin = PaddingValues(horizontal = 0.dp, vertical = 6.dp),
                    textStyle = MiuixTheme.textStyles.body2.copy(fontSize = size, fontWeight = FontWeight.Medium)
                )
            }
            if (row.inset > 0f) Spacer(Modifier.weight(row.inset))
        }
    }
}

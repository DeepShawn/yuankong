package com.aicode.lancmd

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MainActivity.ConsoleOutput(modifier: Modifier) {
    ShellSelector()
    Card(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            .semantics { contentDescription = "命令输出" },
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MiuixText("输出", Modifier.weight(1f), style = MiuixTheme.textStyles.headline1)
            IconAction(AppIcons.Trash, "清空控制台", { consoleText = "" }, enabled = consoleText.isNotBlank())
        }
        if (consoleText.isBlank()) {
            MiuixText(
                if (connected) "运行命令后，输出会显示在这里。" else "连接电脑后即可输入命令。",
                style = MiuixTheme.textStyles.body2, color = secondaryTextColor()
            )
        } else {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(consoleText.takeLast(8000), fontSize = 14.sp, lineHeight = 21.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable
internal fun MainActivity.CommandComposer() {
    val diagnostics = shell == "diagnostics"
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
        // 单行排列，放不下时（大字号、窄屏）横向滑动，不折行。
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (diagnostics) {
                QuickChip("内核工具") { startActivity(Intent(this@CommandComposer, KernelStatsActivity::class.java)) }
            } else {
                commandOptions().forEach { option -> QuickChip(option.text, option.onClick) }
            }
        }
        if (diagnostics) Note("只读，每行一条 · ${KernelDiagnostics.COMMANDS}")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (diagnostics) {
                TextField(
                    value = diagnosticDraft, onValueChange = { if (it.length <= 1024) diagnosticDraft = it },
                    modifier = Modifier.weight(1f), label = "每行输入一条诊断命令", useLabelAsPlaceholder = true,
                    singleLine = false, minLines = 3, maxLines = 5, insideMargin = DpSize(14.dp, 12.dp)
                )
            } else {
                TextField(
                    value = commandLine, onValueChange = { commandLine = it.take(8192) },
                    modifier = Modifier.weight(1f), label = "输入命令", useLabelAsPlaceholder = true,
                    singleLine = true, insideMargin = DpSize(14.dp, 12.dp),
                    leadingIcon = { Icon(AppIcons.Terminal, null, Modifier.padding(start = 12.dp, end = 7.dp).size(22.dp)) }
                )
            }
            Action(if (diagnostics) "查询" else "发送", enabled = connected, primary = true,
                modifier = Modifier.widthIn(min = 72.dp), onClick = ::sendTyped)
        }
    }
}

/** 命令环境是三选一的模式，用分段控件和下方的操作按钮区分开。 */
@Composable
private fun MainActivity.ShellSelector() {
    val colors = MiuixTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp)).background(colors.secondaryVariant).padding(4.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        shellOptions().forEach { option ->
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (option.selected) colors.primary else Color.Transparent)
                    .selectable(option.selected, role = Role.Tab, onClick = option.onClick)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                MiuixText(option.text, style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center,
                    color = if (option.selected) colors.onPrimary else colors.onSurface)
            }
        }
    }
}

@Composable
private fun QuickChip(text: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
            .background(MiuixTheme.colorScheme.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        MiuixText(text, style = MiuixTheme.textStyles.body2, maxLines = 1)
    }
}

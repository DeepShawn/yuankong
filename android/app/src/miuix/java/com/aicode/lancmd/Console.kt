package com.aicode.lancmd

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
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
        ActionRow {
            shellOptions().forEach { option ->
                SelectionAction(option.text, option.selected, modifier = Modifier.weight(1f), onClick = option.onClick)
            }
        }
        ActionRow {
            if (diagnostics) {
                Action("内核工具") { startActivity(Intent(this@CommandComposer, KernelStatsActivity::class.java)) }
            } else {
                commandOptions().forEach { option ->
                    // 不均分宽度：360dp 屏幕上均分会把四字标签折成两行。
                    Action(option.text, onClick = option.onClick)
                }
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

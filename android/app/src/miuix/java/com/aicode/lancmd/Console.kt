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
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MainActivity.ConnectionFeedback() {
    val summary = if (connected) listOf(deviceSub, latencyText).filter(String::isNotBlank).joinToString(" · ")
        else overlayMessage
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        BasicComponent(
            title = deviceName.ifBlank { "电脑连接" }, summary = summary.ifBlank { null },
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            startAction = { IconTile(AppIcons.Sidebar) },
            endActions = {
                if (overlayVisible && !overlayBusy) IconAction(AppIcons.Refresh, "立即重连", ::retryFromConsole)
                if (overlayVisible && firewallHelpVisible) IconAction(AppIcons.Help, "连接帮助", ::showFirewallHelp)
            }
        )
    }
}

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
        FlowRow(
            Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val shells = shellOptions()
            ActionMenu("选择命令环境", AppIcons.ChevronDown, shells, shells.firstOrNull { it.selected }?.text ?: "CMD")
            if (diagnostics) {
                Action("内核工具") { startActivity(Intent(this@CommandComposer, KernelStatsActivity::class.java)) }
            } else {
                ActionMenu("命令选项", AppIcons.More, commandOptions(), label = "命令选项")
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

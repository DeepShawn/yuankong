package com.aicode.lancmd

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.aicode.lancmd.net.ConnectionManager
import com.aicode.lancmd.net.ConnectionManager.LogKind
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val ConnectedGreen = Color(0xFF16886B)

private val MainActivity.connectionDetail: String
    get() = if (connected) listOf(deviceSub, latencyText).filter(String::isNotBlank).joinToString(" · ")
    else overlayMessage.ifBlank { deviceSub }

/** 当前电脑的名称和状态；控制台里点它回首页管理。 */
@Composable
private fun MainActivity.ComputerRow(endActions: @Composable RowScope.() -> Unit = {}) {
    BasicComponent(
        title = deviceName.ifBlank { "电脑连接" }, summary = connectionDetail.ifBlank { null },
        startAction = {
            IconTile(AppIcons.Sidebar, Modifier.padding(end = 6.dp),
                color = if (connected) ConnectedGreen else MiuixTheme.colorScheme.onSurfaceVariantSummary)
        },
        endActions = endActions
    )
}

/** 控制台顶部的连接状态。 */
@Composable
internal fun MainActivity.ConnectionFeedback() {
    Card(Modifier.fillMaxWidth().padding(horizontal = PageMargin).padding(bottom = 6.dp)) {
        ComputerRow {
            if (overlayVisible && !overlayBusy) IconAction(AppIcons.Refresh, "立即重连", ::retryFromConsole)
            if (overlayVisible && firewallHelpVisible) IconAction(AppIcons.Help, "连接帮助", ::showFirewallHelp)
        }
    }
}

/** 首页：连接状态、常用工具、电源和电脑管理。 */
@Composable
internal fun MainActivity.Dashboard(
    state: LazyListState, pins: List<String>, recent: List<String>, onOpen: (HomeCatalog.Entry) -> Unit,
    showConsole: () -> Unit, allTools: () -> Unit
) {
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 12.dp)) {
        item { ConnectionCard() }
        item { WorkspaceFeedback(showConnection = false) }
        item {
            SectionCard("常用工具") {
                pins.mapNotNull(HomeCatalog::find).forEach { entry ->
                    ToolRow(entry, connected || !entry.requiresConnection, summary = false) { onOpen(entry) }
                }
                ArrowPreference(title = "全部工具", summary = "点工具右侧的星标调整常用", onClick = allTools)
            }
        }
        val opened = recent.mapNotNull(HomeCatalog::find)
        if (opened.isNotEmpty()) item {
            SectionCard("最近使用") {
                opened.forEach { entry ->
                    ToolRow(entry, connected || !entry.requiresConnection, summary = false) { onOpen(entry) }
                }
            }
        }
        item {
            SectionCard("电源") {
                PowerRow("锁定") { showConsole(); doLock() }
                PowerRow("重启", destructive = true) { showConsole(); confirmPower("restart", "重启") }
                PowerRow("关机", destructive = true) { showConsole(); confirmPower("shutdown", "关机") }
            }
        }
        item {
            SectionCard("电脑") {
                ArrowPreference(title = "切换电脑", summary = "局域网电脑与历史", onClick = ::switchComputer)
                ArrowPreference(title = "手动输入地址", onClick = ::manualDialog)
                RowItem("电脑信息", enabled = connected, onClick = ::showInfo)
                RowItem("测试连接", enabled = connected) { showConsole(); pingOnce() }
                RowItem("重新连接", onClick = ::retryFromConsole)
                RowItem("断开连接") {
                    ConnectionManager.stop()
                    log("已断开（不再自动重连）", LogKind.INFO)
                }
            }
        }
    }
}

@Composable
private fun MainActivity.ConnectionCard() {
    SectionCard {
        ComputerRow()
        if (overlayVisible && !overlayBusy) Action("立即重连", primary = true, onClick = ::retryFromConsole)
        if (overlayVisible && firewallHelpVisible) Action("连接帮助", onClick = ::showFirewallHelp)
    }
    // 还没有信任过任何电脑时，首次配对要用的入口直接放在首页。
    if (!connected && Prefs.trustedHosts(this).isEmpty()) SectionCard {
        ArrowPreference(title = "连接密钥", summary = "首次连接：先导出手机公钥",
            startAction = { IconTile(AppIcons.Key, Modifier.padding(end = 6.dp)) }, onClick = ::openConnectionKeys)
    }
}

@Composable
private fun MainActivity.PowerRow(title: String, destructive: Boolean = false, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    BasicComponent(
        modifier = Modifier.preferenceEnabled(connected), title = title,
        titleColor = BasicComponentDefaults.titleColor(color = if (destructive) colors.error else colors.onSurface),
        enabled = connected, onClick = onClick
    )
}

internal fun MainActivity.openConnectionKeys() =
    startActivity(Intent(this, ComputersActivity::class.java).putExtra(ComputersActivity.OPEN_KEYS, true))

@Composable
internal fun MainActivity.SettingsPane() {
    var resident by remember { mutableStateOf(LanCmdService.isRunning) }
    var appearance by remember { mutableStateOf(Prefs.appearance(this)) }
    fun apply(next: Appearance) {
        appearance = next
        Prefs.saveAppearance(this, next)
        recreate()
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        item { WorkspaceFeedback(showConnection = false) }
        item {
            SectionCard("外观") {
                OverlayDropdownPreference(
                    items = ColorMode.entries.map { it.label }, selectedIndex = appearance.colorMode.ordinal,
                    title = "颜色模式", onSelectedIndexChange = { apply(appearance.copy(colorMode = ColorMode.entries[it])) }
                )
                SuperSwitch(appearance.highContrast, { apply(appearance.copy(highContrast = it)) }, "高对比度")
            }
        }
        item {
            SectionCard("连接") {
                RowItem("连接密钥", "导出手机公钥或管理已信任的电脑", onClick = ::openConnectionKeys)
                SuperSwitch(resident, { wanted ->
                    if (LanCmdService.isRunning != wanted) toggleResident()
                    resident = wanted
                }, "后台常驻", summary = "退到后台也保持连接")
                RowItem("清除连接记录", "同时删除已信任的电脑指纹", onClick = ::confirmForget)
            }
        }
        item {
            SectionCard("应用") {
                RowItem("检查更新", "LanCmd Miuix  " + BuildConfig.VERSION_NAME, enabled = !updateChecking) {
                    checkForUpdate(true)
                }
                RowItem("查看崩溃日志", onClick = ::showCrashLog)
                RowItem("关于", onClick = ::about)
            }
        }
    }
}

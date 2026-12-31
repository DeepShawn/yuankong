package com.aicode.lancmd

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aicode.lancmd.net.ConnectionManager
import com.aicode.lancmd.net.ConnectionManager.LogKind
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val ConnectedGreen = Color(0xFF16886B)

private val MainActivity.connectionDetail: String
    get() = if (connected) listOf(deviceSub, latencyText).filter(String::isNotBlank).joinToString(" · ")
    else overlayMessage.ifBlank { deviceSub }

/** 当前电脑。点开是连接与电源操作。 */
@Composable
internal fun MainActivity.DeviceCard(quickActions: Boolean) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        BasicComponent(
            title = deviceName.ifBlank { "电脑连接" }, summary = connectionDetail.ifBlank { null },
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            startAction = {
                IconTile(AppIcons.Sidebar, color = if (connected) ConnectedGreen else MiuixTheme.colorScheme.primary)
            },
            endActions = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (quickActions && overlayVisible && !overlayBusy) {
                        IconAction(AppIcons.Refresh, "立即重连", ::retryFromConsole)
                    }
                    if (quickActions && overlayVisible && firewallHelpVisible) {
                        IconAction(AppIcons.Help, "连接帮助", ::showFirewallHelp)
                    }
                    MiuixText("管理", Modifier.padding(start = 4.dp).semantics { contentDescription = "管理电脑" },
                        style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.primary)
                }
            },
            onClick = { notices.sheetOpen = true }
        )
    }
}

/** 控制台用的紧凑版：重连和帮助放在电脑卡片里，给输出留出高度。 */
@Composable
internal fun MainActivity.ConnectionFeedback() = DeviceCard(quickActions = true)

@Composable
internal fun MainActivity.OfflineBanner() {
    if (connected) return
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiuixText("未连接，灰色的工具暂时用不了", Modifier.weight(1f), style = MiuixTheme.textStyles.body2)
            if (overlayVisible && !overlayBusy) Action("立即重连", primary = true, onClick = ::retryFromConsole)
        }
        if (overlayVisible && firewallHelpVisible) Action("连接帮助", onClick = ::showFirewallHelp)
    }
}

/** 电脑面板：连接、切换和电源。[showResult] 切到能看到执行结果的页面。 */
@Composable
internal fun MainActivity.ComputerSheet(showResult: () -> Unit) {
    val close = { notices.sheetOpen = false }
    fun pick(action: () -> Unit) {
        close()
        action()
    }
    GlassDialog(
        show = notices.sheetOpen, onDismissRequest = close, backdrop = LocalPageBackdrop.current,
        stroke = if (LocalBlurEnabled.current) GlassDialogDefaults.stroke() else null
    ) {
        DialogPanel(deviceName.ifBlank { "电脑连接" }, close, actions = {
            DialogActions(1) { DialogAction("关闭", Modifier.fillMaxWidth(), onClick = close) }
        }) {
            Note(connectionDetail)
            // 两列两行：四个一行时四字按钮会折行。
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action(if (connected) "重连" else "立即重连", modifier = Modifier.weight(1f)) {
                    pick(::retryFromConsole)
                }
                Action("断开", modifier = Modifier.weight(1f)) {
                    pick {
                        ConnectionManager.stop()
                        log("已断开（不再自动重连）", LogKind.INFO)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("电脑信息", enabled = connected, modifier = Modifier.weight(1f)) { pick(::showInfo) }
                Action("测试连接", enabled = connected, modifier = Modifier.weight(1f)) {
                    pick { showResult(); pingOnce() }
                }
            }
            GlassCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                ArrowPreference(title = "切换电脑", summary = "局域网电脑与历史", onClick = { pick(::switchComputer) })
                ArrowPreference(title = "手动输入地址", onClick = { pick(::manualDialog) })
            }
            SectionLabel("电源")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogAction("锁定", Modifier.weight(1f), connected) { pick { showResult(); doLock() } }
                DialogAction("重启", Modifier.weight(1f), connected, GlassDialogButtonRole.Destructive) {
                    pick { showResult(); confirmPower("restart", "重启") }
                }
                DialogAction("关机", Modifier.weight(1f), connected, GlassDialogButtonRole.Destructive) {
                    pick { showResult(); confirmPower("shutdown", "关机") }
                }
            }
        }
    }
}

internal fun MainActivity.openConnectionKeys() =
    startActivity(Intent(this, ComputersActivity::class.java).putExtra(ComputersActivity.OPEN_KEYS, true))

@Composable
internal fun MainActivity.SettingsPane() {
    var resident by remember { mutableStateOf(LanCmdService.isRunning) }
    WorkspaceFeedback(showConnection = false)
    SectionCard("外观") {
        RowItem("外观主题", "深浅色、高对比度和毛玻璃", onClick = ::showAppearance)
    }
    SectionCard("连接") {
        RowItem("连接密钥", "导出手机公钥或管理已信任的电脑", onClick = ::openConnectionKeys)
        SuperSwitch(resident, { wanted ->
            if (LanCmdService.isRunning != wanted) toggleResident()
            resident = wanted
        }, "后台常驻", summary = "退到后台也保持连接")
        RowItem("清除连接记录", "同时删除已信任的电脑指纹", onClick = ::confirmForget)
    }
    SectionCard("应用") {
        RowItem("检查更新", "LanCmd Miuix  " + BuildConfig.VERSION_NAME, enabled = !updateChecking) {
            checkForUpdate(true)
        }
        RowItem("查看崩溃日志", onClick = ::showCrashLog)
        RowItem("关于", onClick = ::about)
    }
}

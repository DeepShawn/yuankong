package com.aicode.lancmd

import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.animateIntSizeAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.aicode.lancmd.net.ConnectionManager.State
import org.json.JSONObject
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import com.tesseraui.LocalTesseraHighContrast
import com.tesseraui.Tessera
import com.tesseraui.TesseraMotion
import com.tesseraui.TesseraRadius
import com.tesseraui.TesseraRound
import com.tesseraui.TesseraText
import com.tesseraui.components.TesseraButton
import com.tesseraui.components.TesseraButtonSize
import com.tesseraui.components.TesseraButtonVariant
import com.tesseraui.components.TesseraMenu
import com.tesseraui.components.TesseraMenuItem
import com.tesseraui.components.TesseraTextField
import com.tesseraui.icons.TesseraIcon
import com.tesseraui.components.TesseraIconButton
import com.tesseraui.components.TesseraTag
import com.tesseraui.components.TesseraTone
import com.tesseraui.foundation.shapeOf
import com.tesseraui.foundation.pressSink
import com.tesseraui.icons.TesseraIcons
import kotlin.math.roundToInt

@Composable
internal fun MainActivity.Home() {
    if (BuildConfig.FLAVOR == "liquid" && !liquidUnavailable) LiquidScreen() else Screen()
}

@Composable
private fun MainActivity.LiquidScreen() {
    SideEffect { toolBack.isEnabled = toolsVisible }
    val model = JSONObject()
        .put("screen", if (toolsVisible) "tools" else "console")
        .put("theme", if (Tessera.isDark) "dark" else "light")
        .put("strongContrast", LocalTesseraHighContrast.current)
        .put("device", deviceName.ifBlank { getString(R.string.status_idle) })
        .put("detail", if (connected) deviceSub else overlayMessage.lineSequence().firstOrNull().orEmpty().ifBlank { deviceSub })
        .put("signal", if (connected) latencyText.ifBlank { "在线" } else "离线")
        .put("connected", connected)
        .put("category", toolCategory?.name.orEmpty())
        .put("query", toolQuery)
        .put("searchReset", liquidSearchReset)
        .put("fileDelay", liquidFileDelay)
        .put("groups", liquidToolCatalog)
    Scaffold(topBar = {}) {
        BoxWithConstraints(
            Modifier.widthIn(max = 1320.dp).fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
        ) {
            val headerHeight = minOf(if (maxWidth >= 760.dp) 68.dp else 108.dp, maxHeight / 2)
            Column(Modifier.fillMaxSize()) {
                LiquidHome(model.toString(), ::onLiquidAction, { liquidUnavailable = true },
                    Modifier.fillMaxWidth().then(if (toolsVisible) Modifier.weight(1f) else Modifier.height(headerHeight)))
                if (toolsVisible) WorkspaceFeedback() else ConsoleWorkspace(Modifier.weight(1f))
            }
        }
    }
}

private fun MainActivity.onLiquidAction(action: LiquidHomeAction, value: String) {
    when (action) {
        LiquidHomeAction.READY -> Unit
        LiquidHomeAction.CONSOLE -> openConsole()
        LiquidHomeAction.TOOLS -> openTools()
        LiquidHomeAction.COMPUTER -> switchComputer()
        LiquidHomeAction.MORE -> showMenu()
        LiquidHomeAction.OPEN_TOOL -> ToolNavigator.groups.values.asSequence().flatten()
            .firstOrNull { it.title == value }?.let(::openTool)
        LiquidHomeAction.CATEGORY -> toolCategory = ToolCategory.restore(value)
        LiquidHomeAction.QUERY -> toolQuery = value
        LiquidHomeAction.FILE_DELAY -> FileDelay.choose(this) { liquidFileDelay = FileDelay.label(this) }
    }
}

@Composable
private fun MainActivity.Screen() {
    val console = !toolsVisible
    SideEffect { toolBack.isEnabled = !console }
    Scaffold(topBar = {}) {
        BoxWithConstraints(
            Modifier.widthIn(max = 1320.dp).fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
        ) {
            if (maxWidth >= 720.dp) {
                Row(Modifier.fillMaxSize()) {
                    HomeRail(console)
                    WorkspaceBody(console, Modifier.weight(1f))
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    MobileNavigation(console)
                    WorkspaceBody(console, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MainActivity.MobileNavigation(console: Boolean) {
    val colors = Tessera.colors
    Row(
        Modifier.fillMaxWidth().background(colors.bgSurface).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HomeTabs(console, Modifier.weight(1f))
        TesseraIconButton(TesseraIcons.Sun, "外观主题", ::showAppearance)
        TesseraIconButton(TesseraIcons.More, "更多", ::showMenu)
    }
}

@Composable
private fun MainActivity.HomeRail(console: Boolean) {
    Column(
        Modifier.width(152.dp).fillMaxHeight().background(Tessera.colors.bgSurface)
            .verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TesseraText("LanCmd", Modifier.padding(start = 8.dp, top = 8.dp, bottom = 10.dp), style = Tessera.type.title2)
        HomeTabs(console, Modifier.fillMaxWidth(), vertical = true)
        Row {
            TesseraIconButton(TesseraIcons.Sun, "外观主题", ::showAppearance)
            TesseraIconButton(TesseraIcons.More, "更多", ::showMenu)
        }
    }
}

@Composable
private fun MainActivity.HomeTabs(console: Boolean, modifier: Modifier, vertical: Boolean = false) {
    val bounds = remember { mutableStateListOf<IntRect?>(null, null) }
    val selected = bounds[if (console) 0 else 1]
    val tab: @Composable (Boolean, Modifier) -> Unit = { isConsole, itemModifier ->
        WorkspaceTab(
            if (isConsole) "控制台" else "工具库",
            if (isConsole) TesseraIcons.Terminal else TesseraIcons.Grid,
            selected = console == isConsole,
            modifier = itemModifier.onPlaced { coordinates ->
                val offset = coordinates.positionInParent()
                val start = IntOffset(offset.x.roundToInt(), offset.y.roundToInt())
                bounds[if (isConsole) 0 else 1] = IntRect(start, coordinates.size)
            },
            onClick = if (isConsole) ::openConsole else ::openTools
        )
    }
    Box(modifier.selectableGroup()) {
        if (selected != null) {
            val reduce = Tessera.reduceMotion
            val offset by animateIntOffsetAsState(
                selected.topLeft,
                if (reduce) snap() else tween<IntOffset>(300, easing = TesseraMotion.EaseStandard),
                label = "home tab offset"
            )
            val size by animateIntSizeAsState(
                selected.size,
                if (reduce) snap() else tween<IntSize>(300, easing = TesseraMotion.EaseStandard),
                label = "home tab size"
            )
            Box(Modifier.matchParentSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
                val dimension = with(LocalDensity.current) { size.width.toDp() to size.height.toDp() }
                Box(Modifier.absoluteOffset { offset }.size(dimension.first, dimension.second)
                    .background(Tessera.colors.accentSubtle, shapeOf(TesseraRadius.md, TesseraRound.row))
                    .testTag("home-tab-indicator"))
            }
        }
        if (vertical) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                tab(true, Modifier.fillMaxWidth())
                tab(false, Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                tab(true, Modifier.weight(1f))
                tab(false, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MainActivity.WorkspaceTab(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = Tessera.colors
    val interaction = remember { MutableInteractionSource() }
    val animation = if (Tessera.reduceMotion) snap() else tween<Color>(
        TesseraMotion.DURATION_NORMAL, easing = TesseraMotion.EaseStandard
    )
    val tint by animateColorAsState(if (selected) colors.accentText else colors.textSecondary, animation, label = "tab text")
    Row(
        modifier.heightIn(min = 48.dp).pressSink(interaction).clip(shapeOf(TesseraRadius.md, TesseraRound.row))
            .selectable(selected, interaction, null, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TesseraIcon(icon, null, tint = tint, size = 17.dp)
        TesseraText(label, style = Tessera.type.bodySm, color = tint, maxLines = 2)
    }
}

@Composable
private fun MainActivity.WorkspaceBody(console: Boolean, modifier: Modifier) {
    Column(modifier.fillMaxSize()) {
        DeviceStrip()
        WorkspaceTransition(console, Modifier.weight(1f), direction = { _, goingToConsole -> if (goingToConsole) -1 else 1 }) {
            if (console) {
                ConsoleWorkspace(Modifier.fillMaxSize())
            } else {
                Column(Modifier.fillMaxSize()) {
                    WorkspaceFeedback()
                    ToolDirectory(
                        groups = ToolNavigator.groups,
                        category = toolCategory,
                        onSelect = { toolCategory = it },
                        query = toolQuery,
                        onQueryChange = { toolQuery = it },
                        onOpen = ::openTool,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun MainActivity.DeviceStrip() {
    val colors = Tessera.colors
    val message = if (connected) deviceSub else overlayMessage.lineSequence().firstOrNull().orEmpty().ifBlank { deviceSub }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = ::switchComputer)
            .semantics { contentDescription = "切换电脑" }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TesseraIcon(TesseraIcons.Sidebar, null, size = 19.dp, tint = colors.accentText)
        Column(Modifier.weight(1f)) {
            TesseraText(deviceName.ifBlank { getString(R.string.status_idle) }, style = Tessera.type.label, maxLines = 1)
            if (message.isNotBlank()) {
                TesseraText(message, style = Tessera.type.caption, color = colors.textSecondary, maxLines = 1)
            }
        }
        StatusChip()
        TesseraIcon(TesseraIcons.ChevronsUpDown, null, size = 16.dp, tint = colors.textSecondary)
    }
}

@Composable
private fun MainActivity.StatusChip() {
    val (label, tone) = when {
        connected -> latencyText.ifBlank { "在线" } to TesseraTone.Success
        connection.state == State.CONNECTING -> "连接中" to TesseraTone.Warning
        connection.state == State.WAITING -> "重连中" to TesseraTone.Warning
        else -> "已断开" to TesseraTone.Neutral
    }
    TesseraTag(label, tone = tone)
}

@Composable
internal fun MainActivity.ConnectionFeedback() {
    if (overlayVisible && '\n' in overlayMessage) StatusNote(overlayMessage, false)
    if (overlayVisible && (!overlayBusy || firewallHelpVisible)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!overlayBusy) Action("立即重连", onClick = ::retryFromConsole)
            if (firewallHelpVisible) Action("连不上？", onClick = ::showFirewallHelp)
        }
    }
}

@Composable
internal fun MainActivity.ConsoleOutput(modifier: Modifier) {
    val terminal = consoleColors()
    val frame = shapeOf(TesseraRadius.lg, TesseraRound.card)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(frame).background(terminal.bgSurface)
            .border(1.dp, terminal.borderSubtle, frame)
            .semantics { contentDescription = "命令输出" }
    ) {
        Row(
            Modifier.fillMaxWidth().background(terminal.bgElevated).padding(start = 12.dp, end = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TesseraIcon(TesseraIcons.Terminal, null, tint = terminal.accentText, size = 17.dp)
            TesseraText("输出", Modifier.weight(1f), style = Tessera.type.label, color = terminal.textPrimary)
            val clearEnabled = consoleText.isNotBlank()
            Box(
                Modifier.heightIn(min = 44.dp)
                    .clickable(enabled = clearEnabled, role = Role.Button) { consoleText = "" }
                    .semantics { contentDescription = "清空控制台" }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                TesseraIcon(
                    TesseraIcons.Trash, null,
                    tint = if (clearEnabled) terminal.textSecondary else terminal.textTertiary.copy(alpha = .55f),
                    size = 17.dp
                )
            }
        }
        if (consoleText.isBlank()) {
            TesseraText(
                if (connected) "运行命令后，输出会显示在这里。" else "连接电脑后即可输入命令。",
                Modifier.padding(14.dp),
                style = Tessera.type.bodySm,
                color = terminal.textSecondary
            )
        } else {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp)) {
                SelectionContainer {
                    Text(
                        consoleText.takeLast(8000),
                        color = terminal.textPrimary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@Composable
internal fun MainActivity.CommandComposer() {
    val colors = Tessera.colors
    val diagnostics = shell == "diagnostics"
    var shellMenu by remember { mutableStateOf(false) }
    var commandMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 9.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                TesseraButton(
                    when (shell) {
                        "diagnostics" -> "多行诊断"
                        "powershell" -> "PowerShell"
                        else -> "CMD"
                    },
                    onClick = { shellMenu = true },
                    variant = TesseraButtonVariant.Text,
                    icon = TesseraIcons.ChevronDown,
                    size = TesseraButtonSize.Sm,
                    modifier = Modifier.semantics { contentDescription = "选择命令环境" }
                )
                TesseraMenu(shellMenu, { shellMenu = false }) {
                    shellOptions().forEach { item ->
                        TesseraMenuItem(item.text, { shellMenu = false; item.onClick() }, icon = item.icon, selected = item.selected)
                    }
                }
            }
            if (diagnostics) {
                TesseraButton("内核工具", {
                    startActivity(Intent(this@CommandComposer, KernelStatsActivity::class.java))
                }, variant = TesseraButtonVariant.Text, size = TesseraButtonSize.Sm)
            } else Box {
                TesseraButton(
                    "命令选项",
                    onClick = { commandMenu = true },
                    variant = TesseraButtonVariant.Text,
                    icon = TesseraIcons.More,
                    size = TesseraButtonSize.Sm
                )
                TesseraMenu(commandMenu, { commandMenu = false }) {
                    commandOptions().forEach { item ->
                        TesseraMenuItem(item.text, { commandMenu = false; item.onClick() }, icon = item.icon, selected = item.selected)
                    }
                }
            }
        }
        if (diagnostics) Note("只读，每行一条 · ${KernelDiagnostics.COMMANDS}")
        Row(
            Modifier.fillMaxWidth().clip(shapeOf(TesseraRadius.lg, TesseraRound.row))
                .background(colors.bgSurface).padding(horizontal = 6.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (diagnostics) TesseraTextField(
                value = diagnosticDraft,
                onValueChange = { if (it.length <= 1024) diagnosticDraft = it },
                modifier = Modifier.weight(1f),
                placeholder = "每行输入一条诊断命令",
                singleLine = false, minLines = 3, maxLines = 5
            ) else TesseraTextField(
                value = commandLine,
                onValueChange = { commandLine = it.take(8192) },
                modifier = Modifier.weight(1f),
                placeholder = "输入命令",
                leadingIcon = TesseraIcons.Terminal
            )
            Action(if (diagnostics) "查询" else "发送", enabled = connected, primary = true, onClick = ::sendTyped)
        }
    }
}

internal class HomeNotices(private val activity: MainActivity) {
    fun show(message: String) = android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_SHORT).show()
}

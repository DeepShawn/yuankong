package com.aicode.lancmd

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.text.font.FontWeight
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
import androidx.lifecycle.lifecycleScope
import com.aicode.lancmd.net.AgentClient
import com.aicode.lancmd.net.ConnectionManager
import com.aicode.lancmd.net.ConnectionManager.LogKind
import com.aicode.lancmd.net.ConnectionManager.State
import com.aicode.lancmd.net.ConnectionManager.Status
import com.aicode.lancmd.net.FileTransfer
import com.aicode.lancmd.net.TCP_PORT
import com.aicode.lancmd.net.joinPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
import androidx.compose.ui.text.style.TextOverflow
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
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** 首页：连接状态、工具入口与命令控制台。 */
class MainActivity : WorkspaceActivity(), ConnectionManager.Listener {
    private companion object {
        const val STATE_LOG = "console_log"
        const val STATE_DRAFT = "command_draft"
        const val STATE_DIAGNOSTICS = "diagnostic_draft"
        const val STATE_HISTORY = "command_history"
        const val STATE_SHELL = "command_shell"
        const val REQ_NOTIFICATIONS = 100
    }

    private var toolsVisible by mutableStateOf(false)
    internal var toolCategory by mutableStateOf<ToolCategory?>(null)
    internal var toolQuery by mutableStateOf("")
    private var liquidUnavailable by mutableStateOf(false)
    private var liquidSearchReset by mutableStateOf(0)
    private var liquidFileDelay by mutableStateOf("")
    private val toolBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                toolQuery.isNotEmpty() -> {
                    toolQuery = ""
                    liquidSearchReset++
                }
                toolCategory != null -> toolCategory = null
                else -> openConsole()
            }
        }
    }

    private fun openConsole() {
        toolsVisible = false
    }

    private fun openTools() {
        toolsVisible = true
    }
    internal var consoleText by mutableStateOf("")
    internal var commandLine by mutableStateOf("")
    internal var diagnosticDraft by mutableStateOf(KernelDiagnostics.EXAMPLE)
    private var delayProgress by mutableStateOf("")
    internal var shell by mutableStateOf("cmd")
    internal var connected by mutableStateOf(false)

    internal var deviceName by mutableStateOf("")
    internal var deviceSub by mutableStateOf("")
    internal var latencyText by mutableStateOf("")
    internal var overlayMessage by mutableStateOf("")
    internal var overlayBusy by mutableStateOf(true)
    internal var overlayVisible by mutableStateOf(true)
    internal var firewallHelpVisible by mutableStateOf(false)

    private val history = ArrayList<String>()
    private var uploadDir = ""
    private var transferJob: Job? = null
    private var transferBox: TransferBox? = null
    private var lastPath = ""
    private var firewallChecked = false
    /** 最近一次连接状态；界面不可见时也要保持最新。 */
    private var connection = Status()

    // ---- 应用自更新 ----
    internal var updateRelease by mutableStateOf<AppRelease?>(null)
    internal var updateChecking by mutableStateOf(false)
    internal var updateDownloading by mutableStateOf(false)
    internal var updateProgress by mutableStateOf(0f)
    internal var updateStatus by mutableStateOf("")
    private var updateFile by mutableStateOf<File?>(null)
    private var updateJob: Job? = null
    private var awaitingInstallPermission = false

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val appearancePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) recreate()
    }

    internal fun showAppearance() = appearancePicker.launch(Intent(this, AppearanceActivity::class.java))

    private val pickFiles = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        if (!ConnectionManager.isConnected()) {
            toast("未连接，正在重连…")
            ConnectionManager.retryNow()
            return@registerForActivityResult
        }
        askUploadTarget(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, toolBack)
        // 切换外观主题会重建页面：保留控制台、历史命令与终端类型
        savedInstanceState?.let { state ->
            val previousPage = ToolCategory.restore(state.getString("homeCategory"))
            toolsVisible = state.getBoolean("toolsVisible", previousPage != null)
            toolCategory = ToolCategory.restore(state.getString("toolCategory"))
                ?: previousPage ?: ToolCategory.restore(state.getString("lastToolGroup"))
            toolQuery = state.getString("toolQuery").orEmpty()
            consoleText = state.getString(STATE_LOG).orEmpty()
            commandLine = state.getString(STATE_DRAFT).orEmpty()
            diagnosticDraft = state.getString(STATE_DIAGNOSTICS) ?: KernelDiagnostics.EXAMPLE
            state.getStringArrayList(STATE_HISTORY)?.let { history.clear(); history.addAll(it) }
            shell = state.getString(STATE_SHELL) ?: "cmd"
        }
        uploadDir = Prefs.uploadDir(this)
        if (BuildConfig.FLAVOR == "liquid") liquidFileDelay = FileDelay.label(this)
        content {
            when {
                variantUi != null -> variantUi.Home(this)
                BuildConfig.FLAVOR == "liquid" && !liquidUnavailable -> LiquidScreen()
                else -> Screen()
            }
        }
        ConnectionManager.addListener(this)
        try { render(ConnectionManager.snapshot()) }
        catch (t: Throwable) { android.util.Log.e("LanCmd", "首帧刷新失败: " + t.message, t) }
        requestNotificationPermission()
        // 下载好但没装完的更新包：Activity 重建后仍可继续安装。
        UpdateChecker.pendingUpdate(this)?.let { file ->
            val version = UpdateChecker.pendingVersion(file)
            if (version != null && UpdateChecker.isNewer(version, UpdateChecker.currentVersion())) {
                updateFile = file
                updateRelease = AppRelease(
                    tag = "v$version",
                    version = version,
                    notes = "",
                    apkUrl = "",
                    size = file.length()
                )
                updateStatus = "已下载好更新，可直接安装"
            } else {
                file.delete()
            }
        }
        maybeAutoCheckUpdates()
    }

    @Composable
    private fun LiquidScreen() {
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

    private fun onLiquidAction(action: LiquidHomeAction, value: String) {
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

    internal fun switchComputer() = startActivity(Intent(this, ComputersActivity::class.java)
        .putExtra(ComputersActivity.SWITCH_MODE, true))

    @Composable
    private fun Screen() {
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
    private fun MobileNavigation(console: Boolean) {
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
    private fun HomeRail(console: Boolean) {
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
    private fun HomeTabs(console: Boolean, modifier: Modifier, vertical: Boolean = false) {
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
    private fun WorkspaceTab(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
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
    private fun WorkspaceBody(console: Boolean, modifier: Modifier) {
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
    internal fun ConsoleWorkspace(modifier: Modifier) {
        BoxWithConstraints(modifier) {
            val hasExtra = updateRelease != null || delayProgress.isNotBlank() || (overlayVisible && (!overlayBusy || firewallHelpVisible))
            val minimum = (if (hasExtra) 480f else 275f) + (if (shell == "diagnostics") 140f else 0f)
            val compact = maxHeight.value < minimum * LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column(Modifier.fillMaxSize().then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
                WorkspaceFeedback()
                ConsoleOutput(if (compact) Modifier.height(160.dp) else Modifier.weight(1f))
                CommandComposer()
            }
        }
    }

    @Composable
    private fun DeviceStrip() {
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
    internal fun WorkspaceFeedback(showConnection: Boolean = true) {
        if (showConnection) ConnectionFeedback()
        if (updateRelease != null) UpdateCard()
        if (delayProgress.isNotBlank()) StatusNote(delayProgress, false)
    }

    @Composable
    private fun ConnectionFeedback() {
        if (overlayVisible && '\n' in overlayMessage) StatusNote(overlayMessage, false)
        if (overlayVisible && (!overlayBusy || firewallHelpVisible)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!overlayBusy) Action("立即重连") {
                    note("正在重连…")
                    ConnectionManager.retryNow()
                }
                if (firewallHelpVisible) Action("连不上？", onClick = ::showFirewallHelp)
            }
        }
    }

    @Composable
    private fun StatusChip() {
        val (label, tone) = when {
            connected -> latencyText.ifBlank { "在线" } to TesseraTone.Success
            connection.state == State.CONNECTING -> "连接中" to TesseraTone.Warning
            connection.state == State.WAITING -> "重连中" to TesseraTone.Warning
            else -> "已断开" to TesseraTone.Neutral
        }
        TesseraTag(label, tone = tone)
    }

    /** Shows the version, download progress, and install action. */
    @Composable
    private fun UpdateCard() {
        val release = updateRelease ?: return
        val colors = Tessera.colors
        SectionCard("应用更新") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTile(TesseraIcons.Download, size = 34.dp)
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(
                        "发现新版本 ${release.version}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        when {
                            updateDownloading -> "正在下载 ${(updateProgress * 100).toInt()}%"
                            updateStatus.isNotBlank() -> updateStatus
                            updateFile != null -> "已下载，等待安装"
                            else -> "当前 ${UpdateChecker.currentVersion()}" +
                                if (release.size > 0) " · ${UpdateChecker.formatSize(release.size)}" else ""
                        },
                        fontSize = 11.5.sp,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
            }
            if (updateDownloading) {
                Spacer(Modifier.height(5.dp))
                Progress(updateProgress)
            }
            Spacer(Modifier.height(7.dp))
            ActionRow {
                when {
                    updateDownloading -> {
                        Action("取消下载", modifier = Modifier.weight(1f)) { cancelUpdate() }
                    }
                    updateFile != null -> {
                        Action("安装已下载", primary = true, modifier = Modifier.weight(1f)) { installDownloaded() }
                        Action("稍后", modifier = Modifier.weight(1f)) {
                            updateRelease = null
                            updateStatus = ""
                        }
                    }
                    else -> {
                        Action("下载并安装", primary = true, modifier = Modifier.weight(1f)) { startUpdate(release) }
                        Action("更新说明", modifier = Modifier.weight(1f)) { showUpdateNotes(release) }
                    }
                }
            }
        }
    }

    @Composable
    private fun ConsoleOutput(modifier: Modifier) {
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
    private fun CommandComposer() {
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
                        TesseraMenuItem("CMD", { shell = "cmd"; shellMenu = false }, selected = shell == "cmd")
                        TesseraMenuItem("PowerShell", { shell = "powershell"; shellMenu = false }, selected = shell == "powershell")
                        TesseraMenuItem("多行诊断", { shell = "diagnostics"; shellMenu = false }, selected = diagnostics)
                    }
                }
                if (diagnostics) {
                    TesseraButton("内核工具", {
                        startActivity(Intent(this@MainActivity, KernelStatsActivity::class.java))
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
                        TesseraMenuItem("常用命令", {
                            commandMenu = false
                            CommandHints.show(this@MainActivity, shell == "powershell") { commandLine = it }
                        }, icon = TesseraIcons.Book)
                        TesseraMenuItem("命令历史", { commandMenu = false; showHistory() }, icon = TesseraIcons.History)
                        TesseraMenuItem("传文件", { commandMenu = false; startPickFiles() }, icon = TesseraIcons.Upload)
                        TesseraMenuItem("延迟", {
                            commandMenu = false
                            startActivity(Intent(this@MainActivity, CommandsActivity::class.java)
                                .putExtra("line", commandLine).putExtra("shell", shell))
                        }, icon = TesseraIcons.Clock)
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

    // ------------------------------------------------------------ 应用更新

    private fun maybeAutoCheckUpdates() {
        if (UpdateChecker.isTestEnvironment) return
        if (!UpdateChecker.shouldAutoCheck(this)) return
        checkForUpdate(manual = false)
    }

    /** 检查 GitHub Release 上的安卓更新；[manual] 为用户主动点击。 */
    internal fun checkForUpdate(manual: Boolean) {
        if (updateChecking || updateDownloading) return
        updateChecking = true
        if (manual) toast("正在检查更新…")
        lifecycleScope.launch {
            try {
                val release = UpdateChecker.fetchLatest(this@MainActivity)
                UpdateChecker.markChecked(this@MainActivity)
                if (release != null) {
                    updateRelease = release
                    updateStatus = ""
                    log("发现新版本 ${release.version}", LogKind.INFO)
                } else if (manual) {
                    toast("已是最新版本 ${UpdateChecker.currentVersion()}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (manual) {
                    updateStatus = "检查更新失败：${e.message ?: "网络错误"}"
                    toast("检查更新失败，请检查网络")
                }
            } finally {
                updateChecking = false
            }
        }
    }

    private fun showUpdateNotes(release: AppRelease) {
        WorkspaceDialog.Builder(this)
            .setTitle("LanCmd ${release.version} 更新说明")
            .setMessage(release.notes.ifBlank { "（该版本没有附更新说明）" })
            .setNegativeButton("稍后", null)
            .setPositiveButton("下载并安装") { _, _ -> startUpdate(release) }
            .show()
    }

    /** 下载更新包并校验签名，成功后打开系统安装界面。 */
    internal fun startUpdate(release: AppRelease) {
        if (updateDownloading) return
        updateDownloading = true
        updateProgress = 0f
        updateStatus = ""
        updateJob = lifecycleScope.launch {
            try {
                val file = UpdateChecker.download(this@MainActivity, release) { progress ->
                    updateProgress = progress
                }
                val problem = UpdateChecker.verifyApk(this@MainActivity, file, release.version)
                if (problem != null) {
                    file.delete()
                    updateStatus = problem
                } else {
                    updateFile = file
                    updateStatus = "下载完成，正在打开系统安装…"
                    installDownloaded()
                }
            } catch (e: CancellationException) {
                updateStatus = "下载已取消"
                throw e
            } catch (e: Exception) {
                updateStatus = "下载失败：${e.message ?: "网络错误"}"
            } finally {
                updateDownloading = false
                updateJob = null
            }
        }
    }

    private fun cancelUpdate() {
        updateJob?.cancel()
        updateJob = null
        updateDownloading = false
        updateStatus = "下载已取消"
    }

    /** 打开系统安装界面；未授权「安装未知应用」时先跳授权页，返回后自动继续。 */
    internal fun installDownloaded() {
        val file = updateFile ?: return
        if (!UpdateChecker.canInstallPackages(this)) {
            awaitingInstallPermission = true
            updateStatus = "需要允许安装未知来源应用；授权后返回会自动继续"
            runCatching { startActivity(UpdateChecker.unknownSourcesIntent(this)) }
                .onFailure { updateStatus = "无法打开安装权限设置：${it.message ?: ""}" }
            return
        }
        awaitingInstallPermission = false
        updateStatus = "已交给系统安装：按提示完成覆盖安装"
        runCatching { startActivity(UpdateChecker.installIntent(this, file)) }
            .onFailure { updateStatus = "无法打开系统安装界面：${it.message ?: ""}" }
    }

    override fun onResume() {
        super.onResume()
        if (awaitingInstallPermission && UpdateChecker.canInstallPackages(this)) {
            installDownloaded()
        }
    }

    internal fun openTool(tool: ToolNavigator.Tool) {
        if (tool.requiresConnection && !ConnectionManager.isConnected()) {
            toast("未连接，正在重连…")
            ConnectionManager.retryNow()
            return
        }
        when (val destination = tool.destination) {
            is ToolNavigator.Destination.Screen -> startActivity(destination.intent(this))
            ToolNavigator.Destination.Dialog.CLIPBOARD -> showClipboard()
            ToolNavigator.Destination.Dialog.VOLUME -> AudioDialog(this).show()
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
    }

    override fun onStart() {
        super.onStart()
        ConnectionManager.addListener(this)
        ConnectionManager.start(this)
        // 不要无条件用快照覆盖：快照可能还是初始空值，
        // 会把已经收到的有效状态（host/name）冲掉，
        // 导致随后的电源确认弹窗显示空白目标。
        val snap = ConnectionManager.snapshot()
        if (snap.state != State.IDLE || connection.state == State.IDLE) render(snap)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("toolsVisible", toolsVisible)
        outState.putString("toolCategory", toolCategory?.name)
        outState.putString("toolQuery", toolQuery)
        outState.putString(STATE_LOG, consoleText.takeLast(60_000))
        outState.putString(STATE_DRAFT, commandLine.take(8192))
        outState.putString(STATE_DIAGNOSTICS, diagnosticDraft)
        outState.putStringArrayList(STATE_HISTORY, ArrayList(history))
        outState.putString(STATE_SHELL, shell)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        ConnectionManager.removeListener(this)
        super.onStop()
    }

    override fun onDestroy() {
        // 传输中的对话框持有 Activity，不清理会泄漏；job 交给 lifecycleScope 自动取消，
        // FileTransfer 在取消时会发 abort 让电脑删掉半截文件。
        transferBox?.dismiss()
        transferBox = null
        super.onDestroy()
    }

    // ------------------------------------------------------------ 命令

    internal fun sendTyped() {
        if (shell == "diagnostics") {
            val keys = try {
                KernelDiagnostics.parse(diagnosticDraft)
            } catch (e: IllegalArgumentException) {
                log(e.message.orEmpty(), LogKind.ERROR)
                return
            }
            run("kernel_stats") { result ->
                val stats = result.getJSONObject("stats")
                log(KernelDiagnostics.render(keys, stats), LogKind.PLAIN)
            }
            return
        }
        val line = commandLine.trim()
        if (line.isEmpty()) return
        commandLine = ""
        if (line.equals("cls", true) || line.equals("clear", true)) { consoleText = ""; return }
        remember(line)
        log("$ $line", LogKind.CMD)
        // 接收端最多执行 300 秒；另留 10 秒用于进程收尾和回包。
        run(
            "exec",
            JSONObject().put("shell", shell).put("line", line).put("timeout", 300),
            timeoutMs = 310_000
        ) { r ->
            val out = r.optString("out").trimEnd()
            val err = r.optString("err").trimEnd()
            val code = r.optInt("code", 0)
            if (out.isNotEmpty()) log(out, LogKind.PLAIN)
            if (err.isNotEmpty()) log(err, LogKind.ERROR)
            if (code != 0) log("[exit $code]", LogKind.ERROR)
            // start / & 这类会派生后台进程，命令本身已返回但输出可能不完整
            if (r.optBoolean("detached", false)) {
                log("（命令已启动，仍有进程在后台运行）", LogKind.INFO)
            }
        }
    }

    private fun remember(line: String) {
        history.remove(line)
        history.add(0, line)
        while (history.size > 50) history.removeAt(history.size - 1)
    }

    internal fun showHistory() {
        if (history.isEmpty()) { toast("还没有历史命令"); return }
        WorkspaceDialog.Builder(this).setTitle("历史命令")
            .setItems(history.toTypedArray()) { _, which -> commandLine = history[which] }
            .setNeutralButton("清空记录") { _, _ -> history.clear() }
            .setNegativeButton("关闭", null).show()
    }

    // ------------------------------------------------------------ 文件发送

    internal fun startPickFiles() {
        if (!ConnectionManager.isConnected()) {
            toast("未连接，正在重连…")
            ConnectionManager.retryNow()
            return
        }
        pickFiles.launch(arrayOf("*/*"))
    }

    private fun askUploadTarget(uris: List<Uri>) {
        val preview = uris.take(3).joinToString("、") { FileTransfer.displayName(this, it) }
        val more = if (uris.size > 3) " 等 ${uris.size} 个文件" else ""
        val source = runCatching { ConnectionManager.sessionClient() }.getOrElse { return }
        RemoteDirectoryPicker(this).show(uploadDir.ifEmpty { lastPath }) { dir ->
            WorkspaceDialog.Builder(this).setTitle("发送 ${uris.size} 个文件到电脑")
                .setMessage("$preview$more\n\n目标：$dir\n同名文件会被替换。")
                .setPositiveButton("发送") { _, _ ->
                    if (runCatching { ConnectionManager.sessionClient() === source }.getOrDefault(false)) {
                        uploadDir = dir
                        Prefs.saveUploadDir(this, dir)
                        startUpload(uris, dir, source)
                    } else toast("连接已切换，请重新选择目标电脑")
                }.setNeutralButton("重新选择") { _, _ -> askUploadTarget(uris) }
                .setNegativeButton("取消", null).show()
        }
    }

    private fun startUpload(
        uris: List<Uri>,
        dir: String,
        source: AgentClient = ConnectionManager.sessionClient()
    ) {
        transferBox?.dismiss()
        val box = TransferBox(this, "准备发送…") { transferJob?.cancel() }
        transferBox = box
        transferJob = lifecycleScope.launch {
            var succeeded = 0
            var failed = 0
            try {
                FileDelay.waitLocal(this@MainActivity, source) { box.setTitle(it) }
                for ((i, uri) in uris.withIndex()) {
                    val name = FileTransfer.displayName(this@MainActivity, uri)
                    val remote = joinPath(dir, name)
                    box.setTitle("[${i + 1}/${uris.size}] $name")
                    try {
                        val r = FileTransfer.uploadTo(this@MainActivity, uri, remote, source) { p ->
                            if (!isFinishing && !isDestroyed) runOnUiThread { box.update(p) }
                        }
                        succeeded++
                        log("✓ 已发送 $name → ${r.optString("path", remote)}", LogKind.OK)
                    } catch (e: CancellationException) {
                        log("已取消发送（已完成 $succeeded 个）", LogKind.INFO)
                        throw e
                    } catch (e: Exception) {
                        failed++
                        log("✗ 发送失败 $name：${e.message}", LogKind.ERROR)
                    }
                }
                if (failed == 0) log("全部发送完成，共 $succeeded 个文件", LogKind.OK)
                else log("发送结束：成功 $succeeded，失败 $failed", LogKind.ERROR)
            } finally {
                box.dismiss()
                if (transferBox === box) transferBox = null
            }
        }
    }

    /** 传输进度对话框：标题 + 进度条 + 详情 + 取消。 */
    private inner class TransferBox(
        ctx: android.content.Context,
        initialTitle: String,
        private val onCancel: () -> Unit
    ) {
        private val title = android.widget.TextView(ctx).apply {
            text = initialTitle
            setTextColor(Themes.color(ctx, R.color.text))
            textSize = 14.5f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        private val bar = android.widget.ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(Themes.color(ctx, R.color.accent))
        }
        private val detail = android.widget.TextView(ctx).apply {
            text = "0%"
            setTextColor(Themes.color(ctx, R.color.dim))
            textSize = 12f
        }
        private val dialog: AlertDialog

        init {
            val box = dialogBox().apply { setPadding(px(22), px(18), px(22), px(6)) }
            box.addView(title)
            box.addView(
                bar,
                android.widget.LinearLayout.LayoutParams(-1, px(6)).apply { topMargin = px(14) }
            )
            box.addView(
                detail,
                android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) }
            )
            dialog = WorkspaceDialog.Builder(ctx).setView(box)
                .setNegativeButton("取消") { _, _ -> }
                .setCancelable(false).create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                    onCancel()
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
                    detail.text = "正在取消…"
                }
            }
            dialog.show()
        }

        /** inner class，直接看外层 Activity 的存活状态。 */
        private fun alive() = !isFinishing && !isDestroyed && dialog.isShowing

        fun setTitle(text: String) { if (alive()) title.text = text }

        fun update(p: FileTransfer.Progress) {
            if (!alive()) return
            bar.progress = p.percent
            val total = if (p.total > 0) FileTransfer.humanSize(p.total) else "未知大小"
            detail.text = "${FileTransfer.humanSize(p.done)} / $total" +
                "  ·  ${p.percent}%  ·  ${FileTransfer.humanSize(p.speedBps)}/s"
        }

        fun dismiss() {
            // Activity 已销毁时 dismiss 可能抛 IllegalArgumentException
            runCatching { if (dialog.isShowing) dialog.dismiss() }
        }
    }

    private fun px(value: Int) = (value * resources.displayMetrics.density).toInt()

    // ------------------------------------------------------------ 请求封装

    private fun run(
        cmd: String,
        params: JSONObject = JSONObject(),
        timeoutMs: Long = 30_000,
        expectedClient:AgentClient? = null,
        block: (JSONObject) -> Unit
    ) {
        val source=expectedClient ?: runCatching{ConnectionManager.sessionClient()}.getOrElse{
            log("未连接电脑，未发送请求",LogKind.ERROR);return
        }
        lifecycleScope.launch(com.aicode.lancmd.net.DelayNotice { delayProgress=it }) {
            try {
                val r = if (cmd in setOf("files", "mkdir", "rm", "rename", "put")) {
                    FileDelay.call(
                        this@MainActivity, source, cmd, params, timeoutMs
                    ) { log(it, LogKind.INFO) }
                } else pinnedCall(source,cmd,params,timeoutMs)
                if(source.closed || runCatching{ConnectionManager.sessionClient()}.getOrNull()!==source)throw IOException("电脑已切换，旧请求的结果不再应用，请重新打开有关页面")
                if (!r.optBoolean("ok")) { log(r.optString("error", "执行失败"), LogKind.ERROR); return@launch }
                block(r)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { log(e.message ?: "请求失败", LogKind.ERROR) }
            finally {delayProgress=""}
        }
    }

    internal fun pingOnce() {
        if (!ConnectionManager.isConnected()) { ConnectionManager.retryNow(); return }
        lifecycleScope.launch {
            try {
                val started = System.currentTimeMillis()
                ConnectionManager.send("ping", timeoutMs = 5000)
                log("延迟 ${System.currentTimeMillis() - started}ms", LogKind.INFO)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { log(e.message ?: "ping 失败", LogKind.ERROR) }
        }
    }

    // ------------------------------------------------------------ 功能面板

    private fun showInfo() {
        run("info", JSONObject()) { r ->
            val text = buildString {
                append("主机  ").append(r.optString("host")).append('\n')
                append("用户  ").append(r.optString("user")).append('\n')
                append("系统  ").append(r.optString("os")).append(" / ").append(r.optString("arch")).append('\n')
                append("CPU   ").append(r.optInt("cpus")).append(" 核").append('\n')
                val up = r.optLong("uptime_s", -1)
                if (up >= 0) append("运行  ").append(uptime(up)).append('\n')
                val drives = r.optJSONArray("drives")
                if (drives != null) for (i in 0 until minOf(drives.length(), 6)) {
                    val d = drives.getJSONObject(i)
                    append(d.optString("path"))
                        .append("  剩 ").append(FileTransfer.humanSize(d.optLong("free")))
                        .append(" / ").append(FileTransfer.humanSize(d.optLong("total"))).append('\n')
                }
            }
            dialog("电脑信息", text.trimEnd())
        }
    }

    /**
     * 热点场景最常见的失败原因就是电脑防火墙没放行。
     * 连上之后顺手查一下，没放行就明确告诉用户怎么修。
     */
    private fun checkFirewall() {
        // 这一步在连接成功的回调里跑，任何异常都会变成闪退，全程兜底
        try { if (!ConnectionManager.onLocalOnlyWifi()) return }
        catch (t: Throwable) { android.util.Log.w("LanCmd", "网络状态检查失败: " + t.message, t); return }
        run("info", JSONObject()) { r ->
            if (r.optBoolean("firewall_ok", true)) return@run
            log("⚠ 电脑防火墙未放行 47823/47824", LogKind.ERROR)
            safeDialog {
                setTitle("电脑防火墙没放行")
                    .setMessage(
                        "手机连着电脑热点，但电脑防火墙拦住了连接端口。\n\n" +
                            "在电脑上打开 Start.exe，点「修复防火墙」即可（会请求管理员权限）。\n\n" +
                            "或者用管理员身份运行：\nLanCmdCtl.exe --fix-firewall"
                    )
                    .setPositiveButton("知道了", null)
            }
        }
    }

    internal fun showClipboard() {
        val source=runCatching{ConnectionManager.sessionClient()}.getOrElse{log("请先连接电脑",LogKind.ERROR);return}
        run("clip", JSONObject().put("action", "get"),expectedClient=source) { r ->
            val box = dialogInput(text = r.optString("text"), singleLine = false).apply {
                minLines = 3
                maxLines = 10
                contentDescription = "电脑剪贴板内容"
            }
            WorkspaceDialog.Builder(this).setTitle("电脑剪贴板").setView(box)
                .setPositiveButton("写回电脑") { _, _ ->
                    run("clip", JSONObject().put("action", "set").put("text", box.text.toString()),expectedClient=source) {
                        log("✓ 已写入电脑剪贴板", LogKind.OK)
                    }
                }.setNegativeButton("关闭", null).show()
        }
    }

    private fun doLock() {
        run("lock", JSONObject()) { log("✓ 电脑已锁屏", LogKind.OK) }
    }

    /**
     * 关机 / 重启 / 注销 / 睡眠的二次确认。
     *
     * 电源类操作不可撤销，所以做两级：
     *   第一级 —— 说明后果，按钮是「继续」
     *   第二级 —— 列出具体目标电脑和不可逆提示，按钮才是「确认执行」
     */
    internal fun confirmPower(action: String, label: String) {
        val source=runCatching{ConnectionManager.sessionClient()}.getOrNull()
        val irreversible = action in arrayOf("shutdown", "restart", "logoff")
        val warning = if (irreversible) "电脑上未保存的内容会丢失，该操作无法撤销。"
        else "电脑将进入睡眠，可正常唤醒。"
        // 目标信息在第一级就固定下来。status 会被后台状态回调覆盖，
        // 若等第二级现读，可能已经变成空值。
        val shown=listOf(connection,ConnectionManager.snapshot()).firstOrNull{source==null || it.host==source.host && it.port==source.port}
        val name = shown?.name?.ifBlank { source?.host ?: "这台电脑" } ?: source?.host ?: "这台电脑"
        val addr = source?.let{"${it.host}:${it.port}"} ?: if(connection.host.isBlank())"未知地址" else "${connection.host}:${connection.port}"
        safeDialog {
            setTitle("${label}电脑？")
            setMessage("将向「" + name + "」发送" + label + "指令。\n\n" + warning)
            setPositiveButton("继续") { _, _ ->
                confirmPowerFinal(action, label, irreversible, name, addr,source)
            }
            setNegativeButton("取消", null)
        }
    }

    private fun confirmPowerFinal(
        action: String,
        label: String,
        irreversible: Boolean,
        name: String,
        addr: String,
        source:AgentClient?
    ) {
        val consequence = if (irreversible) {
            "这是最后一步。点「确认${label}」后电脑会立即${label}，手机上的连接也会随之断开。"
        } else "确认让这台电脑进入睡眠？"
        safeDialog {
            setTitle("再次确认：${label}")
            setMessage("目标电脑：" + "\n" + name + "\n" + addr + "\n\n" + consequence)
            setPositiveButton("确认${label}") { _, _ ->
                if(source==null){log("打开确认时未连接电脑，请重新打开确认",LogKind.ERROR);return@setPositiveButton}
                log("正在发送" + label + "指令到 " + addr, LogKind.INFO)
                run("power", JSONObject().put("action", action),expectedClient=source) { log("✓ 已发送${label}指令", LogKind.OK) }
            }
            setNegativeButton("取消", null)
        }
    }

    // ------------------------------------------------------------ 菜单

    internal fun showMenu() {
        val entries = linkedMapOf<String, () -> Unit>(
            "局域网电脑与历史" to { startActivity(Intent(this,ComputersActivity::class.java)) },
            "查找工具" to { ToolNavigator.show(this) },
            "立即重连" to { ConnectionManager.retryNow() },
            "手动输入电脑地址" to { manualDialog() },
            "断开连接" to {
                ConnectionManager.stop()
                log("已断开（不再自动重连）", LogKind.INFO)
            },
            "清除连接记录" to {
                ConnectionManager.forget(this)
                log("已清除连接记录和信任的电脑指纹", LogKind.INFO)
            },
            "电脑信息" to { showInfo() },
            "测试连接" to { pingOnce() },
            "外观主题" to { showAppearance() },
            "检查更新" to { checkForUpdate(manual = true) },
            (if (LanCmdService.isRunning) "关闭后台常驻" else "开启后台常驻") to { toggleResident() },
            "查看崩溃日志" to { showCrashLog() },
            "运行中的进程" to { showProcesses() },
            "锁定电脑" to { doLock() },
            "重启电脑" to { confirmPower("restart", "重启") },
            "关闭电脑" to { confirmPower("shutdown", "关机") },
            "关于" to { about() }
        )
        val labels = entries.keys.toList()
        WorkspaceDialog.Builder(this).setTitle("更多")
            .setItems(labels.toTypedArray()) { _, index -> entries.getValue(labels[index])() }
            .setNegativeButton("关闭", null).show()
    }

    internal fun showProcesses() {
        if (!ConnectionManager.isConnected()) {
            toast("未连接，正在重连…")
            ConnectionManager.retryNow()
            return
        }
        ProcessDialog(this, lifecycleScope) { text, kind -> log(text, kind) }.show()
    }

    private fun manualDialog() {
        val input = dialogInput(
            hint = "192.168.1.10 或 192.168.1.10:$TCP_PORT",
            text = Prefs.target(this)?.host ?: ""
        )
        WorkspaceDialog.Builder(this).setTitle("手动输入电脑地址").setView(input)
            .setPositiveButton("连接") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isEmpty()) return@setPositiveButton
                val host = raw.substringBefore(":")
                val port = raw.substringAfter(":", TCP_PORT.toString()).toIntOrNull() ?: TCP_PORT
                try{connectComputer(Target(host, port, host, ""))}
                catch(e:IllegalArgumentException){toast(e.message ?: "电脑地址或端口无效")}
            }.setNegativeButton("取消", null).show()
    }

    private fun toggleResident() {
        if (LanCmdService.isRunning) {
            LanCmdService.stop(this)
            log("已关闭后台常驻，App 退到后台后可能掉线", LogKind.INFO)
        } else {
            LanCmdService.start(this)
            log("已开启后台常驻，退到后台也保持连接", LogKind.INFO)
        }
    }

    /**
     * TCP 超时（不是拒绝连接）意味着包被静默丢弃，最常见就是电脑防火墙。
     * 这里把修复步骤直接写清楚，免得用户去翻文档。
     */
    internal fun showFirewallHelp() {
        safeDialog {
            setTitle("连不上？多半是防火墙")
            setMessage(
                "连接超时说明数据包发出去了但没有任何回应，" +
                    "这基本就是电脑防火墙把 47823 / 47824 端口拦掉了。" +
                    "\n\n电脑开热点时尤其容易这样：手机连的那个网络会被 Windows " +
                    "判为「公用网络」，而入站连接在这一类网络下默认是拦截的。" +
                    "\n\n修复步骤（在电脑上操作）：\n\n" +
                    "① 打开接收端所在文件夹，双击 Start.exe\n" +
                    "② 点「修复防火墙」按钮\n" +
                    "③ 弹出用户账户控制时点「是」\n" +
                    "④ 看到「防火墙已放行」后，回到手机点「立即重连」\n\n" +
                    "如果没有 Start.exe，就用管理员身份打开命令提示符执行：\n" +
                    "LanCmdCtl.exe --fix-firewall\n\n" +
                    "⚠ 还有一种情况：Windows 安全中心里当前网络的" +
                    "「阻止所有入站连接」被勾选了，那样即使加了放行规则也无效，" +
                    "需要把那个勾去掉。\n\n" +
                    "另外确认接收端确实在跑：Start.exe 上应显示「接收端运行中」。"
            ).setPositiveButton("知道了", null)
        }
    }

    /** 把最近一次崩溃连同设备信息展示出来，便于反馈问题。 */
    private fun showCrashLog() {
        val text = CrashLog.latest(this)
        if (text.isNullOrBlank()) {
            safeDialog {
                setTitle("崩溃日志")
                    .setMessage("没有记录到崩溃。\n\n如果 App 刚才异常退出过，重新打开后这里会出现记录。")
                    .setPositiveButton("好", null)
            }
            return
        }
        val view = android.widget.TextView(this).apply {
            this.text = text
            textSize = 10.5f
            setTextIsSelectable(true)
            setPadding(px(16), px(12), px(16), px(12))
            typeface = android.graphics.Typeface.MONOSPACE
        }
        safeDialog {
            setTitle("最近一次崩溃")
                .setView(android.widget.ScrollView(this@MainActivity).apply { addView(view) })
                .setPositiveButton("好", null)
                .setNegativeButton("清除记录") { _, _ -> CrashLog.clear(this@MainActivity) }
        }
    }

    private fun about() {
        WorkspaceDialog.Builder(this).setTitle("LanCmd ${BuildConfig.VERSION_NAME}")
            .setMessage(
                "手机控制同一局域网内的电脑。\n\n" +
                    "· 电脑端常驻后台，手机断线不影响它\n" +
                    "· 掉线后自动重连，网络恢复立即重试\n" +
                    "· 将手机公钥文件放进电脑的公钥目录，首次连接时核对电脑指纹\n" +
                    "· 授权后可控制电脑、访问文件和摄像头，可在电脑停止接收端\n" +
                    "· 每天自动检查安卓更新，从 GitHub Release 下载并校验官方签名\n\n" +
                    "电脑端：pythonw lan_command_agent.py"
            ).setNeutralButton("检查更新") { _, _ -> checkForUpdate(manual = true) }
            .setPositiveButton("好", null).show()
    }

    // ------------------------------------------------------------ 状态渲染

    override fun onStatus(s: Status) {
        offerTrust(s)
        render(s)
    }

    override fun onEvent(text: String, kind: LogKind) = log(text, kind)

    private fun render(s: Status) {
        // 先把状态存下来：界面不可见时也要保证 status 是最新的，
        // 否则后续 confirmPower 之类的动作会读到空 host/name。
        connection = s
        try { renderInner(s) }
        catch (t: Throwable) { android.util.Log.e("LanCmd", "界面刷新失败: " + t.message, t) }
    }

    private fun renderInner(s: Status) {
        if (!alive()) return
        connected = s.state == State.CONNECTED
        val stored=Prefs.target(this)?.takeIf{it.host==s.host && it.port==s.port}
        val label=ComputerBook.displayName(this,Target(s.host,s.port,s.name,stored?.agentId.orEmpty(),stored?.uuid.orEmpty()))
        when (s.state) {
            State.CONNECTED -> {
                deviceName = label.ifEmpty { "已连接" }
                deviceSub = "${s.host}:${s.port}"
                if(label!=s.name && s.name.isNotBlank())deviceSub+=" · 原机名：${s.name}"
                latencyText = if (s.latencyMs >= 0) "${s.latencyMs}ms" else "在线"
                overlayVisible = false
                firewallHelpVisible = false
                if (!firewallChecked) { firewallChecked = true; checkFirewall() }
            }
            State.CONNECTING -> {
                deviceName = label.ifEmpty { "连接中…" }
                deviceSub = "正在连接 ${s.host}:${s.port}"
                latencyText = ""
                showOverlay("正在连接 ${s.name.ifEmpty { s.host }}…", busy = true)
            }
            State.WAITING -> {
                deviceName = if (s.name.isEmpty()) "等待电脑" else s.name
                deviceSub = buildString {
                    append("已掉线，自动重连中")
                    if (s.attempt > 0) append(" · 第 ${s.attempt} 次")
                }
                latencyText = ""
                showOverlay(
                    buildString {
                        append(s.message.ifEmpty { "连接已断开，正在重连…" })
                        if (s.nextRetrySec > 0) append("\n${s.nextRetrySec} 秒后重试")
                        if (s.reconnects > 0) append("\n已成功重连 ${s.reconnects} 次")
                    },
                    busy = s.nextRetrySec == 0
                )
                firewallHelpVisible = s.needFirewallCheck
            }
            State.STOPPED -> {
                deviceName = "已断开"
                deviceSub = "点击「立即重连」或「更多」菜单恢复"
                latencyText = ""
                showOverlay("已手动断开，不会自动重连", busy = false)
            }
            State.IDLE -> {
                deviceName = getString(R.string.status_idle)
                deviceSub = getString(R.string.sub_idle)
                latencyText = ""
                showOverlay("正在查找局域网内的电脑…", busy = true)
            }
        }
    }

    private fun showOverlay(message: String, busy: Boolean) {
        overlayVisible = true
        overlayMessage = message
        overlayBusy = busy
        if (connection.state != State.WAITING) firewallHelpVisible = false
    }

    // ------------------------------------------------------------ 日志

    internal fun log(text: String, kind: LogKind) {
        if (text.isEmpty()) return
        val line = if (kind == LogKind.ERROR || kind == LogKind.INFO) {
            "${timeFmt.format(Date())} $text"
        } else text
        val next = if (consoleText.isEmpty()) line else consoleText + "\n" + line
        consoleText = if (next.length > 300_000) next.takeLast(200_000) else next
    }

    private fun note(text: String) = log(text, LogKind.INFO)

    /** Activity 还活着才能操作 UI / 弹窗，否则会抛 BadTokenException 直接闪退。 */
    private fun alive() = !isFinishing && !isDestroyed

    /**
     * 安全弹窗：生命周期已结束时静默丢弃，绝不抛异常。
     * 连接成功/失败的回调是异步的，用户完全可能在这期间退出界面。
     */
    private fun safeDialog(build: WorkspaceDialog.Builder.() -> WorkspaceDialog.Builder) {
        if (!alive()) return
        try { build(WorkspaceDialog.Builder(this)).show() }
        catch (t: Throwable) { android.util.Log.e("LanCmd", "弹窗失败: " + t.message, t) }
    }

    private fun dialog(title: String, message: String) {
        WorkspaceDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("好", null).show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun uptime(sec: Long): String {
        val d = sec / 86400
        val h = (sec % 86400) / 3600
        val m = (sec % 3600) / 60
        return when {
            d > 0 -> "${d}天${h}小时"
            h > 0 -> "${h}小时${m}分"
            else -> "${m}分钟"
        }
    }
}

package com.aicode.lancmd

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class HomeNotices(private val activity: MainActivity) {
    val state = SnackbarHostState()
    fun show(message: String) {
        activity.lifecycleScope.launch { state.showSnackbar(message) }
    }
}

private val tabs = listOf(
    GlassNavigationItem(AppIcons.Home, "工作台"),
    GlassNavigationItem(AppIcons.Terminal, "控制台"),
    GlassNavigationItem(AppIcons.Grid, "工具库")
)

@Composable
internal fun MainActivity.Home() {
    val activity = this
    var page by rememberSaveable { mutableIntStateOf(0) }
    val focus = LocalFocusManager.current
    val select: (Int) -> Unit = { focus.clearFocus(); page = it }
    val nested = page == 2 && (toolCategory != null || toolQuery.isNotEmpty())
    val back: () -> Unit = {
        focus.clearFocus()
        when {
            page == 2 && toolQuery.isNotEmpty() -> toolQuery = ""
            page == 2 && toolCategory != null -> toolCategory = null
            else -> page = 0
        }
    }
    BackHandler(enabled = page != 0, onBack = back)
    val dashboard = rememberLazyListState()
    val directory = rememberLazyListState()
    val blur = LocalBlurEnabled.current
    BoxWithConstraints(
        Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .imePadding()
    ) {
        val wide = maxWidth >= 780.dp && maxHeight >= 360.dp
        val railWidth = if (wide) GlassNavigationRailDefaults.ExpandedWidth + GlassNavigationRailDefaults.Margin else 0.dp
        val backdrop = if (blur) rememberLayerBackdrop() else null
        val body = if (backdrop == null) Modifier else Modifier.layerBackdrop(backdrop)
        val bottom = if (wide) 0.dp else GlassNavigationBarDefaults.Height + 24.dp
        Column(
            body.fillMaxSize().background(MiuixTheme.colorScheme.surface)
                .padding(start = railWidth),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            WorkspaceHeader(
                title = if (nested && toolQuery.isBlank()) toolCategory?.title ?: "工具库" else tabs[page].label.orEmpty(),
                back = if (nested) back else null
            ) {
                IconAction(AppIcons.More, "更多", ::showMenu)
            }
            val pane = Modifier.widthIn(max = 860.dp).fillMaxSize().navigationBarsPadding()
            when (page) {
                0 -> LazyColumn(
                    modifier = pane, state = dashboard,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom)
                ) {
                    item { ComputerCard(activity) }
                    item { WorkspaceFeedback(showConnection = false) }
                    item { SmallTitle(text = "常用工具") }
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            for (tool in shortcuts) ToolRow(tool, ::openTool)
                        }
                    }
                    item { SmallTitle(text = "本机设置") }
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            ArrowPreference(title = "外观主题", startAction = { IconTile(AppIcons.Layers, color = Violet) },
                                onClick = ::showAppearance)
                            ArrowPreference(title = "检查更新", summary = "LanCmd Miuix  " + BuildConfig.VERSION_NAME,
                                enabled = !updateChecking, modifier = Modifier.preferenceEnabled(!updateChecking),
                                startAction = { IconTile(AppIcons.ShieldCheck, color = Green) },
                                onClick = { checkForUpdate(true) })
                        }
                    }
                }
                1 -> ConsoleWorkspace(pane.padding(bottom = bottom))
                2 -> ToolDirectory(
                    groups = ToolNavigator.groups, category = toolCategory, onSelect = { toolCategory = it },
                    query = toolQuery, onQueryChange = { toolQuery = it }, onOpen = ::openTool,
                    modifier = pane, bottom = bottom, directoryState = directory
                )
            }
        }
        SnackbarHost(
            state = notices.state,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                .padding(start = railWidth, bottom = bottom).widthIn(max = 560.dp)
        )
        if (wide) {
            GlassNavigationRail(
                items = tabs, selectedIndex = page, onSelect = select, backdrop = backdrop,
                stroke = if (blur) GlassNavigationRailDefaults.stroke() else null,
                shadow = if (blur) GlassShadows.Float else null,
                state = rememberGlassNavigationRailState(initialExpanded = true), showToggle = false
            )
        } else {
            GlassNavigationBar(
                items = tabs, selectedIndex = page, onSelect = select, backdrop = backdrop,
                stroke = if (blur) GlassNavigationBarDefaults.stroke() else null,
                shadow = if (blur) GlassShadows.Float else null,
                capsuleMaxWidth = GlassNavigationBarDefaults.maxWidth(tabs.size),
                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp)
            )
        }
    }
}

private val Green = Color(0xFF16886B)
private val Violet = Color(0xFF8062D9)
private val Blue = Color(0xFF3977E6)
private val accents = listOf(Blue, Color(0xFFCC7816), Violet, Green)
private fun accent(group: ToolCategory) = accents[group.ordinal % accents.size]
private val shortcuts by lazy {
    val tools = ToolNavigator.groups.values.flatten().associateBy { it.title }
    ToolNavigator.shortcutTitles.mapNotNull(tools::get)
}

@Composable
private fun ComputerCard(activity: MainActivity) = with(activity) {
    val detail = if (connected) listOf(deviceSub, latencyText).filter(String::isNotBlank).joinToString(" · ")
        else overlayMessage.lineSequence().firstOrNull().orEmpty().ifBlank { "选择电脑开始连接" }
    Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        ArrowPreference(
            title = if (connected) deviceName.ifBlank { "我的电脑" } else "选择电脑",
            summary = detail, onClick = ::switchComputer,
            startAction = { IconTile(AppIcons.Sidebar, color = if (connected) Green else Blue) }
        )
        ArrowPreference(
            title = "连接密钥", summary = "导出手机公钥或管理已信任的电脑",
            startAction = { IconTile(AppIcons.Key, color = Violet) },
            onClick = { startActivity(Intent(activity, ComputersActivity::class.java).putExtra(ComputersActivity.OPEN_KEYS, true)) }
        )
        if (overlayVisible && !overlayBusy) {
            ArrowPreference(title = "立即重连", startAction = { IconTile(AppIcons.Refresh, color = Green) },
                onClick = { com.aicode.lancmd.net.ConnectionManager.retryNow() })
        }
        if (overlayVisible && firewallHelpVisible) {
            ArrowPreference(title = "连接帮助", startAction = { IconTile(AppIcons.Help, color = Blue) },
                onClick = ::showFirewallHelp)
        }
    }
}

@Composable
private fun ToolRow(tool: ToolNavigator.Tool, onOpen: (ToolNavigator.Tool) -> Unit) {
    ArrowPreference(
        title = tool.title, summary = tool.detail,
        startAction = { IconTile(tool.icon, color = Blue) }, onClick = { onOpen(tool) }
    )
}

@Composable
internal fun ToolDirectory(
    groups: Map<ToolCategory, List<ToolNavigator.Tool>>,
    category: ToolCategory?,
    onSelect: (ToolCategory?) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (ToolNavigator.Tool) -> Unit,
    modifier: Modifier = Modifier,
    bottom: androidx.compose.ui.unit.Dp = 12.dp,
    directoryState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState()
) {
    val focus = LocalFocusManager.current
    val search = query.trim()
    val nested = search.isNotEmpty() || category != null
    val filtered = remember(groups, search, category) {
        when {
            search.isNotEmpty() -> searchTools(groups, search)
            category != null -> groups.filterKeys { it == category }
            else -> groups
        }
    }
    val results = rememberLazyListState()
    LaunchedEffect(search, category) { results.scrollToItem(0) }
    LazyColumn(
        modifier = modifier, state = if (nested) results else directoryState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom)
    ) {
        item {
            SearchInput(query, onQueryChange, Modifier.fillMaxWidth().padding(vertical = 10.dp), "搜索工具或功能")
        }
        if (filtered.isEmpty()) item { EmptyNote("没有匹配的工具") }
        if (!nested) item {
            Card(Modifier.fillMaxWidth()) {
                filtered.keys.forEach { group ->
                    ArrowPreference(
                        title = group.title, summary = group.examples,
                        startAction = { IconTile(group.icon, color = accent(group)) },
                        onClick = { focus.clearFocus(); onSelect(group) }
                    )
                }
            }
        } else filtered.forEach { (group, tools) ->
            item(key = group.name) {
                SmallTitle(text = group.title)
                Card(Modifier.fillMaxWidth()) {
                    for (tool in tools) ToolRow(tool, onOpen)
                }
            }
        }
    }
}

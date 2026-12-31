package com.aicode.lancmd

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.aicode.lancmd.net.ConnectionManager
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class HomeNotices(private val activity: MainActivity) {
    val state = SnackbarHostState()
    /** 电脑面板是否打开。放在这里，让控制台里的电脑卡片也能打开它。 */
    var sheetOpen by mutableStateOf(false)
    fun show(message: String) {
        activity.lifecycleScope.launch { state.showSnackbar(message) }
    }
}

private const val WORKBENCH = 0
private const val CONSOLE = 1
private const val TOOLS = 2
private const val SETTINGS = 3

private val tabs = listOf(
    GlassNavigationItem(AppIcons.Home, "工作台"),
    GlassNavigationItem(AppIcons.Terminal, "控制台"),
    GlassNavigationItem(AppIcons.Grid, "工具")
)

@Composable
internal fun MainActivity.Home() {
    val activity = this
    var page by rememberSaveable { mutableIntStateOf(WORKBENCH) }
    var group by rememberSaveable { mutableStateOf("") }
    var pins by remember { mutableStateOf(HomeCatalog.pins(activity)) }
    var recent by remember { mutableStateOf(HomeCatalog.recent(activity)) }
    val focus = LocalFocusManager.current
    val select: (Int) -> Unit = { focus.clearFocus(); page = it }
    val nested = page == TOOLS && (group.isNotEmpty() || toolQuery.isNotEmpty())
    val back: () -> Unit = {
        focus.clearFocus()
        when {
            page == TOOLS && toolQuery.isNotEmpty() -> toolQuery = ""
            page == TOOLS && group.isNotEmpty() -> group = ""
            else -> page = WORKBENCH
        }
    }
    val open: (HomeCatalog.Entry) -> Unit = { entry ->
        focus.clearFocus()
        val usable = connected || !entry.requiresConnection
        if (usable) recent = HomeCatalog.opened(activity, entry.title)
        if (entry.choose && usable) chooseTool(activity, entry, ::openTool)
        else openTool(entry.target(connected))
    }
    BackHandler(enabled = page != WORKBENCH, onBack = back)
    val dashboard = rememberLazyListState()
    val directory = rememberLazyListState()
    val blur = LocalBlurEnabled.current
    BoxWithConstraints(
        Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .imePadding()
    ) {
        val navigation = page != SETTINGS
        val wide = maxWidth >= 780.dp && maxHeight >= 360.dp
        val railWidth = if (wide && navigation)
            GlassNavigationRailDefaults.ExpandedWidth + GlassNavigationRailDefaults.Margin else 0.dp
        val backdrop = if (blur) rememberLayerBackdrop() else null
        val body = if (backdrop == null) Modifier else Modifier.layerBackdrop(backdrop)
        val bottom = if (wide || !navigation) 0.dp else GlassNavigationBarDefaults.Height + 24.dp
        Column(
            body.fillMaxSize().background(MiuixTheme.colorScheme.surface).padding(start = railWidth),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            WorkspaceHeader(
                title = if (page == SETTINGS) "设置" else tabs[page].label.orEmpty(),
                back = if (nested || page == SETTINGS) back else null
            ) {
                if (page == WORKBENCH) IconAction(AppIcons.Settings, "设置", { select(SETTINGS) })
            }
            val pane = Modifier.widthIn(max = 860.dp).fillMaxSize().navigationBarsPadding()
            when (page) {
                WORKBENCH -> Workbench(pane, dashboard, bottom, pins, recent, open) {
                    group = ""
                    toolQuery = ""
                    select(TOOLS)
                }
                CONSOLE -> ConsoleWorkspace(pane.padding(bottom = bottom))
                TOOLS -> ToolList(
                    catalog = HomeCatalog.groups, connected = connected, group = group, onGroup = { group = it },
                    query = toolQuery, onQueryChange = { toolQuery = it }, onOpen = open,
                    modifier = pane, bottom = bottom, listState = directory, pins = pins,
                    onPin = { entry ->
                        val next = HomeCatalog.togglePin(activity, entry.title)
                        if (next == null) notices.show("常用最多固定 ${HomeCatalog.MAX_PINS} 个") else pins = next
                    },
                    header = {
                        DeviceCard(quickActions = false)
                        OfflineBanner()
                        WorkspaceFeedback(showConnection = false)
                    }
                )
                else -> Column(pane.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) { SettingsPane() }
            }
        }
        SnackbarHost(
            state = notices.state,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                .padding(start = railWidth, bottom = bottom).widthIn(max = 560.dp)
        )
        if (navigation && wide) {
            GlassNavigationRail(
                items = tabs, selectedIndex = page, onSelect = select, backdrop = backdrop,
                stroke = if (blur) GlassNavigationRailDefaults.stroke() else null,
                shadow = if (blur) GlassShadows.Float else null,
                state = rememberGlassNavigationRailState(initialExpanded = true), showToggle = false
            )
        } else if (navigation) {
            GlassNavigationBar(
                items = tabs, selectedIndex = page, onSelect = select, backdrop = backdrop,
                stroke = if (blur) GlassNavigationBarDefaults.stroke() else null,
                shadow = if (blur) GlassShadows.Float else null,
                capsuleMaxWidth = GlassNavigationBarDefaults.maxWidth(tabs.size),
                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp)
            )
        }
        ComputerSheet(showResult = { select(CONSOLE) })
    }
}

@Composable
private fun MainActivity.Workbench(
    modifier: Modifier, state: LazyListState, bottom: Dp,
    pins: List<String>, recent: List<String>,
    onOpen: (HomeCatalog.Entry) -> Unit, onEdit: () -> Unit
) {
    val activity = this
    val side = Modifier.padding(horizontal = 16.dp)
    val columns = if (LocalDensity.current.fontScale > 1.35f) 1 else 2
    LazyColumn(modifier = modifier, state = state, contentPadding = PaddingValues(bottom = bottom)) {
        item { DeviceCard(quickActions = false) }
        item { OfflineBanner() }
        item { WorkspaceFeedback(showConnection = false) }
        // 还没有信任过任何电脑时，首次配对要用的入口直接放在首页。
        if (!connected && Prefs.trustedHosts(activity).isEmpty()) item {
            Card(Modifier.fillMaxWidth().then(side).padding(vertical = 5.dp)) {
                ArrowPreference(title = "连接密钥", summary = "首次连接：先导出手机公钥",
                    startAction = { IconTile(AppIcons.Key) }, onClick = ::openConnectionKeys)
            }
        }
        item {
            Row(Modifier.fillMaxWidth().then(side), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("常用工具", Modifier.weight(1f))
                Action("编辑", onClick = onEdit)
            }
        }
        val pinned = pins.mapNotNull(HomeCatalog::find)
        pinned.chunked(columns).forEach { row ->
            item(key = "pin:${row.first().title}") {
                Row(Modifier.fillMaxWidth().then(side).padding(bottom = 10.dp).height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { entry ->
                        PinnedTool(entry, connected || !entry.requiresConnection,
                            Modifier.weight(1f).fillMaxHeight()) { onOpen(entry) }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        val opened = recent.mapNotNull(HomeCatalog::find)
        if (opened.isNotEmpty()) {
            item { SectionLabel("最近使用", side) }
            item {
                Card(Modifier.fillMaxWidth().then(side)) {
                    opened.forEach { entry ->
                        ToolRow(entry, connected || !entry.requiresConnection) { onOpen(entry) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PinnedTool(entry: HomeCatalog.Entry, usable: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Card(modifier.unavailable(usable), insideMargin = PaddingValues(16.dp), onClick = onClick) {
        IconTile(entry.icon)
        Spacer(Modifier.height(12.dp))
        MiuixText(entry.title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold, maxLines = 2)
    }
}

/** 离线时变灰但仍可点，点了会提示并尝试重连。 */
private fun Modifier.unavailable(usable: Boolean) =
    if (usable) this else alpha(.45f).semantics { stateDescription = "未连接" }

@Composable
private fun ToolRow(entry: HomeCatalog.Entry, usable: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    BasicComponent(
        modifier = modifier.unavailable(usable), title = entry.title, summary = entry.detail,
        startAction = { IconTile(entry.icon, Modifier.padding(end = 4.dp)) }, onClick = onClick
    )
}

private fun chooseTool(
    context: android.content.Context, entry: HomeCatalog.Entry, onOpen: (ToolNavigator.Tool) -> Unit
) {
    WorkspaceDialog.Builder(context).setTitle(entry.title)
        .setItems(entry.tools.map { it.title }.toTypedArray()) { _, index -> onOpen(entry.tools[index]) }
        .setNegativeButton("取消", null).show()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolList(
    catalog: Map<String, List<HomeCatalog.Entry>>, connected: Boolean,
    group: String, onGroup: (String) -> Unit, query: String, onQueryChange: (String) -> Unit,
    onOpen: (HomeCatalog.Entry) -> Unit, modifier: Modifier, bottom: Dp, listState: LazyListState,
    pins: List<String> = emptyList(), onPin: ((HomeCatalog.Entry) -> Unit)? = null,
    header: @Composable ColumnScope.() -> Unit = {}
) {
    val search = query.trim()
    val available = remember(catalog) { catalog.values.flatten().map { it.title }.toSet() }
    val filtered = remember(catalog, search, group) {
        when {
            search.isNotEmpty() -> HomeCatalog.search(search).mapValues { (_, list) ->
                list.mapNotNull { found -> found.takeIf { it.title in available } }
            }.filterValues { it.isNotEmpty() }
            group.isNotEmpty() -> catalog.filterKeys { it == group }
            else -> catalog
        }
    }
    val results = rememberLazyListState()
    val nested = search.isNotEmpty() || group.isNotEmpty()
    LaunchedEffect(search, group) { results.scrollToItem(0) }
    val side = Modifier.padding(horizontal = 16.dp)
    LazyColumn(
        modifier = modifier, state = if (nested) results else listState,
        contentPadding = PaddingValues(bottom = bottom)
    ) {
        item { Column(content = header) }
        item {
            SearchInput(query, onQueryChange, Modifier.fillMaxWidth().then(side).padding(vertical = 8.dp), "搜索工具或功能")
        }
        if (search.isEmpty()) item {
            FlowRow(Modifier.fillMaxWidth().then(side), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SelectionAction("全部", group.isEmpty()) { onGroup("") }
                catalog.keys.forEach { name -> SelectionAction(name, group == name) { onGroup(name) } }
            }
        }
        if (filtered.isEmpty()) item { EmptyNote("没有匹配的工具") }
        filtered.forEach { (name, list) ->
            item(key = name) {
                SectionLabel(name, side.semantics { heading() })
                Card(Modifier.fillMaxWidth().then(side).padding(bottom = 6.dp)) {
                    list.forEach { entry ->
                        val usable = connected || !entry.requiresConnection
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ToolRow(entry, usable, Modifier.weight(1f)) { onOpen(entry) }
                            if (onPin != null) {
                                val pinned = entry.title in pins
                                IconAction(
                                    if (pinned) AppIcons.StarFill else AppIcons.Star,
                                    (if (pinned) "从常用移除 " else "加入常用 ") + entry.title,
                                    { onPin(entry) }, Modifier.padding(end = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 独立工具库页面使用；分组与首页一致，只显示 [groups] 里能直接打开的工具。 */
@Composable
internal fun ToolDirectory(
    groups: Map<ToolCategory, List<ToolNavigator.Tool>>,
    category: ToolCategory?,
    onSelect: (ToolCategory?) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (ToolNavigator.Tool) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var group by rememberSaveable { mutableStateOf("") }
    val connected = ConnectionManager.isConnected()
    val catalog = remember(groups) {
        val openable = groups.values.flatten().toSet()
        HomeCatalog.groups.mapValues { (_, list) -> list.filter { entry -> entry.tools.any { it in openable } } }
            .filterValues { it.isNotEmpty() }
    }
    BackHandler(enabled = group.isNotEmpty() && query.isEmpty()) { group = "" }
    ToolList(
        catalog = catalog, connected = connected, group = group, onGroup = { group = it },
        query = query, onQueryChange = onQueryChange,
        onOpen = { if (it.choose) chooseTool(context, it, onOpen) else onOpen(it.target(connected)) },
        modifier = modifier, bottom = 12.dp, listState = rememberLazyListState()
    )
}

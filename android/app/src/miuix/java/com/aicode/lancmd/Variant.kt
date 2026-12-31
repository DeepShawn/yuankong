package com.aicode.lancmd

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.aicode.lancmd.net.ConnectionManager
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.NavigationRail
import top.yukonga.miuix.kmp.basic.NavigationRailItem
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal class HomeNotices(private val activity: MainActivity) {
    val state = SnackbarHostState()
    fun show(message: String) {
        activity.lifecycleScope.launch { state.showSnackbar(message) }
    }
}

private const val HOME = 0
private const val CONSOLE = 1
private const val TOOLS = 2
private const val SETTINGS = 3

private val tabs = listOf(
    "首页" to AppIcons.Home,
    "控制台" to AppIcons.Terminal,
    "工具" to AppIcons.Grid,
    "设置" to AppIcons.Settings
)

@Composable
internal fun MainActivity.Home() {
    var page by rememberSaveable { mutableIntStateOf(HOME) }
    var group by rememberSaveable { mutableStateOf("") }
    var pins by remember { mutableStateOf(HomeCatalog.pins(this)) }
    var recent by remember { mutableStateOf(HomeCatalog.recent(this)) }
    val focus = LocalFocusManager.current
    val select: (Int) -> Unit = { focus.clearFocus(); page = it }
    val open: (HomeCatalog.Entry) -> Unit = { entry ->
        focus.clearFocus()
        val usable = connected || !entry.requiresConnection
        if (usable) recent = HomeCatalog.opened(this, entry.title)
        if (entry.choose && usable) chooseTool(this, entry, ::openTool)
        else openTool(entry.target(connected))
    }
    BackHandler(enabled = page != HOME) {
        focus.clearFocus()
        when {
            page == TOOLS && toolQuery.isNotEmpty() -> toolQuery = ""
            page == TOOLS && group.isNotEmpty() -> group = ""
            else -> page = HOME
        }
    }
    val dashboard = rememberLazyListState()
    val directory = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val wide = maxWidth >= 780.dp && maxHeight >= 360.dp
        Row(Modifier.fillMaxSize()) {
            if (wide) NavigationRail(expanded = true) {
                tabs.forEachIndexed { index, (label, icon) ->
                    NavigationRailItem(page == index, { select(index) }, icon, label,
                        Modifier.semantics { contentDescription = label })
                }
            }
            MiuixScaffold(
                modifier = Modifier.weight(1f),
                contentWindowInsets = WindowInsets(0),
                snackbarHost = { SnackbarHost(notices.state) },
                bottomBar = {
                    if (!wide) NavigationBar {
                        tabs.forEachIndexed { index, (label, icon) ->
                            NavigationBarItem(page == index, { select(index) }, icon, label,
                                Modifier.semantics { contentDescription = label })
                        }
                    }
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                    when (page) {
                        HOME -> TabPage("LanCmd") {
                            Dashboard(dashboard, pins, recent, open, showConsole = { select(CONSOLE) }) {
                                group = ""
                                toolQuery = ""
                                select(TOOLS)
                            }
                        }
                        CONSOLE -> Scaffold(topBar = { WorkspaceHeader("控制台") }, largeTitle = false) {
                            ConsoleWorkspace(Modifier.widthIn(max = 860.dp).fillMaxSize())
                        }
                        TOOLS -> TabPage("工具") {
                            ToolList(
                                catalog = HomeCatalog.groups, connected = connected, group = group,
                                onGroup = { group = it }, query = toolQuery, onQueryChange = { toolQuery = it },
                                onOpen = open, listState = directory, pins = pins,
                                onPin = { entry ->
                                    val next = HomeCatalog.togglePin(this@Home, entry.title)
                                    if (next == null) notices.show("常用最多固定 ${HomeCatalog.MAX_PINS} 个")
                                    else pins = next
                                },
                                header = { WorkspaceFeedback(showConnection = false) }
                            )
                        }
                        else -> TabPage("设置") { SettingsPane() }
                    }
                }
            }
        }
    }
}

/** 一个标签页：大标题顶栏加内容。 */
@Composable
private fun TabPage(title: String, content: @Composable () -> Unit) {
    Scaffold(topBar = { WorkspaceHeader(title) }) {
        Box(Modifier.widthIn(max = 860.dp).fillMaxSize()) { content() }
    }
}

/** 离线时变灰但仍可点，点了会提示并尝试重连。 */
private fun Modifier.unavailable(usable: Boolean) =
    if (usable) this else alpha(.45f).semantics { stateDescription = "未连接" }

@Composable
internal fun ToolRow(
    entry: HomeCatalog.Entry, usable: Boolean, summary: Boolean = true,
    endActions: @Composable RowScope.() -> Unit = {}, onClick: () -> Unit
) {
    ArrowPreference(
        title = entry.title, summary = entry.detail.takeIf { summary },
        modifier = Modifier.unavailable(usable),
        startAction = { IconTile(entry.icon, Modifier.padding(end = 6.dp)) },
        endActions = endActions, onClick = onClick
    )
}

private fun chooseTool(
    context: android.content.Context, entry: HomeCatalog.Entry, onOpen: (ToolNavigator.Tool) -> Unit
) {
    WorkspaceDialog.Builder(context).setTitle(entry.title)
        .setItems(entry.tools.map { it.title }.toTypedArray()) { _, index -> onOpen(entry.tools[index]) }
        .setNegativeButton("取消", null).show()
}

@Composable
private fun ToolList(
    catalog: Map<String, List<HomeCatalog.Entry>>, connected: Boolean,
    group: String, onGroup: (String) -> Unit, query: String, onQueryChange: (String) -> Unit,
    onOpen: (HomeCatalog.Entry) -> Unit, listState: LazyListState,
    pins: List<String> = emptyList(), onPin: ((HomeCatalog.Entry) -> Unit)? = null,
    header: @Composable ColumnScope.() -> Unit = {}
) {
    val search = query.trim()
    val available = remember(catalog) { catalog.values.flatten().map { it.title }.toSet() }
    val filtered = remember(catalog, search, group) {
        when {
            search.isNotEmpty() -> HomeCatalog.search(search)
                .mapValues { (_, list) -> list.filter { it.title in available } }
                .filterValues { it.isNotEmpty() }
            group.isNotEmpty() -> catalog.filterKeys { it == group }
            else -> catalog
        }
    }
    val results = rememberLazyListState()
    val nested = search.isNotEmpty() || group.isNotEmpty()
    LaunchedEffect(search, group) { results.scrollToItem(0) }
    val categories = listOf("全部") + catalog.keys
    LazyColumn(
        modifier = Modifier.fillMaxSize(), state = if (nested) results else listState,
        contentPadding = PaddingValues(bottom = 12.dp)
    ) {
        item { Column(content = header) }
        item {
            SearchInput(query, onQueryChange,
                Modifier.fillMaxWidth().padding(horizontal = PageMargin).padding(bottom = 8.dp), "搜索工具或功能")
        }
        if (search.isEmpty()) item {
            TabRow(
                tabs = categories,
                selectedTabIndex = (categories.indexOf(group)).coerceAtLeast(0),
                onTabSelected = { onGroup(if (it == 0) "" else categories[it]) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = PageMargin).padding(bottom = 4.dp),
                maxWidth = 128.dp
            )
        }
        if (filtered.isEmpty()) item { EmptyNote("没有匹配的工具") }
        filtered.forEach { (name, list) ->
            item(key = name) {
                SectionLabel(name)
                Card(Modifier.fillMaxWidth().padding(horizontal = PageMargin).padding(bottom = 6.dp)) {
                    list.forEach { entry ->
                        val pinned = entry.title in pins
                        ToolRow(entry, connected || !entry.requiresConnection, endActions = {
                            if (onPin != null) IconAction(
                                if (pinned) AppIcons.StarFill else AppIcons.Star,
                                (if (pinned) "从常用移除 " else "加入常用 ") + entry.title,
                                { onPin(entry) }
                            )
                        }) { onOpen(entry) }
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
    Box(modifier) {
        ToolList(
            catalog = catalog, connected = connected, group = group, onGroup = { group = it },
            query = query, onQueryChange = onQueryChange,
            onOpen = { if (it.choose) chooseTool(context, it, onOpen) else onOpen(it.target(connected)) },
            listState = rememberLazyListState()
        )
    }
}

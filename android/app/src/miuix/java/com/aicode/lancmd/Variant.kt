package com.aicode.lancmd

import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.tesseraui.icons.TesseraIcon
import com.tesseraui.icons.TesseraIcons
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

internal val variantUi: VariantUi? = MiuixUi

// Some renderers expose RuntimeShader but cannot compile the color uniforms used
// by the OS4 corner mask. Probe once, before any draw, and use the solid fallback.
private val supportsMaterials by lazy {
    Build.VERSION.SDK_INT >= 33 && isRuntimeShaderSupported() && runCatching {
        android.graphics.RuntimeShader("layout(color) uniform half4 tint; half4 main(float2 p) { return tint; }")
    }.isSuccess
}

private val tabs = listOf(
    GlassNavigationItem(TesseraIcons.Home, "工作台"),
    GlassNavigationItem(TesseraIcons.Terminal, "控制台"),
    GlassNavigationItem(TesseraIcons.Grid, "工具库")
)

private object MiuixUi : VariantUi {
    @Composable
    override fun Theme(dark: Boolean, content: @Composable () -> Unit) {
        val controller = remember(dark) {
            ThemeController(colorSchemeMode = if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light)
        }
        CompositionLocalProvider(LocalSquircleEnabled provides supportsMaterials) {
            MiuixTheme(controller = controller, content = content)
        }
    }

    @Composable
    override fun Header(title: String, back: (() -> Unit)?, actions: @Composable () -> Unit) {
        GlassTopAppBar(
            title = title,
            expandable = false,
            navigationIcon = {
                if (back != null) HeaderAction(TesseraIcons.ArrowLeft, "返回", back)
            },
            actions = { actions() }
        )
    }

    @Composable
    override fun Section(title: String?, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
        if (title != null) SmallTitle(text = title)
        Card(
            modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            insideMargin = PaddingValues(12.dp),
            content = content
        )
    }

    @Composable
    override fun Row(title: String, summary: String?, enabled: Boolean, icon: ImageVector?, onClick: () -> Unit) {
        ArrowPreference(
            title = title, summary = summary, enabled = enabled, onClick = onClick,
            startAction = icon?.let { { Badge(it, MiuixTheme.colorScheme.primary) } }
        )
    }

    @Composable
    override fun Home(activity: MainActivity) = with(activity) {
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
        val blur = supportsMaterials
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
                Header(
                    title = if (nested && toolQuery.isBlank()) toolCategory?.title ?: "工具库" else tabs[page].label.orEmpty(),
                    back = if (nested) back else null
                ) {
                    HeaderAction(TesseraIcons.More, "更多", ::showMenu)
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
                                for (tool in shortcuts) ToolRow(activity, tool)
                            }
                        }
                        item { SmallTitle(text = "本机设置") }
                        item {
                            Card(Modifier.fillMaxWidth()) {
                                ArrowPreference(title = "外观主题", startAction = { Badge(TesseraIcons.Layers, Violet) },
                                    onClick = ::showAppearance)
                                ArrowPreference(title = "检查更新", summary = "LanCmd Miuix  " + BuildConfig.VERSION_NAME,
                                    enabled = !updateChecking, startAction = { Badge(TesseraIcons.ShieldCheck, Green) },
                                    onClick = { checkForUpdate(true) })
                            }
                        }
                    }
                    1 -> ConsoleWorkspace(pane.padding(bottom = bottom))
                    2 -> {
                        val query = toolQuery.trim()
                        val category = toolCategory
                        val groups = remember(query, category) {
                            when {
                                query.isNotEmpty() -> searchTools(ToolNavigator.groups, query)
                                category != null -> ToolNavigator.groups.filterKeys { it == category }
                                else -> ToolNavigator.groups
                            }
                        }
                        val matches = rememberLazyListState()
                        LaunchedEffect(query, category) { matches.scrollToItem(0) }
                        LazyColumn(
                            modifier = pane, state = if (nested) matches else directory,
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom)
                        ) {
                            item {
                                GlassTextField(value = toolQuery, onValueChange = { toolQuery = it },
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                    label = "搜索工具或功能", useLabelAsPlaceholder = true, singleLine = true)
                            }
                            if (groups.isEmpty()) item { SmallTitle(text = "没有匹配的工具") }
                            if (!nested) item {
                                Card(Modifier.fillMaxWidth()) {
                                    groups.keys.forEach { group ->
                                        ArrowPreference(title = group.title, summary = group.examples,
                                            startAction = { Badge(group.icon, accent(group)) },
                                            onClick = { focus.clearFocus(); toolCategory = group })
                                    }
                                }
                            } else groups.forEach { (group, tools) ->
                                item(key = group.name) {
                                    SmallTitle(text = group.title)
                                    Card(Modifier.fillMaxWidth()) {
                                        for (tool in tools) ToolRow(activity, tool)
                                    }
                                }
                            }
                        }
                    }
                }
            }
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
            startAction = { Badge(TesseraIcons.Sidebar, if (connected) Green else Blue) }
        )
        ArrowPreference(
            title = "连接密钥", summary = "导出手机公钥或管理已信任的电脑",
            startAction = { Badge(TesseraIcons.Key, Violet) },
            onClick = { startActivity(Intent(activity, ComputersActivity::class.java).putExtra(ComputersActivity.OPEN_KEYS, true)) }
        )
        if (overlayVisible && !overlayBusy) {
            ArrowPreference(title = "立即重连", startAction = { Badge(TesseraIcons.Refresh, Green) },
                onClick = { com.aicode.lancmd.net.ConnectionManager.retryNow() })
        }
        if (overlayVisible && firewallHelpVisible) {
            ArrowPreference(title = "连接帮助", startAction = { Badge(TesseraIcons.Help, Blue) },
                onClick = ::showFirewallHelp)
        }
    }
}

@Composable
private fun ToolRow(activity: MainActivity, tool: ToolNavigator.Tool) {
    ArrowPreference(
        title = tool.title, summary = tool.detail,
        startAction = { Badge(tool.icon, Blue) }, onClick = { activity.openTool(tool) }
    )
}

@Composable
private fun HeaderAction(icon: ImageVector, description: String, action: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center) {
        TesseraIcon(icon, description, tint = MiuixTheme.colorScheme.onSurface, size = 22.dp)
    }
}

@Composable
private fun Badge(icon: ImageVector, color: Color) {
    Box(Modifier.padding(end = 12.dp).size(36.dp).background(color, CircleShape),
        contentAlignment = Alignment.Center) {
        TesseraIcon(icon, null, tint = Color.White, size = 20.dp)
    }
}

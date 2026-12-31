package com.aicode.lancmd

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.preference.*
import top.yukonga.miuix.kmp.squircle.rememberSquircleShape
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold

/*
 * 页面组件层。版式遵循 Miuix 的标准写法：大标题顶栏、分组小标题、
 * 通栏圆角卡片，卡片内是整行的列表项。
 */

internal val workspaceEasing = CubicBezierEasing(.2f, 0f, 0f, 1f)
@Composable internal fun reduceWorkspaceMotion() = !EntryMotion.enabled(LocalContext.current, restored = false)
@Composable internal fun actionGap() = 8.dp
@Composable internal fun canvasColor() = MiuixTheme.colorScheme.surface
@Composable internal fun panelColor() = MiuixTheme.colorScheme.surfaceContainer
@Composable internal fun secondaryTextColor() = MiuixTheme.colorScheme.onSurfaceVariantSummary
@Composable internal fun dividerColor() = MiuixTheme.colorScheme.outline

/** 卡片和页面内容到屏幕边缘的距离。 */
internal val PageMargin = 12.dp

/** 当前内容在分组卡片内：整行组件不再另加外边距。 */
private val LocalInPanel = staticCompositionLocalOf { false }

/** 当前内容在并排按钮组内：操作画成按钮而不是整行。 */
private val LocalInActions = staticCompositionLocalOf { false }

private val LocalTopBarScroll = compositionLocalOf<ScrollBehavior?> { null }

/** 卡片里非列表项内容的左右内边距。 */
private val contentInset: Dp
    @Composable get() = if (LocalInPanel.current) 16.dp else PageMargin

@Composable
internal fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    textAlign: TextAlign? = null
) = MiuixText(
    text = text, modifier = modifier, color = color, fontSize = fontSize, fontWeight = fontWeight,
    fontFamily = fontFamily, lineHeight = lineHeight, maxLines = maxLines, overflow = overflow,
    textAlign = textAlign, style = MiuixTheme.textStyles.body2
)

/** [largeTitle] 为真时顶栏是随内容收起的大标题，否则是固定的小标题。 */
@Composable
internal fun Scaffold(
    topBar: @Composable () -> Unit, largeTitle: Boolean = false, content: @Composable () -> Unit
) {
    val scroll = if (largeTitle) MiuixScrollBehavior() else null
    CompositionLocalProvider(LocalTopBarScroll provides scroll) {
        MiuixScaffold(
            topBar = topBar,
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        ) { padding ->
            val nested = if (scroll != null) Modifier.nestedScroll(scroll.nestedScrollConnection) else Modifier
            Box(Modifier.fillMaxSize().padding(padding).then(nested), contentAlignment = Alignment.TopCenter) { content() }
        }
    }
}

@Composable
internal fun WorkspaceHeader(
    title: String, back: (() -> Unit)? = null, actions: @Composable () -> Unit = {}
) {
    val navigation: @Composable () -> Unit = {
        if (back != null) IconAction(AppIcons.ChevronLeft, "返回", back)
    }
    // 顶栏里的操作是紧凑按钮，不能撑满整行。
    val trailing: @Composable RowScope.() -> Unit = { InlineActions(actions) }
    val scroll = LocalTopBarScroll.current
    if (scroll != null) {
        TopAppBar(title = title, navigationIcon = navigation, actions = trailing, scrollBehavior = scroll)
    } else {
        SmallTopAppBar(title = title, navigationIcon = navigation, actions = trailing)
    }
}

@Composable
internal fun IconAction(
    icon: ImageVector, contentDescription: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true
) {
    val colors = MiuixTheme.colorScheme
    IconButton(onClick = onClick, enabled = enabled, modifier = modifier) {
        Icon(icon, contentDescription, Modifier.size(24.dp),
            tint = if (enabled) colors.onSurface else colors.disabledOnSurface)
    }
}

@Composable
internal fun Modifier.pictureFrame(): Modifier =
    clip(rememberSquircleShape(RoundedCornerShape(16.dp))).background(panelColor())

@Composable
internal fun ExitFullscreenAction(onExit: () -> Unit, modifier: Modifier) {
    IconButton(onClick = onExit, modifier = modifier, backgroundColor = Color.Black.copy(alpha = .65f)) {
        Icon(AppIcons.Collapse, "退出全屏", Modifier.size(28.dp), tint = Color.White)
    }
}

@Composable
internal fun StatusNote(text: String, failed: Boolean) {
    if (text.isBlank()) return
    var expanded by remember(text) { mutableStateOf(false) }
    var truncated by remember(text) { mutableStateOf(false) }
    val colors = MiuixTheme.colorScheme
    val accent = if (failed) colors.error else colors.primary
    val expandable = expanded || truncated
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PageMargin).padding(bottom = 8.dp)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                if (expandable) stateDescription = if (expanded) "已展开" else "已收起"
            },
        colors = CardDefaults.defaultColors(color = accent.copy(alpha = .10f)),
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        onClick = if (expandable) ({ expanded = !expanded }) else null
    ) {
        Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(AppIcons.Info, if (failed) "错误" else null, Modifier.size(20.dp), tint = accent)
            val scroll = if (expanded) Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState()) else Modifier
            MiuixText(
                text, Modifier.weight(1f).then(scroll), style = MiuixTheme.textStyles.body2, color = colors.onSurface,
                maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) truncated = it.hasVisualOverflow }
            )
            if (truncated || expanded) {
                Icon(if (expanded) AppIcons.ChevronUp else AppIcons.ChevronDown, null, Modifier.size(18.dp), tint = accent)
            }
        }
    }
}

@Composable
internal fun SectionLabel(title: String, modifier: Modifier = Modifier) {
    SmallTitle(text = title, modifier = modifier.semantics { heading() })
}

@Composable
internal fun SectionCard(
    title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit
) {
    if (title != null) SectionLabel(title)
    Card(modifier.fillMaxWidth().padding(horizontal = PageMargin).padding(bottom = 12.dp)) {
        CompositionLocalProvider(LocalInPanel provides true) { content() }
    }
}

/** 列表项左侧的图标。 */
@Composable
internal fun IconTile(
    icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 26.dp, color: Color = MiuixTheme.colorScheme.onSurface
) {
    Icon(icon, null, modifier.size(size), tint = color)
}

// Miuix omits clickable semantics when a preference is disabled. Keep the row and
// its reason together for accessibility services, including while data is loading.
internal fun Modifier.preferenceEnabled(enabled: Boolean, type: Role = Role.Button): Modifier =
    if (enabled) this else semantics(mergeDescendants = true) { role = type; disabled() }

@Composable
internal fun RowItem(
    title: String, summary: String? = null, enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null, leadingIcon: ImageVector? = null, onClick: () -> Unit
) {
    val row = if (onLongClick == null) Modifier else Modifier.combinedClickable(
        enabled = enabled, role = Role.Button, onClick = onClick, onLongClick = onLongClick
    )
    ArrowPreference(
        title = title, summary = summary, enabled = enabled, modifier = row.preferenceEnabled(enabled),
        startAction = leadingIcon?.let { { IconTile(it, Modifier.padding(end = 6.dp)) } },
        onClick = if (onLongClick == null) onClick else null
    )
}

private fun Modifier.preferenceState(checked: Boolean, enabled: Boolean) = semantics(mergeDescendants = true) {
    toggleableState = androidx.compose.ui.state.ToggleableState(checked)
    if (!enabled) disabled()
}

@Composable
internal fun SelectionRow(
    title: String, summary: String? = null, checked: Boolean,
    onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true
) {
    CheckboxPreference(
        title = title, summary = summary, checked = checked, onCheckedChange = onCheckedChange,
        enabled = enabled, modifier = Modifier.preferenceState(checked, enabled)
    )
}

@Composable
internal fun InfoItem(title: String, summary: String? = null) {
    BasicComponent(title = title, summary = summary)
}

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) {
    val inPanel = LocalInPanel.current
    MiuixText(
        text,
        modifier.padding(horizontal = if (inPanel) 16.dp else 28.dp, vertical = if (inPanel) 10.dp else 6.dp),
        style = MiuixTheme.textStyles.body2, color = secondaryTextColor()
    )
}

@Composable
internal fun EmptyNote(text: String) {
    MiuixText(text, Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 32.dp),
        style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center, color = secondaryTextColor())
}

/** 并排的操作按钮。放不下时换行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActionRow(content: @Composable RowScope.() -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = contentInset, vertical = 4.dp)) {
        CompositionLocalProvider(LocalInActions provides true) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                maxItemsInEachRow = (maxWidth.value / (80f * scale)).toInt().coerceIn(1, 6),
                horizontalArrangement = Arrangement.spacedBy(actionGap()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) { content() }
        }
    }
}

/** 让普通 Row 里的操作保持按钮样式。 */
@Composable
internal fun InlineActions(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalInActions provides true, content = content)
}

private val destructivePrefixes = listOf("删除", "清空", "移除", "撤销", "卸载", "强制")

/**
 * 一个操作。随所在位置取标准样式：卡片里单独出现时是整行列表项，
 * 主要操作和并排操作是按钮。
 */
@Composable
internal fun Action(
    text: String, enabled: Boolean = true, primary: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit
) {
    val inActions = LocalInActions.current
    val inPanel = LocalInPanel.current
    if (inPanel && !inActions && !primary) {
        val colors = MiuixTheme.colorScheme
        val tone = if (destructivePrefixes.any(text::startsWith)) colors.error else colors.primary
        BasicComponent(
            modifier = modifier.preferenceEnabled(enabled), title = text,
            titleColor = BasicComponentDefaults.titleColor(color = tone),
            enabled = enabled, onClick = onClick
        )
    } else {
        ActionButton(
            text, enabled, primary,
            if (inActions) modifier.padding(vertical = 3.dp)
            else modifier.fillMaxWidth().padding(horizontal = contentInset, vertical = 10.dp),
            onClick
        )
    }
}

@Composable
private fun ActionButton(text: String, enabled: Boolean, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    TextButton(
        text = text, onClick = onClick, enabled = enabled, modifier = modifier,
        colors = if (primary) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors(),
        insideMargin = PaddingValues(horizontal = if (LocalInActions.current) 8.dp else 12.dp, vertical = 12.dp)
    )
}

/** 可切换的选项或开关式按钮。 */
@Composable
internal fun SelectionAction(
    text: String, selected: Boolean = false, enabled: Boolean = true,
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    ActionButton(
        text, enabled, selected,
        modifier.semantics { this.selected = selected }.padding(
            horizontal = if (LocalInActions.current) 0.dp else contentInset, vertical = 3.dp
        ),
        onClick
    )
}

@Composable
internal fun SuperSwitch(
    checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, title: String,
    modifier: Modifier = Modifier, summary: String? = null, enabled: Boolean = true
) {
    if (onCheckedChange == null) {
        BasicComponent(
            modifier = modifier, title = title, summary = summary, enabled = enabled,
            endActions = { Switch(checked, onCheckedChange = null, enabled = enabled) }
        )
    } else {
        SwitchPreference(
            checked = checked, onCheckedChange = onCheckedChange, title = title, summary = summary,
            modifier = modifier.preferenceState(checked, enabled), enabled = enabled
        )
    }
}

@Composable
internal fun Progress(progress: Float) {
    LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = contentInset, vertical = 8.dp))
}

@Composable
internal fun Field(
    label: String, value: String, onValueChange: (String) -> Unit, singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 8, keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    modifier: Modifier = Modifier, password: Boolean = false
) {
    TextField(
        value = value, onValueChange = onValueChange, singleLine = singleLine, maxLines = maxLines,
        label = label,
        modifier = modifier.fillMaxWidth().padding(horizontal = PageMargin, vertical = 6.dp)
            .semantics { contentDescription = label },
        keyboardOptions = keyboardOptions,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None
    )
}

@Composable
internal fun DocumentEditor(value: String, onValueChange: (String) -> Unit, enabled: Boolean, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val style = MiuixTheme.textStyles.body1
        // Miuix centers the input inside its decoration. Let the text viewport fill
        // the available height so short files start at the same top inset as long ones.
        val lines = with(LocalDensity.current) {
            if (constraints.hasBoundedHeight) (maxHeight / style.fontSize.toDp()).toInt() + 1 else 1
        }
        TextField(
            value = value, onValueChange = onValueChange, readOnly = !enabled,
            singleLine = false, minLines = lines,
            modifier = Modifier.fillMaxSize().semantics { contentDescription = "电脑文件文本内容" },
            textStyle = style, insideMargin = DpSize(14.dp, 14.dp)
        )
    }
}

@Composable
internal fun PageLabel(text: String, modifier: Modifier) =
    MiuixText(text, modifier, style = MiuixTheme.textStyles.body2, color = secondaryTextColor())

@Composable
internal fun UpdateSummary(title: String, detail: String, progress: Float?) {
    InfoItem(title, detail)
    if (progress != null) Progress(progress)
}

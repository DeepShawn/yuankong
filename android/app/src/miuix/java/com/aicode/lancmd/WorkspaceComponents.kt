package com.aicode.lancmd

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.preference.*
import top.yukonga.miuix.kmp.squircle.rememberSquircleShape
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val workspaceEasing = CubicBezierEasing(.2f, 0f, 0f, 1f)
@Composable internal fun reduceWorkspaceMotion() = !EntryMotion.enabled(LocalContext.current, restored = false)
@Composable internal fun actionGap() = 8.dp
@Composable internal fun canvasColor() = MiuixTheme.colorScheme.surface
@Composable internal fun panelColor() = MiuixTheme.colorScheme.surfaceContainer
@Composable internal fun secondaryTextColor() = MiuixTheme.colorScheme.onSurfaceVariantSummary
@Composable internal fun dividerColor() = MiuixTheme.colorScheme.outline

private val LocalInPanel = staticCompositionLocalOf { false }
private val LocalInHeader = staticCompositionLocalOf { false }
private val rowMargin: PaddingValues
    @Composable get() = PaddingValues(horizontal = if (LocalInPanel.current) 6.dp else 16.dp, vertical = 12.dp)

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

@Composable
internal fun Scaffold(topBar: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(canvasColor())
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        topBar()
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) { content() }
    }
}

@Composable
internal fun WorkspaceHeader(
    title: String, back: (() -> Unit)? = null, actions: @Composable () -> Unit = {}
) {
    val blur = LocalBlurEnabled.current
    CompositionLocalProvider(LocalInHeader provides true) {
        GlassTopAppBar(
            title = title, expandable = false,
            stroke = if (blur) GlassTopAppBarDefaults.buttonStroke() else null,
            buttonShadow = if (blur) GlassShadows.Regular else null,
            navigationIcon = { if (back != null) IconAction(AppIcons.ChevronLeft, "返回", back) },
            actions = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() } }
        )
    }
}

@Composable
internal fun IconAction(
    icon: ImageVector, contentDescription: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true
) {
    val colors = MiuixTheme.colorScheme
    val header = LocalInHeader.current
    val glyph: @Composable () -> Unit = {
        Icon(icon, contentDescription, Modifier.size(if (header) 28.dp else 24.dp),
            tint = if (enabled) colors.onSurface else colors.disabledOnSurface)
    }
    if (header && enabled) {
        GlassIconButton(onClick = onClick, modifier = modifier, content = glyph)
    } else {
        IconButton(onClick = onClick, enabled = enabled, modifier = modifier,
            minWidth = 44.dp, minHeight = 44.dp, content = glyph)
    }
}

@Composable
internal fun Modifier.pictureFrame(): Modifier =
    clip(rememberSquircleShape(RoundedCornerShape(20.dp))).background(panelColor())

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
        modifier = Modifier.fillMaxWidth().padding(horizontal = if (LocalInPanel.current) 0.dp else 14.dp, vertical = 4.dp)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                if (expandable) stateDescription = if (expanded) "已展开" else "已收起"
            },
        cornerRadius = 18.dp, colors = CardDefaults.defaultColors(color = accent.copy(alpha = .10f)),
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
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
    SmallTitle(text = title, modifier = modifier.semantics { heading() },
        textColor = secondaryTextColor(), insideMargin = PaddingValues(horizontal = 6.dp, vertical = 6.dp))
}

@Composable
internal fun SectionCard(
    title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit
) {
    if (title != null) SectionLabel(title, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp))
    Card(
        modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    ) {
        CompositionLocalProvider(LocalInPanel provides true) { content() }
    }
}

@Composable
internal fun IconTile(
    icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 36.dp, color: Color = MiuixTheme.colorScheme.primary
) {
    val tint = if (color == MiuixTheme.colorScheme.primary) MiuixTheme.colorScheme.onPrimary else Color.White
    Surface(modifier = modifier.size(size), shape = CircleShape, color = color) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(size * .64f), tint = tint)
        }
    }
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
        title = title, summary = summary, enabled = enabled, insideMargin = rowMargin, modifier = row.preferenceEnabled(enabled),
        startAction = leadingIcon?.let { { IconTile(it, Modifier.padding(end = 4.dp)) } },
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
        enabled = enabled, insideMargin = rowMargin, modifier = Modifier.preferenceState(checked, enabled)
    )
}

@Composable
internal fun SelectionAction(
    text: String, selected: Boolean = false, enabled: Boolean = true,
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    Action(text, enabled = enabled, primary = selected, modifier = modifier.semantics { this.selected = selected }, onClick = onClick)
}

@Composable
internal fun InfoItem(title: String, summary: String? = null) {
    BasicComponent(title = title, summary = summary, insideMargin = rowMargin)
}

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) {
    MiuixText(text, modifier.padding(horizontal = 6.dp, vertical = 5.dp),
        style = MiuixTheme.textStyles.body2, color = secondaryTextColor())
}

@Composable
internal fun EmptyNote(text: String) {
    MiuixText(text, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 26.dp),
        style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center, color = secondaryTextColor())
}

@Composable
internal fun Action(
    text: String, enabled: Boolean = true, primary: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit
) {
    TextButton(
        text = text, onClick = onClick, enabled = enabled, modifier = modifier.padding(vertical = 3.dp),
        colors = if (primary) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors(),
        insideMargin = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        minHeight = 48.dp, minWidth = 48.dp,
        textStyle = MiuixTheme.textStyles.button.copy(fontSize = 15.sp, textAlign = TextAlign.Center)
    )
}

@Composable
internal fun SuperSwitch(
    checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, title: String,
    modifier: Modifier = Modifier, summary: String? = null, enabled: Boolean = true
) {
    if (onCheckedChange == null) {
        BasicComponent(
            modifier = modifier, title = title, summary = summary, enabled = enabled, insideMargin = rowMargin,
            endActions = { Switch(checked, onCheckedChange = null, enabled = enabled) }
        )
    } else {
        SwitchPreference(
            checked = checked, onCheckedChange = onCheckedChange, title = title, summary = summary,
            modifier = modifier.preferenceState(checked, enabled),
            enabled = enabled, insideMargin = rowMargin
        )
    }
}

@Composable
internal fun Progress(progress: Float) {
    LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp))
}

@Composable
internal fun Field(
    label: String, value: String, onValueChange: (String) -> Unit, singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 8, keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    modifier: Modifier = Modifier, password: Boolean = false
) {
    TextField(
        value = value, onValueChange = onValueChange, singleLine = singleLine, maxLines = maxLines,
        label = label, modifier = modifier.fillMaxWidth().padding(vertical = 5.dp).semantics { contentDescription = label },
        insideMargin = DpSize(14.dp, 12.dp), keyboardOptions = keyboardOptions,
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

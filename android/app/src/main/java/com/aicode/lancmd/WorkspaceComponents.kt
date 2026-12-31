package com.aicode.lancmd

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.tesseraui.LocalTesseraHighContrast
import com.tesseraui.Tessera
import com.tesseraui.TesseraDarkColors
import com.tesseraui.TesseraDarkHighContrastColors
import com.tesseraui.TesseraMotion
import com.tesseraui.TesseraRadius
import com.tesseraui.TesseraRound
import com.tesseraui.TesseraSpace
import com.tesseraui.TesseraText
import com.tesseraui.TesseraTheme
import com.tesseraui.components.TesseraButton
import com.tesseraui.components.TesseraButtonSize
import com.tesseraui.components.TesseraButtonVariant
import com.tesseraui.components.TesseraCheckbox
import com.tesseraui.components.TesseraIconButton
import com.tesseraui.components.TesseraListItem
import com.tesseraui.components.TesseraProgress
import com.tesseraui.components.TesseraSwitch
import com.tesseraui.components.TesseraTextField
import com.tesseraui.foundation.TilePosition
import com.tesseraui.foundation.flowRipple
import com.tesseraui.foundation.pressSink
import com.tesseraui.foundation.raisedSoft
import com.tesseraui.foundation.shapeOf
import com.tesseraui.icons.TesseraIcon
import com.tesseraui.icons.TesseraIcons

@Composable
internal fun LanCmdTheme(
    appearance: Appearance = Prefs.appearance(LocalContext.current),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    TesseraTheme(
        darkTheme = Themes.dark(context, appearance.colorMode),
        highContrast = appearance.highContrast || com.tesseraui.isSystemHighContrast(),
        shape = appearance.shape
    ) {
        val colors = Tessera.colors
        CompositionLocalProvider(
            LocalTextSelectionColors provides TextSelectionColors(colors.accentControl, colors.selection),
            content = {
                if (variantUi != null) variantUi.Theme(Tessera.isDark, content) else content()
            }
        )
    }
}

@Composable
internal fun consoleColors() = when {
    Tessera.isDark -> Tessera.colors
    LocalTesseraHighContrast.current -> TesseraDarkHighContrastColors
    else -> TesseraDarkColors
}

/** Accepts page-specific sizes while inheriting Tessera's type family and colors. */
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
) {
    TesseraText(
        text,
        modifier = modifier,
        color = color,
        style = Tessera.type.bodySm.merge(TextStyle(
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            lineHeight = lineHeight
        )),
        maxLines = maxLines,
        overflow = overflow,
        textAlign = textAlign
    )
}

@Composable
internal fun WorkspaceHeader(
    title: String,
    back: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {}
) {
    variantUi?.let { it.Header(title, back, actions); return }
    Column(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .background(Tessera.colors.bgCanvas),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            Modifier.widthIn(max = 1000.dp).fillMaxWidth().heightIn(min = 52.dp)
                .padding(horizontal = TesseraSpace.s2, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(TesseraSpace.s1),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (back != null) TesseraIconButton(TesseraIcons.ArrowLeft, "返回", back)
            TesseraText(
                title,
                Modifier.weight(1f).padding(horizontal = TesseraSpace.s1).semantics { heading() },
                style = Tessera.type.title3,
                maxLines = 2
            )
            actions()
        }
    }
}

@Composable
internal fun Scaffold(topBar: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Tessera.colors.bgCanvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        topBar()
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) { content() }
    }
}

@Composable
internal fun StatusNote(text: String, failed: Boolean) {
    if (text.isBlank()) return
    var expanded by remember(text) { mutableStateOf(false) }
    var truncated by remember(text) { mutableStateOf(false) }
    val c = Tessera.colors
    val accent = if (failed) c.dangerText else c.accentText
    val background = if (failed) c.dangerSubtle else c.accentSubtle
    val shape = shapeOf(TesseraRadius.md, TesseraRound.row)
    val toggle = if (truncated || expanded) Modifier
        .clickable(role = Role.Button) { expanded = !expanded }
        .semantics { stateDescription = if (expanded) "已展开" else "已收起" } else Modifier

    Row(
        Modifier.fillMaxWidth().padding(horizontal = TesseraSpace.s3, vertical = TesseraSpace.s1)
            .clip(shape).background(background).then(toggle)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = TesseraSpace.s3, vertical = TesseraSpace.s2),
        horizontalArrangement = Arrangement.spacedBy(TesseraSpace.s2),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TesseraIcon(if (failed) TesseraIcons.Warning else TesseraIcons.Info, null, tint = accent, size = 17.dp)
        val scroll = if (expanded) Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState()) else Modifier
        BasicText(
            text,
            Modifier.weight(1f).then(scroll),
            style = Tessera.type.bodySm.copy(color = c.textPrimary),
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) truncated = it.hasVisualOverflow }
        )
        Box(Modifier.size(17.dp), contentAlignment = Alignment.Center) {
            if (truncated || expanded) {
                TesseraIcon(if (expanded) TesseraIcons.ChevronUp else TesseraIcons.ChevronDown, null, tint = accent, size = 17.dp)
            }
        }
    }
}

@Composable
internal fun SectionLabel(title: String, modifier: Modifier = Modifier) {
    TesseraText(title, modifier.semantics { heading() }, style = Tessera.type.title3, color = Tessera.colors.textPrimary)
}

@Composable
internal fun SectionCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    variantUi?.let { it.Section(title, modifier, content); return }
    if (title != null) SectionLabel(title, Modifier.padding(start = 20.dp, top = 8.dp, bottom = 3.dp, end = 20.dp))
    com.tesseraui.components.TesseraCard(
        modifier = modifier.fillMaxWidth().padding(horizontal = TesseraSpace.s3, vertical = TesseraSpace.s1),
        padding = TesseraSpace.s3,
        content = content
    )
}

@Composable
internal fun IconTile(icon: ImageVector, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 38.dp) {
    val colors = Tessera.colors
    Box(
        modifier.size(size).clip(shapeOf(TesseraRadius.md)).background(colors.accentSubtle),
        contentAlignment = Alignment.Center
    ) {
        TesseraIcon(icon, null, tint = colors.accentText, size = 20.dp)
    }
}

@Composable
internal fun RowItem(
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    leadingIcon: ImageVector? = null,
    position: TilePosition = TilePosition.Single,
    onClick: () -> Unit
) {
    if (onLongClick == null) variantUi?.let { it.Row(title, summary, enabled, leadingIcon, onClick); return }
    TesseraListItem(
        headline = title,
        position = position,
        supporting = summary,
        leading = leadingIcon?.let { { IconTile(it, size = 34.dp) } },
        trailing = { TesseraIcon(TesseraIcons.ChevronRight, null, size = 16.dp) },
        enabled = enabled,
        onClick = onClick,
        onLongClick = onLongClick,
        headlineMaxLines = 2,
        supportingMaxLines = 3
    )
}

@Composable
internal fun SelectionRow(
    title: String,
    summary: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val c = Tessera.colors
    val shape = shapeOf(TesseraRadius.md, TesseraRound.row)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = TesseraSpace.s2, vertical = 2.dp)
            .clip(shape).background(if (checked) c.accentSubtle else c.bgSurface)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .heightIn(min = 48.dp).padding(horizontal = TesseraSpace.s3, vertical = TesseraSpace.s1),
        horizontalArrangement = Arrangement.spacedBy(TesseraSpace.s3),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TesseraCheckbox(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.clearAndSetSemantics {})
        Column(Modifier.weight(1f)) {
            TesseraText(title, style = Tessera.type.label, color = if (enabled) c.textPrimary else c.textSecondary)
            if (!summary.isNullOrBlank()) TesseraText(summary, style = Tessera.type.caption, color = c.textSecondary)
        }
    }
}

@Composable
internal fun SelectionAction(
    text: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = Tessera.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = shapeOf(TesseraRadius.md)
    val emphasis by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (Tessera.reduceMotion) snap() else tween(TesseraMotion.DURATION_FAST, easing = TesseraMotion.EaseStandard),
        label = "selection emphasis"
    )
    Row(
        modifier.heightIn(min = 48.dp).pressSink(interaction, enabled).clip(shape)
            .background(lerp(colors.fillDefault, colors.accentSubtle, emphasis))
            .raisedSoft()
            .border(1.dp, colors.accentControl.copy(alpha = emphasis), shape)
            .flowRipple(interaction, colors.accentText.copy(alpha = .16f))
            .selectable(selected, interaction, null, enabled, Role.Button, onClick)
            .padding(horizontal = TesseraSpace.s1, vertical = TesseraSpace.s2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        TesseraText(
            text,
            color = when {
                !enabled -> colors.textTertiary
                else -> lerp(colors.textPrimary, colors.accentText, emphasis)
            },
            style = Tessera.type.bodySm.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            maxLines = 2,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun InfoItem(title: String, summary: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = TesseraSpace.s2, vertical = TesseraSpace.s3)) {
        TesseraText(title, style = Tessera.type.label)
        if (!summary.isNullOrBlank()) TesseraText(
            summary,
            Modifier.padding(top = TesseraSpace.s1),
            style = Tessera.type.bodySm,
            color = Tessera.colors.textSecondary
        )
    }
}

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) {
    TesseraText(
        text,
        modifier.padding(horizontal = TesseraSpace.s2, vertical = TesseraSpace.s1),
        style = Tessera.type.bodySm,
        color = Tessera.colors.textSecondary
    )
}

@Composable
internal fun EmptyNote(text: String) {
    TesseraText(
        text,
        Modifier.fillMaxWidth().padding(horizontal = TesseraSpace.s4, vertical = TesseraSpace.s5),
        style = Tessera.type.bodySm,
        color = Tessera.colors.textSecondary
    )
}

@Composable
internal fun Action(
    text: String,
    enabled: Boolean = true,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    TesseraButton(
        text, onClick, modifier.padding(vertical = 2.dp),
        variant = if (primary) TesseraButtonVariant.Primary else TesseraButtonVariant.Secondary,
        size = TesseraButtonSize.Lg,
        enabled = enabled,
        maxLines = 2,
        horizontalPadding = TesseraSpace.s2
    )
}

@Composable
internal fun SuperSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true
) {
    val shape = shapeOf(TesseraRadius.md, TesseraRound.row)
    val toggle = if (onCheckedChange != null) Modifier.toggleable(
        checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange
    ) else Modifier
    Row(
        modifier.fillMaxWidth().clip(shape).then(toggle).padding(TesseraSpace.s2),
        horizontalArrangement = Arrangement.spacedBy(TesseraSpace.s2),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            TesseraText(title, style = Tessera.type.label)
            if (!summary.isNullOrBlank()) TesseraText(summary, style = Tessera.type.caption, color = Tessera.colors.textSecondary)
        }
        TesseraSwitch(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
internal fun Progress(progress: Float) {
    TesseraProgress(progress, Modifier.fillMaxWidth().padding(horizontal = TesseraSpace.s3, vertical = TesseraSpace.s1))
}

@Composable
internal fun Field(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 8,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    modifier: Modifier = Modifier,
    password: Boolean = false
) {
    TesseraTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth().padding(vertical = TesseraSpace.s1),
        label = if (!singleLine || value.isNotEmpty()) label else null,
        placeholder = label,
        singleLine = singleLine,
        maxLines = maxLines,
        keyboardOptions = keyboardOptions,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None
    )
}

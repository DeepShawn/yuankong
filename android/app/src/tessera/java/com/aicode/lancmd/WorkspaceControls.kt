package com.aicode.lancmd

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.tesseraui.*
import com.tesseraui.components.*
import com.tesseraui.foundation.pillGap
import com.tesseraui.foundation.shapeOf
import com.tesseraui.foundation.sunken
import com.tesseraui.icons.TesseraIcon
import com.tesseraui.icons.TesseraIcons

internal typealias AppIcons = TesseraIcons

internal val workspaceEasing = TesseraMotion.EaseStandard
@Composable internal fun reduceWorkspaceMotion() = Tessera.reduceMotion
@Composable internal fun actionGap() = pillGap
@Composable internal fun canvasColor() = Tessera.colors.bgCanvas
@Composable internal fun panelColor() = Tessera.colors.bgSurface
@Composable internal fun secondaryTextColor() = Tessera.colors.textSecondary
@Composable internal fun dividerColor() = Tessera.colors.borderStrong
internal fun darkCanvasColor() = TesseraDarkColors.bgCanvas

@Composable
internal fun IconAction(
    icon: ImageVector, contentDescription: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true
) = TesseraIconButton(icon, contentDescription, onClick, modifier, enabled = enabled)

@Composable
internal fun Modifier.pictureFrame() =
    clip(shapeOf(TesseraRadius.md, TesseraRound.row)).background(Tessera.colors.fillDefault).sunken()

@Composable
internal fun ExitFullscreenAction(onExit: () -> Unit, modifier: Modifier) {
    TesseraTheme(darkTheme = true, highContrast = LocalTesseraHighContrast.current, shape = Tessera.shape) {
        TesseraIconButton(
            TesseraIcons.Collapse, "退出全屏", onExit,
            modifier.background(Tessera.colors.bgElevated.copy(alpha = .92f), shapeOf(TesseraRadius.md, TesseraRound.row))
        )
    }
}

@Composable
internal fun DocumentEditor(value: String, onValueChange: (String) -> Unit, enabled: Boolean, modifier: Modifier) {
    BasicTextField(
        value = value, onValueChange = onValueChange, enabled = enabled, singleLine = false,
        textStyle = Tessera.type.body.copy(color = Tessera.colors.textPrimary),
        cursorBrush = SolidColor(Tessera.colors.accentControl),
        modifier = modifier.pictureFrame().padding(14.dp).semantics { contentDescription = "电脑文件文本内容" }
    )
}

@Composable
internal fun ModeSelector(
    labels: List<String>, selected: Int, inDock: Boolean = false, onSelect: (Int) -> Unit
) {
    val choices: @Composable RowScope.() -> Unit = {
        labels.forEachIndexed { index, label ->
            SelectionAction(label, selected == index, modifier = Modifier.weight(1f)) { onSelect(index) }
        }
    }
    if (inDock) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), content = choices
        )
    } else ActionRow(choices)
}

@Composable
internal fun SegmentedTabs(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) =
    TesseraSegmentedControl(options, selectedIndex, onSelect)

@Composable
internal fun PageLabel(text: String, modifier: Modifier) = TesseraText(text, modifier, style = Tessera.type.label)

@Composable
internal fun FilterField(label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) =
    Field(label, value, onValueChange, modifier = modifier)

@Composable
internal fun SearchInput(value: String, onValueChange: (String) -> Unit, modifier: Modifier, placeholder: String) {
    TesseraTextField(value, onValueChange, modifier, placeholder = placeholder, leadingIcon = TesseraIcons.Search)
}

@Composable
internal fun SettingsDialog(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose) {
        TesseraCard(Modifier.fillMaxWidth(), padding = 16.dp, elevated = true) {
            TesseraText(title, Modifier.padding(bottom = 8.dp), style = Tessera.type.title2)
            Column(Modifier.weight(1f, fill = false).heightIn(max = 380.dp).verticalScroll(rememberScrollState()), content = content)
            Action("完成", modifier = Modifier.fillMaxWidth(), onClick = onClose)
        }
    }
}

@Composable
internal fun DirectoryTrail(items: List<String>, onSelect: (Int) -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(items) { scroll.scrollTo(scroll.maxValue) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEachIndexed { index, label ->
            if (index > 0) TesseraIcon(TesseraIcons.ChevronRight, null, tint = Tessera.colors.textTertiary, size = 14.dp)
            TesseraButton(
                label, onClick = { onSelect(index) }, variant = TesseraButtonVariant.Text,
                size = TesseraButtonSize.Sm, horizontalPadding = 6.dp
            )
        }
    }
}

@Composable
internal fun ActionMenu(description: String, icon: ImageVector, items: List<MenuAction>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(icon, description, { open = true })
        TesseraMenu(open, { open = false }) {
            items.forEach { item ->
                TesseraMenuItem(
                    item.text, { open = false; item.onClick() },
                    icon = item.icon, enabled = item.enabled, selected = item.selected
                )
            }
        }
    }
}

@Composable
internal fun PropertyDialog(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
            SectionCard(title, content = content)
        }
    }
}

/** 普通 Row 里的操作；Tessera 的按钮本身就是紧凑样式。 */
@Composable internal fun InlineActions(content: @Composable () -> Unit) = content()

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ActionRow(content: @Composable RowScope.() -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 3.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = (maxWidth.value / (69f * scale)).toInt().coerceIn(1, 6),
            horizontalArrangement = Arrangement.spacedBy(actionGap()),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) { content() }
    }
}

@Composable
internal fun UpdateSummary(title: String, detail: String, progress: Float?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(AppIcons.Download, size = 34.dp)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 11.5.sp, color = secondaryTextColor(), maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
        }
    }
    if (progress != null) {
        Spacer(Modifier.height(5.dp))
        Progress(progress)
    }
    Spacer(Modifier.height(7.dp))
}

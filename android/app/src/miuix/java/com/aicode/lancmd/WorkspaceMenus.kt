package com.aicode.lancmd

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils.Companion.PopupLayout

@Composable
internal fun FilterField(label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) =
    SearchInput(value, onValueChange, modifier.fillMaxWidth().padding(vertical = 5.dp), label)

@Composable
internal fun SearchInput(value: String, onValueChange: (String) -> Unit, modifier: Modifier, placeholder: String) {
    val focus = LocalFocusManager.current
    var expanded by remember { mutableStateOf(false) }
    InputField(
        query = value, onQueryChange = onValueChange, modifier = modifier, label = placeholder,
        onSearch = { focus.clearFocus(); expanded = false },
        expanded = expanded, onExpandedChange = { expanded = it }
    )
}

@Composable
internal fun DirectoryTrail(items: List<String>, onSelect: (Int) -> Unit) {
    BreadcrumbBar(
        items = items.mapIndexed { index, label -> BreadcrumbItem(index.toString(), label) },
        onItemClick = onSelect, modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun SegmentedTabs(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    // The control is drawn on a stationary, opaque panel. Never sample its own indicator.
    GlassSegmentedTabRow(
        tabs = options, selectedIndex = selectedIndex, onSelect = onSelect,
        modifier = Modifier.fillMaxWidth(), backdrop = rememberLayerBackdrop(),
        surfaceAlpha = 0f, shadow = null, stroke = null, height = 54.dp
    )
}

@Composable
internal fun ModeSelector(
    labels: List<String>, selected: Int, inDock: Boolean = false, onSelect: (Int) -> Unit
) {
    val inset = if (inDock) Modifier.padding(horizontal = 12.dp) else Modifier
    BoxWithConstraints(inset.fillMaxWidth().padding(vertical = 4.dp)) {
        // Glass tabs keep 16dp on each side of a label. Wrap long, scaled labels as buttons.
        val tabWidth = (labels.maxOf { it.length } * 16 * LocalDensity.current.fontScale + 32).dp
        if (maxWidth >= tabWidth * labels.size + 8.dp * (labels.size - 1) + 6.dp) {
            SegmentedTabs(labels, selected, onSelect)
        } else {
            ActionRow {
                labels.forEachIndexed { index, label ->
                    SelectionAction(label, selected == index, modifier = Modifier.weight(1f)) { onSelect(index) }
                }
            }
        }
    }
}

@Composable
private fun menuVisuals() = if (LocalBlurEnabled.current) {
    GlassPopupDefaults.visuals()
} else {
    // A null backdrop disables sampling but still draws the default GPU shadow.
    GlassPopupDefaults.visuals(shadow = null, stroke = null)
}

@Composable
fun ChoiceField(
    items: List<String>, title: String, selectedIndex: Int,
    modifier: Modifier = Modifier, enabled: Boolean = true,
    summary: String? = null, onSelectedIndexChange: ((Int) -> Unit)? = null
) {
    val latest by rememberUpdatedState(items.toList())
    val select by rememberUpdatedState(onSelectedIndexChange)
    val choices = items.mapIndexed { index, label ->
        DropdownItem(text = label, selected = index == selectedIndex, onClick = {
            // Discovery can change the list while the popup is visible.
            if (latest.getOrNull(index) == label) select?.invoke(index)
        })
    }
    val hint = when {
        items.isEmpty() -> "暂无可选项"
        selectedIndex !in items.indices -> "请选择"
        else -> null
    }
    val available = enabled && choices.isNotEmpty() && select != null
    GlassDropdownPreference(
        visuals = menuVisuals(), entry = DropdownEntry(choices), title = title,
        modifier = modifier.fillMaxWidth().preferenceEnabled(available, Role.DropdownList),
        summary = listOfNotNull(hint, summary).joinToString("\n").ifBlank { null },
        enabled = available, backdrop = LocalPageBackdrop.current,
        insideMargin = PaddingValues(horizontal = 8.dp, vertical = 13.dp)
    )
}

/** Anchor at the control, draw in the page popup host so the scroll parent cannot clip the menu. */
@Composable
internal fun ActionMenu(description: String, icon: ImageVector, items: List<MenuAction>, label: String? = null) {
    var bounds by remember { mutableStateOf(Rect.Zero) }
    var mounted by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val anchor = Modifier.onGloballyPositioned { bounds = it.boundsInWindow() }
    val open = {
        focus.clearFocus()
        expanded = true
        mounted = true
    }
    if (label == null) {
        IconAction(icon, description, open, anchor)
    } else {
        Button(onClick = open, modifier = anchor.semantics { contentDescription = description },
            insideMargin = PaddingValues(horizontal = 13.dp, vertical = 9.dp)) {
            MiuixText(label, style = MiuixTheme.textStyles.body2)
            Spacer(Modifier.width(5.dp))
            Icon(icon, null, Modifier.size(18.dp))
        }
    }
    if (!mounted) return
    val page = LocalPageBackdrop.current
    val entry = DropdownEntry(items.map { item ->
        DropdownItem(
            text = item.text, selected = item.selected, enabled = item.enabled,
            icon = item.icon?.let { glyph -> { size -> Icon(glyph, null, size) } },
            onClick = item.onClick
        )
    })
    PopupLayout(
        visible = remember { mutableStateOf(true) },
        enableWindowDim = false, enableBackHandler = false, enableTouchBlocking = expanded,
        enterTransition = EnterTransition.None, exitTransition = ExitTransition.None
    ) {
        Box(Modifier.fillMaxSize()) {
            GlassDropdownPopup(
                visuals = menuVisuals(), entry = entry, show = expanded, anchorBounds = bounds, backdrop = page,
                onDismissRequest = { expanded = false },
                onDismissFinished = { if (!expanded) mounted = false }
            )
        }
    }
}

package com.aicode.lancmd

import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.menu.OverlayIconDropdownMenu
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
    TabRowWithContour(
        tabs = options, selectedTabIndex = selectedIndex, onTabSelected = onSelect,
        modifier = Modifier.fillMaxWidth(), maxWidth = 480.dp
    )
}

@Composable
internal fun ModeSelector(
    labels: List<String>, selected: Int, inDock: Boolean = false, onSelect: (Int) -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = PageMargin, vertical = 4.dp)) {
        // Tabs keep 16dp on each side of a label. Wrap long, scaled labels as buttons.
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
    OverlayDropdownPreference(
        entry = DropdownEntry(choices), title = title,
        modifier = modifier.fillMaxWidth().preferenceEnabled(available, Role.DropdownList),
        summary = listOfNotNull(hint, summary).joinToString("\n").ifBlank { null },
        enabled = available
    )
}

/** 图标按钮加下拉菜单。 */
@Composable
internal fun ActionMenu(description: String, icon: ImageVector, items: List<MenuAction>) {
    val focus = LocalFocusManager.current
    val entry = DropdownEntry(items.map { item ->
        DropdownItem(
            text = item.text, selected = item.selected, enabled = item.enabled,
            icon = item.icon?.let { glyph -> { size -> Icon(glyph, null, size) } },
            onClick = item.onClick
        )
    })
    OverlayIconDropdownMenu(entry = entry, onExpandedChange = { if (it) focus.clearFocus() }) {
        Icon(icon, description, Modifier.size(24.dp), tint = MiuixTheme.colorScheme.onSurface)
    }
}

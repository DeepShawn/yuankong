package com.aicode.lancmd

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.tesseraui.Tessera
import com.tesseraui.TesseraRadius
import com.tesseraui.TesseraRound
import com.tesseraui.TesseraText
import com.tesseraui.components.TesseraList
import com.tesseraui.components.TesseraSearchField
import com.tesseraui.foundation.shapeOf
import com.tesseraui.foundation.tilePosition
import com.tesseraui.icons.TesseraIcon
import com.tesseraui.icons.TesseraIcons

internal data class ToolDirectoryItem(
    val title: String,
    val detail: String,
    val icon: ImageVector,
    val open: () -> Unit
)

@Composable
internal fun ToolDirectory(
    groups: Map<String, List<ToolDirectoryItem>>,
    selected: String,
    onSelect: (String) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val search = query.trim()
    val listState = rememberLazyListState()
    val visibleGroups = remember(groups, selected, search) {
        if (search.isEmpty()) {
            groups.filterKeys { it == selected }
        } else {
            val terms = search.split(Regex("\\s+"))
            groups.mapValues { (group, items) ->
                items.filter { item ->
                    val searchable = "$group ${item.title} ${item.detail}"
                    terms.all { searchable.contains(it, ignoreCase = true) }
                }
            }.filterValues { it.isNotEmpty() }
        }
    }
    LaunchedEffect(selected, search) { listState.requestScrollToItem(0) }

    Column(modifier.fillMaxWidth()) {
        TesseraSearchField(
            query = query,
            onQueryChange = { onQueryChange(it.take(100)) },
            onSearch = {},
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            placeholder = "搜索全部工具"
        )
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val wide = maxWidth >= 640.dp
            Row(
                Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (wide && search.isEmpty()) {
                    ToolCategoryIndex(groups.keys.toList(), selected, onSelect, true,
                        Modifier.width(176.dp).fillMaxHeight().verticalScroll(rememberScrollState()))
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxHeight(),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!wide && search.isEmpty()) {
                        item {
                            ToolCategoryIndex(groups.keys.toList(), selected, onSelect, false)
                        }
                    }
                    if (visibleGroups.isEmpty()) {
                        item { EmptyNote("没有匹配的工具，请换个关键词。") }
                    }
                    visibleGroups.forEach { (group, tools) ->
                        item(key = group) {
                            if (search.isNotEmpty() || wide) {
                                SectionLabel(group, Modifier.padding(start = 8.dp, top = 6.dp, bottom = 7.dp))
                            }
                            TesseraList(Modifier.fillMaxWidth()) {
                                tools.forEachIndexed { index, tool ->
                                    RowItem(tool.title, tool.detail, leadingIcon = tool.icon,
                                        position = tilePosition(index, tools.size), onClick = tool.open)
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(10.dp)) }
                }
            }
        }
    }
}

@Composable
private fun ToolCategoryIndex(
    categories: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    vertical: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = Tessera.colors
    val columns = if (vertical || LocalDensity.current.fontScale > 1.35f) 1 else 2
    Column(
        modifier.selectableGroup().clip(shapeOf(TesseraRadius.lg, TesseraRound.card))
            .background(colors.bgSurface).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        categories.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                row.forEach { group ->
                    val active = selected == group
                    val tint = if (active) colors.accentText else colors.textSecondary
                    Row(
                        Modifier.weight(1f).heightIn(min = 48.dp)
                            .clip(shapeOf(TesseraRadius.md, TesseraRound.row))
                            .background(if (active) colors.accentSubtle else colors.bgSurface)
                            .selectable(active, role = Role.Tab) { onSelect(group) }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TesseraIcon(categoryIcon(group), null, tint = tint, size = 18.dp)
                        TesseraText(group, style = Tessera.type.bodySm, color = if (active) tint else colors.textPrimary, maxLines = 2)
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private fun categoryIcon(group: String) = when (group) {
    "连接与记录" -> TesseraIcons.Sidebar
    "共享与控制" -> TesseraIcons.Video
    "文件与设备" -> TesseraIcons.Folder
    "系统与应用" -> TesseraIcons.Layers
    else -> TesseraIcons.Clock
}
